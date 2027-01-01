package com.example.bridge

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

enum class ModelCategory(val title: String) {
    LLM_CHAT("Chat y razonamiento (llama.cpp)"),
    LLM_SECURITY_CODE("Código y ciberseguridad (llama.cpp)"),
    DIFFUSION_IMAGE("Generación de imagen (SDXL / FLUX)"),
}

data class PresetGgufModel(
    val id: String,
    val displayName: String,
    val fileName: String,
    val sizeLabel: String,
    val downloadUrl: String,
    val quantization: String,
    val description: String,
    val category: ModelCategory = ModelCategory.LLM_CHAT,
    val hfRepos: List<String> = emptyList(),
    val hfSearchQuery: String = "",
    val canRunInLlamaCpp: Boolean = true,
    val hfInferenceModelId: String? = null,
)

val PRESET_GGUF_MODELS: List<PresetGgufModel> = listOf(
    PresetGgufModel(
        id = "qwen3_0_6b",
        displayName = "Qwen3 0.6B (Q4_K_M)",
        fileName = "Qwen3-0.6B-Q4_K_M.gguf",
        sizeLabel = "~480 MB",
        downloadUrl = "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf",
        quantization = "Q4_K_M",
        description = "Ligero para móvil · rápido y compatible con cualquier teléfono.",
        category = ModelCategory.LLM_CHAT,
        hfRepos = listOf("unsloth/Qwen3-0.6B-GGUF"),
        hfSearchQuery = "Qwen3-0.6B-GGUF",
    ),
    PresetGgufModel(
        id = "qwen2_5_0_5b",
        displayName = "Qwen2.5 0.5B Instruct (Q4_K_M)",
        fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
        sizeLabel = "~398 MB",
        downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
        quantization = "Q4_K_M",
        description = "Ultra ligero y veloz en CPU.",
        category = ModelCategory.LLM_CHAT,
        hfRepos = listOf("Qwen/Qwen2.5-0.5B-Instruct-GGUF"),
        hfSearchQuery = "Qwen2.5-0.5B-Instruct-GGUF",
    ),
    PresetGgufModel(
        id = "qwen2_5_1_5b",
        displayName = "Qwen2.5 1.5B Instruct (Q4_K_M)",
        fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
        sizeLabel = "~986 MB",
        downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
        quantization = "Q4_K_M",
        description = "Buen equilibrio en español para móvil.",
        category = ModelCategory.LLM_CHAT,
        hfRepos = listOf("Qwen/Qwen2.5-1.5B-Instruct-GGUF"),
        hfSearchQuery = "Qwen2.5-1.5B-Instruct-GGUF",
    ),
    PresetGgufModel(
        id = "dolphin_2_9_4",
        displayName = "Dolphin 2.9.4 Llama 3.1 8B (Q4_K_M)",
        fileName = "dolphin-2.9.4-llama3.1-8b-Q4_K_M.gguf",
        sizeLabel = "~4.92 GB",
        downloadUrl = "https://huggingface.co/bartowski/dolphin-2.9.4-llama3.1-8b-GGUF/resolve/main/dolphin-2.9.4-llama3.1-8b-Q4_K_M.gguf",
        quantization = "Q4_K_M",
        description = "Modelo conversacional sin censura y código (requiere ~6+ GB RAM libre).",
        category = ModelCategory.LLM_CHAT,
        hfRepos = listOf(
            "bartowski/dolphin-2.9.4-llama3.1-8b-GGUF",
            "mradermacher/dolphin-2.9.4-llama3.1-8b-GGUF",
            "itlwas/dolphin-2.9.4-llama3.1-8b-Q4_K_M-GGUF",
        ),
        hfSearchQuery = "dolphin-2.9.4-llama3.1-8b gguf",
    ),
    PresetGgufModel(
        id = "vext_pentest_7b",
        displayName = "VEXT Pentest 7B (Q4_K_M)",
        fileName = "pentest-7b-Q4_K_M.gguf",
        sizeLabel = "~4.5 GB",
        downloadUrl = "https://huggingface.co/VextLabsinc/pentest-7b/resolve/main/pentest-7b-Q4_K_M.gguf",
        quantization = "Q4_K_M",
        description = "Pentesting, análisis de vulnerabilidades, OWASP y revisión de seguridad.",
        category = ModelCategory.LLM_SECURITY_CODE,
        hfRepos = listOf(
            "VextLabsinc/pentest-7b",
            "vext-labs/pentest-7b",
            "mradermacher/pentest-7b-GGUF",
            "mradermacher/pentest-7b-i1-GGUF",
        ),
        hfSearchQuery = "pentest-7b gguf",
    ),
    PresetGgufModel(
        id = "qwen3_coder",
        displayName = "Qwen3-Coder 30B-A3B (Q4_K_M)",
        fileName = "Qwen3-Coder-30B-A3B-Instruct-Q4_K_M.gguf",
        sizeLabel = "~18.6 GB (3.3B activos)",
        downloadUrl = "https://huggingface.co/unsloth/Qwen3-Coder-30B-A3B-Instruct-GGUF/resolve/main/Qwen3-Coder-30B-A3B-Instruct-Q4_K_M.gguf",
        quantization = "Q4_K_M",
        description = "Programación agéntica avanzada MoE (requiere almacenamiento y RAM amplia).",
        category = ModelCategory.LLM_SECURITY_CODE,
        hfRepos = listOf(
            "unsloth/Qwen3-Coder-30B-A3B-Instruct-GGUF",
            "lmstudio-community/Qwen3-Coder-30B-A3B-Instruct-GGUF",
            "mradermacher/Qwen3-Coder-30B-A3B-Instruct-GGUF",
            "lucataco/Qwen3-Coder-30B-A3B-Instruct-Q4_K_M-GGUF",
        ),
        hfSearchQuery = "Qwen3-Coder-30B-A3B-Instruct gguf",
    ),
    PresetGgufModel(
        id = "foundation_sec_8b",
        displayName = "Foundation-Sec-8B (Q4_K_M)",
        fileName = "Foundation-Sec-1.1-8B-Instruct-Q4_K_M.gguf",
        sizeLabel = "~4.92 GB",
        downloadUrl = "https://huggingface.co/fdtn-ai/Foundation-Sec-1.1-8B-Instruct-Q4_K_M-GGUF/resolve/main/Foundation-Sec-1.1-8B-Instruct-Q4_K_M.gguf",
        quantization = "Q4_K_M",
        description = "Ciberseguridad de Cisco Foundation AI (triaje, CVE/CWE, MITRE ATT&CK).",
        category = ModelCategory.LLM_SECURITY_CODE,
        hfRepos = listOf(
            "fdtn-ai/Foundation-Sec-1.1-8B-Instruct-Q4_K_M-GGUF",
            "fdtn-ai/Foundation-Sec-8B-Q4_K_M-GGUF",
            "mradermacher/Foundation-Sec-8B-Instruct-GGUF",
        ),
        hfSearchQuery = "Foundation-Sec-8B gguf",
    ),
    PresetGgufModel(
        id = "stable_diffusion_xl",
        displayName = "Stable Diffusion XL (SDXL 1.0)",
        fileName = "sd_xl_base_1.0-Q4_0.gguf",
        sizeLabel = "~1.6–2.6 GB (GGUF) · API HF",
        downloadUrl = "https://huggingface.co/kostakoff/stable-diffusion-xl-base-1.0-GGUF/resolve/main/sd_xl_base_1.0_0_Q4_0.gguf",
        quantization = "Q4_0 / API",
        description = "Modelo de imagen SDXL. Usa API de Hugging Face o descarga el peso GGUF.",
        category = ModelCategory.DIFFUSION_IMAGE,
        hfRepos = listOf(
            "kostakoff/stable-diffusion-xl-base-1.0-GGUF",
            "gpustack/stable-diffusion-xl-base-1.0-GGUF",
            "genai-archive/stable-diffusion-xl-base-1.0-gguf",
        ),
        hfSearchQuery = "stable-diffusion-xl-base-1.0 gguf",
        canRunInLlamaCpp = false,
        hfInferenceModelId = "stabilityai/stable-diffusion-xl-base-1.0",
    ),
    PresetGgufModel(
        id = "flux_1_schnell",
        displayName = "FLUX.1 Schnell",
        fileName = "flux1-schnell-Q4_0.gguf",
        sizeLabel = "~6.8 GB (GGUF) · API HF",
        downloadUrl = "https://huggingface.co/leejet/FLUX.1-schnell-gguf/resolve/main/flux1-schnell-Q4_0.gguf",
        quantization = "Q4_0 / API",
        description = "Generación fotorrealista en 1-4 pasos. Usa API de Hugging Face o descarga GGUF.",
        category = ModelCategory.DIFFUSION_IMAGE,
        hfRepos = listOf(
            "leejet/FLUX.1-schnell-gguf",
            "city96/FLUX.1-schnell-gguf",
            "unsloth/FLUX.1-schnell-GGUF",
        ),
        hfSearchQuery = "FLUX.1-schnell gguf",
        canRunInLlamaCpp = false,
        hfInferenceModelId = "black-forest-labs/FLUX.1-schnell",
    ),
)

