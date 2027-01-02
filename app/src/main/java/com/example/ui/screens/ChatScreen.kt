package com.example.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.ApprovalKind
import com.example.data.ApprovalStatus
import com.example.data.ChatMessage
import com.example.data.LiveActivityEvent
import com.example.data.LiveStatusLevel
import com.example.data.MessageSender
import com.example.data.ToolApprovalData
import com.example.ui.components.LiveActivityCard
import com.example.ui.theme.FolderGreenTint
import com.example.ui.theme.FolderPeachTab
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
import java.util.Locale

@Composable
fun ChatScreen(
    messages: List<ChatMessage>,
    streamingReply: String,
    isBusy: Boolean,
    chatInput: String,
    attachmentName: String?,
    liveHeadline: String,
    liveLevel: LiveStatusLevel,
    recentLogs: List<LiveActivityEvent>,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onQuickPrompt: (String) -> Unit,
    onAttachDocument: (android.net.Uri) -> Unit,
    onClearAttachment: () -> Unit,
    onSaveImageToGallery: (String) -> Unit = {},
    onApprove: (Long, ToolApprovalData) -> Unit,
    onReject: (Long, ToolApprovalData) -> Unit,
    onShareImage: (String) -> Unit = {},
    onOpenWorkshopFolder: () -> Unit,
    onLiveCardClick: () -> Unit,
    onOpenModelSettings: () -> Unit,
    onOpenSystemPermissions: () -> Unit = {},
    onOpenApkCompiler: () -> Unit = {},
    onNewFolder: () -> Unit,
    onClearChat: () -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()

    val docPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onAttachDocument(uri)
    }

    // Zero-permission speech-to-text intent
    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) {
                onInputChange(if (chatInput.isBlank()) spoken else "$chatInput $spoken")
            }
        }
    }

    LaunchedEffect(messages.size, streamingReply.length) {
        val total = messages.size + if (streamingReply.isNotEmpty()) 1 else 0
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

    val density = androidx.compose.ui.platform.LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 640.dp),
    ) {
        val isCompactWidth = maxWidth < 360.dp
        val isShortHeight = maxHeight < 640.dp
        val hPadding = if (isCompactWidth) 12.dp else 18.dp
        val bottomClearance = if (isImeVisible) 10.dp else 104.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = hPadding),
        ) {
            Spacer(Modifier.height(if (isShortHeight) 6.dp else 10.dp))

            LiveActivityCard(
                headline = liveHeadline,
                level = liveLevel,
                isBusy = isBusy,
                expanded = false,
                recentLogs = recentLogs,
                onCardClick = onLiveCardClick,
                onOpenModelSettings = onOpenModelSettings,
                onOpenSystemPermissions = onOpenSystemPermissions,
                onOpenApkCompiler = onOpenApkCompiler,
                onNewFolder = onNewFolder,
                onClearChat = onClearChat,
                onClearLogs = onClearLogs,
            )

            Spacer(Modifier.height(8.dp))

            // Clean open canvas when empty (no preloaded questions or chips)
            if (messages.isEmpty() && streamingReply.isEmpty() && !isBusy) {
                Spacer(modifier = Modifier.weight(1f))
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                items(messages, key = { it.id }) { msg ->
                    ChatBubble(
                        message = msg,
                        onApprove = onApprove,
                        onReject = onReject,
                        onShareImage = onShareImage,
                        onSaveImageToGallery = onSaveImageToGallery,
                        onOpenWorkshopFolder = onOpenWorkshopFolder,
                    )
                }
                if (streamingReply.isNotEmpty()) {
                    item(key = "streaming_bubble") {
                        ChatBubble(
                            message = ChatMessage(
                                id = -1L,
                                sender = MessageSender.AGENT,
                                text = streamingReply,
                                timestampMs = System.currentTimeMillis(),
                                isStreaming = true,
                            ),
                            onApprove = onApprove,
                            onReject = onReject,
                            onShareImage = onShareImage,
                            onSaveImageToGallery = onSaveImageToGallery,
                            onOpenWorkshopFolder = onOpenWorkshopFolder,
                        )
                    }
                } else if (isBusy) {
                    item(key = "busy_indicator") {
                        Row(
                            modifier = Modifier.padding(start = 6.dp, top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = ObsidianBlack,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = if (liveHeadline.startsWith("Generando") || liveHeadline.startsWith("Descargando")) {
                                    "$liveHeadline (puede tardar unos segundos)"
                                } else {
                                    "Pensando…"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary,
                            )
                        }
                    }
                }
            }
        }

        // Attachment preview chip
        AnimatedVisibility(visible = attachmentName != null) {
            Row(
                modifier = Modifier
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(SurfaceSoft)
                    .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.AttachFile,
                    contentDescription = null,
                    tint = InkSecondary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = attachmentName.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = InkPrimary,
                    maxLines = 1,
                )
                IconButton(onClick = onClearAttachment) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Quitar adjunto",
                        tint = InkSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        // Floating pill composer with bold obsidian accent so it stands out cleanly on white
        val pillShape = RoundedCornerShape(28.dp)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = 10.dp,
                    shape = pillShape,
                    ambientColor = Color.Black.copy(alpha = 0.09f),
                    spotColor = Color.Black.copy(alpha = 0.14f),
                )
                .border(2.dp, ObsidianBlack, pillShape),
            shape = pillShape,
            color = SurfaceWhite,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (chatInput.isEmpty()) {
                        Text(
                            text = stringResource(R.string.chat_placeholder),
                            style = MaterialTheme.typography.bodyLarge,
                            color = InkSecondary,
                        )
                    }
                    BasicTextField(
                        value = chatInput,
                        onValueChange = onInputChange,
                        singleLine = false,
                        maxLines = 4,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = InkPrimary),
                        cursorBrush = SolidColor(ObsidianBlack),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { onSend() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp)
                            .testTag("chat_input_field"),
                    )
                }

                IconButton(
                    onClick = { docPicker.launch(arrayOf("text/*", "application/json", "*/*")) },
                    modifier = Modifier.testTag("chat_attach_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AttachFile,
                        contentDescription = stringResource(R.string.attach_file),
                        tint = InkPrimary,
                        modifier = Modifier.size(21.dp),
                    )
                }

                if (chatInput.isBlank()) {
                    IconButton(
                        onClick = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(
                                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                                )
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale("es", "ES"))
                                putExtra(RecognizerIntent.EXTRA_PROMPT, "Habla con tu Agente…")
                            }
                            runCatching { voiceLauncher.launch(intent) }
                        },
                        modifier = Modifier.testTag("chat_mic_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = stringResource(R.string.voice_input),
                            tint = InkPrimary,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                } else {
                    IconButton(
                        onClick = onSend,
                        enabled = !isBusy,
                        modifier = Modifier.testTag("chat_send_button"),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .background(ObsidianBlack, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.send_message),
                                tint = SurfaceWhite,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }

            // Leave adaptive breathing room above either the liquid bottom bar or soft keyboard
            Spacer(Modifier.height(bottomClearance))
        }
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessage,
    onApprove: (Long, ToolApprovalData) -> Unit,
    onReject: (Long, ToolApprovalData) -> Unit,
    onShareImage: (String) -> Unit,
    onSaveImageToGallery: (String) -> Unit = {},
    onOpenWorkshopFolder: () -> Unit,
) {
    val isUser = message.sender == MessageSender.USER
    var showCode by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        val bubbleShape = RoundedCornerShape(
            topStart = 20.dp,
            topEnd = 20.dp,
            bottomStart = if (isUser) 20.dp else 6.dp,
            bottomEnd = if (isUser) 6.dp else 20.dp,
        )

        Surface(
            shape = bubbleShape,
            color = if (isUser) ObsidianBlack else SurfaceWhite,
            modifier = Modifier
                .widthIn(max = 310.dp)
                .then(
                    if (!isUser) Modifier.border(1.dp, SurfaceBorder, bubbleShape) else Modifier
                ),
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
                if (message.attachmentName != null) {
                    Text(
                        text = "📎 ${message.attachmentName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isUser) Color.White.copy(alpha = 0.78f) else InkSecondary,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                if (message.toolBadge != null && !isUser) {
                    Text(
                        text = message.toolBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = InkSecondary,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                val formattedText = remember(message.text) { formatChatText(message.text) }
                SelectionContainer {
                    Text(
                        text = formattedText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isUser) SurfaceWhite else InkPrimary,
                    )
                }

                val imgPath = message.imagePath
                if (!imgPath.isNullOrBlank()) {
                    val decodedBitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(
                        initialValue = null,
                        key1 = imgPath,
                    ) {
                        value = withContext(Dispatchers.IO) {
                            runCatching { BitmapFactory.decodeFile(imgPath)?.asImageBitmap() }.getOrNull()
                        }
                    }
                    if (decodedBitmap != null) {
                        Spacer(Modifier.height(10.dp))
                        var scale by remember { mutableStateOf(1f) }
                        var offsetX by remember { mutableStateOf(0f) }
                        var offsetY by remember { mutableStateOf(0f) }
                        Image(
                            bitmap = decodedBitmap!!,
                            contentDescription = "Imagen generada por el agente · pellizca para zoom",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 420.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, SurfaceBorder, RoundedCornerShape(14.dp))
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offsetX,
                                    translationY = offsetY,
                                )
                                .pointerInput(Unit) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        scale = (scale * zoom).coerceIn(1f, 5f)
                                        if (scale > 1f) {
                                            offsetX += pan.x
                                            offsetY += pan.y
                                        } else {
                                            offsetX = 0f
                                            offsetY = 0f
                                        }
                                    }
                                },
                        )
                        Text(
                            text = "Pellizca para zoom · arrastra para mover",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                        )
                        TextButton(onClick = { onSaveImageToGallery(imgPath) }) {
                            Text("Descargar a galería", color = InkPrimary)
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { onShareImage(imgPath) },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("share_generated_image_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = "Compartir o guardar imagen",
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Guardar / Compartir")
                        }
                    }
                }

                val approval = message.approval
                if (approval != null) {
                    Spacer(Modifier.height(10.dp))

                    if (approval.validationNote != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (approval.validationNote.contains("verificada", ignoreCase = true)) {
                                        FolderGreenTint
                                    } else {
                                        FolderPeachTint
                                    }
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = approval.validationNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = InkPrimary,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                    }

                    if (!approval.generatedCode.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = { showCode = !showCode },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Code,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (showCode) "Ocultar código" else "Ver código")
                        }
                        AnimatedVisibility(visible = showCode) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(ObsidianBlack)
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp),
                            ) {
                                Text(
                                    text = approval.generatedCode,
                                    fontFamily = JetBrainsMono,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                    color = SurfaceWhite,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }

                    when (approval.status) {
                        ApprovalStatus.PENDING -> {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Button(
                                    onClick = { onApprove(message.id, approval) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ObsidianBlack,
                                        contentColor = SurfaceWhite,
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("approve_tool_button"),
                                ) {
                                    Icon(
                                        imageVector = when (approval.kind) {
                                            ApprovalKind.CREATE_TOOL -> Icons.Rounded.PlayArrow
                                            ApprovalKind.PROMOTE_SKILL -> Icons.Rounded.Check
                                            ApprovalKind.DOWNLOAD_MODEL -> Icons.Rounded.PlayArrow
                                            ApprovalKind.EDIT_SECURITY_FILTER -> Icons.Rounded.Check
                                            ApprovalKind.MANAGE_APP -> Icons.Rounded.Check
                                            ApprovalKind.RUN_TASK -> Icons.Rounded.PlayArrow
                                            ApprovalKind.SYSTEM_CONTROL -> Icons.Rounded.Check
                                            ApprovalKind.BUILD_ANDROID_APP -> Icons.Rounded.Code
                                            ApprovalKind.INSTALL_APK_URL -> Icons.Rounded.PlayArrow
                                            ApprovalKind.GENERATE_IMAGE -> Icons.Rounded.Image
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = when (approval.kind) {
                                            ApprovalKind.CREATE_TOOL -> "Sí, crear"
                                            ApprovalKind.PROMOTE_SKILL -> "A habilidades/"
                                            ApprovalKind.DOWNLOAD_MODEL -> "Sí, descargar"
                                            ApprovalKind.EDIT_SECURITY_FILTER -> "Sí, aplicar"
                                            ApprovalKind.MANAGE_APP -> "Sí, autorizar"
                                            ApprovalKind.RUN_TASK -> "Sí, ejecutar"
                                            ApprovalKind.SYSTEM_CONTROL -> "Sí, autorizar"
                                            ApprovalKind.BUILD_ANDROID_APP -> "Sí, crear app"
                                            ApprovalKind.INSTALL_APK_URL -> "Sí, instalar APK"
                                            ApprovalKind.GENERATE_IMAGE -> when {
                                                approval.modelDownloadUrl?.startsWith("WEB|") == true -> "Sí, buscar en web"
                                                approval.modelDownloadUrl?.startsWith("URL|") == true -> "Sí, descargar"
                                                else -> "Sí, generar"
                                            }
                                        },
                                        maxLines = 1,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onReject(message.id, approval) },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.testTag("reject_tool_button"),
                                ) {
                                    Text(stringResource(R.string.reject))
                                }
                            }
                            if (approval.kind == ApprovalKind.PROMOTE_SKILL) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Abrir en taller/",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = FolderPeachTab,
                                    modifier = Modifier
                                        .clickable(onClick = onOpenWorkshopFolder)
                                        .padding(vertical = 4.dp),
                                )
                            }
                        }

                        ApprovalStatus.APPROVED -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = LiveGreen,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Aprobado",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = InkSecondary,
                                )
                            }
                        }

                        ApprovalStatus.REJECTED -> {
                            Text(
                                text = "Cancelado",
                                style = MaterialTheme.typography.labelLarge,
                                color = InkTertiary,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatChatText(raw: String): AnnotatedString {
    val normalized = raw
        .replace(Regex("(?m)^\\s*[\\-*]\\s+"), "• ")
        .replace(Regex("(?m)^\\s{0,3}#{1,4}\\s+"), "")
    val tokenRegex = Regex("\\*\\*(.+?)\\*\\*|`([^`]+)`")
    return buildAnnotatedString {
        var cursor = 0
        for (match in tokenRegex.findAll(normalized)) {
            if (match.range.first > cursor) {
                append(normalized.substring(cursor, match.range.first))
            }
            val boldContent = match.groups[1]?.value
            val codeContent = match.groups[2]?.value
            when {
                boldContent != null -> {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                        append(boldContent)
                    }
                }
                codeContent != null -> {
                    withStyle(SpanStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Medium)) {
                        append(codeContent)
                    }
                }
            }
            cursor = match.range.last + 1
        }
        if (cursor < normalized.length) {
            append(normalized.substring(cursor))
        }
    }
}
