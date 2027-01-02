package com.example.bridge

/**
 * Lightweight on-device "neural" reasoning layer (no cloud weights).
 * Bag-of-tokens intent scoring + multi-step plan. Improves comprehension
 * of messy natural language for Mi IA without a GGUF download.
 */
object NeuralReasoner {

    data class Understanding(
        val intent: String,
        val confidence: Float,
        val entities: Map<String, String>,
        val plan: List<String>,
        val needsTool: Boolean,
        val toolHint: String?,
        val paraphrase: String,
    )

    private val intentLexicon: Map<String, List<String>> = mapOf(
        "WEB_SEARCH" to listOf(
            "busca", "buscar", "investiga", "averigua", "google", "internet", "noticias",
            "qué se sabe", "que se sabe", "información de", "informacion de", "en la web",
        ),
        "READ_URL" to listOf("lee esta", "abre el link", "abre la url", "http://", "https://", "resume la página", "resume la pagina"),
        "OPEN_APP" to listOf("abre", "abrir", "lanza", "ejecuta la app", "abre whatsapp", "abre el", "abre la aplicación", "abre la aplicacion"),
        "LIST_APPS" to listOf("apps instaladas", "aplicaciones instaladas", "qué apps", "que apps", "lista de apps", "revisa las apps"),
        "WHATSAPP_READ" to listOf("whatsapp", "mensajes de whatsapp", "lee whatsapp", "notificaciones de whatsapp", "chats de whatsapp"),
        "WHATSAPP_REPLY" to listOf("responde whatsapp", "contesta whatsapp", "responder mensaje", "reply whatsapp"),
        "CREATE_TOOL" to listOf("crea una herramienta", "crea habilidad", "crea un script", "nueva habilidad", "haz una herramienta"),
        "GENERATE_IMAGE" to listOf("genera una imagen", "dibuja", "crea una imagen", "hazme una foto", "ilustra", "flux", "imagen de"),
        "GENERATE_VIDEO" to listOf("genera un video", "genera un vídeo", "crea un video", "haz un vídeo", "haz un video", "video de", "vídeo de", "animación", "animacion"),
        "FILE_ANALYZE" to listOf("archivo", "adjunto", "este file", "analiza el", "qué es este archivo", "que es este archivo", "lee el archivo", "resume el archivo"),
        "CODE" to listOf("código", "codigo", "programa", "kotlin", "python", "bug", "error", "función", "funcion", "compila"),
        "CALCULATE" to listOf("calcula", "cuánto es", "cuanto es", "suma", "resta", "multiplica"),
        "TEACH" to listOf("aprende:", "enséñame:", "ensename:", "recuerda que"),
        "CHAT" to listOf("hola", "cómo estás", "como estas", "gracias", "quién eres", "quien eres"),
    )

    fun understand(raw: String, hasAttachment: Boolean = false): Understanding {
        val lower = raw.lowercase().trim()
        val tokens = tokenize(lower)
        val scores = linkedMapOf<String, Float>()
        for ((intent, keys) in intentLexicon) {
            var s = 0f
            for (k in keys) {
                if (lower.contains(k)) s += 2.5f + k.length * 0.05f
                val kt = tokenize(k)
                s += tokens.intersect(kt.toSet()).size * 1.2f
            }
            scores[intent] = s
        }
        if (hasAttachment) {
            scores["FILE_ANALYZE"] = (scores["FILE_ANALYZE"] ?: 0f) + 4f
        }
        if (Regex("https?://").containsMatchIn(lower)) {
            scores["READ_URL"] = (scores["READ_URL"] ?: 0f) + 5f
        }
        if (Regex("""\d+\s*[+\-*/]\s*\d+""").containsMatchIn(lower)) {
            scores["CALCULATE"] = (scores["CALCULATE"] ?: 0f) + 5f
        }

        val best = scores.maxByOrNull { it.value }
        val intent = when {
            best == null || best.value < 1.5f -> "CHAT"
            else -> best.key
        }
        val conf = ((best?.value ?: 0f) / 12f).coerceIn(0.15f, 0.99f)

        val entities = extractEntities(raw, lower, intent)
        val plan = buildPlan(intent, entities, hasAttachment)
        val needsTool = intent in setOf(
            "WEB_SEARCH", "READ_URL", "OPEN_APP", "LIST_APPS", "WHATSAPP_READ", "WHATSAPP_REPLY",
            "CREATE_TOOL", "GENERATE_IMAGE", "GENERATE_VIDEO", "CALCULATE", "FILE_ANALYZE",
        )
        val toolHint = when (intent) {
            "WEB_SEARCH" -> entities["query"]
            "READ_URL" -> entities["url"]
            "OPEN_APP" -> entities["app"]
            "GENERATE_IMAGE", "GENERATE_VIDEO" -> entities["prompt"]
            else -> null
        }
        val paraphrase = paraphraseRequest(intent, entities, raw)
        return Understanding(intent, conf, entities, plan, needsTool, toolHint, paraphrase)
    }

