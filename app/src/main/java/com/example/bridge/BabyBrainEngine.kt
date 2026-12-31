package com.example.bridge

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Offline "mi_ia" engine: exact + fuzzy memory match, learn-on-miss.
 * Mirrors assets/python/mi_ia/cerebro.py — no network, no Gemini.
 */
class BabyBrainEngine(private val context: Context) {

    private val tag = "BabyBrainEngine"
    @Volatile private var pendingTeachQuestion: String? = null

    private val root: File
        get() = File(context.filesDir, "python/mi_ia").also { it.mkdirs() }

    private val memoryFile: File
        get() = File(root, "memoria.json")

    private fun defaultMemory(): JSONObject = JSONObject()
        .put("hola", "Hola papá, estoy aprendiendo")
        .put("como te llamas", "Todavía no tengo nombre, ponme uno")
        .put("quien eres", "Soy tu IA bebé, tú me estás creando")

    private fun limpiar(texto: String): String {
        return texto.lowercase()
            .replace(Regex("[^a-záéíóúñ0-9 ]"), "")
            .trim()
    }

    suspend fun cargar(): JSONObject = withContext(Dispatchers.IO) {
        if (memoryFile.exists()) {
            runCatching { JSONObject(memoryFile.readText(Charsets.UTF_8)) }
                .getOrElse { defaultMemory() }
        } else {
            val mem = defaultMemory()
            memoryFile.writeText(mem.toString(2) + "\n", Charsets.UTF_8)
            mem
        }
    }

    private suspend fun guardar(memoria: JSONObject) = withContext(Dispatchers.IO) {
        root.mkdirs()
        memoryFile.writeText(memoria.toString(2) + "\n", Charsets.UTF_8)
    }

    private fun pensar(memoria: JSONObject, mensajeRaw: String): String? {
        val mensaje = limpiar(mensajeRaw)
        if (mensaje.isEmpty()) return null
        if (memoria.has(mensaje)) return memoria.optString(mensaje)

        val palabras = mensaje.split(" ").filter { it.isNotBlank() }.toSet()
        var mejor: String? = null
        var mejorPuntos = 0
        val keys = memoria.keys()
        while (keys.hasNext()) {
            val pregunta = keys.next()
            val puntos = palabras.intersect(pregunta.split(" ").filter { it.isNotBlank() }.toSet()).size
            if (puntos > mejorPuntos) {
                mejorPuntos = puntos
                mejor = pregunta
            }
        }
        if (mejorPuntos >= 2 && mejor != null) {
            return memoria.optString(mejor)
        }
        return null
    }

    suspend fun aprender(pregunta: String, respuesta: String) {
        val memoria = cargar()
        memoria.put(limpiar(pregunta), respuesta.trim())
        guardar(memoria)
        Log.d(tag, "Aprendí: ${limpiar(pregunta)}")
    }

    /**
     * Full turn. If [pendingTeachQuestion] is set, [userText] is the teaching answer.
     * Returns pair(reply, newPendingTeachQuestion?).
     */
    suspend fun reply(userText: String): String {
        val text = userText.trim()
        if (text.isEmpty()) return "…"

        // Teaching mode: previous turn asked "¿Qué debo decir?"
        val pending = pendingTeachQuestion
        if (!pending.isNullOrBlank()) {
            pendingTeachQuestion = null
            aprender(pending, text)
            return "Ya aprendí. Pregúntame otra vez."
        }

        // Explicit teach command: "aprende: pregunta => respuesta" or "enséñame: ..."
        val teachPatterns = listOf(
            Regex("(?i)^(?:aprende|enseña|ensenya|enséñame|ensename)\\s*:\\s*(.+?)\\s*(?:=>|->|=)\\s*(.+)$"),
            Regex("(?i)^cuando te digan\\s+[\"']?(.+?)[\"']?\\s+(?:responde|di)\\s+[\"']?(.+?)[\"']?\\s*$"),
        )
        for (re in teachPatterns) {
            val m = re.find(text)
            if (m != null) {
                val q = m.groupValues[1].trim()
                val a = m.groupValues[2].trim()
                if (q.isNotBlank() && a.isNotBlank()) {
                    aprender(q, a)
                    return "Ya aprendí. Cuando me digan «$q» responderé eso."
                }
            }
        }

        val memoria = cargar()
        val known = pensar(memoria, text)
        if (known != null) {
            return known
        }
        pendingTeachQuestion = text
        return "No sé qué responder a eso. ¿Qué debo decir?\n\n(Escribe la respuesta que quieres que aprenda, o usa: aprende: $text => tu respuesta)"
    }

    suspend fun memoryCount(): Int = withContext(Dispatchers.IO) {
        runCatching { cargar().length() }.getOrDefault(0)
    }
}