fun isDiffusionModelFileName(fileName: String): Boolean {
    val lower = fileName.lowercase()
    return lower.contains("flux") ||
        lower.contains("sd_xl") ||
        lower.contains("sdxl") ||
        lower.contains("stable-diffusion")
}

fun findPresetForQuery(lowerQuery: String): PresetGgufModel? = when {
    lowerQuery.contains("vext") || lowerQuery.contains("pentest") ->
        PRESET_GGUF_MODELS.firstOrNull { it.id == "vext_pentest_7b" }
    lowerQuery.contains("coder") ->
        PRESET_GGUF_MODELS.firstOrNull { it.id == "qwen3_coder" }
    lowerQuery.contains("foundation") || lowerQuery.contains("sec-8b") ->
        PRESET_GGUF_MODELS.firstOrNull { it.id == "foundation_sec_8b" }
    lowerQuery.contains("dolphin") ->
        PRESET_GGUF_MODELS.firstOrNull { it.id == "dolphin_2_9_4" }
    lowerQuery.contains("sdxl") || lowerQuery.contains("stable diffusion") ->
        PRESET_GGUF_MODELS.firstOrNull { it.id == "stable_diffusion_xl" }
    lowerQuery.contains("flux") ->
        PRESET_GGUF_MODELS.firstOrNull { it.id == "flux_1_schnell" }
    lowerQuery.contains("1.5b") || lowerQuery.contains("1_5b") ->
        PRESET_GGUF_MODELS.firstOrNull { it.id == "qwen2_5_1_5b" }
    lowerQuery.contains("0.5b") || lowerQuery.contains("2.5") ->
        PRESET_GGUF_MODELS.firstOrNull { it.id == "qwen2_5_0_5b" }
    else -> PRESET_GGUF_MODELS.firstOrNull { it.id == "qwen3_0_6b" }
}

