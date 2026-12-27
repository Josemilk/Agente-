package com.example.services

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.lang.ref.WeakReference

/**
 * AccessibilityService providing user-approved UI reading and navigation/click actions
 * across the device. Executes actions strictly when explicitly invoked after user approval.
 */
class AgentAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // On-demand only: no passive background logging or network upload.
    }

    override fun onInterrupt() {
        // No ongoing speech or feedback to interrupt.
    }

    override fun onDestroy() {
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<AgentAccessibilityService>? = null

        val activeInstance: AgentAccessibilityService?
            get() = instanceRef?.get()

        fun isEnabled(context: Context): Boolean {
            if (activeInstance != null) return true
            val expected = ComponentName(context, AgentAccessibilityService::class.java).flattenToString()
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabled)
            while (splitter.hasNext()) {
                val component = splitter.next()
                if (component.equals(expected, ignoreCase = true)) return true
            }
            return false
        }

        fun readCurrentScreenText(maxItems: Int = 35): Result<String> = runCatching {
            val service = activeInstance
                ?: error("El Servicio de Accesibilidad no está activo. Actívalo en Permisos del sistema.")
            val root = service.rootInActiveWindow
                ?: error("No hay ninguna ventana activa visible en este momento.")
            val items = mutableListOf<String>()
            collectNodeText(root, items, maxItems)
            if (items.isEmpty()) {
                "No encontré texto visible en la pantalla actual."
            } else {
                items.joinToString("\n") { "• $it" }
            }
        }

        private fun collectNodeText(
            node: AccessibilityNodeInfo?,
            out: MutableList<String>,
            maxItems: Int,
        ) {
            if (node == null || out.size >= maxItems) return
            val label = sequenceOf(node.text?.toString(), node.contentDescription?.toString())
                .mapNotNull { it?.trim() }
                .firstOrNull { it.isNotEmpty() }
            if (label != null && out.none { it == label }) {
                out.add(label.take(120))
            }
            for (i in 0 until node.childCount) {
                if (out.size >= maxItems) break
                collectNodeText(node.getChild(i), out, maxItems)
            }
        }

        fun clickByText(target: String): Result<String> = runCatching {
            val service = activeInstance
                ?: error("El Servicio de Accesibilidad no está activo. Actívalo en Permisos del sistema.")
            val root = service.rootInActiveWindow
                ?: error("No hay ventana activa para interactuar.")
            val needle = target.trim().lowercase()
            require(needle.isNotEmpty()) { "Indica el texto del botón o elemento que quieres tocar." }
            val node = findNodeByText(root, needle)
                ?: error("No encontré en pantalla ningún elemento con \"$target\".")
            val clickable = findClickableParent(node)
                ?: error("Encontré \"$target\", pero no responde a toques.")
            val clicked = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (!clicked) error("Android rechazó el toque sobre \"$target\".")
            "Listo: toqué \"$target\" en pantalla."
        }

        fun typeIntoFocusedField(text: String): Result<String> = runCatching {
            val service = activeInstance
                ?: error("El Servicio de Accesibilidad no está activo. Actívalo en Permisos del sistema.")
            val root = service.rootInActiveWindow
                ?: error("No hay ventana activa.")
            val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: findEditableNode(root)
                ?: error("No hay ningún campo de texto activo en la pantalla actual.")
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (!ok) error("No pude escribir en el campo activo.")
            "Listo: escribí el texto en el campo activo."
        }

        fun performNavigation(action: String): Result<String> = runCatching {
            val service = activeInstance
                ?: error("El Servicio de Accesibilidad no está activo. Actívalo en Permisos del sistema.")
            val (code, label) = when (action.uppercase()) {
                "BACK" -> GLOBAL_ACTION_BACK to "Atrás"
                "HOME" -> GLOBAL_ACTION_HOME to "Inicio"
                "RECENTS" -> GLOBAL_ACTION_RECENTS to "Recientes"
                "NOTIFICATIONS" -> GLOBAL_ACTION_NOTIFICATIONS to "Notificaciones"
                "QUICK_SETTINGS" -> GLOBAL_ACTION_QUICK_SETTINGS to "Ajustes rápidos"
                else -> error("Acción de navegación desconocida: $action")
            }
            if (!service.performGlobalAction(code)) {
                error("No se pudo ejecutar $label.")
            }
            "Listo: ejecuté la acción **$label**."
        }

        private fun findNodeByText(node: AccessibilityNodeInfo?, needle: String): AccessibilityNodeInfo? {
            if (node == null) return null
            val text = node.text?.toString()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
            if (text.contains(needle) || desc.contains(needle)) return node
            for (i in 0 until node.childCount) {
                val found = findNodeByText(node.getChild(i), needle)
                if (found != null) return found
            }
            return null
        }

        private fun findClickableParent(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            var current = node
            var depth = 0
            while (current != null && depth < 6) {
                if (current.isClickable) return current
                current = current.parent
                depth++
            }
            return null
        }

        private fun findEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isEditable) return node
            for (i in 0 until node.childCount) {
                val found = findEditableNode(node.getChild(i))
                if (found != null) return found
            }
            return null
        }
    }
}
