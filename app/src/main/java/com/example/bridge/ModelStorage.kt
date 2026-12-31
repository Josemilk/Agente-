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
        val externalDirs = context.getExternalFilesDirs(Environment.DIRECTORY_DOCUMENTS)
            .filterNotNull()
            .filter { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED && it.canWrite() }
        // Prefer a mounted removable SD card when Android exposes one; otherwise use primary
        // external app storage, then internal storage as a safe fallback.
        val base = externalDirs.firstOrNull { Environment.isExternalStorageRemovable(it) }
            ?: externalDirs.firstOrNull()
            ?: context.filesDir
        return File(base, "Agente/$relative").apply {
            check(mkdirs() || isDirectory) { "No se pudo crear el directorio de modelos: $absolutePath" }
        }
    }

    fun legacyInternalModelsDir(context: Context): File =
        File(context.filesDir, "models").apply { mkdirs() }
}
