package com.example.bridge

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Offline Mi IA with:
 * 1) reason() — classify intent + plan
 * 2) memory + seeded knowledge
 * 3) natural Spanish answers
 * 4) tool signals (WEB_SEARCH, etc.) for AgentBridge
 */
class BabyBrainEngine(private val context: Context) {

    private val tag = "BabyBrainEngine"
    @Volatile private var pendingTeachQuestion: String? = null
    @Volatile private var conversationTurns: Int = 0

    data class BrainResult(
        val reply: String,
        val intent: String = "CHAT",
        val toolQuery: String? = null,
        val reasoningNote: String = "",
    )

    private val root: File
        get() = File(context.filesDir, "python/mi_ia").also { it.mkdirs() }

    private val memoryFile: File
        get() = File(root, "memoria.json")

    private fun limpiar(texto: String): String =
        texto.lowercase()
            .replace(Regex("[^a-záéíóúñ0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** Seed knowledge so the agent is not empty on first run. */
    private fun seededKnowledge(): JSONObject {
        val o = JSONObject()
        fun put(k: String, v: String) = o.put(limpiar(k), v)

        // Identity
        put("hola", "Hola. Estoy listo para ayudarte. Puedo conversar offline, recordar lo que me enseñas y, si me lo pides, usar herramientas (buscar en internet, leer páginas, etc.). ¿En qué te ayudo?")
        put("buenos dias", "Buenos días. ¿Qué quieres hacer hoy?")
        put("buenas tardes", "Buenas tardes. Dime y lo resolvemos.")
        put("buenas noches", "Buenas noches. Aquí sigo si necesitas algo.")
        put("como te llamas", "Soy tu agente local (Mi IA). Vivo en tu teléfono, aprendo de lo que me enseñas y razono antes de responder. Puedes ponerme el nombre que quieras.")
        put("quien eres", "Soy tu asistente personal offline. No dependo de Gemini para hablar contigo: razono con mi capa local, uso memoria de lo que aprendí y puedo pedirte permiso para usar herramientas cuando haga falta internet.")
        put("que puedes hacer", "Puedo: 1) conversar y razonar offline; 2) recordar lo que me enseñas; 3) buscar en internet o leer páginas si me lo pides y me autorizas; 4) ayudar con planes, explicaciones y pasos prácticos. Si algo no lo sé, te lo digo y te pido que me lo enseñes o que me dejes consultar la red.")
        put("estas online", "Ahora mismo el motor activo es Mi IA local: razono y respondo sin necesitar internet. Si me pides buscar algo en la web, te pediré permiso y usaré las herramientas de red.")
        put("tienes internet", "Yo puedo trabajar sin internet. Internet solo lo uso cuando tú me lo pides (buscar, leer una web) y me das permiso.")

        // Meta / training
        put("como te enseno", "Tres formas: 1) Cuando no sepa algo, te preguntaré qué debo decir y guardaré tu respuesta. 2) Escribe: aprende: pregunta => respuesta. 3) Corrige con: no, la respuesta correcta es …")
        put("gracias", "De nada. Cuando quieras seguimos.")
        put("ok", "Perfecto. ¿Seguimos con algo más?")
        put("si", "De acuerdo. Dime el siguiente paso.")
        put("no", "Entendido. ¿Quieres cambiar de tema o reformular?")

        // Reasoning / capability framing
        put("razonas", "Sí. Antes de contestar clasifico tu intención (saludo, pregunta, pedido de herramienta, enseñanza), reviso memoria y conocimiento base, y luego formulo una respuesta clara en español. No soy un modelo gigante en la nube: soy tu capa local entrenada + memoria.")
        put("piensas", "Sí: primero planifico (qué me pides y con qué datos cuento), luego respondo. Si falta información, te lo digo o te propongo buscarla.")

        // Helpful starters
        put("ayuda", "Dime qué necesitas en una frase. Ejemplos: «explica X», «planifica Y», «busca en internet Z», «aprende: hola => …».")
        put("que hora es", "No tengo reloj del sistema en este modo. Puedes mirar la hora en el teléfono o pedirme que use una herramienta cuando esté disponible.")
        put("como estas", "Operativo. Listo para razonar y ayudarte. ¿Qué tienes entre manos?")

        // Coding / practical (lightweight)
        put("que es una api", "Una API es un contrato entre programas: un servicio expone operaciones (por HTTP, por ejemplo) y otro las consume. En apps móviles suele usarse para login, datos y notificaciones.")
        put("que es un apk", "Un APK es el paquete instalable de una app Android. Contiene código, recursos y la firma digital del desarrollador.")
        put("que es kotlin", "Kotlin es el lenguaje principal de Android moderno: conciso, null-safety y muy integrado con Jetpack Compose.")
        put("que es python", "Python es un lenguaje claro y versátil, muy usado en scripts, datos e IA. En este proyecto también alimenta habilidades del agente.")

        // Security awareness (high level, not how-to exploit)
        put("que es pentest", "Un pentest es una prueba de seguridad autorizada para encontrar debilidades antes que un atacante. Se hace con permiso, alcance y reglas claras; no es lo mismo que atacar sistemas ajenos.")
        put("que es cve", "CVE es un identificador público de una vulnerabilidad conocida. Sirve para hablar del mismo fallo entre proveedores, investigadores y equipos de seguridad.")

        return o
    }

    suspend fun cargar(): JSONObject = withContext(Dispatchers.IO) {
        if (memoryFile.exists()) {
            val existing = runCatching { JSONObject(memoryFile.readText(Charsets.UTF_8)) }.getOrElse { JSONObject() }
            // Merge seed under user memory (user keys win)
            val seed = seededKnowledge()
            val keys = seed.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!existing.has(k)) existing.put(k, seed.getString(k))
            }
            // Upgrade marker
            if (!existing.has("_seed_version") || existing.optInt("_seed_version") < 2) {
                existing.put("_seed_version", 2)
                memoryFile.writeText(existing.toString(2) + "\n", Charsets.UTF_8)
            }
            existing
        } else {
            val mem = seededKnowledge().put("_seed_version", 2)
            memoryFile.writeText(mem.toString(2) + "\n", Charsets.UTF_8)
            mem
        }
    }

