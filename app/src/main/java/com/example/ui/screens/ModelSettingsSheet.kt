package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.bridge.InstalledModelFile
import com.example.bridge.ModelDownloadState
import com.example.bridge.PRESET_GGUF_MODELS
import com.example.bridge.formatBytes
import com.example.data.LocalModelConfig
import com.example.data.PersonalLearningEntity
import com.example.data.BrainTrainingJobEntity
import com.example.data.PersonalAdapterEntity
import com.example.bridge.PersonalTrainerSettings
import com.example.ui.theme.FolderBlueTint
import com.example.ui.theme.FolderGreenTint
import com.example.ui.theme.FolderPeachTint
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.LiveGreen
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SurfaceBorder
import com.example.ui.theme.SurfaceSoft
import com.example.ui.theme.SurfaceWhite

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSettingsSheet(
    localConfig: LocalModelConfig,
    installedModels: List<InstalledModelFile>,
    personalLearning: List<PersonalLearningEntity>,
    trainingJobs: List<BrainTrainingJobEntity>,
    personalAdapters: List<PersonalAdapterEntity>,
    trainerSettings: PersonalTrainerSettings,
    downloadState: ModelDownloadState,
    onDismiss: () -> Unit,
    onSwitchToApi: () -> Unit,
    onSwitchToMiIa: () -> Unit,
    onDownloadModel: (url: String, fileName: String) -> Unit,
    onCancelDownload: () -> Unit,
    onActivateInstalled: (InstalledModelFile) -> Unit,
    onDeleteInstalled: (InstalledModelFile) -> Unit,
    onPickGguf: (android.net.Uri) -> Unit,
    onOpenLocalFolder: () -> Unit,
    onSavePersonalLearning: (String, String, String) -> Unit,
    onDeletePersonalLearning: (Long) -> Unit,
    onSaveTrainerSettings: (String, String, String) -> Unit,
) {
    val ggufPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onPickGguf(uri)
    }

    var customUrl by remember { mutableStateOf("") }
    var learningCategory by remember { mutableStateOf("General") }
    var learningInput by remember { mutableStateOf("") }
    var learningResponse by remember { mutableStateOf("") }
    var trainerEndpoint by remember(trainerSettings.endpoint) { mutableStateOf(trainerSettings.endpoint) }
    var baseModelId by remember(trainerSettings.baseModelId) { mutableStateOf(trainerSettings.baseModelId) }
    var trainerToken by remember { mutableStateOf("") }
    val isApiActive = localConfig.engine == "api_gemini"
    val isMiIaActive = localConfig.engine == "mi_ia"
    val isGgufActive = localConfig.engine == "local_gguf"
    val isDownloading = downloadState is ModelDownloadState.Downloading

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
                text = "Motor de IA",
                style = MaterialTheme.typography.headlineSmall,
                color = InkPrimary,
            )

            // User-owned personal learning memory. This stores curated examples in Room/SQLite;
            // it does not claim to modify neural-network weights or fine-tune the GGUF model.
            Text("Cerebro personal · aprendizaje desde cero", style = MaterialTheme.typography.titleMedium, color = InkPrimary)
            Text(
                "Espacio privado del usuario. Guarda conversaciones, correcciones, ejemplos y habilidades en memoria.db (SQLite). Con un entrenador GPU configurado, también crea adaptadores LoRA progresivos para especializar un modelo base.",
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
            )
            OutlinedTextField(
                value = learningCategory,
                onValueChange = { learningCategory = it },
                singleLine = true,
                label = { Text("Categoría") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = learningInput,
                onValueChange = { learningInput = it },
                label = { Text("Situación, pregunta o ejemplo") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = learningResponse,
                onValueChange = { learningResponse = it },
                label = { Text("Qué debe aprender / respuesta correcta") },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    onSavePersonalLearning(learningCategory, learningInput, learningResponse)
                    learningInput = ""
                    learningResponse = ""
                },
                enabled = learningInput.isNotBlank() && learningResponse.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = ObsidianBlack),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Guardar aprendizaje en SQLite") }
            if (personalLearning.isNotEmpty()) {
                Text("Conocimientos guardados: ${personalLearning.size}", style = MaterialTheme.typography.labelLarge, color = InkPrimary)
                personalLearning.take(12).forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.category, style = MaterialTheme.typography.labelMedium, color = InkPrimary)
                            Text(item.input.take(100), style = MaterialTheme.typography.bodySmall, color = InkSecondary)
                        }
                        IconButton(onClick = { onDeletePersonalLearning(item.id) }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Eliminar aprendizaje", tint = InkTertiary)
                        }
                    }
                }
            }


            Text("Entrenamiento LoRA progresivo", style = MaterialTheme.typography.titleMedium, color = InkPrimary)
            Text(
                "En el chat puedes escribir: «Entrena mi IA personal en [tema]». El modelo profesor activo genera ejemplos y los guarda en SQLite. Para entrenar pesos LoRA reales necesitas un servidor con GPU; aquí se envían los ejemplos y se recibe el modelo GGUF combinado.",
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
            )
            OutlinedTextField(
                value = trainerEndpoint,
                onValueChange = { trainerEndpoint = it },
                singleLine = true,
                label = { Text("URL del servidor LoRA (HTTPS)") },
                placeholder = { Text("https://tu-servidor") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = baseModelId,
                onValueChange = { baseModelId = it },
                singleLine = true,
                label = { Text("Modelo base Hugging Face") },
                placeholder = { Text("Qwen/Qwen2.5-1.5B-Instruct") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = trainerToken,
                onValueChange = { trainerToken = it },
                singleLine = true,
                label = { Text(if (trainerSettings.hasToken) "Token API (guardado; vacío para conservarlo)" else "Token API del servidor") },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    onSaveTrainerSettings(trainerEndpoint, baseModelId, trainerToken)
                    trainerToken = ""
                },
                colors = ButtonDefaults.buttonColors(containerColor = ObsidianBlack),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Guardar configuración del entrenador") }

            if (trainingJobs.isNotEmpty()) {
                Text("Historial de entrenamiento", style = MaterialTheme.typography.labelLarge, color = InkPrimary)
                trainingJobs.take(8).forEach { job ->
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(job.topic + " · " + job.status, style = MaterialTheme.typography.bodyMedium, color = InkPrimary)
                        Text(job.teacherModel + " · " + job.examplesCount + " ejemplos", style = MaterialTheme.typography.bodySmall, color = InkSecondary)
                        if (!job.error.isNullOrBlank()) Text(job.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (personalAdapters.isNotEmpty()) {
                Text("Adaptadores personales", style = MaterialTheme.typography.labelLarge, color = InkPrimary)
                personalAdapters.take(8).forEach { adapter ->
                    Text(
                        adapter.name + " · LoRA r" + adapter.rank + " · " + adapter.status,
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary,
                    )
                }
            }

            // Mi IA local (default offline engine)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (isMiIaActive) FolderGreenTint else SurfaceSoft)
                    .border(
                        width = if (isMiIaActive) 1.5.dp else 1.dp,
                        color = if (isMiIaActive) ObsidianBlack else SurfaceBorder,
                        shape = RoundedCornerShape(18.dp),
                    )
                    .clickable(onClick = onSwitchToMiIa)
                    .padding(14.dp)
                    .testTag("engine_mi_ia_card"),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Memory, contentDescription = null, tint = ObsidianBlack)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Mi IA · local offline",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = InkPrimary,
                        )
                        Text(
                            text = "Sin internet. Aprende de lo que le enseñas y guarda en memoria.json",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary,
                        )
                    }
                    if (isMiIaActive) {
                        Box(modifier = Modifier.size(10.dp).background(LiveGreen, CircleShape))
                    }
                }
            }

            // Optional Cloud API card (requires Firebase / Gemini — not required for Mi IA)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (isApiActive) FolderGreenTint else SurfaceSoft)
                    .border(
                        width = if (isApiActive) 1.5.dp else 1.dp,
                        color = if (isApiActive) ObsidianBlack else SurfaceBorder,
                        shape = RoundedCornerShape(18.dp),
                    )
                    .clickable(onClick = onSwitchToApi)
                    .padding(14.dp)
                    .testTag("engine_api_card"),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Cloud, contentDescription = null, tint = ObsidianBlack)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "API en la nube · Gemini (opcional)",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = InkPrimary,
                        )
                        Text(
                            text = "Solo si tienes Firebase configurado. No es necesario para Mi IA.",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary,
                        )
                    }
                    if (isApiActive) {
                        Box(modifier = Modifier.size(10.dp).background(LiveGreen, CircleShape))
                    }
                }
            }

            // Active download progress banner
            when (downloadState) {
                is ModelDownloadState.Downloading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(FolderBlueTint)
                            .border(1.dp, ObsidianBlack.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                            .padding(12.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Descargando ${downloadState.fileName}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = InkPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = onCancelDownload) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Cancelar descarga")
                                }
                            }
                            if (downloadState.progress >= 0f) {
                                LinearProgressIndicator(
                                    progress = { downloadState.progress },
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)),
                                    color = ObsidianBlack,
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)),
                                    color = ObsidianBlack,
                                )
                            }
                            val pctText = if (downloadState.progress >= 0f) {
                                "${(downloadState.progress * 100).toInt()}% · "
                            } else {
                                ""
                            }
                            Text(
                                text = "$pctText${formatBytes(downloadState.bytesRead)} / ${formatBytes(downloadState.totalBytes)}",
                                fontFamily = JetBrainsMono,
                                style = MaterialTheme.typography.labelSmall,
                                color = InkSecondary,
                            )
                        }
                    }
                }

                is ModelDownloadState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(FolderPeachTint)
                            .padding(12.dp),
                    ) {
                        Text(
                            text = "Error: ${downloadState.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkPrimary,
                        )
                    }
                }

                else -> {}
            }

            // Installed local GGUF models
            if (installedModels.isNotEmpty()) {
                Text(
                    text = "Modelos instalados en llama.cpp",
                    style = MaterialTheme.typography.labelLarge,
                    color = InkPrimary,
                )
                installedModels.forEach { model ->
                    val isActive = isGgufActive && localConfig.targetModel == model.fileName
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (isActive) FolderGreenTint else SurfaceSoft)
                            .border(
                                width = if (isActive) 1.5.dp else 1.dp,
                                color = if (isActive) ObsidianBlack else SurfaceBorder,
                                shape = RoundedCornerShape(16.dp),
                            )
                            .padding(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Memory, contentDescription = null, tint = InkPrimary)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = model.fileName,
                                    fontFamily = JetBrainsMono,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = InkPrimary,
                                )
                                Text(
                                    text = formatBytes(model.sizeBytes) + if (isActive) " · ACTIVO" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkSecondary,
                                )
                            }
                            if (!isActive) {
                                Button(
                                    onClick = { onActivateInstalled(model) },
                                    colors = ButtonDefaults.buttonColors(containerColor = ObsidianBlack),
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Text("Usar")
                                }
                            } else {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = "Activo", tint = LiveGreen)
                            }
                            IconButton(onClick = { onDeleteInstalled(model) }) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Eliminar modelo",
                                    tint = InkTertiary,
                                )
                            }
                        }
                    }
                }
            }

            // Preset downloadable Qwen GGUF models from Hugging Face
            Text(
                text = "Descargar modelo local (llama.cpp GGUF)",
                style = MaterialTheme.typography.labelLarge,
                color = InkPrimary,
            )

            PRESET_GGUF_MODELS.forEach { preset ->
                val alreadyInstalled = installedModels.any { it.fileName.equals(preset.fileName, true) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(SurfaceSoft)
                        .border(1.dp, SurfaceBorder, RoundedCornerShape(16.dp))
                        .padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = preset.displayName,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = InkPrimary,
                            )
                            Text(
                                text = "${preset.sizeLabel} · ${preset.description}",
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { onDownloadModel(preset.downloadUrl, preset.fileName) },
                            enabled = !isDownloading && !alreadyInstalled,
                            colors = ButtonDefaults.buttonColors(containerColor = ObsidianBlack),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("download_${preset.id}_button"),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (alreadyInstalled) "OK" else "Bajar")
                        }
                    }
                }
            }

            // Custom Hugging Face / direct .gguf URL
            OutlinedTextField(
                value = customUrl,
                onValueChange = { customUrl = it },
                singleLine = true,
                label = { Text("URL directa .gguf personalizada") },
                placeholder = { Text("https://huggingface.co/.../modelo.gguf") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (customUrl.isNotBlank()) {
                Button(
                    onClick = {
                        val fileName = customUrl.substringAfterLast("/").ifBlank { "custom_model.gguf" }
                        onDownloadModel(customUrl.trim(), fileName)
                        customUrl = ""
                    },
                    enabled = !isDownloading,
                    colors = ButtonDefaults.buttonColors(containerColor = ObsidianBlack),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Descargar desde URL")
                }
            }

            // Import from device storage or open modelo_local/ config
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { ggufPicker.launch(arrayOf("*/*")) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Importar .gguf")
                }
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenLocalFolder()
                    },
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Config")
                }
            }

            Spacer(Modifier.height(18.dp))
        }
    }
}
