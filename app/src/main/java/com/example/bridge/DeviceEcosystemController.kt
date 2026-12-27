package com.example.bridge

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CallLog
import android.provider.Settings
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.services.AgentAccessibilityService
import com.example.services.AgentNotificationListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SystemPermissionSnapshot(
    val accessibilityEnabled: Boolean,
    val notificationListenerEnabled: Boolean,
    val canInstallApks: Boolean,
    val readSmsGranted: Boolean,
    val sendSmsGranted: Boolean,
    val readCallLogGranted: Boolean,
    val readPhoneStateGranted: Boolean,
)

/**
 * Controller for personal-device ecosystem actions requested explicitly by the user:
 * Accessibility UI control, Notification reading/clearing, SMS read/send, Call Log read,
 * Dialer intent, and direct APK installation via FileProvider.
 * All actions are invoked ONLY after user approval in Chat.
 */
class DeviceEcosystemController(private val context: Context) {

    fun snapshot(): SystemPermissionSnapshot = SystemPermissionSnapshot(
        accessibilityEnabled = AgentAccessibilityService.isEnabled(context),
        notificationListenerEnabled = AgentNotificationListener.isEnabled(context),
        canInstallApks = canRequestPackageInstalls(),
        readSmsGranted = isGranted(Manifest.permission.READ_SMS),
        sendSmsGranted = isGranted(Manifest.permission.SEND_SMS),
        readCallLogGranted = isGranted(Manifest.permission.READ_CALL_LOG),
        readPhoneStateGranted = isGranted(Manifest.permission.READ_PHONE_STATE),
    )

    fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun canRequestPackageInstalls(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun openNotificationListenerSettings() {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun openUnknownAppSourcesSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    suspend fun installApkFromUri(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (!canRequestPackageInstalls()) {
                openUnknownAppSourcesSettings()
                return@runCatching "Activa «Instalar apps desconocidas» para esta app y vuelve a seleccionar el APK."
            }
            val apkDir = File(context.cacheDir, "apks").apply { mkdirs() }
            val dest = File(apkDir, "install_${System.currentTimeMillis()}.apk")
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: error("No pude leer el archivo APK seleccionado.")
            require(dest.length() > 0L) { "El archivo APK está vacío." }
            launchApkInstaller(dest)
        }
    }

    fun launchApkInstaller(apkFile: File): String {
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Se abrió el instalador de Android para **${apkFile.name}**."
    }

    suspend fun readRecentSms(limit: Int = 12): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isGranted(Manifest.permission.READ_SMS)) {
                error("Falta el permiso READ_SMS. Concédelo en Permisos del sistema.")
            }
            val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
            val items = mutableListOf<String>()
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE),
                null,
                null,
                "${Telephony.Sms.DATE} DESC",
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                while (cursor.moveToNext() && items.size < limit) {
                    val addr = if (addrIdx >= 0) cursor.getString(addrIdx).orEmpty() else "?"
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty().take(120) else ""
                    val date = if (dateIdx >= 0) fmt.format(Date(cursor.getLong(dateIdx))) else ""
                    val dir = if (typeIdx >= 0 && cursor.getInt(typeIdx) == Telephony.Sms.MESSAGE_TYPE_SENT) "Enviado" else "Recibido"
                    items.add("• [$dir · $date] **$addr**: $body")
                }
            }
            if (items.isEmpty()) "No encontré mensajes SMS recientes."
            else "Últimos SMS (${items.size}):\n${items.joinToString("\n")}"
        }
    }

    fun sendSmsDirect(number: String, body: String): Result<String> = runCatching {
        val cleanNum = number.trim()
        require(cleanNum.isNotEmpty()) { "Número de teléfono vacío." }
        require(body.isNotBlank()) { "El mensaje SMS está vacío." }
        if (isGranted(Manifest.permission.SEND_SMS)) {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val parts = smsManager.divideMessage(body)
            smsManager.sendMultipartTextMessage(cleanNum, null, parts, null, null)
            "Listo: envié el SMS a **$cleanNum**."
        } else {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(cleanNum)}")).apply {
                putExtra("sms_body", body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "No tenía permiso SEND_SMS, así que abrí la app de SMS lista para enviar a **$cleanNum**."
        }
    }

    suspend fun readRecentCalls(limit: Int = 12): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isGranted(Manifest.permission.READ_CALL_LOG)) {
                error("Falta el permiso READ_CALL_LOG. Concédelo en Permisos del sistema.")
            }
            val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
            val items = mutableListOf<String>()
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
                null,
                null,
                "${CallLog.Calls.DATE} DESC",
            )?.use { cursor ->
                val numIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                val nameIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
                val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
                val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)
                val durIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)
                while (cursor.moveToNext() && items.size < limit) {
                    val number = if (numIdx >= 0) cursor.getString(numIdx).orEmpty() else "?"
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } else null
                    val type = if (typeIdx >= 0) when (cursor.getInt(typeIdx)) {
                        CallLog.Calls.INCOMING_TYPE -> "Entrante"
                        CallLog.Calls.OUTGOING_TYPE -> "Saliente"
                        CallLog.Calls.MISSED_TYPE -> "Perdida"
                        CallLog.Calls.REJECTED_TYPE -> "Rechazada"
                        else -> "Llamada"
                    } else "Llamada"
                    val date = if (dateIdx >= 0) fmt.format(Date(cursor.getLong(dateIdx))) else ""
                    val dur = if (durIdx >= 0) cursor.getLong(durIdx) else 0L
                    val who = if (name != null) "$name ($number)" else number
                    items.add("• [$type · $date · ${dur}s] **$who**")
                }
            }
            if (items.isEmpty()) "No encontré llamadas recientes."
            else "Últimas llamadas (${items.size}):\n${items.joinToString("\n")}"
        }
    }

    fun dialNumber(number: String): Result<String> = runCatching {
        val clean = number.trim()
        require(clean.isNotEmpty()) { "Indica un número para marcar." }
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(clean)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Abriendo el marcador con **$clean**."
    }

    fun readRecentNotifications(limit: Int = 15): Result<String> = runCatching {
        if (!AgentNotificationListener.isEnabled(context)) {
            error("El Acceso a Notificaciones no está activo. Actívalo en Permisos del sistema.")
        }
        val list = AgentNotificationListener.getRecent(limit)
        if (list.isEmpty()) {
            "No hay notificaciones recientes capturadas todavía."
        } else {
            val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
            val lines = list.joinToString("\n") { n ->
                val who = n.title.ifBlank { n.packageName }
                "• [${fmt.format(Date(n.timestampMs))}] **$who**: ${n.text}"
            }
            "Últimas notificaciones (${list.size}):\n$lines"
        }
    }
}
