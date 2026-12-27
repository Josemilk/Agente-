package com.example.services

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import java.lang.ref.WeakReference
import java.util.ArrayDeque

data class CapturedNotification(
    val packageName: String,
    val title: String,
    val text: String,
    val timestampMs: Long,
)

/**
 * Local NotificationListenerService storing only the latest 50 notifications in memory
 * so the user can ask the agent to read or clear them after explicit approval.
 */
class AgentNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanceRef = WeakReference(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return
        synchronized(buffer) {
            buffer.addFirst(
                CapturedNotification(
                    packageName = pkg,
                    title = title,
                    text = text.take(200),
                    timestampMs = sbn.postTime,
                )
            )
            while (buffer.size > MAX_ITEMS) {
                buffer.removeLast()
            }
        }
    }

    override fun onDestroy() {
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        super.onDestroy()
    }

    companion object {
        private const val MAX_ITEMS = 50
        private val buffer = ArrayDeque<CapturedNotification>()

        @Volatile
        private var instanceRef: WeakReference<AgentNotificationListener>? = null

        fun isEnabled(context: Context): Boolean {
            return NotificationManagerCompat.getEnabledListenerPackages(context)
                .contains(context.packageName)
        }

        fun getRecent(limit: Int = 15): List<CapturedNotification> = synchronized(buffer) {
            buffer.take(limit)
        }

        fun clearAllNotifications(): Result<String> = runCatching {
            val service = instanceRef?.get()
                ?: error("El Acceso a Notificaciones no está conectado todavía. Actívalo en Permisos del sistema.")
            service.cancelAllNotifications()
            synchronized(buffer) { buffer.clear() }
            "Listo: limpié las notificaciones descartables."
        }
    }
}
