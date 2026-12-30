package com.example.bridge

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

data class PersonalTrainerSettings(
    val endpoint: String = "",
    val baseModelId: String = "",
    val hasToken: Boolean = false,
)

data class RemoteLoraTrainingResult(
    val remoteJobId: String,
    val adapterUrl: String,
    val mergedGgufUrl: String,
    val rank: Int,
)

class PersonalBrainTrainer(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("personal_brain_trainer", Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder()
        .connectTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(30, java.util.concurrent.TimeUnit.MINUTES)
        .writeTimeout(5, java.util.concurrent.TimeUnit.MINUTES)
        .callTimeout(35, java.util.concurrent.TimeUnit.MINUTES)
        .build()

    fun settings(): PersonalTrainerSettings = PersonalTrainerSettings(
        endpoint = prefs.getString("endpoint", "").orEmpty(),
        baseModelId = prefs.getString("base_model_id", "").orEmpty(),
        hasToken = prefs.contains("token_enc"),
    )

    fun saveSettings(endpoint: String, baseModelId: String, token: String) {
        val cleanEndpoint = endpoint.trim().trimEnd('/')
        require(cleanEndpoint.isEmpty() || cleanEndpoint.startsWith("https://") ||
            cleanEndpoint.startsWith("http://10.0.2.2") ||
            cleanEndpoint.startsWith("http://127.0.0.1") ||
            cleanEndpoint.startsWith("http://localhost")) {
            "El servidor debe usar HTTPS. HTTP solo se permite para localhost."
        }
        prefs.edit()
            .putString("endpoint", cleanEndpoint)
            .putString("base_model_id", baseModelId.trim())
            .apply()
        if (token.isNotBlank()) prefs.edit().putString("token_enc", encrypt(token.trim())).apply()
    }

    suspend fun train(
        jobId: String,
        topic: String,
        baseModelId: String,
        rank: Int,
        examples: List<PersonalTrainingDraft>,
    ): RemoteLoraTrainingResult = withContext(Dispatchers.IO) {
        val config = settings()
        require(config.endpoint.isNotBlank()) { "Configura la URL del servidor LoRA en Cerebro personal." }
        val resolvedBase = baseModelId.ifBlank { config.baseModelId }
        require(resolvedBase.isNotBlank()) { "Indica el identificador Hugging Face del modelo base." }
        require(examples.size >= 4) { "Se necesitan al menos 4 ejemplos de entrenamiento." }

        val rows = org.json.JSONArray()
        examples.forEach { ex ->
            rows.put(JSONObject()
                .put("instruction", ex.instruction)
                .put("input", ex.input)
                .put("output", ex.output))
        }
        val payload = JSONObject()
            .put("job_id", jobId)
            .put("topic", topic)
            .put("base_model_id", resolvedBase)
            .put("rank", rank.coerceIn(4, 32))
            .put("brain_id", prefs.getString("brain_id", null) ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString("brain_id", it).apply() })
            .put("examples", rows)
        val request = requestBuilder("${config.endpoint}/v1/train")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val initial = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Servidor de entrenamiento HTTP ${response.code}: ${response.body?.string()?.take(500)}")
            JSONObject(response.body?.string().orEmpty())
        }
        val remoteId = initial.optString("job_id").ifBlank { jobId }
        var state = initial
        var status = state.optString("status", "queued").lowercase()
        var attempts = 0
        while (status in listOf("queued", "pending", "running", "training")) {
            if (++attempts > 360) error("El entrenamiento superó el tiempo máximo de espera.")
            delay(10_000)
            val poll = requestBuilder("${config.endpoint}/v1/jobs/$remoteId").get().build()
            state = client.newCall(poll).execute().use { response ->
                if (!response.isSuccessful) error("Error consultando entrenamiento HTTP ${response.code}")
                JSONObject(response.body?.string().orEmpty())
            }
            status = state.optString("status", "running").lowercase()
        }
        if (status != "completed" && status != "succeeded") {
            error(state.optString("error").ifBlank { "El servidor terminó con estado: $status" })
        }
        val adapterUrl = state.optString("adapter_url")
        val mergedUrl = state.optString("merged_gguf_url")
        require(adapterUrl.startsWith("https://") && mergedUrl.startsWith("https://")) {
            "El servidor debe devolver adapter_url y merged_gguf_url HTTPS."
        }
        RemoteLoraTrainingResult(
            remoteJobId = remoteId,
            adapterUrl = adapterUrl,
            mergedGgufUrl = mergedUrl,
            rank = state.optInt("rank", rank.coerceIn(4, 32)),
        )
    }

    suspend fun downloadAdapter(url: String, jobId: String): File = withContext(Dispatchers.IO) {
        validateArtifactUrl(url)
        val dir = File(app.filesDir, "personal_brain/adapters").apply { mkdirs() }
        val target = File(dir, "$jobId-adapter.zip")
        val request = requestBuilder(url).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("No se pudo descargar el adaptador LoRA: HTTP ${response.code}")
            val body = response.body ?: error("El servidor devolvió un adaptador vacío.")
            body.byteStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }
        require(target.length() > 0L) { "El adaptador LoRA descargado está vacío." }
        target
    }


    suspend fun downloadMergedModel(url: String, fileName: String): File = withContext(Dispatchers.IO) {
        validateArtifactUrl(url)
        val dir = File(app.filesDir, "models").apply { mkdirs() }
        val safeName = File(fileName).name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .let { if (it.endsWith(".gguf", true)) it else "$it.gguf" }
        val target = File(dir, safeName)
        val partial = File(dir, "$safeName.part")
        val resumeAt = if (partial.exists()) partial.length() else 0L
        val builder = requestBuilder(url).get()
        if (resumeAt > 0L) builder.header("Range", "bytes=$resumeAt-")
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) error("No se pudo descargar el GGUF entrenado: HTTP ${response.code}")
            val body = response.body ?: error("El servidor devolvió un GGUF vacío.")
            val append = resumeAt > 0L && response.code == 206
            val startAt = if (append) resumeAt else 0L
            if (resumeAt > 0L && !append) partial.delete()
            val bodyLength = body.contentLength()
            val expectedTotal = if (bodyLength > 0L) bodyLength + startAt else -1L
            body.byteStream().use { input ->
                java.io.FileOutputStream(partial, append).use { output ->
                    input.copyTo(output, 64 * 1024)
                    output.fd.sync()
                }
            }
            if (expectedTotal > 0L) require(partial.length() == expectedTotal) {
                "El GGUF combinado llegó incompleto: ${partial.length()} de $expectedTotal bytes."
            }
        }
        require(partial.length() >= 4L) { "El GGUF combinado está vacío o truncado." }
        val magic = java.io.RandomAccessFile(partial, "r").use { raf ->
            ByteArray(4).also { raf.readFully(it) }.toString(Charsets.US_ASCII)
        }
        require(magic == "GGUF") { "El artefacto descargado no es un GGUF válido." }
        if (target.exists()) target.delete()
        if (!partial.renameTo(target)) {
            partial.copyTo(target, overwrite = true)
            partial.delete()
        }
        target
    }

    private fun validateArtifactUrl(url: String) {
        val configuredHost = java.net.URI(prefs.getString("endpoint", "").orEmpty()).host
        val artifact = java.net.URI(url)
        require(artifact.scheme == "https" && !configuredHost.isNullOrBlank() &&
            configuredHost.equals(artifact.host, ignoreCase = true)) {
            "El servidor devolvió un artefacto fuera del dominio HTTPS configurado."
        }
    }

    private fun requestBuilder(url: String): Request.Builder {
        val builder = Request.Builder().url(url).header("User-Agent", "AgenteAndroid-PersonalBrain/1.0")
        val encrypted = prefs.getString("token_enc", null)
        if (!encrypted.isNullOrBlank()) builder.header("Authorization", "Bearer ${decrypt(encrypted)}")
        return builder
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val iv = bytes.copyOfRange(0, 12)
        val encrypted = bytes.copyOfRange(12, bytes.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val KEY_ALIAS = "agente_personal_brain_trainer_token"
    }
}
