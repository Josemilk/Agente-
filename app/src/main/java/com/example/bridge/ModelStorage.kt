package com.example.bridge

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * Large model artifacts live in app-specific external storage when available.
 * Android grants access without broad storage permissions; fallback is internal storage.
 */
object ModelStorage {
    fun modelsDir(context: Context): File = directory(context, "models")

    fun adaptersDir(context: Context): File = directory(context, "personal_brain/adapters")

    private fun directory(context: Context, relative: String): File {
        val external = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
        val base = external ?: context.filesDir
        return File(base, "Agente/$relative").apply {
            check(mkdirs() || isDirectory) { "No se pudo crear el directorio de modelos: $absolutePath" }
        }
    }

    fun legacyInternalModelsDir(context: Context): File =
        File(context.filesDir, "models").apply { mkdirs() }
}
