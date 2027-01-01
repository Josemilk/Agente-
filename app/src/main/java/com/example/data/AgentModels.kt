package com.example.data

import androidx.compose.ui.graphics.Color
import com.example.ui.theme.FolderBlueBody
import com.example.ui.theme.FolderBlueTab
import com.example.ui.theme.FolderBlueTint
import com.example.ui.theme.FolderGreenBody
import com.example.ui.theme.FolderGreenTab
import com.example.ui.theme.FolderGreenTint
import com.example.ui.theme.FolderPeachBody
import com.example.ui.theme.FolderPeachTab
import com.example.ui.theme.FolderPeachTint
import com.example.ui.theme.FolderPinkBody
import com.example.ui.theme.FolderPinkTab
import com.example.ui.theme.FolderPinkTint
import com.example.ui.theme.FolderPurpleBody
import com.example.ui.theme.FolderPurpleTab
import com.example.ui.theme.FolderPurpleTint
import com.example.ui.theme.FolderYellowBody
import com.example.ui.theme.FolderYellowTab
import com.example.ui.theme.FolderYellowTint

enum class NavTab { HOME, CHAT, OJITO }

enum class FolderPalette(
    val tabColor: Color,
    val bodyColor: Color,
    val tintColor: Color,
) {
    BLUE(FolderBlueTab, FolderBlueBody, FolderBlueTint),
    PEACH(FolderPeachTab, FolderPeachBody, FolderPeachTint),
    GREEN(FolderGreenTab, FolderGreenBody, FolderGreenTint),
    PURPLE(FolderPurpleTab, FolderPurpleBody, FolderPurpleTint),
    YELLOW(FolderYellowTab, FolderYellowBody, FolderYellowTint),
    PINK(FolderPinkTab, FolderPinkBody, FolderPinkTint),
}

data class AgentFolder(
    val id: String,
    val displayName: String,
    val relativePath: String,
    val subtitle: String,
    val palette: FolderPalette,
    val fileCount: Int = 0,
    val hasBadge: Boolean = false,
    val focusFileName: String? = null,
)

data class WorkspaceFile(
    val name: String,
    val relativePath: String,
    val content: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
)

enum class LiveStatusLevel { IDLE, THINKING, WEB, WORKSHOP, OK, ERROR }

enum class PipelineStage(val label: String) {
    IDLE("activo"),
    PLANIFICADOR("planificador"),
    HERRAMIENTAS("herramientas"),
    TALLER("taller"),
    PROBADOR("probador"),
    APROBACION("aprobacion"),
    HABILIDADES("habilidades"),
}

data class LiveActivityEvent(
    val id: Long,
    val stage: PipelineStage,
    val message: String,
    val level: LiveStatusLevel,
    val timestampMs: Long,
)

enum class MessageSender { USER, AGENT }

enum class ApprovalKind {
    CREATE_TOOL,
    PROMOTE_SKILL,
    DOWNLOAD_MODEL,
    EDIT_SECURITY_FILTER,
    MANAGE_APP,
    RUN_TASK,
    SYSTEM_CONTROL,
    BUILD_ANDROID_APP,
    INSTALL_APK_URL,
    GENERATE_IMAGE,
}

enum class ApprovalStatus { PENDING, APPROVED, REJECTED }

data class ToolApprovalData(
    val toolName: String,
    val description: String,
    val originalPrompt: String,
    val kind: ApprovalKind,
    val status: ApprovalStatus = ApprovalStatus.PENDING,
    val generatedCode: String? = null,
    val validationNote: String? = null,
    val modelDownloadUrl: String? = null,
)

data class ChatMessage(
    val id: Long,
    val sender: MessageSender,
    val text: String,
    val timestampMs: Long,
    val toolBadge: String? = null,
    val attachmentName: String? = null,
    val approval: ToolApprovalData? = null,
    val imagePath: String? = null,
    val isStreaming: Boolean = false,
)

data class LocalModelConfig(
    val engine: String = "api_gemini",
    val localRuntime: String = "llama.cpp",
    val targetModel: String = "Qwen3.6-GGUF",
    val quantization: String = "Q4_K_M",
    val contextLength: Int = 4096,
    val threads: Int = 4,
    val ggufFileUri: String = "",
    val status: String = "Pendiente de archivo .gguf (modo API activo)",
    val imageEngine: String = "gemini_imagen",
)

sealed interface EditorSaveState {
    data object Idle : EditorSaveState
    data object Saving : EditorSaveState
    data class Saved(val fileName: String) : EditorSaveState
    data class Error(val message: String) : EditorSaveState
}

fun defaultFolders(): List<AgentFolder> = listOf(
    AgentFolder(
        id = "agente_md",
        displayName = "agente.md",
        relativePath = "",
        subtitle = "Requisitos y funciones en vivo",
        palette = FolderPalette.PURPLE,
        focusFileName = "agente.md",
    ),
    AgentFolder(
        id = "herramientas",
        displayName = "herramientas",
        relativePath = "herramientas",
        subtitle = "Lo que ya sabe hacer",
        palette = FolderPalette.BLUE,
    ),
    AgentFolder(
        id = "taller",
        displayName = "taller",
        relativePath = "taller",
        subtitle = "Donde crea y prueba",
        palette = FolderPalette.PEACH,
    ),
    AgentFolder(
        id = "habilidades",
        displayName = "habilidades",
        relativePath = "habilidades",
        subtitle = "Aprendidas para siempre",
        palette = FolderPalette.GREEN,
    ),
    AgentFolder(
        id = "agente",
        displayName = "núcleo py",
        relativePath = "",
        subtitle = "agente.py, cerebro.py, memoria.py",
        palette = FolderPalette.BLUE,
    ),
    AgentFolder(
        id = "datos",
        displayName = "datos",
        relativePath = "datos",
        subtitle = "memoria.db e historial.json",
        palette = FolderPalette.YELLOW,
    ),
    AgentFolder(
        id = "modelo_local",
        displayName = "modelo_local",
        relativePath = "modelo_local",
        subtitle = "llama.cpp / Qwen 3.6 GGUF",
        palette = FolderPalette.PINK,
    ),
)
