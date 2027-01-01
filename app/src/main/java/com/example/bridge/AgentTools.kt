package com.example.bridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ToolExecutionResult(
    val toolName: String,
    val success: Boolean,
    val output: String,
)

private const val MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

class AgentTools {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /** Searches DuckDuckGo Instant Answer + DuckDuckGo HTML/Lite + Spanish Wikipedia extracts. */
    suspend fun buscarInternet(query: String): ToolExecutionResult = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            val sb = StringBuilder()

            // 1. DuckDuckGo Instant Answer API
            runCatching {
                val ddgUrl = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1"
                val req = Request.Builder().url(ddgUrl).header("User-Agent", MOBILE_UA).build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val json = JSONObject(resp.body?.string().orEmpty())
                        val abstract = json.optString("AbstractText").trim()
                        val abstractUrl = json.optString("AbstractURL").trim()
                        if (abstract.isNotEmpty()) {
                            sb.appendLine("Resumen: $abstract")
                            if (abstractUrl.isNotEmpty()) sb.appendLine("Fuente: $abstractUrl")
                        }
                        val topics = json.optJSONArray("RelatedTopics")
                        if (topics != null) {
                            var added = 0
                            for (i in 0 until topics.length()) {
                                if (added >= 3) break
                                val obj = topics.optJSONObject(i) ?: continue
                                val text = obj.optString("Text").trim()
                                val url = obj.optString("FirstURL").trim()
                                if (text.isNotEmpty()) {
                                    sb.appendLine("• $text" + if (url.isNotEmpty()) " ($url)" else "")
                                    added++
                                }
                            }
                        }
                    }
                }
            }

            // 2. DuckDuckGo HTML search
            if (sb.length < 80) {
                runCatching {
                    val htmlUrl = "https://html.duckduckgo.com/html/?q=$encoded&kl=es-es"
                    val htmlReq = Request.Builder().url(htmlUrl).header("User-Agent", MOBILE_UA).build()
                    httpClient.newCall(htmlReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val html = resp.body?.string().orEmpty()
                            val anchors = Regex(
                                "<a[^>]*class=['\"][^'\"]*result__a[^'\"]*['\"][^>]*>(.*?)</a>",
                                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
                            ).findAll(html).toList()
                            val hrefs = Regex(
                                "<a[^>]*class=['\"][^'\"]*result__a[^'\"]*['\"][^>]*href=['\"]([^'\"]+)['\"]",
                                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
                            ).findAll(html).toList()
                            val snippets = Regex(
                                "<a[^>]*class=['\"][^'\"]*result__snippet[^'\"]*['\"][^>]*>(.*?)</a>",
                                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
                            ).findAll(html).toList()
                            val count = minOf(anchors.size, 5)
                            for (i in 0 until count) {
                                val title = anchors[i].groupValues[1].cleanHtml()
                                val rawHref = hrefs.getOrNull(i)?.groupValues?.getOrNull(1).orEmpty()
                                val snippet = snippets.getOrNull(i)?.groupValues?.getOrNull(1)?.cleanHtml().orEmpty()
                                if (title.isNotEmpty() || snippet.isNotEmpty()) {
                                    sb.appendLine("• $title: $snippet" + if (rawHref.isNotBlank()) " ($rawHref)" else "")
                                }
                            }
                        }
                    }
                }
            }

            // 3. DuckDuckGo Lite fallback
            if (sb.length < 80) {
                runCatching {
                    val liteUrl = "https://lite.duckduckgo.com/lite/?q=$encoded&kl=es-es"
                    val liteReq = Request.Builder().url(liteUrl).header("User-Agent", MOBILE_UA).build()
                    httpClient.newCall(liteReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val html = resp.body?.string().orEmpty()
                            val links = Regex(
                                "<a[^>]*class=['\"][^'\"]*result-link[^'\"]*['\"][^>]*>(.*?)</a>",
                                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
                            ).findAll(html).toList()
                            val snippets = Regex(
                                "<td[^>]*class=['\"][^'\"]*result-snippet[^'\"]*['\"][^>]*>(.*?)</td>",
                                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
                            ).findAll(html).toList()
                            val count = minOf(links.size, 5)
                            for (i in 0 until count) {
                                val title = links[i].groupValues[1].cleanHtml()
                                val snippet = snippets.getOrNull(i)?.groupValues?.getOrNull(1)?.cleanHtml().orEmpty()
                                if (title.isNotEmpty() || snippet.isNotEmpty()) {
                                    sb.appendLine("• $title: $snippet")
                                }
                            }
                        }
                    }
                }
            }

            // 4. Spanish Wikipedia full intro extracts + canonical URL
            if (sb.length < 120) {
                runCatching {
                    val wikiUrl =
                        "https://es.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$encoded&gsrlimit=3&prop=extracts|info&exintro=1&explaintext=1&exsentences=4&inprop=url&format=json&utf8=1"
                    val wikiReq = Request.Builder()
                        .url(wikiUrl)
                        .header("User-Agent", "AgenteAndroid/1.0 (https://es.wikipedia.org)")
                        .build()
                    httpClient.newCall(wikiReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val json = JSONObject(resp.body?.string().orEmpty())
                            val pages = json.optJSONObject("query")?.optJSONObject("pages")
                            if (pages != null) {
                                val keys = pages.keys()
                                while (keys.hasNext()) {
                                    val page = pages.optJSONObject(keys.next()) ?: continue
                                    val title = page.optString("title").trim()
                                    val extract = page.optString("extract").trim().take(500)
                                    val fullUrl = page.optString("fullurl").trim()
                                    if (extract.isNotEmpty()) {
                                        sb.appendLine("• $title: $extract" + if (fullUrl.isNotEmpty()) " ($fullUrl)" else "")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val output = sb.toString().trim()
            if (output.isEmpty()) {
                ToolExecutionResult("buscar_internet.py", true, "Sin resultados web directos para \"$cleanQuery\".")
            } else {
                ToolExecutionResult("buscar_internet.py", true, output)
            }
        }.getOrElse { e ->
            ToolExecutionResult("buscar_internet.py", false, "Error de búsqueda: ${e.localizedMessage ?: "sin conexión"}")
        }
    }

    /** Extracts clean readable text from an HTTP/HTTPS web page. */
    suspend fun leerPaginaWeb(url: String): ToolExecutionResult = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim().let {
            if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
        }
        runCatching {
            val req = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", MOBILE_UA)
                .header("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext ToolExecutionResult("leer_pagina_web.py", false, "HTTP ${resp.code} al leer $cleanUrl")
                }
                val html = resp.body?.string().orEmpty()
                val text = html
                    .replace(Regex("<(script|style|noscript|svg)[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), " ")
                    .cleanHtml()
                    .take(3000)
                ToolExecutionResult("leer_pagina_web.py", true, text.ifEmpty { "Página sin texto visible." })
            }
        }.getOrElse { e ->
            ToolExecutionResult("leer_pagina_web.py", false, "No se pudo leer la web: ${e.localizedMessage ?: "error"}")
        }
    }

    /** Safe recursive-descent arithmetic parser. */
    fun calculadora(expression: String): ToolExecutionResult {
        val cleaned = expression
            .replace("×", "*")
            .replace("÷", "/")
            .replace(",", ".")
            .replace(Regex("[^0-9+\\-*/^().\\s]"), "")
            .trim()
        if (cleaned.isEmpty()) {
            return ToolExecutionResult("calculadora.py", false, "No encontré una expresión numérica válida.")
        }
        return runCatching {
            val value = SafeMathParser(cleaned).parse()
            val formatted = if (value % 1.0 == 0.0 && kotlin.math.abs(value) < 1e12) {
                value.toLong().toString()
            } else {
                String.format(java.util.Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')
            }
            ToolExecutionResult("calculadora.py", true, "$cleaned = $formatted")
        }.getOrElse {
            ToolExecutionResult("calculadora.py", false, "No pude evaluar: $cleaned")
        }
    }

    /** Static safety & syntax validation using the LIVE PROHIBIDO list from taller/probador.py. */
    fun validarCodigoPython(
        code: String,
        blockedRules: List<String> = com.example.data.DEFAULT_PROHIBIDO,
    ): Pair<Boolean, String> {
        if (code.isBlank()) return false to "El archivo generado está vacío."
        for (item in blockedRules) {
            val clean = item.trim()
            if (clean.isEmpty()) continue
            val escaped = Regex.escape(clean)
            val importRegex = Regex("\\b(import|from)\\s+$escaped\\b")
            val callRegex = Regex("\\b$escaped\\s*\\(")
            val memberRegex = Regex("\\b$escaped\\.")
            if (importRegex.containsMatchIn(code) || callRegex.containsMatchIn(code) || memberRegex.containsMatchIn(code)) {
                return false to "Bloqueado por filtro de seguridad: $clean"
            }
        }
        val openParens = code.count { it == '(' }
        val closeParens = code.count { it == ')' }
        if (openParens != closeParens) {
            return false to "Paréntesis desbalanceados ($openParens apertura vs $closeParens cierre)."
        }
        if (!code.contains("def ejecutar")) {
            return false to "La habilidad debe tener una función ejecutar(entrada)"
        }
        return true to "OK · Habilidad verificada (${blockedRules.size} filtros activos)."
    }

    /** Downloads a real image from any HTTP/HTTPS URL and verifies it decodes as a valid image. */
    suspend fun descargarImagenUrl(
        imageUrl: String,
        destFile: java.io.File,
    ): Result<java.io.File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = imageUrl.trim()
            require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
                "URL de imagen inválida."
            }
            destFile.parentFile?.mkdirs()
            val req = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", MOBILE_UA)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Error HTTP ${resp.code} al descargar la imagen.")
                val bytes = resp.body?.bytes() ?: error("Imagen vacía.")
                require(bytes.isNotEmpty()) { "La imagen descargada está vacía." }
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: error("La URL no devolvió una imagen válida.")
                java.io.FileOutputStream(destFile).use { fos ->
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos)
                }
            }
            destFile
        }
    }

    /** Searches Wikimedia Commons + Spanish Wikipedia pageimages for a real image and downloads it locally. */
    suspend fun buscarYDescargarImagen(
        query: String,
        destFile: java.io.File,
    ): Result<Pair<java.io.File, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanTerms = query.trim()
                .replace(Regex("(?i)\\b(un|una|unos|unas|el|la|los|las|de|del|sobre|en\\s+internet|en\\s+la\\s+web|por\\s+favor)\\b"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .ifBlank { query.trim() }
            val encoded = URLEncoder.encode(cleanTerms, "UTF-8")

            var candidateUrl: String? = null

            // 1. Wikimedia Commons file search
            runCatching {
                val commonsUrl =
                    "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrnamespace=6&gsrsearch=$encoded&gsrlimit=6&prop=imageinfo&iiprop=url|mime&iiurlwidth=1024&format=json"
                val req = Request.Builder().url(commonsUrl).header("User-Agent", MOBILE_UA).build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val json = JSONObject(resp.body?.string().orEmpty())
                        val pages = json.optJSONObject("query")?.optJSONObject("pages")
                        if (pages != null) {
                            val keys = pages.keys()
                            while (keys.hasNext() && candidateUrl == null) {
                                val page = pages.optJSONObject(keys.next()) ?: continue
                                val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                                val mime = info.optString("mime").lowercase()
                                if (mime.startsWith("image/") && !mime.contains("svg") && !mime.contains("tiff")) {
                                    candidateUrl = info.optString("thumburl").ifBlank { info.optString("url") }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Spanish Wikipedia pageimages fallback (works great for Spanish subjects)
            if (candidateUrl == null) {
                runCatching {
                    val esWikiUrl =
                        "https://es.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$encoded&gsrlimit=6&prop=pageimages&piprop=thumbnail|original&pithumbsize=1024&format=json&utf8=1"
                    val req = Request.Builder().url(esWikiUrl).header("User-Agent", MOBILE_UA).build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val json = JSONObject(resp.body?.string().orEmpty())
                            val pages = json.optJSONObject("query")?.optJSONObject("pages")
                            if (pages != null) {
                                val keys = pages.keys()
                                while (keys.hasNext() && candidateUrl == null) {
                                    val page = pages.optJSONObject(keys.next()) ?: continue
                                    val thumb = page.optJSONObject("thumbnail")?.optString("source").orEmpty()
                                    val orig = page.optJSONObject("original")?.optString("source").orEmpty()
                                    val picked = thumb.ifBlank { orig }
                                    if (picked.isNotBlank() && !picked.endsWith(".svg", ignoreCase = true)) {
                                        candidateUrl = picked
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val foundUrl = candidateUrl ?: error("No encontré una imagen en la web para \"$cleanTerms\".")
            val file = descargarImagenUrl(foundUrl, destFile).getOrThrow()
            file to foundUrl
        }
    }

    /** Generates an image via Hugging Face Serverless Inference API (SDXL / FLUX.1 Schnell). */
    suspend fun generarImagenHuggingFace(
        promptText: String,
        modelId: String,
        hfToken: String,
        destFile: java.io.File,
    ): Result<java.io.File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanPrompt = promptText.trim()
            require(cleanPrompt.isNotBlank()) { "El prompt de imagen está vacío." }
            destFile.parentFile?.mkdirs()

            val payload = JSONObject().put("inputs", cleanPrompt).toString()
            val reqBuilder = Request.Builder()
                .url("https://router.huggingface.co/hf-inference/models/$modelId")
                .header("User-Agent", "AgenteAndroid/1.0")
                .header("Accept", "image/png")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))

            if (hfToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${hfToken.trim()}")
            }

            val inferenceClient = httpClient.newBuilder()
                .readTimeout(90, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()

            inferenceClient.newCall(reqBuilder.build()).execute().use { resp ->
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                if (!resp.isSuccessful) {
                    val rawBody = bytes.decodeToString().trim()
                    val apiErr = runCatching { JSONObject(rawBody).optString("error") }.getOrDefault("").ifBlank { rawBody.take(180) }
                    when (resp.code) {
                        401, 403 -> error(
                            "Hugging Face requiere tu token gratuito (hf_...) con permiso Inference en Motor de IA." +
                                if (apiErr.isNotBlank()) " ($apiErr)" else ""
                        )
                        503 -> error("El modelo en Hugging Face está iniciándose (503). Intenta de nuevo en unos segundos.")
                        else -> error("HTTP ${resp.code} en Hugging Face" + if (apiErr.isNotBlank()) ": $apiErr" else "")
                    }
                }
                require(bytes.isNotEmpty()) { "Hugging Face devolvió una respuesta vacía." }
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: error("El servidor no devolvió una imagen válida.")
                java.io.FileOutputStream(destFile).use { fos ->
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos)
                }
            }
            destFile
        }
    }

    private fun String.cleanHtml(): String =
        this.replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&#160;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&aacute;", "á")
            .replace("&eacute;", "é")
            .replace("&iacute;", "í")
            .replace("&oacute;", "ó")
            .replace("&uacute;", "ú")
            .replace("&ntilde;", "ñ")
            .replace(Regex("\\s+"), " ")
            .trim()
}

private class SafeMathParser(private val input: String) {
    private var pos = -1
    private var ch = 0

    fun parse(): Double {
        nextChar()
        val result = parseExpression()
        if (pos < input.length) throw IllegalArgumentException("Carácter inesperado")
        return result
    }

    private fun nextChar() {
        pos++
        ch = if (pos < input.length) input[pos].code else -1
    }

    private fun eat(charToEat: Int): Boolean {
        while (ch == ' '.code) nextChar()
        if (ch == charToEat) {
            nextChar()
            return true
        }
        return false
    }

    private fun parseExpression(): Double {
        var x = parseTerm()
        while (true) {
            x = when {
                eat('+'.code) -> x + parseTerm()
                eat('-'.code) -> x - parseTerm()
                else -> return x
            }
        }
    }

    private fun parseTerm(): Double {
        var x = parseFactor()
        while (true) {
            x = when {
                eat('*'.code) -> x * parseFactor()
                eat('/'.code) -> x / parseFactor()
                else -> return x
            }
        }
    }

    private fun parseFactor(): Double {
        if (eat('+'.code)) return parseFactor()
        if (eat('-'.code)) return -parseFactor()
        var x: Double
        val startPos = pos
        if (eat('('.code)) {
            x = parseExpression()
            eat(')'.code)
        } else if ((ch in '0'.code..'9'.code) || ch == '.'.code) {
            while ((ch in '0'.code..'9'.code) || ch == '.'.code) nextChar()
            x = input.substring(startPos, pos).toDouble()
        } else {
            throw IllegalArgumentException("Expresión inválida")
        }
        if (eat('^'.code)) x = Math.pow(x, parseFactor())
        return x
    }
}