    private suspend fun guardar(memoria: JSONObject) = withContext(Dispatchers.IO) {
        root.mkdirs()
        memoryFile.writeText(memoria.toString(2) + "\n", Charsets.UTF_8)
    }

    private fun memoryLookup(memoria: JSONObject, mensaje: String): Pair<String, Int>? {
        val clean = limpiar(mensaje)
        if (clean.isEmpty()) return null
        if (memoria.has(clean) && clean != "_seed_version") {
            return memoria.optString(clean) to 100
        }
        val palabras = clean.split(" ").filter { it.length > 1 }.toSet()
        if (palabras.isEmpty()) return null
        var mejorKey: String? = null
        var mejorScore = 0
        val keys = memoria.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.startsWith("_")) continue
            val kWords = k.split(" ").filter { it.length > 1 }.toSet()
            val inter = palabras.intersect(kWords).size
            val score = inter * 10 + if (k.contains(clean) || clean.contains(k)) 5 else 0
            if (score > mejorScore) {
                mejorScore = score
                mejorKey = k
            }
        }
        // Require meaningful overlap
        if (mejorKey != null && mejorScore >= 15) {
            return memoria.optString(mejorKey) to mejorScore
        }
        if (mejorKey != null && palabras.size >= 2 && mejorScore >= 10) {
            return memoria.optString(mejorKey) to mejorScore
        }
        return null
    }

    private fun detectIntent(raw: String): Pair<String, String?> {
        val lower = raw.lowercase().trim()
        // Teach patterns
        if (Regex("(?i)^(?:aprende|enseña|enséñame)\\s*:").containsMatchIn(lower)) {
            return "TEACH" to null
        }
        if (pendingTeachQuestion != null) return "TEACH_ANSWER" to pendingTeachQuestion

        // Web / tools
        val searchPrefixes = listOf(
            "busca ", "buscar ", "busca en internet", "busca en la web", "investiga ",
            "averigua ", "qué se sabe de ", "que se sabe de ", "noticias de ", "google ",
        )
        if (searchPrefixes.any { lower.contains(it) } || lower.startsWith("busca")) {
            val q = raw.replace(Regex("(?i)^(busca(r)?( en internet| en la web)?)\\s*"), "").trim()
            return "WEB_SEARCH" to q.ifBlank { raw }
        }
        if (Regex("(?i)https?://").containsMatchIn(lower) &&
            (lower.contains("lee") || lower.contains("abre") || lower.contains("resume") || lower.contains("página") || lower.contains("pagina"))
        ) {
            val url = Regex("https?://\\S+").find(raw)?.value
            return "READ_URL" to url
        }

        if (Regex("(?i)\\b(calcula|cuánto es|cuanto es|\\d+\\s*[+\\-*/])\\b").containsMatchIn(lower)) {
            return "CALCULATE" to raw
        }

        if (Regex("(?i)^(hola|buenas|hey|hi|hello)\\b").containsMatchIn(lower)) {
            return "GREETING" to null
        }

        return "CHAT" to null
    }

    private fun reason(raw: String, intent: String, memHit: Boolean, memScore: Int): String {
        return buildString {
            append("Intención: $intent. ")
            when (intent) {
                "WEB_SEARCH" -> append("Necesito datos actualizados de la red; propondré búsqueda con tu permiso.")
                "READ_URL" -> append("Hay una URL; propondré leer la página con tu permiso.")
                "TEACH", "TEACH_ANSWER" -> append("Estás enseñándome; guardaré el par pregunta→respuesta en memoria local.")
                "GREETING" -> append("Saludo; responderé de forma natural y ofreceré ayuda.")
                "CALCULATE" -> append("Parece un cálculo; puedo resolverlo o pedir confirmación.")
                else -> {
                    if (memHit) append("Encontré conocimiento/memoria relevante (score $memScore); lo usaré y lo ampliaré con razonamiento.")
                    else append("No hay coincidencia fuerte en memoria; responderé con conocimiento base y lógica, o pediré que me enseñes.")
                }
            }
        }
    }

    private fun craftNaturalAnswer(raw: String, memoria: JSONObject, memHit: String?, intent: String): String {
        val hit = memHit
        if (hit != null) {
            // Don't always dump raw memory; frame it
            return when (intent) {
                "GREETING" -> hit
                else -> {
                    if (conversationTurns < 2) hit
                    else hit
                }
            }
        }

        // Generic reasoning answers when no memory
        val lower = limpiar(raw)
        return when {
            lower.contains("por que") || lower.contains("porque") || lower.contains("por qué") ->
                "Voy a razonarlo en partes. 1) Qué me estás preguntando. 2) Qué datos tengo en memoria local. 3) Qué me falta. " +
                    "Con lo que sé ahora: aún no tengo una respuesta guardada para eso. " +
                    "Puedes enseñármela con: aprende: $raw => tu explicación. " +
                    "O pedirme: busca en internet ${raw.take(80)} — y con tu permiso consulto la red."

            lower.startsWith("como ") || lower.startsWith("cómo ") ->
                "Para «$raw» el enfoque práctico es: definir el objetivo, listar pasos cortos y validar el resultado. " +
                    "Si me das más contexto (qué app, qué error, qué objetivo), te armo un plan concreto. " +
                    "Si es algo que cambia con el tiempo, mejor «busca en internet …» con tu permiso."

            lower.startsWith("que es ") || lower.startsWith("qué es ") ->
                "No tengo aún una definición guardada para eso en mi memoria local. " +
                    "Enséñame la definición que quieres que use, o autoriza una búsqueda en internet."

            lower.contains("codigo") || lower.contains("código") || lower.contains("programa") ->
                "Puedo ayudarte a plantear el enfoque y los pasos del código. " +
                    "Describe qué debe hacer la función o la pantalla y te propongo una solución clara. " +
                    "Si activas un modelo GGUF de código (por ejemplo Qwen3-Coder) en Motor de IA, la generación será mucho más potente."

            else ->
                "Entendí tu mensaje. Razonando con lo que tengo offline: todavía no tengo una respuesta entrenada específica para eso. " +
                    "Opciones: 1) Enséñame qué debo responder. 2) Dime «busca en internet …» y te pediré permiso para consultar. 3) Reformula con más detalle."
        }
    }

    suspend fun aprender(pregunta: String, respuesta: String) {
        val memoria = cargar()
        memoria.put(limpiar(pregunta), respuesta.trim())
        guardar(memoria)
        Log.d(tag, "Aprendí: ${limpiar(pregunta)}")
    }

    /**
     * Full pipeline: reason → memory → answer (or tool signal).
     */
    suspend fun replyDetailed(userText: String): BrainResult {
        val text = userText.trim()
        if (text.isEmpty()) return BrainResult("…", "CHAT")

        conversationTurns++

        // Teaching answer to previous miss
        val pending = pendingTeachQuestion
        if (!pending.isNullOrBlank()) {
            pendingTeachQuestion = null
            aprender(pending, text)
            return BrainResult(
                reply = "Ya lo guardé en mi memoria local. La próxima vez que me preguntes algo parecido a «$pending», usaré esa respuesta.",
                intent = "TEACH_ANSWER",
                reasoningNote = "Usuario enseñó respuesta a una pregunta pendiente.",
            )
        }

        // Explicit teach
        val teachRe = Regex("(?i)^(?:aprende|enseña|enséñame|ensename)\\s*:\\s*(.+?)\\s*(?:=>|->|=)\\s*(.+)$")
        teachRe.find(text)?.let { m ->
            val q = m.groupValues[1].trim()
            val a = m.groupValues[2].trim()
            if (q.isNotBlank() && a.isNotBlank()) {
                aprender(q, a)
                return BrainResult(
                    reply = "Aprendido. Cuando digan «$q», responderé con lo que me enseñaste.",
                    intent = "TEACH",
                    reasoningNote = "Enseñanza explícita pregunta=>respuesta.",
                )
            }
        }

        val (intent, toolArg) = detectIntent(text)
        val memoria = cargar()
        val lookup = memoryLookup(memoria, text)
        val reasoning = reason(text, intent, lookup != null, lookup?.second ?: 0)

        when (intent) {
            "WEB_SEARCH" -> {
                return BrainResult(
                    reply = "Para responder bien necesito consultar internet sobre «${toolArg ?: text}». ¿Me autorizas a buscarlo y resumirte el resultado?",
                    intent = "WEB_SEARCH",
                    toolQuery = toolArg ?: text,
                    reasoningNote = reasoning,
                )
            }
            "READ_URL" -> {
                return BrainResult(
                    reply = "Puedo leer y resumir ${toolArg ?: "esa página"}. ¿Me das permiso para conectarme y extraer el contenido?",
                    intent = "READ_URL",
                    toolQuery = toolArg,
                    reasoningNote = reasoning,
                )
            }
        }

        val body = craftNaturalAnswer(text, memoria, lookup?.first, intent)

        // If weak match and not greeting, offer teach without being robotic
        if (lookup == null && intent == "CHAT" && text.length > 12) {
            // Soft teach invitation only sometimes - still give reasoned answer first
            return BrainResult(
                reply = body,
                intent = intent,
                reasoningNote = reasoning,
            )
        }

        return BrainResult(reply = body, intent = intent, reasoningNote = reasoning)
    }

    /** Backward-compatible simple API. */
    suspend fun reply(userText: String): String = replyDetailed(userText).reply

    suspend fun memoryCount(): Int = withContext(Dispatchers.IO) {
        runCatching { cargar().length() }.getOrDefault(0)
    }
}
