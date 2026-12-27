package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.AgentFolder
import com.example.data.EditorSaveState
import com.example.data.WorkspaceFile
import com.example.ui.components.PastelFolderIcon
import com.example.ui.theme.FolderGreenTint
import com.example.ui.theme.FolderPeachTint
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SurfaceBorder
import com.example.ui.theme.SurfaceSoft
import com.example.ui.theme.SurfaceWhite

@Composable
fun FolderEditorScreen(
    folder: AgentFolder,
    files: List<WorkspaceFile>,
    selectedFile: WorkspaceFile?,
    editorDraft: String,
    saveState: EditorSaveState,
    validationOutput: String?,
    onBack: () -> Unit,
    onSelectFile: (WorkspaceFile) -> Unit,
    onDraftChange: (String) -> Unit,
    onSave: () -> Unit,
    onCreateFile: (String) -> Unit,
    onDeleteFile: () -> Unit,
    onValidate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    var showNewFileDialog by remember { mutableStateOf(false) }
    var newFileName by remember { mutableStateOf("") }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 720.dp),
    ) {
        val hPadding = if (maxWidth < 360.dp) 10.dp else 16.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = hPadding),
        ) {
        // Header row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("editor_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = InkPrimary,
                )
            }

            Box(modifier = Modifier.size(34.dp)) {
                PastelFolderIcon(palette = folder.palette)
            }
            Spacer(Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${folder.displayName}/",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = InkPrimary,
                )
                Text(
                    text = folder.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary,
                )
            }

            IconButton(
                onClick = { showNewFileDialog = true },
                modifier = Modifier.testTag("editor_new_file_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.new_file),
                    tint = InkPrimary,
                )
            }
        }

        // File selector chips strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            files.forEach { file ->
                val isSelected = selectedFile?.relativePath == file.relativePath
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .border(
                            width = 1.dp,
                            color = if (isSelected) ObsidianBlack else SurfaceBorder,
                            shape = RoundedCornerShape(14.dp),
                        )
                        .clickable { onSelectFile(file) }
                        .testTag("editor_file_chip_${file.name}"),
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSelected) ObsidianBlack else SurfaceWhite,
                ) {
                    Text(
                        text = file.name,
                        fontFamily = JetBrainsMono,
                        fontSize = 12.sp,
                        color = if (isSelected) SurfaceWhite else InkPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        if (selectedFile == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Esta carpeta está vacía.",
                        style = MaterialTheme.typography.titleMedium,
                        color = InkSecondary,
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { showNewFileDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = ObsidianBlack),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.new_file))
                    }
                }
            }
        } else {
            // Editable code / text container
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .border(1.dp, SurfaceBorder, RoundedCornerShape(20.dp)),
                shape = RoundedCornerShape(20.dp),
                color = SurfaceWhite,
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Subtle file meta bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SurfaceSoft.copy(alpha = 0.7f))
                            .padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "python/${selectedFile.relativePath}",
                            fontFamily = JetBrainsMono,
                            fontSize = 11.sp,
                            color = InkSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onDeleteFile,
                            modifier = Modifier.testTag("editor_delete_file_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Eliminar archivo",
                                tint = InkTertiary,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }

                    BasicTextField(
                        value = editorDraft,
                        onValueChange = onDraftChange,
                        textStyle = TextStyle(
                            fontFamily = JetBrainsMono,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            color = InkPrimary,
                        ),
                        cursorBrush = SolidColor(ObsidianBlack),
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp)
                            .testTag("editor_code_field"),
                    )
                }
            }

            // Validation or Save status feedback
            val statusMessage = validationOutput ?: when (saveState) {
                is EditorSaveState.Saved -> "Guardado: ${saveState.fileName}"
                is EditorSaveState.Error -> saveState.message
                EditorSaveState.Saving -> "Guardando…"
                EditorSaveState.Idle -> null
            }

            if (statusMessage != null) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (statusMessage.startsWith("Aviso") || saveState is EditorSaveState.Error) {
                                FolderPeachTint
                            } else {
                                FolderGreenTint
                            }
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = InkPrimary,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Bottom action row: Probar + Guardar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onValidate,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .height(50.dp)
                        .testTag("editor_validate_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.run_test), maxLines = 1)
                }

                Button(
                    onClick = onSave,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ObsidianBlack,
                        contentColor = SurfaceWhite,
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("editor_save_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Save,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.save_file), maxLines = 1)
                }
            }
        }
        }
    }

    if (showNewFileDialog) {
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            containerColor = SurfaceWhite,
            title = { Text("Nuevo archivo en ${folder.displayName}/") },
            text = {
                OutlinedTextField(
                    value = newFileName,
                    onValueChange = { newFileName = it },
                    singleLine = true,
                    placeholder = { Text("mi_herramienta.py") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_file_name_input"),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newFileName.isNotBlank()) {
                            onCreateFile(newFileName)
                            newFileName = ""
                            showNewFileDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ObsidianBlack),
                ) {
                    Text("Crear")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) {
                    Text("Cancelar")
                }
            },
        )
    }
}
