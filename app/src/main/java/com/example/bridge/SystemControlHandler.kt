package com.example.bridge

import com.example.services.AgentAccessibilityService
import com.example.services.AgentNotificationListener

data class SystemControlProposal(
    val targetLabel: String,
    val explanation: String,
    val question: String,
    val payload: String,
)

/**
 * Matches user orders for Accessibility UI control, Notifications, SMS, Call Log,
 * Dialer, and direct APK installation, and executes them ONLY after explicit approval.
 */
object SystemControlHandler {

    fun detectProposal(userText: String, lower: String): SystemControlProposal? {
        // 1. Read notifications
        if ((lower.contains("notificacion") || lower.contains("notificación")) &&
            (lower.contains("lee") || lower.contains("leer") || lower.contains("muestra") ||
                lower.contains("ver ") || lower.contains("últim") || lower.contains("ultim") ||
                lower.contains("revisa") || lower.contains("qué ") || lower.contains("que "))
        ) {
            return SystemControlProposal(
                targetLabel = "Leer notificaciones",
                explanation = "Leer las últimas notificaciones recibidas en el dispositivo",
                question = "Voy a leer tus últimas notificaciones capturadas localmente por el servicio de notificaciones. ¿Me otorgas permiso?",
                payload = "READ_NOTIFICATIONS|",
            )
        }

        // 2. Clear notifications
        if ((lower.contains("notificacion") || lower.contains("notificación")) &&
            (lower.contains("borra") || lower.contains("limpia") || lower.contains("descarta") || lower.contains("elimina"))
        ) {
            return SystemControlProposal(
                targetLabel = "Limpiar notificaciones",
                explanation = "Descartar todas las notificaciones borrales del panel",
                question = "Voy a limpiar las notificaciones descartables de la barra superior del teléfono. ¿Me autorizas?",
                payload = "CLEAR_NOTIFICATIONS|",
            )
        }

        // 3. Read SMS
        if ((lower.contains("sms") || lower.contains("mensajes de texto")) &&
            (lower.contains("lee") || lower.contains("leer") || lower.contains("muestra") ||
                lower.contains("últim") || lower.contains("ultim") || lower.contains("revisa") || lower.contains("ver "))
        ) {
            return SystemControlProposal(
                targetLabel = "Leer SMS",
                explanation = "Consultar los últimos mensajes SMS almacenados en el teléfono",
                question = "Voy a leer tus últimos SMS (requiere permiso READ_SMS). ¿Me otorgas permiso?",
                payload = "READ_SMS|",
            )
        }

        // 4. Send SMS: "envia sms a 5551234 hola que tal"
        val sendSmsMatch = Regex(
            "(?i)(?:env[ií]a|manda)\\s+(?:un\\s+)?sms\\s+(?:a|al)\\s+([+0-9\\-\\s]{5,20})\\s*[:\\-]?\\s+(.+)",
        ).find(userText.trim())
        if (sendSmsMatch != null) {
            val number = sendSmsMatch.groupValues[1].trim()
            val body = sendSmsMatch.groupValues[2].trim()
            return SystemControlProposal(
                targetLabel = "Enviar SMS a $number",
                explanation = "Enviar SMS al número $number con texto: \"$body\"",
                question = "Voy a enviar un SMS al número **$number** con el texto:\n**\"$body\"**\n\n¿Me autorizas a enviarlo?",
                payload = "SEND_SMS|$number::$body",
            )
        }

        // 5. Read call log
        if ((lower.contains("llamada") || lower.contains("registro de llamadas") || lower.contains("historial de llamadas")) &&
            (lower.contains("lee") || lower.contains("leer") || lower.contains("muestra") ||
                lower.contains("últim") || lower.contains("ultim") || lower.contains("revisa") || lower.contains("ver "))
        ) {
            return SystemControlProposal(
                targetLabel = "Leer llamadas",
                explanation = "Consultar el historial reciente de llamadas del dispositivo",
                question = "Voy a consultar tu registro reciente de llamadas (requiere permiso READ_CALL_LOG). ¿Me otorgas permiso?",
                payload = "READ_CALLS|",
            )
        }

        // 6. Dial phone number
        val dialMatch = Regex("(?i)(?:marca|llamar|llama)\\s+(?:al\\s+|a\\s+)?([+0-9][+0-9\\-\\s]{4,18})$").find(userText.trim())
        if (dialMatch != null) {
            val number = dialMatch.groupValues[1].trim()
            return SystemControlProposal(
                targetLabel = "Marcar $number",
                explanation = "Abrir el marcador del teléfono con el número $number",
                question = "Voy a abrir el marcador con el número **$number** para que confirmes la llamada. ¿Me das permiso?",
                payload = "DIAL|$number",
            )
        }

        // 7. Accessibility: read current screen
        if (lower.contains("lee la pantalla") || lower.contains("leer la pantalla") ||
            lower.contains("qué hay en pantalla") || lower.contains("que hay en pantalla") ||
            lower.contains("qué ves en la pantalla") || lower.contains("que ves en la pantalla")
        ) {
            return SystemControlProposal(
                targetLabel = "Leer pantalla",
                explanation = "Inspeccionar el texto visible de la pantalla actual mediante Accesibilidad",
                question = "Voy a leer el texto visible de la ventana activa usando el Servicio de Accesibilidad. ¿Me das permiso?",
                payload = "A11Y_READ|",
            )
        }

        // 8. Accessibility: click button/text on screen
        val clickMatch = Regex("(?i)(?:toca|pulsa|presiona|haz clic en|click en)\\s+(?:el botón\\s+|el boton\\s+|en\\s+)?[`'\"]?(.+?)[`'\"]?$").find(userText.trim())
        if (clickMatch != null && (lower.contains("pantalla") || lower.startsWith("toca ") || lower.startsWith("pulsa ") || lower.startsWith("presiona "))) {
            val target = clickMatch.groupValues[1].replace(Regex("(?i)\\s+en\\s+(?:la\\s+)?pantalla$"), "").trim()
            if (target.isNotEmpty()) {
                return SystemControlProposal(
                    targetLabel = "Tocar \"$target\"",
                    explanation = "Ejecutar un toque sobre \"$target\" mediante Accesibilidad",
                    question = "Voy a tocar el elemento **\"$target\"** en la pantalla actual mediante Accesibilidad. ¿Me autorizas?",
                    payload = "A11Y_CLICK|$target",
                )
            }
        }

        // 9. Accessibility: type text into active field
        val typeMatch = Regex("(?i)^(?:escribe en pantalla|escribe en el campo|rellena el campo)\\s+(.+)$").find(userText.trim())
        if (typeMatch != null) {
            val txt = typeMatch.groupValues[1].trim()
            return SystemControlProposal(
                targetLabel = "Escribir en pantalla",
                explanation = "Introducir texto en el campo activo usando Accesibilidad",
                question = "Voy a escribir **\"$txt\"** en el campo de texto activo usando Accesibilidad. ¿Me otorgas permiso?",
                payload = "A11Y_TYPE|$txt",
            )
        }

        // 10. Accessibility: global navigation actions
        val navAction = when {
            lower == "ve atrás" || lower == "ve atras" || lower == "pulsa atrás" || lower == "pulsa atras" -> "BACK" to "Atrás"
            lower == "ve a inicio" || lower == "pantalla de inicio" || lower == "pulsa inicio" -> "HOME" to "Inicio"
            lower == "abre recientes" || lower == "apps recientes" -> "RECENTS" to "Recientes"
            lower == "baja las notificaciones" || lower == "abre el panel de notificaciones" -> "NOTIFICATIONS" to "Panel de notificaciones"
            lower == "abre ajustes rápidos" || lower == "abre ajustes rapidos" -> "QUICK_SETTINGS" to "Ajustes rápidos"
            else -> null
        }
        if (navAction != null) {
            return SystemControlProposal(
                targetLabel = "Acción: ${navAction.second}",
                explanation = "Ejecutar acción global de sistema '${navAction.second}' vía Accesibilidad",
                question = "Voy a ejecutar la acción del sistema **${navAction.second}** mediante Accesibilidad. ¿Me autorizas?",
                payload = "A11Y_NAV|${navAction.first}",
            )
        }

        // 11. Direct local APK file install prompt (do not hijack URL downloads or app-creation orders)
        val hasApkUrl = Regex("https?://\\S+\\.apk(?:\\?\\S*)?", RegexOption.IGNORE_CASE).containsMatchIn(userText)
        val isCreateAppOrder = Regex("\\b(crea|crear|genera|generar|haz|hazme|construye|construir|desarrolla|desarrollar|programa|programar|compila|compilar)\\b")
            .containsMatchIn(lower)
        if (!hasApkUrl && !isCreateAppOrder &&
            (lower.contains(".apk") || ((lower.contains("instalar") || lower.contains("instala")) && lower.contains("apk")))
        ) {
            return SystemControlProposal(
                targetLabel = "Instalar APK",
                explanation = "Abrir el selector para instalar un archivo .apk directamente en el dispositivo",
                question = "Voy a abrir el menú **Permisos del sistema** para que elijas el archivo `.apk` e iniciar su instalación directa con el instalador de Android. ¿Me otorgas permiso?",
                payload = "OPEN_PERMISSIONS_APK|",
            )
        }

        return null
    }

