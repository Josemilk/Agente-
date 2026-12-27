package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.bridge.CloudCompilerConfig
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SurfaceBorder
import com.example.ui.theme.SurfaceSoft
import com.example.ui.theme.SurfaceWhite

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApkCompilerSheet(
    config: CloudCompilerConfig,
    projectSlugs: List<String>,
    onDismiss: () -> Unit,
    onSaveConfig: (CloudCompilerConfig) -> Unit,
    onShareProjectZip: (String) -> Unit,
    onCompileProjectOnGitHub: (String) -> Unit,
    onDownloadAndInstallApkUrl: (String) -> Unit,
) {
    var repo by remember(config.githubOwnerRepo) { mutableStateOf(config.githubOwnerRepo) }
    var token by remember(config.githubToken) { mutableStateOf(config.githubToken) }
    var branch by remember(config.branch) { mutableStateOf(config.branch) }
    var apkUrl by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SurfaceWhite,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Compilador APK",
                style = MaterialTheme.typography.headlineSmall,
                color = InkPrimary,
            )
            Text(
                text = "Compila en la nube (GitHub Actions con Android SDK + Gradle real), exporta tus proyectos en .zip o descarga e instala una APK directa.",
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
            )

            // Generated Android projects list
            Text(
                text = "Proyectos Android creados (${projectSlugs.size})",
                style = MaterialTheme.typography.labelLarge,
                color = InkPrimary,
            )
            if (projectSlugs.isEmpty()) {
                Text(
                    text = "Aún no has creado ninguno. Pídele en el Chat: «crea una app android de …»",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
            } else {
                projectSlugs.forEach { slug ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(SurfaceSoft)
                            .border(1.dp, SurfaceBorder, RoundedCornerShape(16.dp))
                            .padding(12.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Android, contentDescription = null, tint = InkPrimary)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = slug,
                                    fontFamily = JetBrainsMono,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = InkPrimary,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { onShareProjectZip(slug) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("ZIP", maxLines = 1)
                                }
                                Button(
                                    onClick = { onCompileProjectOnGitHub(slug) },
                                    colors = ButtonDefaults.buttonColors(containerColor = ObsidianBlack),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Compilar", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // Direct APK download & install URL
            Text(
                text = "Descargar e instalar APK desde URL",
                style = MaterialTheme.typography.labelLarge,
                color = InkPrimary,
            )
            OutlinedTextField(
                value = apkUrl,
                onValueChange = { apkUrl = it },
                singleLine = true,
                placeholder = { Text("https://.../mi-app.apk") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (apkUrl.isNotBlank()) {
                Button(
                    onClick = {
                        onDownloadAndInstallApkUrl(apkUrl.trim())
                        apkUrl = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ObsidianBlack),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Descargar e instalar APK", maxLines = 1)
                }
            }

            // GitHub Actions Cloud Compiler credentials (stored strictly locally)
            Text(
                text = "GitHub Actions (compilación SDK real en la nube)",
                style = MaterialTheme.typography.labelLarge,
                color = InkPrimary,
            )
            OutlinedTextField(
                value = repo,
                onValueChange = { repo = it },
                singleLine = true,
                label = { Text("Repositorio (usuario/nombre)") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                label = { Text("Token de GitHub (permiso repo)") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = branch,
                onValueChange = { branch = it },
                singleLine = true,
                label = { Text("Rama") },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    onSaveConfig(CloudCompilerConfig(repo, token, branch))
                },
                colors = ButtonDefaults.buttonColors(containerColor = ObsidianBlack),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Guardar compilador")
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
