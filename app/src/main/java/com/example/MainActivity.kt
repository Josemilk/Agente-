package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.appcheck.configureAppCheck
import com.example.data.NavTab
import com.example.ui.AgentViewModel
import com.example.ui.components.LiquidBottomNavBar
import com.example.ui.screens.ApkCompilerSheet
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.FolderEditorScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ModelSettingsSheet
import com.example.ui.screens.OjitoScreen
import com.example.ui.screens.SystemPermissionsSheet
import com.example.ui.theme.AgenteTheme
import com.example.ui.theme.CanvasWhite
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.SurfaceWhite

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)
        PuentePython.iniciar(this)

        enableEdgeToEdge()

        setContent {
            AgenteTheme {
                AgenteApp()
            }
        }
    }
}

@Composable
private fun AgenteApp(vm: AgentViewModel = viewModel()) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val logs by vm.activityLogs.collectAsStateWithLifecycle()

    var newFolderName by remember { mutableStateOf("") }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.refreshPermissions()
    }

    val canNavigateBack = state.showApkCompilerSheet ||
        state.showPermissionsSheet ||
        state.showModelSheet ||
        state.showNewFolderDialog ||
        state.selectedFolder != null ||
        state.tabBackStack.isNotEmpty() ||
        state.activeTab != NavTab.HOME

    BackHandler(enabled = canNavigateBack) {
        vm.navigateBack()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CanvasWhite)
            .statusBarsPadding()
            .displayCutoutPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val openFolder = state.selectedFolder
        if (openFolder != null) {
            FolderEditorScreen(
                folder = openFolder,
                files = state.folderFiles,
                selectedFile = state.selectedFile,
                editorDraft = state.editorDraft,
                saveState = state.saveState,
                validationOutput = state.validationOutput,
                onBack = vm::closeFolder,
                onSelectFile = vm::selectFile,
                onDraftChange = vm::updateEditorDraft,
                onSave = vm::saveCurrentFile,
                onCreateFile = vm::createNewFile,
                onDeleteFile = vm::deleteCurrentFile,
                onValidate = vm::validateCurrentPythonFile,
            )
        } else {
            AnimatedContent(
                targetState = state.activeTab,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "tabTransition",
            ) { tab ->
                when (tab) {
                    NavTab.HOME -> HomeScreen(
                        folders = state.folders,
                        liveHeadline = state.liveHeadline,
                        liveLevel = state.liveLevel,
                        isBusy = state.isBusy,
                        recentLogs = logs,
                        onFolderClick = vm::openFolder,
                        onLiveCardClick = { vm.selectTab(NavTab.OJITO) },
                        onOpenModelSettings = { vm.setShowModelSheet(true) },
                        onOpenSystemPermissions = { vm.setShowPermissionsSheet(true) },
                        onOpenApkCompiler = { vm.setShowApkCompilerSheet(true) },
                        onNewFolder = { vm.setShowNewFolderDialog(true) },
                        onClearChat = vm::clearChat,
                        onClearLogs = vm::clearLogs,
                    )

                    NavTab.CHAT -> ChatScreen(
                        messages = messages,
                        streamingReply = state.streamingReply,
                        isBusy = state.isBusy,
                        chatInput = state.chatInput,
                        attachmentName = state.attachmentName,
                        liveHeadline = state.liveHeadline,
                        liveLevel = state.liveLevel,
                        recentLogs = logs,
                        onInputChange = vm::updateChatInput,
                        onSend = { vm.sendMessage() },
                        onQuickPrompt = { vm.sendMessage(it) },
                        onAttachDocument = vm::attachDocument,
                        onClearAttachment = vm::clearAttachment,
                        onApprove = vm::approveAction,
                        onReject = vm::rejectAction,
                        onShareImage = vm::shareGeneratedImage,
                        onOpenWorkshopFolder = {
                            state.folders.firstOrNull { it.id == "taller" }?.let(vm::openFolder)
                        },
                        onLiveCardClick = { vm.selectTab(NavTab.OJITO) },
                        onOpenModelSettings = { vm.setShowModelSheet(true) },
                        onOpenSystemPermissions = { vm.setShowPermissionsSheet(true) },
                        onOpenApkCompiler = { vm.setShowApkCompilerSheet(true) },
                        onNewFolder = { vm.setShowNewFolderDialog(true) },
                        onClearChat = vm::clearChat,
                        onClearLogs = vm::clearLogs,
                    )

                    NavTab.OJITO -> OjitoScreen(
                        liveStage = state.liveStage,
                        liveHeadline = state.liveHeadline,
                        liveLevel = state.liveLevel,
                        isBusy = state.isBusy,
                        logs = logs,
                        memoryMessages = messages,
                        activeEngineLabel = if (state.localConfig.engine == "local_gguf") {
                            "Local activo · llama.cpp · ${state.localConfig.targetModel}"
                        } else {
                            "API activa · Gemini · ${state.installedModels.size} .gguf en dispositivo"
                        },
                        onOpenModelSettings = { vm.setShowModelSheet(true) },
                        onOpenSystemPermissions = { vm.setShowPermissionsSheet(true) },
                        onOpenApkCompiler = { vm.setShowApkCompilerSheet(true) },
                        onNewFolder = { vm.setShowNewFolderDialog(true) },
                        onClearChat = vm::clearChat,
                        onClearLogs = vm::clearLogs,
                    )
                }
            }

            LiquidBottomNavBar(
                activeTab = state.activeTab,
                onSelectTab = vm::selectTab,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    if (state.showModelSheet) {
        val downloadState by vm.downloadState.collectAsStateWithLifecycle()
        val personalLearning by vm.personalLearning.collectAsStateWithLifecycle()
        val trainingJobs by vm.personalTrainingJobs.collectAsStateWithLifecycle()
        val personalAdapters by vm.personalAdapters.collectAsStateWithLifecycle()
        val trainerSettings by vm.trainerSettings.collectAsStateWithLifecycle()
        ModelSettingsSheet(
            localConfig = state.localConfig,
            installedModels = state.installedModels,
            personalLearning = personalLearning,
            trainingJobs = trainingJobs,
            personalAdapters = personalAdapters,
            trainerSettings = trainerSettings,
            downloadState = downloadState,
            hfToken = state.hfToken,
            onDismiss = { vm.setShowModelSheet(false) },
            onSwitchToApi = vm::switchToApiEngine,
            onSelectImageEngine = vm::selectImageEngine,
            onSaveHfToken = vm::saveHfToken,
            onDownloadPreset = vm::downloadPresetModel,
            onDownloadModel = vm::downloadGgufModel,
            onCancelDownload = vm::cancelModelDownload,
            onActivateInstalled = vm::activateInstalledModel,
            onDeleteInstalled = vm::deleteInstalledModel,
            onPickGguf = vm::attachLocalGguf,
            onOpenLocalFolder = {
                state.folders.firstOrNull { it.id == "modelo_local" }?.let(vm::openFolder)
            },
            onSavePersonalLearning = vm::savePersonalLearning,
            onDeletePersonalLearning = vm::deletePersonalLearning,
            onSaveTrainerSettings = vm::savePersonalTrainerSettings,
        )
    }

    if (state.showPermissionsSheet) {
        SystemPermissionsSheet(
            snapshot = state.permissionSnapshot,
            onDismiss = { vm.setShowPermissionsSheet(false) },
            onRefresh = vm::refreshPermissions,
            onOpenAccessibility = { vm.ecosystem.openAccessibilitySettings() },
            onOpenNotifications = { vm.ecosystem.openNotificationListenerSettings() },
            onOpenUnknownSources = { vm.ecosystem.openUnknownAppSourcesSettings() },
            onPickApkToInstall = { uri ->
                vm.setShowPermissionsSheet(false)
                vm.installApkFromUri(uri)
            },
        )
    }

    if (state.showApkCompilerSheet) {
        ApkCompilerSheet(
            config = state.compilerConfig,
            projectSlugs = state.generatedProjects,
            onDismiss = { vm.setShowApkCompilerSheet(false) },
            onSaveConfig = vm::saveCompilerConfig,
            onShareProjectZip = vm::shareProjectZip,
            onCompileProjectOnGitHub = vm::compileProjectOnGitHub,
            onDownloadAndInstallApkUrl = vm::downloadAndInstallApkUrl,
        )
    }

    if (state.showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { vm.setShowNewFolderDialog(false) },
            containerColor = SurfaceWhite,
            title = { Text("Nueva carpeta") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    singleLine = true,
                    placeholder = { Text("proyectos") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newFolderName.isNotBlank()) {
                            vm.createNewFolder(newFolderName)
                            newFolderName = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ObsidianBlack),
                ) {
                    Text("Crear")
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.setShowNewFolderDialog(false) }) {
                    Text("Cancelar")
                }
            },
        )
    }
}
