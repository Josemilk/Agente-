package com.example.bridge

import android.util.Log
import com.example.data.LocalModelConfig
import com.example.data.WorkspaceRepository
import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import dev.ffmpegkit.llama.LlamaModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private const val TAG = "LocalModelEngine"

data class LocalInferenceResult(
    val text: String,
    val tokensGenerated: Int,
    val tokensPerSecond: Float,
)

/**
 * Real native llama.cpp engine powered by dev.ffmpegkit-maintained:llama-android.
 * Loads actual .gguf files stored in internal app storage and runs on-device CPU inference.
 */
class LocalModelEngine(private val workspaceRepository: WorkspaceRepository) {

    private val configPath = "modelo_local/qwen3_6_gguf_config.json"
    private val mutex = Mutex()
    private var loadedModel: LlamaModel? = null
    private var loadedPath: String? = null

    val isModelLoaded: Boolean
        get() = loadedModel?.isLoaded == true

    val activeLoadedFileName: String?
        get() = loadedPath?.let { File(it).name }

    fun systemInfo(): String = runCatching { Llama.getSystemInfo() }.getOrDefault("llama.cpp listo")

    suspend fun loadConfig(): LocalModelConfig {
        val raw = workspaceRepository.readFile(configPath) ?: return LocalModelConfig()
        return runCatching {
            val json = JSONObject(raw)
            LocalModelConfig(
                engine = json.optString("engine", "api_gemini"),
                localRuntime = json.optString("local_runtime", "llama.cpp"),
                targetModel = json.optString("target_model", "Qwen3-0.6B-Q4_K_M.gguf"),
                quantization = json.optString("quantization", "Q4_K_M"),
                contextLength = json.optInt("context_length", 2048),
                threads = json.optInt("threads", 4),
                ggufFileUri = json.optString("gguf_file_uri", ""),
                status = json.optString("status", "Sin modelo descargado (API Gemini activa)"),
                imageEngine = json.optString("image_engine", "gemini_imagen"),
            )
        }.getOrElse { LocalModelConfig() }
    }

    suspend fun saveConfig(config: LocalModelConfig) {
        val json = JSONObject()
            .put("engine", config.engine)
            .put("local_runtime", config.localRuntime)
            .put("target_model", config.targetModel)
            .put("quantization", config.quantization)
            .put("context_length", config.contextLength)
            .put("threads", config.threads)
            .put("gguf_file_uri", config.ggufFileUri)
            .put("status", config.status)
            .put("image_engine", config.imageEngine)
            .put(
                "notas",
                "Motor nativo llama.cpp integrado. Puedes descargar un .gguf desde Motor de IA o pedirle al agente en el Chat que lo descargue e instale."
            )
        workspaceRepository.saveFile(configPath, json.toString(2))
    }

    suspend fun setImageEngine(imageEngine: String): LocalModelConfig {
        val current = loadConfig()
        val updated = current.copy(imageEngine = imageEngine)
        saveConfig(updated)
        return updated
    }

    suspend fun loadGguf(absolutePath: String, contextSize: Int = 2048, threads: Int = 4): Result<String> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    val file = File(absolutePath)
                    require(file.exists() && file.length() > 0L) { "Archivo .gguf no encontrado: $absolutePath" }
                    if (loadedPath == absolutePath && loadedModel?.isLoaded == true) {
                        return@runCatching file.name
                    }
                    loadedModel?.let { prev ->
                        runCatching { Llama.releaseModel(prev) }
                    }
                    loadedModel = null
                    loadedPath = null

                    val cpuThreads = threads.coerceIn(2, Runtime.getRuntime().availableProcessors().coerceAtLeast(2))
                    val model = Llama.loadModel(
                        modelPath = file.absolutePath,
                        config = LlamaConfig(
                            contextSize = contextSize.coerceIn(512, 4096),
                            threads = cpuThreads,
                            gpuLayers = 0,
                            temperature = 0.7f,
                            topP = 0.9f,
                            topK = 40,
                            seed = -1,
                        ),
                    )
                    loadedModel = model
                    loadedPath = file.absolutePath
                    Log.d(TAG, "Loaded real GGUF model: ${file.name}")
                    file.name
                }
            }
        }

    suspend fun generateLocalReply(
        prompt: String,
        agentSpec: String,
        memoryHistory: String,
        maxTokens: Int = 360,
    ): Result<LocalInferenceResult> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val model = loadedModel ?: error("No hay modelo .gguf cargado en llama.cpp")
                val systemPrompt = buildString {
                    appendLine("Responde en español claro, natural y ordenado. No arrojes código ni etiquetas técnicas salvo que el usuario te pida código.")
                }
                val cleanPrompt = buildString {
                    if (memoryHistory.isNotBlank()) {
                        appendLine("Contexto reciente:")
                        appendLine(memoryHistory.take(5000))
                        appendLine()
                    }
                    append(prompt.trim())
                }
                val res = Llama.complete(
                    model = model,
                    prompt = cleanPrompt,
                    systemPrompt = systemPrompt,
                    maxTokens = maxTokens,
                )
                val cleanedText = res.text
                    .replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "")
                    .replace("<think>", "")
                    .replace("</think>", "")
                    .trim()
                LocalInferenceResult(
                    text = cleanedText,
                    tokensGenerated = res.tokensGenerated,
                    tokensPerSecond = res.tokensPerSecond,
                )
            }
        }
    }

    suspend fun activateLocalFile(file: InstalledModelFile): Result<LocalModelConfig> {
        val current = loadConfig()
        val loadRes = loadGguf(file.absolutePath, current.contextLength, current.threads)
        return loadRes.map { name ->
            val updated = current.copy(
                engine = "local_gguf",
                targetModel = name,
                ggufFileUri = file.absolutePath,
                status = "Local activo · $name (${formatBytes(file.sizeBytes)})",
            )
            saveConfig(updated)
            updated
        }
    }

    suspend fun activateApiEngine(): LocalModelConfig {
        val current = loadConfig()
        val updated = current.copy(
            engine = "api_gemini",
            status = "API activa · Gemini (Firebase AI Logic)",
        )
        saveConfig(updated)
        return updated
    }

    fun release() {
        loadedModel?.let { runCatching { Llama.releaseModel(it) } }
        loadedModel = null
        loadedPath = null
    }
}
