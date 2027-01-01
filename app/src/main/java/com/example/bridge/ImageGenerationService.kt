package com.example.bridge

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Image generation for chat: FLUX / SDXL-style via public inference endpoints,
 * plus save-to-gallery download. No Gemini dependency.
 */
class ImageGenerationService(private val context: Context) {

    private val tag = "ImageGenerationService"

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    enum class Engine { FLUX, SDXL, AUTO }

    data class GenResult(
        val file: File,
        val engineUsed: String,
        val prompt: String,
    )

    suspend fun generate(
        prompt: String,
        destDir: File,
        engine: Engine = Engine.AUTO,
    ): Result<GenResult> = withContext(Dispatchers.IO) {
        runCatching {
            destDir.mkdirs()
            val clean = prompt.trim().ifBlank { "abstract digital art" }
            val chosen = when (engine) {
                Engine.FLUX -> "flux"
                Engine.SDXL -> "sdxl"
                Engine.AUTO -> "flux"
            }
            val encoded = URLEncoder.encode(clean, Charsets.UTF_8.name())
            // Pollinations: free, no API key, FLUX / SDXL backends
            val url = "https://image.pollinations.ai/prompt/$encoded?width=1024&height=1024&model=$chosen&nologo=true&enhance=true"
            val req = Request.Builder().url(url).header("User-Agent", "Agente-Android/1.0").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val bytes = resp.body?.bytes() ?: error("Respuesta vacía")
                if (bytes.size < 1000) error("No se recibió una imagen válida")
                // Validate image
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: error("Bytes no decodifican como imagen")
                bmp.recycle()
                val name = "gen_${chosen}_${System.currentTimeMillis()}.png"
                val out = File(destDir, name)
                out.writeBytes(bytes)
                GenResult(out, chosen.uppercase(), clean)
            }
        }.onFailure { Log.e(tag, "generate failed", it) }
    }

    /** Copy image into public Pictures/Agente so the user can download/share from gallery. */
    suspend fun saveToGallery(source: File, displayName: String? = null): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val name = displayName ?: source.name
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Agente")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("No se pudo crear entrada en Galería")
                resolver.openOutputStream(uri)?.use { out ->
                    source.inputStream().use { it.copyTo(out) }
                } ?: error("No se pudo escribir la imagen")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                uri.toString()
            }
        }
}