data class InstalledModelFile(
    val fileName: String,
    val absolutePath: String,
    val sizeBytes: Long,
)

sealed interface ModelDownloadState {
    data object Idle : ModelDownloadState
    data class Downloading(
        val fileName: String,
        val bytesRead: Long,
        val totalBytes: Long,
    ) : ModelDownloadState {
        val progress: Float
            get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else -1f
    }
    data class Completed(val file: InstalledModelFile) : ModelDownloadState
    data class Error(val message: String) : ModelDownloadState
}

/**
 * Real OkHttp streaming downloader & local GGUF installer storing files in filesDir/models/,
 * with automatic Hugging Face API file discovery so preset downloads resolve exact filenames.
 */
class ModelDownloader(private val context: Context) {

    val modelsDir: File
        get() = File(context.filesDir, "models").apply { mkdirs() }

    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow<ModelDownloadState>(ModelDownloadState.Idle)
    val state: StateFlow<ModelDownloadState> = _state.asStateFlow()

    @Volatile
    private var activeCall: okhttp3.Call? = null

    fun listInstalled(): List<InstalledModelFile> =
        modelsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            ?.map { InstalledModelFile(it.name, it.absolutePath, it.length()) }
            .orEmpty()

    fun deleteModel(fileName: String): Boolean {
        val clean = File(fileName).name
        val target = File(modelsDir, clean)
        return if (target.exists()) target.delete() else false
    }