    suspend fun executeApproved(
        payload: String,
        ecosystem: DeviceEcosystemController,
        onOpenPermissionsSheet: () -> Unit,
    ): String {
        val sep = payload.indexOf('|')
        val op = if (sep > 0) payload.substring(0, sep) else payload
        val arg = if (sep > 0) payload.substring(sep + 1) else ""
        return when (op) {
            "READ_NOTIFICATIONS" -> ecosystem.readRecentNotifications().getOrElse { it.localizedMessage ?: "Error" }
            "CLEAR_NOTIFICATIONS" -> AgentNotificationListener.clearAllNotifications().getOrElse { it.localizedMessage ?: "Error" }
            "READ_SMS" -> ecosystem.readRecentSms().getOrElse { it.localizedMessage ?: "Error" }
            "SEND_SMS" -> {
                val parts = arg.split("::", limit = 2)
                val number = parts.getOrNull(0).orEmpty()
                val body = parts.getOrNull(1).orEmpty()
                ecosystem.sendSmsDirect(number, body).getOrElse { it.localizedMessage ?: "Error" }
            }
            "READ_CALLS" -> ecosystem.readRecentCalls().getOrElse { it.localizedMessage ?: "Error" }
            "DIAL" -> ecosystem.dialNumber(arg).getOrElse { it.localizedMessage ?: "Error" }
            "A11Y_READ" -> AgentAccessibilityService.readCurrentScreenText().getOrElse { it.localizedMessage ?: "Error" }
            "A11Y_CLICK" -> AgentAccessibilityService.clickByText(arg).getOrElse { it.localizedMessage ?: "Error" }
            "A11Y_TYPE" -> AgentAccessibilityService.typeIntoFocusedField(arg).getOrElse { it.localizedMessage ?: "Error" }
            "A11Y_NAV" -> AgentAccessibilityService.performNavigation(arg).getOrElse { it.localizedMessage ?: "Error" }
            "OPEN_PERMISSIONS_APK" -> {
                onOpenPermissionsSheet()
                "Abrí **Permisos del sistema**. Pulsa **Instalar APK** para elegir el archivo `.apk`."
            }
            else -> "Acción de sistema no reconocida."
        }
    }
}
