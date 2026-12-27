package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.bridge.SystemPermissionSnapshot
import com.example.ui.theme.FolderGreenTint
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.LiveAmber
import com.example.ui.theme.LiveGreen
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SurfaceBorder
import com.example.ui.theme.SurfaceSoft
import com.example.ui.theme.SurfaceWhite

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SystemPermissionsSheet(
    snapshot: SystemPermissionSnapshot,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenUnknownSources: () -> Unit,
    onPickApkToInstall: (android.net.Uri) -> Unit,
) {
    val runtimePermsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        onRefresh()
    }

    val apkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onPickApkToInstall(uri)
    }

    val smsAndCallAllGranted = snapshot.readSmsGranted &&
        snapshot.sendSmsGranted &&
        snapshot.readCallLogGranted &&
        snapshot.readPhoneStateGranted

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SurfaceWhite,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Permisos del sistema",
                style = MaterialTheme.typography.headlineSmall,
                color = InkPrimary,
            )
            Text(
                text = "Control total personal. El agente siempre te preguntará Sí / No antes de usar cualquiera de estas funciones.",
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
            )

            PermissionStatusRow(
                icon = Icons.Rounded.AccessibilityNew,
                title = "Accesibilidad (control de pantalla)",
                subtitle = if (snapshot.accessibilityEnabled) "Activo · puede leer/tocar bajo tu aprobación" else "Inactivo · actívalo en Ajustes",
                enabled = snapshot.accessibilityEnabled,
                actionLabel = if (snapshot.accessibilityEnabled) "Ajustes" else "Activar",
                onAction = onOpenAccessibility,
            )

            PermissionStatusRow(
                icon = Icons.Rounded.NotificationsActive,
                title = "Acceso a notificaciones",
                subtitle = if (snapshot.notificationListenerEnabled) "Activo · lee/limpia solo cuando lo pides" else "Inactivo · actívalo en Ajustes",
                enabled = snapshot.notificationListenerEnabled,
                actionLabel = if (snapshot.notificationListenerEnabled) "Ajustes" else "Activar",
                onAction = onOpenNotifications,
            )

            PermissionStatusRow(
                icon = Icons.Rounded.InstallMobile,
                title = "Instalar APKs directamente",
                subtitle = if (snapshot.canInstallApks) "Permitido · listo para instalar .apk" else "Desactivado · permite fuentes desconocidas",
                enabled = snapshot.canInstallApks,
                actionLabel = if (snapshot.canInstallApks) "Ajustes" else "Activar",
                onAction = onOpenUnknownSources,
            )

            PermissionStatusRow(
                icon = Icons.Rounded.Sms,
                title = "SMS y registro de llamadas",
                subtitle = if (smsAndCallAllGranted) "Todos los permisos concedidos" else "Concede acceso a SMS, envío y llamadas",
                enabled = smsAndCallAllGranted,
                actionLabel = if (smsAndCallAllGranted) "Listo" else "Permitir",
                onAction = {
                    runtimePermsLauncher.launch(
                        arrayOf(
                            Manifest.permission.READ_SMS,
                            Manifest.permission.SEND_SMS,
                            Manifest.permission.READ_CALL_LOG,
                            Manifest.permission.READ_PHONE_STATE,
                        )
                    )
                },
            )

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { apkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*")) },
                    colors = ButtonDefaults.buttonColors(containerColor = ObsidianBlack),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Instalar APK", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onRefresh,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Actualizar", maxLines = 1)
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PermissionStatusRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (enabled) FolderGreenTint else SurfaceSoft)
            .border(1.dp, SurfaceBorder, RoundedCornerShape(16.dp))
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = InkPrimary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(if (enabled) LiveGreen else LiveAmber, CircleShape),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = InkPrimary,
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = onAction,
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(actionLabel, maxLines = 1)
            }
        }
    }
}
