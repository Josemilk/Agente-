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
        put("planifica", "Dime la tarea completa y la divido en pasos cortos, con orden y criterio de hecho.")
        put("necesito ayuda", "Cuéntame el objetivo y las restricciones. Propongo un plan y el primer paso ejecutable.")
        put("hazlo", "Indica exactamente qué debo hacer (buscar, generar imagen, plan, código). Si requiere red o sistema, te pediré permiso.")
        put("explica", "Dime el tema y lo explico en lenguaje claro, con ejemplo práctico.")
        put("resume", "Pega o describe el texto/tema y te devuelvo un resumen estructurado.")
        put("traduce", "Escribe el texto y el idioma destino. Lo traduzco con la capa local (para textos largos un GGUF ayuda más).")
        put("escribe un email", "Dime destinatario, tono y puntos clave; redacto un borrador listo para copiar.")
        put("debug", "Pega el error o describe el síntoma. Aíslo causa probable y los 3 pasos de verificación.")
        put("crea una skill", "Describe qué debe hacer la habilidad. Con tu permiso puedo generar código en el taller.")
        put("genera una imagen", "Describe la escena con detalle. Genero con FLUX/SDXL y te la muestro en el chat.")
        put("busca en internet", "Dime el tema exacto. Te pediré permiso y te resumiré los resultados.")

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
        if (memHit != null) return memHit

        val lower = limpiar(raw)
        val plan = buildTaskPlan(raw, lower)

        return when {
            lower.contains("por que") || lower.contains("porque") || lower.contains("por que") ->
                "Voy a razonarlo en partes.\n$plan\n" +
                    "Si quieres una respuesta más profunda con un LLM grande, descarga un GGUF (p. ej. Qwen3-Coder 30B) en Motor de IA. " +
                    "También puedes enseñarme la respuesta con: aprende: $raw => …"

            lower.startsWith("como ") || lower.startsWith("cómo ") || lower.contains("pasos") || lower.contains("planifica") ->
                "Plan práctico:\n$plan\n" +
                    "Si me das más contexto (app, error, objetivo), afino los pasos. Para datos que cambian en el tiempo: «busca en internet …»."

            lower.startsWith("que es ") || lower.startsWith("qué es ") ->
                "Definición (capa local):\n$plan\n" +
                    "Si prefieres la definición exacta que tú uses, enséñamela y la guardo."

            lower.contains("codigo") || lower.contains("código") || lower.contains("programa") || lower.contains("kotlin") || lower.contains("python") ->
                "Enfoque de programación:\n$plan\n" +
                    "Describe la función o pantalla y te propongo estructura. Con un GGUF de código instalado, la generación será más completa."

            lower.contains("imagen") || lower.contains("dibuja") || lower.contains("genera una foto") ->
                "Puedo generar o buscar imágenes desde el chat (FLUX/SDXL o web). " +
                    "Dime el motivo visual concreto, por ejemplo: «genera una imagen de un robot en Dallas»."

            lower.contains("tarea") || lower.contains("haz ") || lower.contains("necesito") || lower.contains("ayúdame") || lower.contains("ayudame") ->
                "Entendido. Descompongo la petición:\n$plan\n" +
                    "Confirma el primer paso o añade restricciones (tiempo, herramientas, formato)."

            else ->
                "Razonamiento local:\n$plan\n" +
                    "Opciones: 1) Afina la petición. 2) Enséñame la respuesta ideal. 3) «busca en internet …» con tu permiso."
        }
    }

    /** Generic offline task decomposition so Mi IA is not empty without GGUF. */
    private fun buildTaskPlan(raw: String, lower: String): String {
        val goal = raw.trim().take(200)
        return buildString {
            appendLine("1. Objetivo: entender «$goal».")
            appendLine("2. Datos: uso conocimiento precargado + tu memoria local (no invento hechos frescos de internet).")
            appendLine("3. Acción: responder, planear pasos, o pedir permiso para herramientas (web, imagen, código).")
            appendLine("4. Cierre: resultado claro o siguiente pregunta concreta.")
            when {
                lower.contains("android") || lower.contains("apk") || lower.contains("app") ->
                    appendLine("5. Contexto app: separa UI, datos, red y permisos; valida en dispositivo real.")
                lower.contains("seguridad") || lower.contains("pentest") || lower.contains("vulnerabilidad") ->
                    appendLine("5. Seguridad: solo análisis defensivo y con autorización; no exploits ofensivos.")
                lower.contains("negocio") || lower.contains("dinero") || lower.contains("venta") ->
                    appendLine("5. Negocio: define métrica, oferta, canal y prueba pequeña antes de escalar.")
            }
        }.trim()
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
