package com.example.bridge

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledDeviceApp(
    val label: String,
    val packageName: String,
)

/**
 * Play-compliant device app manager using <queries> (MAIN/LAUNCHER) and standard Android Intents.
 * All actions are invoked ONLY after explicit user approval in Chat.
 */
class DeviceAppManager(private val context: Context) {

    suspend fun listLaunchableApps(): List<InstalledDeviceApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .ifEmpty { pm.queryIntentActivities(intent, 0) }
        resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                InstalledDeviceApp(label = label, packageName = pkg)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    suspend fun findMatchingApp(query: String): InstalledDeviceApp? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        val apps = listLaunchableApps()
        return apps.firstOrNull { it.label.lowercase() == q || it.packageName.lowercase() == q }
            ?: apps.firstOrNull { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
    }

    fun launchApp(packageName: String): Result<String> = runCatching {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: error("No encontré un acceso directo para abrir $packageName")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        "Abriendo $packageName."
    }

    fun openAppSettings(packageName: String): Result<String> = runCatching {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Abriendo ajustes de $packageName."
    }

    fun requestUninstallApp(packageName: String): Result<String> = runCatching {
        val intent = Intent(Intent.ACTION_DELETE).apply {
            data = Uri.parse("package:$packageName")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Se abrió el diálogo del sistema para confirmar la desinstalación de $packageName."
    }

    fun openPlayStore(queryOrPackage: String): Result<String> = runCatching {
        val clean = queryOrPackage.trim()
        val isPackage = clean.contains('.') && !clean.contains(' ')
        val marketUri = if (isPackage) {
            Uri.parse("market://details?id=$clean")
        } else {
            Uri.parse("market://search?q=${Uri.encode(clean)}")
        }
        val marketIntent = Intent(Intent.ACTION_VIEW, marketUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(marketIntent)
        } catch (_: Exception) {
            val webUri = if (isPackage) {
                Uri.parse("https://play.google.com/store/apps/details?id=$clean")
            } else {
                Uri.parse("https://play.google.com/store/search?q=${Uri.encode(clean)}&c=apps")
            }
            context.startActivity(Intent(Intent.ACTION_VIEW, webUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        "Abriendo Google Play para \"$clean\"."
    }
}
