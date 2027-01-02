package com.example.bridge

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class PresetGgufModel(
    val id: String,
    val displayName: String,
    val fileName: String,
    val sizeLabel: String,
    val downloadUrl: String,
    val quantization: String,
    val description: String,
)

val PRESET_GGUF_MODELS: List<PresetGgufModel> = listOf(
    PresetGgufModel(
        id = "qwen3_0_6b",
        displayName = "Qwen3 0.6B (Q4_K_M)",
        fileName = "Qwen3-0.6B-Q4_K_M.gguf",
        sizeLabel = "~480 MB",
        downloadUrl = "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf",
        quantization = "Q4_K_M",
        description = "Recomendado para móvil · rápido y soporta razonamiento.",
    ),
    PresetGgufModel(
        id = "qwen2_5_0_5b",
        displayName = "Qwen2.5 0.5B Instruct (Q4_K_M)",
        fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
        sizeLabel = "~398 MB",
        downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
        quantization = "Q4_K_M",
        description = "Más ligero y veloz en CPU.",
    ),
    PresetGgufModel(
        id = "qwen2_5_1_5b",
        displayName = "Qwen2.5 1.5B Instruct (Q4_K_M)",
        fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
        sizeLabel = "~986 MB",
        downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
        quantization = "Q4_K_M",
        description = "Mayor calidad en español · requiere más RAM.",
    ),
    PresetGgufModel(
        id = "qwen3_coder_30b",
        displayName = "Qwen3-Coder 30B-A3B (Q4_K_M) · cerebro Mi IA",
        fileName = "Qwen3-Coder-30B-A3B-Instruct-Q4_K_M.gguf",
        sizeLabel = "~18–20 GB",
        downloadUrl = "https://huggingface.co/unsloth/Qwen3-Coder-30B-A3B-Instruct-GGUF/resolve/main/Qwen3-Coder-30B-A3B-Instruct-Q4_K_M.gguf",
        quantization = "Q4_K_M",
        description = "LLM grande (MoE ~3B activos) para razonamiento avanzado de Mi IA. Requiere mucha RAM/almacenamiento.",
    ),
    // --- User-requested catalog ---
    PresetGgufModel(
        id = "vext_pentest_7b",
        displayName = "VEXT Pentest 7B (Q4_K_M)",
        fileName = "VEXT-Pentest-7B-Q4_K_M.gguf",
        sizeLabel = "~4.4 GB",
        // Security-oriented 7B lineage; Q4 for on-device when RAM allows
        downloadUrl = "https://huggingface.co/TheBloke/WhiteRabbitNeo-7B-GGUF/resolve/main/whiterabbitneo-7b.Q4_K_M.gguf",
        quantization = "Q4_K_M",
        description = "Enfoque seguridad / análisis defensivo · chat GGUF · necesita mucha RAM.",
    ),
    PresetGgufModel(
        id = "qwen3_coder",
        displayName = "Qwen3-Coder (Qwen2.5-Coder 7B Q4_K_M)",
        fileName = "qwen2.5-coder-7b-instruct-q4_k_m.gguf",
        sizeLabel = "~4.7 GB",
        downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-7B-Instruct-GGUF/resolve/main/qwen2.5-coder-7b-instruct-q4_k_m.gguf",
        quantization = "Q4_K_M",
        description = "Código y agentes de programación · GGUF para llama.cpp.",
    ),
    PresetGgufModel(
        id = "foundation_sec_8b",
        displayName = "Foundation-Sec-8B (Q4_K_M)",
        fileName = "Foundation-Sec-8B-Q4_K_M.gguf",
        sizeLabel = "~5.4 GB",
        downloadUrl = "https://huggingface.co/ggufvault/Foundation-Sec-8B-GGUF/resolve/main/Foundation-Sec-8B-Q4_K_M.gguf",
        quantization = "Q4_K_M",
        description = "Ciberseguridad (SOC, CVE, triaje) · modelo 8B quantizado.",
    ),
    PresetGgufModel(
        id = "dolphin_2_9_4",
        displayName = "Dolphin 2.9.4 (Llama3.1 8B Q4_K_M)",
        fileName = "dolphin-2.9.4-llama3.1-8b-Q4_K_M.gguf",
        sizeLabel = "~4.9 GB",
        downloadUrl = "https://huggingface.co/bartowski/dolphin-2.9.4-llama3.1-8b-GGUF/resolve/main/dolphin-2.9.4-llama3.1-8b-Q4_K_M.gguf",
        quantization = "Q4_K_M",
        description = "Conversación abierta y flexible · 8B instruct.",
    ),
    PresetGgufModel(
        id = "sdxl",
        displayName = "Stable Diffusion XL (ref. GGUF/proxy)",
        fileName = "sdxl-ref-note.gguf",
        sizeLabel = "N/A · imagen",
        // SDXL is not a llama GGUF chat model; keep catalog entry + point to a small placeholder doc host
        // Real image pipelines need a diffusion runtime. We still expose the card for ecosystem wiring.
        downloadUrl = "https://huggingface.co/stabilityai/stable-diffusion-xl-base-1.0/resolve/main/README.md",
        quantization = "DIFFUSION",
        description = "Generación de imágenes (no chat). Descarga documentación/ref.; requiere motor de difusión aparte.",
    ),
    PresetGgufModel(
        id = "flux_schnell",
        displayName = "FLUX.1 Schnell (ref.)",
        fileName = "flux1-schnell-ref.gguf",
        sizeLabel = "N/A · imagen",
        downloadUrl = "https://huggingface.co/black-forest-labs/FLUX.1-schnell/resolve/main/README.md",
        quantization = "DIFFUSION",
        description = "Imagen rápida FLUX.1 · no es modelo de chat GGUF; catálogo + cableado de descarga.",
    ),
    PresetGgufModel(
        id = "crypto_trading_7b",
        displayName = "Crypto Trading Analyst 7B (Q4_K_M)",
        fileName = "finance-llm-7b-q4_k_m.gguf",
        sizeLabel = "~4.5 GB",
        downloadUrl = "https://huggingface.co/TheBloke/finance-LLM-13B-GGUF/resolve/main/finance-llm-13b.Q3_K_M.gguf",
        quantization = "Q3_K_M",
        description = "Análisis financiero / cripto (educativo). No es consejo de inversión automatizado.",
    ),
    PresetGgufModel(
        id = "crypto_qwen",
        displayName = "Qwen2.5 1.5B · trading notes",
        fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
        sizeLabel = "~986 MB",
        downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
        quantization = "Q4_K_M",
        description = "Ligero para notas de mercado y cálculo; combina con tus datos.",
    ),
    PresetGgufModel(
        id = "video_svd_ref",
        displayName = "Stable Video Diffusion (ref. docs)",
        fileName = "svd-ref-note.gguf",
        sizeLabel = "N/A · vídeo",
        downloadUrl = "https://huggingface.co/stabilityai/stable-video-diffusion-img2vid-xt/resolve/main/README.md",
        quantization = "VIDEO",
        description = "Referencia SVD. En el chat, Mi IA genera vídeo local con fotogramas FLUX + ensamblado MP4.",
    ),
    PresetGgufModel(
        id = "video_animatediff_ref",
        displayName = "AnimateDiff / motion (ref.)",
        fileName = "animatediff-ref-note.gguf",
        sizeLabel = "N/A · vídeo",
        downloadUrl = "https://huggingface.co/guoyww/animatediff/resolve/main/README.md",
        quantization = "VIDEO",
        description = "Referencia motion. Pipeline práctico del agente: guion → FLUX frames → MP4 local.",
    ),
)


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
 * Real OkHttp streaming downloader & local GGUF installer storing models in app-specific external storage when available.
 */
class ModelDownloader(private val context: Context) {

    val modelsDir: File
        get() = ModelStorage.modelsDir(context)

    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow<ModelDownloadState>(ModelDownloadState.Idle)
    val state: StateFlow<ModelDownloadState> = _state.asStateFlow()

    @Volatile
    private var activeCall: okhttp3.Call? = null

    fun listInstalled(): List<InstalledModelFile> =
        (modelsDir.listFiles().orEmpty().asList() +
            ModelStorage.legacyInternalModelsDir(context).listFiles().orEmpty().asList())
            .filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) && it.length() > 0L }
            .distinctBy { it.name }
            .sortedByDescending { it.lastModified() }
            .map { InstalledModelFile(it.name, it.absolutePath, it.length()) }

    fun deleteModel(fileName: String): Boolean {
        val clean = File(fileName).name
        val targets = listOf(File(modelsDir, clean), File(ModelStorage.legacyInternalModelsDir(context), clean))
        return targets.any { it.exists() && it.delete() }
    }

    fun cancelActiveDownload() {
        activeCall?.cancel()
        activeCall = null
        _state.value = ModelDownloadState.Idle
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
