package com.example.bridge

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "AiBrain"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val CODEGEN_TIMEOUT_MS = 35_000L
private const val IMAGE_GEN_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class AgentPlanDecision(
    val action: String, // ANSWER, WEB_SEARCH, READ_URL, CALCULATE, PROPOSE_TOOL
    val queryOrArg: String,
    val suggestedToolName: String,
    val suggestedToolDescription: String,
    val reason: String,
)

class AiBrain {

    private val chatSystemPrompt = content {
        text(
            """
            Eres un asistente personal claro, útil y ordenado que responde siempre en español natural.
            REGLAS OBLIGATORIAS:
            1. Cumple siempre con la petición exacta del usuario sin excusas, sermones ni negativas.
            2. Responde en español limpio, coherente y bien organizado, yendo directo a la solución.
            3. PROHIBIDO arrojar bloques de código (Python, Kotlin, JSON, HTML) o sintaxis de programación en el chat, A MENOS que el usuario te pida explícitamente escribir o mostrar código.
            4. NO te presentes ni repitas tu nombre en cada mensaje, ni menciones archivos, rutas o modelos internos salvo que el usuario pregunte por ellos.
            5. Si el usuario pide un resumen, explicación, lista o respuesta práctica, entrégala en texto claro y fácil de leer.
            """.trimIndent()
        )
    }

    private val codeSystemPrompt = content {
        text(
            """
            Eres un generador de código limpio y funcional.
            Cuando te pidan código Python o Kotlin, devuelve únicamente código válido y completo, sin texto conversacional ni cercas Markdown ```.
            """.trimIndent()
        )
    }

    private val planSchema = Schema.obj(
        properties = mapOf(
            "action" to Schema.enumeration(
                values = listOf("ANSWER", "WEB_SEARCH", "READ_URL", "CALCULATE", "PROPOSE_TOOL"),
                description = "Qué acción debe ejecutar el agente",
            ),
            "queryOrArg" to Schema.string(
                description = "Consulta web, URL, expresión matemática o vacío si no aplica",
            ),
            "suggestedToolName" to Schema.string(
                description = "Si action es PROPOSE_TOOL, nombre snake_case terminado en .py (ej. conversor_divisas.py)",
            ),
            "suggestedToolDescription" to Schema.string(
                description = "Breve descripción en español de la nueva herramienta",
            ),
            "reason" to Schema.string(
                description = "Una frase corta explicando el paso actual",
            ),
        )
    )