    fun cancelActiveDownload() {
        activeCall?.cancel()
        activeCall = null
        _state.value = ModelDownloadState.Idle
    }

    fun setResolvingState(label: String) {
        _state.value = ModelDownloadState.Downloading(label, 0L, -1L)
    }

    fun setErrorState(message: String) {
        _state.value = ModelDownloadState.Error(message)
    }

    /**
     * Queries Hugging Face's public model API to resolve the exact `.gguf` file URL for a preset
     * (preferring Q4_K_M / Q4_0 / Q4_K single-file quantizations), falling back to HF search if needed.
     */
    suspend fun resolvePresetDownload(preset: PresetGgufModel): Result<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                for (repo in preset.hfRepos) {
                    val found = findBestGgufInRepo(repo)
                    if (found != null) {
                        return@runCatching "https://huggingface.co/$repo/resolve/main/$found" to found
                    }
                }
                if (preset.hfSearchQuery.isNotBlank()) {
                    val encoded = URLEncoder.encode(preset.hfSearchQuery, "UTF-8")
                    val searchReq = Request.Builder()
                        .url("https://huggingface.co/api/models?search=$encoded&filter=gguf&sort=downloads&direction=-1&limit=8")
                        .header("User-Agent", "AgenteAndroid/1.0")
                        .build()
                    client.newCall(searchReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val arr = JSONArray(resp.body?.string().orEmpty())
                            for (i in 0 until arr.length()) {
                                val repoId = arr.optJSONObject(i)?.optString("id").orEmpty()
                                if (repoId.isNotBlank()) {
                                    val found = findBestGgufInRepo(repoId)
                                    if (found != null) {
                                        return@runCatching "https://huggingface.co/$repoId/resolve/main/$found" to found
                                    }
                                }
                            }
                        }
                    }
                }
                error(
                    "No encontré un archivo .gguf público directo en Hugging Face para ${preset.displayName}. " +
                        "Puedes pegar una URL .gguf directa abajo o importarlo desde tu almacenamiento."
                )
            }
        }

    private fun findBestGgufInRepo(repoId: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url("https://huggingface.co/api/models/$repoId")
                .header("User-Agent", "AgenteAndroid/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string().orEmpty())
                val siblings = json.optJSONArray("siblings") ?: return null
                val ggufs = mutableListOf<String>()
                for (i in 0 until siblings.length()) {
                    val name = siblings.optJSONObject(i)?.optString("rfilename").orEmpty()
                    if (name.endsWith(".gguf", ignoreCase = true) && !name.contains("-00001-of-", ignoreCase = true)) {
                        ggufs.add(name)
                    }
                }
                if (ggufs.isEmpty()) return null
                val priorities = listOf("Q4_K_M", "Q4_K_S", "Q4_0", "Q4_K", "Q5_K_M", "Q3_K_M", "Q8_0")
                for (tag in priorities) {
                    val match = ggufs.firstOrNull { it.contains(tag, ignoreCase = true) }
                    if (match != null) return match
                }
                ggufs.first()
            }
        }.getOrNull()
    }

    suspend fun download(
        url: String,
        fileName: String,
        onProgressPercent: (Int, Long, Long) -> Unit = { _, _, _ -> },
    ): Result<InstalledModelFile> = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) {
            val err = "URL inválida: debe comenzar con https://"
            _state.value = ModelDownloadState.Error(err)
            return@withContext Result.failure(IllegalArgumentException(err))
        }
        val safeName = File(fileName.trim()).name
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .let { if (it.endsWith(".gguf", ignoreCase = true)) it else "$it.gguf" }

        val finalFile = File(modelsDir, safeName)
        val partFile = File(modelsDir, "$safeName.part")

        try {
            _state.value = ModelDownloadState.Downloading(safeName, 0L, -1L)
            val resumeAt = if (partFile.exists()) partFile.length() else 0L
            val requestBuilder = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", "AgenteAndroid/1.0")
            if (resumeAt > 0L) requestBuilder.header("Range", "bytes=$resumeAt-")
            val call = client.newCall(requestBuilder.build())
            activeCall = call
            var expectedTotal = -1L

            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val err = "HTTP ${response.code} al descargar $safeName"
                    _state.value = ModelDownloadState.Error(err)
                    return@withContext Result.failure(IllegalStateException(err))
                }
                val body = response.body ?: error("Respuesta vacía del servidor")
                val append = resumeAt > 0L && response.code == 206
                val startAt = if (append) resumeAt else 0L
                if (resumeAt > 0L && !append) partFile.delete()
                val bodyLength = body.contentLength()
                val total = if (bodyLength > 0L) bodyLength + startAt else -1L
                expectedTotal = total
                var readTotal = startAt
                var lastPct = -1
                var lastUiUpdateMs = 0L

                body.byteStream().use { input ->
                    java.io.FileOutputStream(partFile, append).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (!coroutineContext.isActive) throw CancellationException("Descarga cancelada")
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            readTotal += read
                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdateMs >= 180L || (total > 0L && readTotal == total)) {
                                _state.value = ModelDownloadState.Downloading(safeName, readTotal, total)
                                lastUiUpdateMs = now
                            }
                            if (total > 0L) {
                                val pct = ((readTotal * 100L) / total).toInt().coerceIn(0, 100)
                                if (pct >= lastPct + 5 || pct == 100) {
                                    lastPct = pct
                                    onProgressPercent(pct, readTotal, total)
                                }
                            }
                        }
                        output.fd.sync()
                    }
                }
            }

            require(partFile.exists() && partFile.length() >= 4L) { "Descarga incompleta: el archivo está vacío o truncado" }
            if (expectedTotal > 0L) require(partFile.length() == expectedTotal) {
                "Descarga incompleta: ${formatBytes(partFile.length())} de ${formatBytes(expectedTotal)}"
            }
            val magic = java.io.RandomAccessFile(partFile, "r").use { raf ->
                ByteArray(4).also { raf.readFully(it) }.toString(Charsets.US_ASCII)
            }
            require(magic == "GGUF") { "El servidor no entregó un archivo GGUF válido (respuesta: $magic)" }
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            val installed = InstalledModelFile(finalFile.name, finalFile.absolutePath, finalFile.length())
            _state.value = ModelDownloadState.Completed(installed)
            Result.success(installed)
        } catch (e: CancellationException) {
            _state.value = ModelDownloadState.Idle
            throw e
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: "Error al descargar el modelo"
            _state.value = ModelDownloadState.Error(msg)
            Result.failure(e)
        } finally {
            activeCall = null
        }
    }

    /** Copies a user-picked SAF .gguf URI into filesDir/models/ so llama.cpp can mmap a real file path. */
    suspend fun importFromUri(uri: Uri): Result<InstalledModelFile> = withContext(Dispatchers.IO) {
        runCatching {
            var displayName = "modelo_importado.gguf"
            var totalBytes = -1L
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIdx >= 0) displayName = cursor.getString(nameIdx) ?: displayName
                    if (sizeIdx >= 0) totalBytes = cursor.getLong(sizeIdx)
                }
            }
            val safeName = File(displayName).name
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .let { if (it.endsWith(".gguf", ignoreCase = true)) it else "$it.gguf" }
            val dest = File(modelsDir, safeName)
            val part = File(modelsDir, "$safeName.part")
            var copied = 0L

            _state.value = ModelDownloadState.Downloading(safeName, 0L, totalBytes)
            context.contentResolver.openInputStream(uri)?.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n == -1) break
                        output.write(buffer, 0, n)
                        copied += n
                        _state.value = ModelDownloadState.Downloading(safeName, copied, totalBytes)
                    }
                }
            } ?: error("No se pudo abrir el archivo seleccionado")

            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }
            val installed = InstalledModelFile(dest.name, dest.absolutePath, dest.length())
            _state.value = ModelDownloadState.Completed(installed)
            installed
        }.onFailure { e ->
            _state.value = ModelDownloadState.Error(e.localizedMessage ?: "Error al importar .gguf")
        }
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes < 0L) return "…"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
    } else {
        String.format(java.util.Locale.US, "%.1f MB", mb)
    }
}