    private fun tokenize(s: String): List<String> =
        s.lowercase()
            .replace(Regex("""[^a-záéíóúñ0-9\s]"""), " ")
            .split(Regex("\\s+"))
            .filter { it.length > 1 }

    private fun extractEntities(raw: String, lower: String, intent: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        Regex("""https?://[^\s)\]]+""", RegexOption.IGNORE_CASE).find(raw)?.value?.let { map["url"] = it }
        when (intent) {
            "WEB_SEARCH" -> {
                val q = raw.replace(Regex("""(?i)^(busca(r)?( en internet| en la web| en google)?|investiga|averigua)\s*"""), "").trim()
                map["query"] = q.ifBlank { raw }
            }
            "OPEN_APP", "WHATSAPP_READ", "WHATSAPP_REPLY" -> {
                val app = when {
                    lower.contains("whatsapp") -> "WhatsApp"
                    else -> raw.replace(Regex("""(?i)^(abre|abrir|lanza|ejecuta)\s+(la\s+app\s+|el\s+|la\s+)?"""), "").trim()
                }
                map["app"] = app.ifBlank { "WhatsApp" }
            }
            "GENERATE_IMAGE", "GENERATE_VIDEO" -> {
                val p = raw.replace(Regex("""(?i).*\b(imagen|video|vídeo|dibuja|genera|crea|haz)\b\s*(de|del|una?|un)?\s*"""), "").trim()
                map["prompt"] = p.ifBlank { raw }
            }
            "FILE_ANALYZE" -> map["task"] = raw
        }
        return map
    }

    private fun buildPlan(intent: String, entities: Map<String, String>, hasAttachment: Boolean): List<String> {
        val steps = mutableListOf<String>()
        steps += "Interpretar la petición en lenguaje natural"
        when (intent) {
            "WEB_SEARCH" -> {
                steps += "Preparar consulta: ${entities["query"] ?: "?"}"
                steps += "Pedir permiso y consultar DuckDuckGo"
                steps += "Resumir resultados sin inventar enlaces"
            }
            "OPEN_APP" -> {
                steps += "Resolver app instalada: ${entities["app"]}"
                steps += "Pedir permiso y lanzar con Intent de sistema"
            }
            "WHATSAPP_READ" -> {
                steps += "Comprobar Notification Listener"
                steps += "Leer notificaciones recientes de WhatsApp (con permiso)"
                steps += "Resumir al usuario"
            }
            "WHATSAPP_REPLY" -> {
                steps += "Proponer texto de respuesta"
                steps += "Abrir WhatsApp; el usuario confirma el envío (sin envío oculto)"
            }
            "GENERATE_VIDEO" -> {
                steps += "Desglosar guion en fotogramas"
                steps += "Generar imágenes clave (FLUX)"
                steps += "Ensamblar vídeo local"
            }
            "GENERATE_IMAGE" -> steps += "Generar con FLUX/SDXL tras permiso"
            "CREATE_TOOL" -> steps += "Generar habilidad Python en taller/ y validar"
            "FILE_ANALYZE" -> {
                steps += if (hasAttachment) "Inspeccionar adjunto" else "Pedir archivo"
                steps += "Clasificar tipo y cumplir la tarea pedida"
            }
            "CODE" -> steps += "Proponer solución por pasos y código mínimo"
            else -> steps += "Responder con conocimiento local + memoria"
        }
        steps += "Verificar que la respuesta sea útil y en español claro"
        return steps
    }

    private fun paraphraseRequest(intent: String, entities: Map<String, String>, raw: String): String {
        return when (intent) {
            "WEB_SEARCH" -> "Quieres que busque en internet: ${entities["query"]}"
            "OPEN_APP" -> "Quieres que abra la app ${entities["app"]}"
            "WHATSAPP_READ" -> "Quieres revisar mensajes/notificaciones de WhatsApp"
            "WHATSAPP_REPLY" -> "Quieres preparar/enviar una respuesta en WhatsApp"
            "GENERATE_VIDEO" -> "Quieres un vídeo sobre: ${entities["prompt"]}"
            "GENERATE_IMAGE" -> "Quieres una imagen de: ${entities["prompt"]}"
            "FILE_ANALYZE" -> "Quieres que trabaje con un archivo adjunto"
            else -> "Entiendo: ${raw.take(160)}"
        }
    }
}