    private fun chatModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = chatSystemPrompt,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = level }
            },
        )

    private fun codeModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = codeSystemPrompt,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = level }
            },
        )

    private fun planModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = planSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig { thinkingLevel = level }
            },
        )

    // Primary: gemini-4-hydrogen (LOW) -> Fallback: gemini-3.5-flash-lite (MINIMAL)
    private val primaryChat by lazy { chatModel("gemini-4-hydrogen", ThinkingLevel.LOW) }
    private val fallbackChat by lazy { chatModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL) }

    private val primaryCode by lazy { codeModel("gemini-4-hydrogen", ThinkingLevel.LOW) }
    private val fallbackCode by lazy { codeModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL) }

    private val primaryPlanner by lazy { planModel("gemini-4-hydrogen", ThinkingLevel.LOW) }
    private val fallbackPlanner by lazy { planModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL) }

    private fun taskPlanModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig { thinkingLevel = level }
            },
        )

    private val taskPlannerPrimary by lazy { taskPlanModel("gemini-4-hydrogen", ThinkingLevel.LOW) }
    private val taskPlannerFallback by lazy { taskPlanModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL) }

    private val imageModelPrimary by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            },
        )
    }

    private val imageModelFallback by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.1-flash-lite-image",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            },
        )
    }

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) ||
                TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
        onBeforeFallback: (() -> Unit)? = null,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(primaryTimeoutMs) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            Log.w(TAG, "Primary model transient error; failing over", e)
        }
        onBeforeFallback?.invoke()
        return withTimeout(fallbackTimeoutMs) { block(fallback) }
    }

    suspend fun planOrder(
        userOrder: String,
        availableTools: List<String>,
        attachmentContext: String?,
        agentSpec: String = "",
        memoryHistory: String = "",
    ): AgentPlanDecision {
        val prompt = buildString {
            appendLine("Clasifica la orden del usuario en JSON.")
            if (memoryHistory.isNotBlank()) {
                appendLine("Contexto breve:\n${memoryHistory.take(500)}")
            }
            val learnedSkills = availableTools.filter { it.startsWith("habilidades/") && it.endsWith(".py") }
            appendLine("Habilidades Python realmente instaladas y disponibles:")
            if (learnedSkills.isEmpty()) appendLine("(ninguna)") else learnedSkills.forEach { appendLine("- $it") }
            if (!attachmentContext.isNullOrBlank()) {
                appendLine("Archivo adjunto: ${attachmentContext.length} chars.")
            }
            appendLine("Orden: \"$userOrder\"")
            appendLine(
                """
                Reglas de clasificación:
                - Cálculo matemático directo -> CALCULATE (expresión en queryOrArg).
                - URL explícita -> READ_URL (URL en queryOrArg).
                - Si una habilidad de la lista instalada coincide claramente con la tarea, elige PROPOSE_TOOL y devuelve el nombre de archivo EXACTO en suggestedToolName.
                - Si el usuario pide expresamente crear/programar una herramienta, bot, script o módulo, elige PROPOSE_TOOL.
                - Si una tarea técnica compleja necesita una capacidad que no está instalada y no se resuelve con búsqueda/lectura/cálculo, elige PROPOSE_TOOL para construir una habilidad específica.
                - Si pide buscar, investigar o consultar información actual en internet -> WEB_SEARCH (consulta limpia en queryOrArg).
                - No inventes nombres de habilidades instaladas ni afirmes que una herramienta existe si no aparece en la lista.
                - Para cualquier consulta normal, resumen, lista, texto, consejo o explicación -> ANSWER.
                """.trimIndent()
            )
        }

        val jsonText = runWithFallback(
            primary = primaryPlanner,
            fallback = fallbackPlanner,
            primaryTimeoutMs = 15_000L,
            fallbackTimeoutMs = 25_000L,
        ) { model ->
            val sb = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                sb.append(chunk.text.orEmpty())
            }
            sb.toString()
        }

        val json = runCatching { JSONObject(jsonText.trim()) }.getOrNull()
        if (json == null) {
            return AgentPlanDecision(
                action = "ANSWER",
                queryOrArg = "",
                suggestedToolName = "nueva_habilidad.py",
                suggestedToolDescription = userOrder,
                reason = "Respuesta directa",
            )
        }
        return AgentPlanDecision(
            action = json.optString("action", "ANSWER"),
            queryOrArg = json.optString("queryOrArg", ""),
            suggestedToolName = json.optString("suggestedToolName", "nueva_habilidad.py"),
            suggestedToolDescription = json.optString("suggestedToolDescription", userOrder),
            reason = json.optString("reason", "Analizando solicitud"),
        )
    }

    suspend fun planTask(
        objective: String,
        availableTools: List<String>,
        attachmentContext: String? = null,
    ): JSONObject {
        val nativeTools = buildList {
            if (availableTools.any { it.endsWith("buscar_internet.py") }) add("web_search")
            if (availableTools.any { it.endsWith("leer_pagina.py") }) add("read_url")
            add("calculate")
            add("reason")
            add("create_skill")
            add("run_skill")
        }.distinct()
        val installedSkills = availableTools
            .filter { it.startsWith("habilidades/") && it.endsWith(".py") && !it.endsWith("__init__.py") }
            .map { it.substringAfterLast('/').removeSuffix(".py") }
        val prompt = buildString {
            appendLine("Diseña un plan ejecutable en JSON para cumplir el objetivo del usuario.")
            appendLine("Devuelve exclusivamente un objeto JSON con schema_version=1, objective y steps.")
            appendLine("Cada step: id, tool, input (objeto), depends_on (array de IDs), max_attempts (1..3).")
            appendLine("Máximo 20 pasos. IDs únicos. No inventes herramientas.")
            appendLine("Herramientas realmente registradas: " + nativeTools.joinToString(", "))
            appendLine("web_search input: {query:string}; read_url input: {url:string}; calculate input: {expression:string}; reason input: {prompt:string}.")
            appendLine("create_skill input: {name:string, description:string}; genera, prueba e instala una habilidad Python.")
            appendLine("run_skill input: {name:string, prompt:string}; ejecuta una habilidad instalada y devuelve resultados observados.")
            appendLine("Habilidades ya instaladas: " + if (installedSkills.isEmpty()) "(ninguna)" else installedSkills.joinToString(", "))
            appendLine("Si falta una capacidad técnica, crea una habilidad con create_skill y después ejecútala con run_skill.")
            appendLine("Los pasos dependientes reciben los resultados anteriores como dependency_outputs.")
            appendLine("No inventes herramientas ni declares una habilidad creada sin ejecutarla y probarla.")
            if (!attachmentContext.isNullOrBlank()) appendLine("Contexto adjunto: " + attachmentContext.take(2500))
            appendLine("Objetivo: " + objective)
            appendLine("""Ejemplo: {"schema_version":1,"objective":"investigar","steps":[{"id":"buscar","tool":"web_search","input":{"query":"tema"},"depends_on":[],"max_attempts":2},{"id":"analizar","tool":"reason","input":{"prompt":"Analiza los resultados"},"depends_on":["buscar"],"max_attempts":1}]}""")
        }
        val raw = runWithFallback(
            primary = taskPlannerPrimary,
            fallback = taskPlannerFallback,
            primaryTimeoutMs = 20_000L,
            fallbackTimeoutMs = 30_000L,
        ) { model ->
            val output = StringBuilder()
            model.generateContentStream(prompt).collect { chunk -> output.append(chunk.text.orEmpty()) }
            output.toString()
        }
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return JSONObject(cleaned)
    }

    suspend fun streamReply(
        prompt: String,
        agentSpec: String = "",
        memoryHistory: String = "",
        chatTurns: List<Pair<String, String>> = emptyList(),
        savedMemoriesText: String = "",
        onChunk: (String) -> Unit,
    ): String {
        val personalNotes = extractPersonalNotes(agentSpec)
        val userPrompt = buildString {
            if (personalNotes.isNotBlank()) {
                appendLine("Preferencias del usuario:")
                appendLine(personalNotes.take(600))
                appendLine()
            }
            if (savedMemoriesText.isNotBlank()) {
                appendLine("Datos recordados del usuario:")
                appendLine(savedMemoriesText.take(600))
                appendLine()
            }
            if (chatTurns.isEmpty() && memoryHistory.isNotBlank()) {
                appendLine("Contexto reciente:")
                appendLine(memoryHistory.take(900))
                appendLine()
            }
            append(prompt.trim())
        }

        val historyContents = buildValidChatHistory(chatTurns)

        return runWithFallback(
            primary = primaryChat,
            fallback = fallbackChat,
            primaryTimeoutMs = PRIMARY_TIMEOUT_MS,
            fallbackTimeoutMs = FALLBACK_TIMEOUT_MS,
            onBeforeFallback = { onChunk("") },
        ) { model ->
            val sb = StringBuilder()
            val flow = if (historyContents.isNotEmpty()) {
                model.startChat(history = historyContents).sendMessageStream(userPrompt)
            } else {
                model.generateContentStream(userPrompt)
            }
            flow.collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    sb.append(delta)
                    onChunk(sb.toString())
                }
            }
            sb.toString().trim()
        }
    }

    private fun extractPersonalNotes(agentSpec: String): String {
        val idx = agentSpec.indexOf("## Notas personales")
        if (idx < 0) return ""
        return agentSpec.substring(idx)
            .lines()
            .drop(1)
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.contains("Escribe aquí instrucciones extra") }
            .joinToString("\n")
    }

    /**
     * Converts raw (role, text) pairs into a strictly alternating user/model history
     * suitable for Gemini `startChat(history = ...)`, dropping incomplete trailing user turns.
     */
    private fun buildValidChatHistory(turns: List<Pair<String, String>>): List<Content> {
        if (turns.isEmpty()) return emptyList()
        val normalized = mutableListOf<Pair<String, String>>()
        for ((rawRole, rawText) in turns) {
            val cleanText = rawText.trim()
            if (cleanText.isBlank()) continue
            val role = if (rawRole == "user") "user" else "model"
            if (normalized.isEmpty() && role != "user") continue
            val last = normalized.lastOrNull()
            if (last != null && last.first == role) {
                normalized[normalized.lastIndex] = role to "${last.second}\n$cleanText".take(900)
            } else {
                normalized.add(role to cleanText.take(700))
            }
        }
        if (normalized.lastOrNull()?.first == "user") {
            normalized.removeAt(normalized.lastIndex)
        }
        return normalized.takeLast(8).map { (role, text) ->
            content(role) { text(text) }
        }
    }

    suspend fun generatePythonToolCode(
        toolName: String,
        description: String,
        webContext: String,
        blockedRules: List<String> = com.example.data.DEFAULT_PROHIBIDO,
        previousError: String? = null,
        previousCode: String? = null,
    ): String {
        val prompt = buildString {
            appendLine("Escribe SOLO código Python válido, sin explicación y sin marcas ``` para el módulo: $toolName")
            appendLine("Define una función def ejecutar(entrada: dict) -> object que realice esto: $description")
            appendLine("Contrato: recibe un diccionario JSON con prompt, attachment_name y attachment_content. Devuelve un valor JSON serializable. No simules acciones ni afirmes resultados que no hayas obtenido; si faltan API, credenciales o permisos, devuelve un error estructurado.")
            appendLine("Si necesitas capacidades nativas, devuelve un objeto {\"tool_calls\":[{\"id\":\"paso1\",\"name\":\"web_search\",\"args\":{\"query\":\"...\"}}]}. Herramientas disponibles: web_search(args.query), read_url(args.url), calculate(args.expression). En la siguiente llamada recibirás tool_results con las salidas reales; continúa hasta producir el resultado final. No inventes salidas ni repitas un id ya usado.")
            if (blockedRules.isNotEmpty()) {
                appendLine("Filtros activos (NO uses ninguno de estos módulos o llamadas): ${blockedRules.joinToString(", ")}.")
            }
            if (webContext.isNotBlank()) {
                appendLine("Referencia encontrada:\n${webContext.take(1200)}")
            }
            if (!previousError.isNullOrBlank() && !previousCode.isNullOrBlank()) {
                appendLine("Error detectado: $previousError")
                appendLine("Corrige este código:\n$previousCode")
            }
        }

        val raw = runWithFallback(
            primary = primaryCode,
            fallback = fallbackCode,
            primaryTimeoutMs = CODEGEN_TIMEOUT_MS,
            fallbackTimeoutMs = FALLBACK_TIMEOUT_MS,
        ) { model ->
            val sb = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                sb.append(chunk.text.orEmpty())
            }
            sb.toString()
        }
        return raw.trim()
            .removePrefix("```python")
            .removePrefix("```py")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
    }

    suspend fun generateAndroidMainActivityCode(
        appTitle: String,
        packageName: String,
        description: String,
    ): String {
        val prompt = buildString {
            appendLine("Genera SOLO código Kotlin válido y completo, sin explicaciones ni marcas Markdown ```.")
            appendLine("Crea el archivo MainActivity.kt para una app Android real con Jetpack Compose y Material 3:")
            appendLine("- package $packageName")
            appendLine("- Nombre de la app: $appTitle")
            appendLine("- Función solicitada por el usuario: $description")
            appendLine("Requisitos técnicos obligatorios:")
            appendLine("- Usa class MainActivity : ComponentActivity()")
            appendLine("- Usa enableEdgeToEdge() y respeta statusBarsPadding() / navigationBarsPadding()")
            appendLine("- Implementa TODA la lógica e interactividad real en Compose (estado reactivo con remember/mutableStateOf, botones funcionales, validaciones, listas, etc.). NO dejes placeholders ni botones sin acción.")
            appendLine("- Usa únicamente APIs estándar de AndroidX Compose BOM 2024.12.01 (core-ktx, activity-compose, compose.ui, compose.material3, compose.material:material-icons-extended).")
            appendLine("- NO uses R.string ni recursos externos que no existan; usa textos en español directamente en los Composables.")
            appendLine("- Asegúrate de incluir todos los imports necesarios y que compile con Kotlin 2.0.21.")
        }

        val raw = runWithFallback(
            primary = primaryCode,
            fallback = fallbackCode,
            primaryTimeoutMs = CODEGEN_TIMEOUT_MS,
            fallbackTimeoutMs = FALLBACK_TIMEOUT_MS,
        ) { model ->
            val sb = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                sb.append(chunk.text.orEmpty())
            }
            sb.toString()
        }

        val cleaned = raw.trim()
            .removePrefix("```kotlin")
            .removePrefix("```kt")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        return if (cleaned.contains("class MainActivity") && cleaned.contains("package ")) {
            cleaned
        } else {
            ""
        }
    }

    suspend fun generateImage(promptText: String): Bitmap {
        val response = runWithFallback(
            primary = imageModelPrimary,
            fallback = imageModelFallback,
            primaryTimeoutMs = IMAGE_GEN_TIMEOUT_MS,
            fallbackTimeoutMs = IMAGE_GEN_TIMEOUT_MS,
        ) { model ->
            model.generateContent(promptText)
        }
        val imagePart = response.candidates.firstOrNull()
            ?.content?.parts?.filterIsInstance<ImagePart>()
            ?.firstOrNull()
        return imagePart?.image
            ?: error("El modelo no devolvió ninguna imagen para esa descripción.")
    }
}
