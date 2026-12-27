package com.example.bridge

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class CloudCompilerConfig(
    val githubOwnerRepo: String = "", // e.g. "usuario/mi-app-android"
    val githubToken: String = "",     // PAT with repo + workflow scopes stored strictly locally
    val branch: String = "main",
)

/**
 * REAL remote APK download & GitHub Actions cloud compiler client.
 * Never simulates builds: either pushes real files to the user's configured GitHub repo
 * (triggering Gradle/Android SDK compilation via Actions) or downloads a real .apk URL.
 */
class ApkCloudCompiler(private val context: Context) {

    private val prefs = context.getSharedPreferences("apk_compiler_prefs", Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun loadConfig(): CloudCompilerConfig = CloudCompilerConfig(
        githubOwnerRepo = prefs.getString("repo", "").orEmpty(),
        githubToken = prefs.getString("token", "").orEmpty(),
        branch = prefs.getString("branch", "main").orEmpty().ifBlank { "main" },
    )

    fun saveConfig(config: CloudCompilerConfig) {
        prefs.edit()
            .putString("repo", config.githubOwnerRepo.trim())
            .putString("token", config.githubToken.trim())
            .putString("branch", config.branch.trim().ifBlank { "main" })
            .apply()
    }

    fun isConfigured(): Boolean {
        val cfg = loadConfig()
        return cfg.githubOwnerRepo.contains("/") && cfg.githubToken.isNotBlank()
    }

    /** Downloads a real .apk from any direct HTTPS/HTTP URL into cacheDir/apks/. */
    suspend fun downloadApkFromUrl(
        url: String,
        onProgress: (Int) -> Unit = {},
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = url.trim()
            require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
                "URL inválida para descargar APK."
            }
            val apkDir = File(context.cacheDir, "apks").apply { mkdirs() }
            val guessedName = cleanUrl.substringAfterLast("/").substringBefore("?")
                .takeIf { it.endsWith(".apk", true) } ?: "app_${System.currentTimeMillis()}.apk"
            val dest = File(apkDir, guessedName)

            val req = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", "AgenteAndroid/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Error HTTP ${resp.code} al descargar APK.")
                val body = resp.body ?: error("Respuesta vacía del servidor.")
                val total = body.contentLength()
                var readTotal = 0L
                val buf = ByteArray(16 * 1024)
                dest.outputStream().use { out ->
                    body.byteStream().use { inp ->
                        while (true) {
                            val r = inp.read(buf)
                            if (r == -1) break
                            out.write(buf, 0, r)
                            readTotal += r
                            if (total > 0L) {
                                onProgress(((readTotal * 100L) / total).toInt().coerceIn(0, 100))
                            }
                        }
                    }
                }
            }
            require(dest.length() > 0L) { "La APK descargada está vacía." }
            dest
        }
    }

    /** Uploads all generated files of a project directory to the user's GitHub repo to trigger Actions APK build. */
    suspend fun pushProjectToGitHub(projectDir: File): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = loadConfig()
            require(cfg.githubOwnerRepo.contains("/") && cfg.githubToken.isNotBlank()) {
                "Configura tu repositorio y token de GitHub en el menú Compilador APK."
            }
            require(projectDir.exists() && projectDir.isDirectory) {
                "Carpeta del proyecto no encontrada."
            }
            val jsonMedia = "application/json; charset=utf-8".toMediaType()
            val files = projectDir.walkTopDown().filter { it.isFile }.toList()
            require(files.isNotEmpty()) { "El proyecto está vacío." }

            files.forEach { file ->
                val relPath = file.relativeTo(projectDir).invariantSeparatorsPath
                val apiUrl = "https://api.github.com/repos/${cfg.githubOwnerRepo}/contents/$relPath"

                // Check if file already exists to include its sha for updates
                val existingSha = runCatching {
                    val getReq = Request.Builder()
                        .url("$apiUrl?ref=${cfg.branch}")
                        .header("Authorization", "Bearer ${cfg.githubToken}")
                        .header("Accept", "application/vnd.github+json")
                        .build()
                    client.newCall(getReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            JSONObject(resp.body?.string().orEmpty()).optString("sha").takeIf { it.isNotBlank() }
                        } else null
                    }
                }.getOrNull()

                val base64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                val payload = JSONObject()
                    .put("message", "Agente: actualizar $relPath")
                    .put("content", base64)
                    .put("branch", cfg.branch)
                if (existingSha != null) payload.put("sha", existingSha)

                val putReq = Request.Builder()
                    .url(apiUrl)
                    .header("Authorization", "Bearer ${cfg.githubToken}")
                    .header("Accept", "application/vnd.github+json")
                    .put(payload.toString().toRequestBody(jsonMedia))
                    .build()
                client.newCall(putReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val err = resp.body?.string().orEmpty().take(180)
                        error("GitHub rechazó $relPath (HTTP ${resp.code}): $err")
                    }
                }
            }

            "Subidos ${files.size} archivos a **${cfg.githubOwnerRepo}** (${cfg.branch}). GitHub Actions ya está compilando la APK en `https://github.com/${cfg.githubOwnerRepo}/actions`."
        }
    }
}
