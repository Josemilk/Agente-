package com.example.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.bridge.AgentBridge
import com.example.bridge.AgentTools
import com.example.bridge.AiBrain
import com.example.bridge.BabyBrainEngine
import com.example.bridge.ImageGenerationService
import com.example.bridge.VideoGenerationService
import com.example.bridge.AndroidProjectBuilder
import com.example.bridge.ApkCloudCompiler
import com.example.bridge.CloudCompilerConfig
import com.example.bridge.DeviceAppManager
import com.example.bridge.DeviceEcosystemController
import com.example.bridge.InstalledModelFile
import com.example.bridge.LocalModelEngine
import com.example.bridge.ModelDownloadState
import com.example.bridge.ModelDownloader
import com.example.bridge.PersonalBrainTrainer
import com.example.bridge.PersonalTrainerSettings
import com.example.bridge.SystemPermissionSnapshot
import com.example.bridge.formatBytes
import com.example.data.AgentDatabase
import com.example.data.AgentFolder
import com.example.data.ApprovalKind
import com.example.data.ChatMessage
import com.example.data.EditorSaveState
import com.example.data.LiveActivityEvent
import com.example.data.LiveStatusLevel
import com.example.data.LocalModelConfig
import com.example.data.MessageEntity
import com.example.data.PersonalLearningEntity
import com.example.data.PersonalMemoryEntity
import com.example.data.BrainTrainingJobEntity
import com.example.data.PersonalAdapterEntity
import com.example.data.MessageSender
import com.example.data.NavTab
import com.example.data.PipelineStage
import com.example.data.ToolApprovalData
import com.example.data.WorkspaceFile
import com.example.data.WorkspaceRepository
import com.example.data.toModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AgenteUiState(
    val activeTab: NavTab = NavTab.HOME,
    val tabBackStack: List<NavTab> = emptyList(),
    val folderOriginTab: NavTab = NavTab.HOME,
    val folders: List<AgentFolder> = emptyList(),
    val selectedFolder: AgentFolder? = null,
    val folderFiles: List<WorkspaceFile> = emptyList(),
    val selectedFile: WorkspaceFile? = null,
    val editorDraft: String = "",
    val saveState: EditorSaveState = EditorSaveState.Idle,
    val validationOutput: String? = null,
    val liveStage: PipelineStage = PipelineStage.IDLE,
    val liveHeadline: String = "activo",
    val liveLevel: LiveStatusLevel = LiveStatusLevel.OK,
    val isBusy: Boolean = false,
    val streamingReply: String = "",
    val chatInput: String = "",
    val attachmentName: String? = null,
    val attachmentContent: String? = null,
    val localConfig: LocalModelConfig = LocalModelConfig(),
    val showModelSheet: Boolean = false,
    val showPermissionsSheet: Boolean = false,
    val showApkCompilerSheet: Boolean = false,
    val compilerConfig: CloudCompilerConfig = CloudCompilerConfig(),
    val generatedProjects: List<String> = emptyList(),
    val showNewFolderDialog: Boolean = false,
    val hasNewSkillHighlight: Boolean = false,
    val installedModels: List<InstalledModelFile> = emptyList(),
    val permissionSnapshot: SystemPermissionSnapshot = SystemPermissionSnapshot(
        accessibilityEnabled = false,
        notificationListenerEnabled = false,
        canInstallApks = false,
        readSmsGranted = false,
        sendSmsGranted = false,
        readCallLogGranted = false,
        readPhoneStateGranted = false,
    ),
)

class AgentViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AgentDatabase.getInstance(application)
    private val dao = db.agentDao()
    private val workspace = WorkspaceRepository(application)
    private val tools = AgentTools()
    private val brain = AiBrain()
    private val localEngine = LocalModelEngine(workspace)
    private val babyBrain = BabyBrainEngine(application)
    private val imageGen = ImageGenerationService(application)
    private val videoGen = VideoGenerationService(application, imageGen)
    private val downloader = ModelDownloader(application)
    private val personalBrainTrainer = PersonalBrainTrainer(application)
    private val personalBrainDir = application.filesDir.resolve("personal_brain")
    private val appManager = DeviceAppManager(application)
    val ecosystem = DeviceEcosystemController(application)
    private val projectBuilder = AndroidProjectBuilder(application, workspace, brain)
    private val cloudCompiler = ApkCloudCompiler(application)
    private val bridge = AgentBridge(
        dao, workspace, tools, brain, localEngine, babyBrain, downloader, appManager, ecosystem, projectBuilder, cloudCompiler, personalBrainTrainer, imageGen, videoGen
    )

    val downloadState: StateFlow<ModelDownloadState> = downloader.state

    private val _uiState = MutableStateFlow(AgenteUiState())
    val uiState: StateFlow<AgenteUiState> = _uiState.asStateFlow()

    val messages: StateFlow<List<ChatMessage>> = dao.observeMessages()
        .map { list -> list.map { it.toModel() } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val activityLogs: StateFlow<List<LiveActivityEvent>> = dao.observeLogs()
        .map { list -> list.map { it.toModel() } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val personalLearning: StateFlow<List<PersonalLearningEntity>> = dao.observePersonalLearning()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val personalTrainingJobs: StateFlow<List<BrainTrainingJobEntity>> = dao.observeBrainTrainingJobs()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val personalAdapters: StateFlow<List<PersonalAdapterEntity>> = dao.observePersonalAdapters()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _trainerSettings = MutableStateFlow(personalBrainTrainer.settings())
    val trainerSettings: StateFlow<PersonalTrainerSettings> = _trainerSettings.asStateFlow()

    fun savePersonalTrainerSettings(endpoint: String, baseModelId: String, token: String): Unit {
        val result = runCatching { personalBrainTrainer.saveSettings(endpoint, baseModelId, token) }
        if (result.isSuccess) {
            _trainerSettings.value = personalBrainTrainer.settings()
            viewModelScope.launch {
                bridge.emitActivity(PipelineStage.HABILIDADES, "Configuración del entrenador LoRA guardada", LiveStatusLevel.OK)
            }
        } else {
            val message = result.exceptionOrNull()?.localizedMessage ?: "No se pudo guardar la configuración LoRA."
            viewModelScope.launch {
                bridge.emitActivity(PipelineStage.HABILIDADES, message, LiveStatusLevel.ERROR)
                _uiState.update { it.copy(liveHeadline = message, liveLevel = LiveStatusLevel.ERROR) }
            }
        }
    }

    fun savePersonalLearning(category: String, userInput: String, expectedResponse: String) {
        val cleanCategory = category.trim().ifBlank { "General" }.take(80)
        val cleanInput = userInput.trim().take(4000)
        val cleanResponse = expectedResponse.trim().take(4000)
        if (cleanInput.isBlank() || cleanResponse.isBlank()) return
        viewModelScope.launch {
            dao.insertPersonalLearning(
                PersonalLearningEntity(
                    category = cleanCategory,
                    input = cleanInput,
                    expectedResponse = cleanResponse,
                    createdAtMs = System.currentTimeMillis(),
                )
            )
            bridge.emitActivity(PipelineStage.HABILIDADES, "Aprendizaje personal guardado en SQLite", LiveStatusLevel.OK)
        }
    }

    fun deletePersonalLearning(id: Long) {
        viewModelScope.launch { dao.deletePersonalLearning(id) }
    }

    init {
        personalBrainDir.mkdirs()
        viewModelScope.launch {
            workspace.ensureSeeded()
            // Ensure two-way durability between Room memoria.db and datos/historial.json
            val dbMessages = dao.getAllMessages()
            if (dbMessages.isEmpty()) {
                val jsonEntries = workspace.readHistorialEntries()
                jsonEntries.forEach { (role, text, ts) ->
                    dao.insertMessage(
                        MessageEntity(
                            sender = if (role == "user") MessageSender.USER.name else MessageSender.AGENT.name,
                            text = text,
                            timestampMs = ts,
                        )
                    )
                }
            } else {
                workspace.syncHistorialFromMessages(dbMessages)
            }
            val folders = workspace.listFolders()
            // Prefer offline Mi IA by default. Old installs that only had api_gemini
            // would crash without Firebase — migrate them to mi_ia on first open.
            var config = localEngine.loadConfig()
            if (config.engine == "api_gemini" || config.engine.isBlank()) {
                config = localEngine.activateMiIaEngine()
            }
            val installed = downloader.listInstalled()
            val compilerCfg = cloudCompiler.loadConfig()
            val projects = projectBuilder.listGeneratedProjectSlugs()
            _uiState.update {
                it.copy(
                    folders = folders,
                    localConfig = config,
                    installedModels = installed,
                    compilerConfig = compilerCfg,
                    generatedProjects = projects,
                    liveHeadline = if (config.engine == "mi_ia") "Mi IA local · offline" else config.status,
                )
            }
        }
    }

    fun selectTab(tab: NavTab) {
        _uiState.update { state ->
            if (state.activeTab == tab && state.selectedFolder == null) {
                state
            } else {
                val updatedStack = if (state.activeTab != tab) {
                    (state.tabBackStack.filterNot { it == tab } + state.activeTab).takeLast(12)
                } else {
                    state.tabBackStack
                }
                state.copy(
                    activeTab = tab,
                    tabBackStack = updatedStack,
                    selectedFolder = if (tab != NavTab.HOME) null else state.selectedFolder,
                )
            }
        }
    }

    /**
     * Handles physical Android Back button / predictive back gesture.
     * Returns true if navigation was consumed internally, false if the Activity should finish.
     */
    fun navigateBack(): Boolean {
        val state = _uiState.value
        return when {
            state.showApkCompilerSheet -> {
                _uiState.update { it.copy(showApkCompilerSheet = false) }
                true
            }
            state.showPermissionsSheet -> {
                _uiState.update { it.copy(showPermissionsSheet = false) }
                true
            }
            state.showModelSheet -> {
                _uiState.update { it.copy(showModelSheet = false) }
                true
            }
            state.showNewFolderDialog -> {
                _uiState.update { it.copy(showNewFolderDialog = false) }
                true
            }
            state.selectedFolder != null -> {
                closeFolder()
                true
            }
            state.tabBackStack.isNotEmpty() -> {
                val previous = state.tabBackStack.last()
                _uiState.update {
                    it.copy(
                        activeTab = previous,
                        tabBackStack = it.tabBackStack.dropLast(1),
                    )
                }
                true
            }
            state.activeTab != NavTab.HOME -> {
                _uiState.update { it.copy(activeTab = NavTab.HOME) }
                true
            }
            else -> false
        }
    }

    fun openFolder(folder: AgentFolder) {
        val originTab = _uiState.value.activeTab
        viewModelScope.launch {
            val files = workspace.listFilesInFolder(folder.relativePath)
            val first = folder.focusFileName?.let { name ->
                files.firstOrNull { it.name == name }
            } ?: files.firstOrNull()
            _uiState.update {
                it.copy(
                    folderOriginTab = originTab,
                    selectedFolder = folder,
                    folderFiles = files,
                    selectedFile = first,
                    editorDraft = first?.content.orEmpty(),
                    saveState = EditorSaveState.Idle,
                    validationOutput = null,
                    hasNewSkillHighlight = if (folder.id == "habilidades") false else it.hasNewSkillHighlight,
                )
            }
            if (folder.id == "habilidades") {
                refreshFolders()
            }
        }
    }

    fun closeFolder() {
        _uiState.update {
            it.copy(
                activeTab = it.folderOriginTab,
                selectedFolder = null,
                selectedFile = null,
                editorDraft = "",
                validationOutput = null,
                saveState = EditorSaveState.Idle,
            )
        }
    }

    fun selectFile(file: WorkspaceFile) {
        _uiState.update {
            it.copy(
                selectedFile = file,
                editorDraft = file.content,
                saveState = EditorSaveState.Idle,
                validationOutput = null,
            )
        }
    }

    fun updateEditorDraft(text: String) {
        _uiState.update { it.copy(editorDraft = text, saveState = EditorSaveState.Idle) }
    }

    fun saveCurrentFile() {
        val current = _uiState.value.selectedFile ?: return
        val folder = _uiState.value.selectedFolder ?: return
        val content = _uiState.value.editorDraft
        viewModelScope.launch {
            _uiState.update { it.copy(saveState = EditorSaveState.Saving) }
            val result = workspace.saveFile(current.relativePath, content)
            result.onSuccess { saved ->
                val files = workspace.listFilesInFolder(folder.relativePath)
                _uiState.update {
                    it.copy(
                        selectedFile = saved,
                        folderFiles = files,
                        saveState = EditorSaveState.Saved(saved.name),
                        localConfig = if (saved.relativePath.contains("qwen3_6_gguf_config")) {
                            localEngine.loadConfig()
                        } else {
                            it.localConfig
                        },
                    )
                }
                bridge.emitActivity(PipelineStage.HERRAMIENTAS, "Guardado: ${saved.relativePath}", LiveStatusLevel.OK)
                refreshFolders()
            }.onFailure { e ->
                _uiState.update {
                    it.copy(saveState = EditorSaveState.Error(e.localizedMessage ?: "Error al guardar"))
                }
            }
        }
    }

    fun createNewFile(fileName: String) {
        val folder = _uiState.value.selectedFolder ?: return
        val clean = fileName.trim()
        if (clean.isEmpty()) return
        val template = if (clean.endsWith(".py")) {
            "\"\"\"$clean - Módulo editable del agente.\"\"\"\n\ndef ejecutar(entrada: str) -> str:\n    return f\"Procesado: {entrada}\"\n"
        } else {
            ""
        }
        viewModelScope.launch {
            val result = workspace.createFile(folder.relativePath, clean, template)
            result.onSuccess { created ->
                val files = workspace.listFilesInFolder(folder.relativePath)
                _uiState.update {
                    it.copy(
                        folderFiles = files,
                        selectedFile = created,
                        editorDraft = created.content,
                        saveState = EditorSaveState.Saved(created.name),
                    )
                }
                bridge.emitActivity(PipelineStage.HERRAMIENTAS, "Creado: ${created.relativePath}", LiveStatusLevel.OK)
                refreshFolders()
            }
        }
    }

    fun deleteCurrentFile() {
        val current = _uiState.value.selectedFile ?: return
        val folder = _uiState.value.selectedFolder ?: return
        viewModelScope.launch {
            workspace.deleteFile(current.relativePath)
            val files = workspace.listFilesInFolder(folder.relativePath)
            val next = files.firstOrNull()
            _uiState.update {
                it.copy(
                    folderFiles = files,
                    selectedFile = next,
                    editorDraft = next?.content.orEmpty(),
                    validationOutput = null,
                )
            }
            bridge.emitActivity(PipelineStage.HERRAMIENTAS, "Eliminado: ${current.relativePath}", LiveStatusLevel.IDLE)
            refreshFolders()
        }
    }

    fun validateCurrentPythonFile() {
        val file = _uiState.value.selectedFile ?: return
        val content = _uiState.value.editorDraft
        viewModelScope.launch {
            when {
                file.name.endsWith(".py") -> {
                    val liveBlocked = workspace.readBlockedRules()
                    val (ok, note) = tools.validarCodigoPython(content, liveBlocked)
                    _uiState.update { it.copy(validationOutput = if (ok) "OK · $note" else "Aviso · $note") }
                    bridge.emitActivity(
                        PipelineStage.PROBADOR,
                        "probador.py → ${file.name}: ${if (ok) "válido" else "aviso"}",
                        if (ok) LiveStatusLevel.OK else LiveStatusLevel.WORKSHOP,
                    )
                }
                file.name.endsWith(".json") -> {
                    val trimmed = content.trim()
                    val result = runCatching {
                        if (trimmed.startsWith("[")) org.json.JSONArray(trimmed).length()
                        else org.json.JSONObject(trimmed).length()
                    }
                    val output = result.fold(
                        onSuccess = { count -> "OK · JSON válido ($count elementos)." },
                        onFailure = { e -> "Aviso · JSON inválido: ${e.localizedMessage ?: "error de sintaxis"}" },
                    )
                    _uiState.update { it.copy(validationOutput = output) }
                }
                file.name.endsWith(".md") -> {
                    val headings = content.lines().count { it.trimStart().startsWith("#") }
                    val bullets = content.lines().count { it.trimStart().startsWith("- ") }
                    _uiState.update {
                        it.copy(validationOutput = "OK · Activo en vivo ($headings secciones, $bullets reglas, ${content.length} chars).")
                    }
                }
                else -> {
                    _uiState.update {
                        it.copy(validationOutput = "Archivo real (${content.lines().size} líneas, ${content.length} chars).")
                    }
                }
            }
        }
    }

    fun createNewFolder(name: String) {
        viewModelScope.launch {
            workspace.createFolder(name)
            _uiState.update { it.copy(showNewFolderDialog = false) }
            refreshFolders()
            bridge.emitActivity(PipelineStage.HERRAMIENTAS, "Carpeta creada: $name/", LiveStatusLevel.OK)
        }
    }

    fun setShowNewFolderDialog(show: Boolean) {
        _uiState.update { it.copy(showNewFolderDialog = show) }
    }

    fun setShowModelSheet(show: Boolean) {
        _uiState.update { it.copy(showModelSheet = show) }
    }

    fun setShowPermissionsSheet(show: Boolean) {
        _uiState.update {
            it.copy(
                showPermissionsSheet = show,
                permissionSnapshot = ecosystem.snapshot(),
            )
        }
    }

    fun refreshPermissions() {
        _uiState.update { it.copy(permissionSnapshot = ecosystem.snapshot()) }
    }

    fun setShowApkCompilerSheet(show: Boolean) {
        _uiState.update {
            it.copy(
                showApkCompilerSheet = show,
                compilerConfig = cloudCompiler.loadConfig(),
                generatedProjects = projectBuilder.listGeneratedProjectSlugs(),
            )
        }
    }

    fun saveCompilerConfig(config: CloudCompilerConfig) {
        cloudCompiler.saveConfig(config)
        _uiState.update { it.copy(compilerConfig = cloudCompiler.loadConfig()) }
        viewModelScope.launch {
            bridge.emitActivity(PipelineStage.HERRAMIENTAS, "Compilador APK configurado", LiveStatusLevel.OK)
        }
    }

    fun shareProjectZip(slug: String) {
        viewModelScope.launch {
            val res = projectBuilder.exportExistingProjectZip(slug)
            res.onSuccess { zip ->
                projectBuilder.shareZipFile(zip).onFailure { err ->
                    bridge.emitActivity(PipelineStage.HERRAMIENTAS, err.localizedMessage ?: "Error al compartir ZIP", LiveStatusLevel.ERROR)
                }
            }.onFailure { err ->
                bridge.emitActivity(PipelineStage.HERRAMIENTAS, "Error al empaquetar $slug: ${err.localizedMessage}", LiveStatusLevel.ERROR)
            }
        }
    }

    fun compileProjectOnGitHub(slug: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(isBusy = true, liveHeadline = "Subiendo $slug a GitHub…", liveLevel = LiveStatusLevel.WEB)
            }
            val dir = java.io.File(workspace.workspaceRoot, "proyectos_android/$slug")
            val res = cloudCompiler.pushProjectToGitHub(dir)
            val msg = res.getOrElse { "Error al compilar en GitHub: ${it.localizedMessage}" }
            dao.insertMessage(
                MessageEntity(
                    sender = MessageSender.AGENT.name,
                    text = msg,
                    timestampMs = System.currentTimeMillis(),
                    toolBadge = if (res.isSuccess) "GitHub Actions" else "error",
                )
            )
            workspace.appendHistorialJson("model", msg)
            bridge.emitActivity(PipelineStage.HERRAMIENTAS, msg.take(120), if (res.isSuccess) LiveStatusLevel.OK else LiveStatusLevel.ERROR)
            _uiState.update {
                it.copy(
                    isBusy = false,
                    showApkCompilerSheet = false,
                    activeTab = NavTab.CHAT,
                    liveStage = PipelineStage.IDLE,
                    liveHeadline = "activo",
                    liveLevel = if (res.isSuccess) LiveStatusLevel.OK else LiveStatusLevel.ERROR,
                )
            }
        }
    }

    fun downloadAndInstallApkUrl(url: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    showApkCompilerSheet = false,
                    activeTab = NavTab.CHAT,
                    liveStage = PipelineStage.HERRAMIENTAS,
                    liveHeadline = "Descargando APK…",
                    liveLevel = LiveStatusLevel.WEB,
                )
            }
            val res = cloudCompiler.downloadApkFromUrl(url) { pct ->
                _uiState.update { it.copy(liveHeadline = "Descargando APK · $pct%") }
            }
            val msg = res.fold(
                onSuccess = { apk ->
                    runCatching {
                        if (!ecosystem.canRequestPackageInstalls()) {
                            ecosystem.openUnknownAppSourcesSettings()
                            "Descargada **${apk.name}**. Activa «Instalar apps desconocidas» para Agente y vuelve a intentar."
                        } else {
                            ecosystem.launchApkInstaller(apk)
                        }
                    }.getOrElse { "Descargada ${apk.name}, error al abrir instalador: ${it.localizedMessage}" }
                },
                onFailure = { "Error al descargar APK: ${it.localizedMessage}" },
            )
            dao.insertMessage(
                MessageEntity(
                    sender = MessageSender.AGENT.name,
                    text = msg,
                    timestampMs = System.currentTimeMillis(),
                )
            )
            workspace.appendHistorialJson("model", msg)
            _uiState.update {
                it.copy(
                    isBusy = false,
                    liveStage = PipelineStage.IDLE,
                    liveHeadline = "activo",
                    liveLevel = if (res.isSuccess) LiveStatusLevel.OK else LiveStatusLevel.ERROR,
                )
            }
        }
    }

    fun shareGeneratedImage(imagePath: String) {
        val ctx = getApplication<Application>()
        runCatching {
            val file = java.io.File(imagePath)
            require(file.exists()) { "Archivo de imagen no encontrado." }
            val uri = androidx.core.content.FileProvider.getUriForFile(
                ctx,
                "${ctx.packageName}.fileprovider",
                file,
            )
            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = android.content.Intent.createChooser(intent, "Guardar o compartir imagen").apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(chooser)
        }
    }

    fun installApkFromUri(uri: Uri) {
        viewModelScope.launch {
            val res = ecosystem.installApkFromUri(uri)
            val msg = res.getOrElse { "Error al preparar APK: ${it.localizedMessage}" }
            _uiState.update { it.copy(permissionSnapshot = ecosystem.snapshot()) }
            bridge.emitActivity(PipelineStage.HERRAMIENTAS, msg, if (res.isSuccess) LiveStatusLevel.OK else LiveStatusLevel.ERROR)
            dao.insertMessage(
                MessageEntity(
                    sender = MessageSender.AGENT.name,
                    text = msg,
                    timestampMs = System.currentTimeMillis(),
                )
            )
        }
    }

    fun updateChatInput(value: String) {
        _uiState.update { it.copy(chatInput = value) }
    }

    fun attachDocument(uri: Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                var displayName = "archivo"
                var mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
                ctx.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst()) {
                        displayName = cursor.getString(idx) ?: displayName
                    }
                }
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                val size = bytes.size
                val text: String = when {
                    mime.startsWith("text/") || displayName.endsWith(".txt", true) ||
                        displayName.endsWith(".md", true) || displayName.endsWith(".json", true) ||
                        displayName.endsWith(".csv", true) || displayName.endsWith(".py", true) ||
                        displayName.endsWith(".kt", true) || displayName.endsWith(".xml", true) -> {
                        bytes.toString(Charsets.UTF_8).take(12000)
                    }
                    mime.startsWith("image/") -> {
                        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        val dims = if (bmp != null) "${bmp.width}x${bmp.height}" else "?"
                        bmp?.recycle()
                        "IMAGEN adjunta: $displayName · MIME $mime · ${size} bytes · resolución $dims. " +
                            "El usuario puede pedir describirla, usarla de referencia o guardarla."
                    }
                    displayName.endsWith(".pdf", true) || mime == "application/pdf" -> {
                        // Best-effort text extraction without extra PDF libs
                        val asLatin = bytes.toString(Charsets.ISO_8859_1)
                        val extracted = Regex("""\(([^)]{4,200})\)""").findAll(asLatin)
                            .map { it.groupValues[1] }
                            .filter { it.any { ch -> ch.isLetter() } }
                            .take(40)
                            .joinToString(" ")
                        "PDF: $displayName · ${size} bytes.\nExtracto heurístico:\n${extracted.take(4000).ifBlank { "(sin texto extraíble rápido; pide otra acción)" }}"
                    }
                    else -> {
                        val head = bytes.take(16).joinToString(" ") { b -> "%02X".format(b) }
                        "BINARIO: $displayName · MIME $mime · ${size} bytes · header $head. " +
                            "Puedo renombrar, clasificar o indicar cómo procesarlo."
                    }
                }
                val summary = buildString {
                    appendLine("=== Archivo adjunto ===")
                    appendLine("Nombre: $displayName")
                    appendLine("MIME: $mime")
                    appendLine("Tamaño: $size bytes")
                    appendLine("--- Contenido / análisis ---")
                    append(text)
                }
                withContext(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(attachmentName = displayName, attachmentContent = summary)
                    }
                }
            }.onFailure {
                withContext(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(liveHeadline = "No pude leer el archivo", liveLevel = LiveStatusLevel.ERROR)
                    }
                }
            }
        }
    }

    fun clearAttachment() {
        _uiState.update { it.copy(attachmentName = null, attachmentContent = null) }
    }

    fun attachLocalGguf(uri: Uri) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(liveStage = PipelineStage.HERRAMIENTAS, liveHeadline = "Importando archivo .gguf…", liveLevel = LiveStatusLevel.WORKSHOP)
            }
            val importRes = downloader.importFromUri(uri)
            importRes.onSuccess { installed ->
                val activeRes = localEngine.activateLocalFile(installed)
                val config = activeRes.getOrElse { localEngine.loadConfig() }
                _uiState.update {
                    it.copy(
                        localConfig = config,
                        installedModels = downloader.listInstalled(),
                        liveStage = PipelineStage.IDLE,
                        liveHeadline = if (activeRes.isSuccess) "Local activo · ${installed.fileName}" else "Importado: ${installed.fileName}",
                        liveLevel = if (activeRes.isSuccess) LiveStatusLevel.OK else LiveStatusLevel.WORKSHOP,
                    )
                }
                bridge.emitActivity(
                    PipelineStage.HABILIDADES,
                    "Modelo .gguf importado: ${installed.fileName} (${formatBytes(installed.sizeBytes)})",
                    LiveStatusLevel.OK,
                )
                refreshFolders()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        liveStage = PipelineStage.IDLE,
                        liveHeadline = err.localizedMessage ?: "Error al importar .gguf",
                        liveLevel = LiveStatusLevel.ERROR,
                    )
                }
            }
        }
    }

    fun downloadGgufModel(url: String, fileName: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    liveStage = PipelineStage.HERRAMIENTAS,
                    liveHeadline = "Descargando $fileName…",
                    liveLevel = LiveStatusLevel.WEB,
                )
            }
            bridge.emitActivity(PipelineStage.HERRAMIENTAS, "Descargando $fileName desde internet", LiveStatusLevel.WEB)
            val res = downloader.download(
                url = url,
                fileName = fileName,
                onProgressPercent = { pct, read, total ->
                    _uiState.update {
                        it.copy(liveHeadline = "Descargando $fileName · $pct% (${formatBytes(read)} / ${formatBytes(total)})")
                    }
                },
            )
            res.onSuccess { installed ->
                val activeRes = localEngine.activateLocalFile(installed)
                val cfg = activeRes.getOrElse { localEngine.loadConfig() }
                _uiState.update {
                    it.copy(
                        localConfig = cfg,
                        installedModels = downloader.listInstalled(),
                        liveStage = PipelineStage.IDLE,
                        liveHeadline = if (activeRes.isSuccess) "Local activo · ${installed.fileName}" else "Descargado: ${installed.fileName}",
                        liveLevel = if (activeRes.isSuccess) LiveStatusLevel.OK else LiveStatusLevel.WORKSHOP,
                    )
                }
                bridge.emitActivity(
                    PipelineStage.HABILIDADES,
                    "Instalado en llama.cpp: ${installed.fileName} (${formatBytes(installed.sizeBytes)})",
                    LiveStatusLevel.OK,
                )
                refreshFolders()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        liveStage = PipelineStage.IDLE,
                        liveHeadline = "Descarga fallida: ${err.localizedMessage ?: "error"}",
                        liveLevel = LiveStatusLevel.ERROR,
                    )
                }
                bridge.emitActivity(PipelineStage.HERRAMIENTAS, "Error descarga $fileName: ${err.localizedMessage}", LiveStatusLevel.ERROR)
            }
        }
    }

    fun cancelModelDownload() {
        downloader.cancelActiveDownload()
        _uiState.update {
            it.copy(liveStage = PipelineStage.IDLE, liveHeadline = "Descarga cancelada", liveLevel = LiveStatusLevel.IDLE)
        }
    }

    fun activateInstalledModel(model: InstalledModelFile) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(liveStage = PipelineStage.HERRAMIENTAS, liveHeadline = "Cargando ${model.fileName}…", liveLevel = LiveStatusLevel.WORKSHOP)
            }
            val res = localEngine.activateLocalFile(model)
            res.onSuccess { cfg ->
                _uiState.update {
                    it.copy(
                        localConfig = cfg,
                        liveStage = PipelineStage.IDLE,
                        liveHeadline = "Local activo · ${model.fileName}",
                        liveLevel = LiveStatusLevel.OK,
                    )
                }
                bridge.emitActivity(PipelineStage.IDLE, "Motor local activado: ${model.fileName}", LiveStatusLevel.OK)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        liveStage = PipelineStage.IDLE,
                        liveHeadline = "Error al cargar: ${err.localizedMessage}",
                        liveLevel = LiveStatusLevel.ERROR,
                    )
                }
                bridge.emitActivity(PipelineStage.IDLE, "Error cargando ${model.fileName}: ${err.localizedMessage}", LiveStatusLevel.ERROR)
            }
        }
    }

    fun deleteInstalledModel(model: InstalledModelFile) {
        viewModelScope.launch {
            if (localEngine.activeLoadedFileName == model.fileName) {
                localEngine.release()
                val apiCfg = localEngine.activateApiEngine()
                _uiState.update { it.copy(localConfig = apiCfg) }
            }
            downloader.deleteModel(model.fileName)
            _uiState.update { it.copy(installedModels = downloader.listInstalled()) }
            bridge.emitActivity(PipelineStage.IDLE, "Modelo eliminado: ${model.fileName}", LiveStatusLevel.IDLE)
        }
    }

    fun switchToApiEngine() {
        viewModelScope.launch {
            val cfg = localEngine.activateApiEngine()
            _uiState.update {
                it.copy(
                    localConfig = cfg,
                    liveStage = PipelineStage.IDLE,
                    liveHeadline = "API opcional · Gemini",
                    liveLevel = LiveStatusLevel.OK,
                )
            }
            bridge.emitActivity(PipelineStage.IDLE, "Cambiado a API Gemini (opcional; requiere Firebase)", LiveStatusLevel.OK)
        }
    }

    fun switchToMiIaEngine() {
        viewModelScope.launch {
            localEngine.release()
            val cfg = localEngine.activateMiIaEngine()
            _uiState.update {
                it.copy(
                    localConfig = cfg,
                    liveStage = PipelineStage.IDLE,
                    liveHeadline = "Mi IA local · offline",
                    liveLevel = LiveStatusLevel.OK,
                )
            }
            bridge.emitActivity(PipelineStage.IDLE, "Cambiado a Mi IA (offline, sin internet)", LiveStatusLevel.OK)
        }
    }

    fun sendMessage(overrideText: String? = null) {
        val state = _uiState.value
        val text = (overrideText ?: state.chatInput).trim()
        if (text.isEmpty() || state.isBusy) return

        val attachName = state.attachmentName
        val attachContent = state.attachmentContent
        _uiState.update {
            it.copy(
                activeTab = NavTab.CHAT,
                chatInput = "",
                attachmentName = null,
                attachmentContent = null,
                isBusy = true,
                liveHeadline = "Pensando…",
                liveLevel = LiveStatusLevel.THINKING,
                streamingReply = "",
            )
        }

        viewModelScope.launch {
            bridge.processUserOrder(
                userText = text,
                attachmentName = attachName,
                attachmentContent = attachContent,
                onStreamingText = { partial ->
                    _uiState.update { it.copy(streamingReply = partial) }
                },
                onLiveChange = { stage, headline, level ->
                    _uiState.update {
                        it.copy(liveStage = stage, liveHeadline = headline, liveLevel = level)
                    }
                },
            )
            val latest = dao.getRecentMessages(2)
            val latestUser = latest.firstOrNull { it.sender == MessageSender.USER.name }
            val latestAgent = latest.firstOrNull { it.sender == MessageSender.AGENT.name }
            if (latestUser != null && latestAgent != null && latestAgent.timestampMs >= latestUser.timestampMs) {
                val memoryAt = System.currentTimeMillis()
                dao.insertPersonalMemory(
                    PersonalMemoryEntity(
                        category = "Conversación",
                        content = "Usuario: ${latestUser.text.take(1200)}\\nAgente: ${latestAgent.text.take(1600)}",
                        source = "conversation",
                        confidence = 0.65f,
                        createdAtMs = memoryAt,
                        lastAccessedAtMs = memoryAt,
                    )
                )
            }
            val refreshedConfig = localEngine.loadConfig()
            _uiState.update {
                it.copy(
                    isBusy = false,
                    streamingReply = "",
                    installedModels = downloader.listInstalled(),
                    localConfig = refreshedConfig,
                )
            }
            refreshFolders()
        }
    }

    fun approveAction(messageId: Long, approval: ToolApprovalData) {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isBusy = true) }
        viewModelScope.launch {
            when (approval.kind) {
                ApprovalKind.CREATE_TOOL -> {
                    bridge.approveCreateTool(
                        messageId = messageId,
                        approval = approval,
                        onLiveChange = { stage, headline, level ->
                            _uiState.update {
                                it.copy(liveStage = stage, liveHeadline = headline, liveLevel = level)
                            }
                        },
                        onWorkspaceDirty = { refreshFolders() },
                    )
                }

                ApprovalKind.PROMOTE_SKILL -> {
                    bridge.approvePromoteSkill(
                        messageId = messageId,
                        approval = approval,
                        onLiveChange = { stage, headline, level ->
                            _uiState.update {
                                it.copy(liveStage = stage, liveHeadline = headline, liveLevel = level)
                            }
                        },
                        onPromoted = {
                            _uiState.update { it.copy(hasNewSkillHighlight = true) }
                            refreshFolders()
                        },
                    )
                }

                ApprovalKind.DOWNLOAD_MODEL -> {
                    bridge.approveDownloadModel(
                        messageId = messageId,
                        approval = approval,
                        onLiveChange = { stage, headline, level ->
                            _uiState.update {
                                it.copy(liveStage = stage, liveHeadline = headline, liveLevel = level)
                            }
                        },
                        onModelInstalled = {
                            val cfg = localEngine.loadConfig()
                            _uiState.update {
                                it.copy(localConfig = cfg, installedModels = downloader.listInstalled())
                            }
                            refreshFolders()
                        },
                    )
                }

                ApprovalKind.EDIT_SECURITY_FILTER -> {
                    bridge.approveEditSecurityFilter(
                        messageId = messageId,
                        approval = approval,
                        onLiveChange = { stage, headline, level ->
                            _uiState.update {
                                it.copy(liveStage = stage, liveHeadline = headline, liveLevel = level)
                            }
                        },
                        onWorkspaceDirty = { refreshFolders() },
                    )
                }

                ApprovalKind.MANAGE_APP -> {
                    bridge.approveManageApp(
                        messageId = messageId,
                        approval = approval,
                        onLiveChange = { stage, headline, level ->
                            _uiState.update {
                                it.copy(liveStage = stage, liveHeadline = headline, liveLevel = level)
                            }
                        },
                    )
                }

                ApprovalKind.RUN_TASK -> {
                    bridge.approveRunTask(
                        messageId = messageId,
                        approval = approval,
                        onStreamingText = { partial ->
                            _uiState.update { it.copy(streamingReply = partial) }
                        },
                        onLiveChange = { stage, headline, level ->
                            _uiState.update {
                                it.copy(liveStage = stage, liveHeadline = headline, liveLevel = level)
                            }
                        },
                    )
                }

                ApprovalKind.SYSTEM_CONTROL -> {
                    bridge.approveSystemControl(
                        messageId = messageId,
                        approval = approval,
                        onLiveChange = { stage, headline, level ->
                            _uiState.update {
                                it.copy(liveStage = stage, liveHeadline = headline, liveLevel = level)
                            }
                        },
                        onOpenPermissionsSheet = { setShowPermissionsSheet(true) },
                    )
                }

                ApprovalKind.BUILD_ANDROID_APP -> {
                    bridge.approveBuildAndroidApp(
                        messageId = messageId,
                        approval = approval,
                        onLiveChange = { stage, headline, level ->
                            _uiState.update {
                                it.copy(liveStage = stage, liveHeadline = headline, liveLevel = level)
                            }
                        },
                        onWorkspaceDirty = { refreshFolders() },
                        onOpenApkCompiler = { setShowApkCompilerSheet(true) },
                    )
                }

                ApprovalKind.INSTALL_APK_URL -> {
                    bridge.approveInstallApkUrl(
                        messageId = messageId,
                        approval = approval,
                        onLiveChange = { stage, headline, level ->
                            _uiState.update {
                                it.copy(liveStage = stage, liveHeadline = headline, liveLevel = level)
                            }
                        },
                    )
                }

                ApprovalKind.GENERATE_IMAGE -> {
                    bridge.approveGenerateImage(
                        messageId = messageId,
                        approval = approval,
                        onLiveChange = { stage, headline, level ->
                            _uiState.update {
                                it.copy(liveStage = stage, liveHeadline = headline, liveLevel = level)
                            }
                        },
                    )
                }
            }
            _uiState.update { it.copy(isBusy = false, streamingReply = "") }
        }
    }

    fun rejectAction(messageId: Long, approval: ToolApprovalData) {
        viewModelScope.launch {
            bridge.rejectApproval(
                messageId = messageId,
                approval = approval,
                onLiveChange = { stage, headline, level ->
                    _uiState.update {
                        it.copy(liveStage = stage, liveHeadline = headline, liveLevel = level)
                    }
                },
                onWorkspaceDirty = { refreshFolders() },
            )
        }
    }

    fun saveChatImageToGallery(imagePath: String) {
        viewModelScope.launch {
            val file = java.io.File(imagePath)
            if (!file.exists()) {
                bridge.emitActivity(PipelineStage.IDLE, "No encontré el archivo de imagen", LiveStatusLevel.ERROR)
                return@launch
            }
            imageGen.saveToGallery(file).fold(
                onSuccess = {
                    bridge.emitActivity(PipelineStage.IDLE, "Imagen guardada en Galería (Pictures/Agente)", LiveStatusLevel.OK)
                },
                onFailure = { e ->
                    bridge.emitActivity(PipelineStage.IDLE, "No pude guardar: ${e.localizedMessage}", LiveStatusLevel.ERROR)
                },
            )
        }
    }

    fun clearChat() {
        viewModelScope.launch {
            // ONLY wipe the visible chat + historial transcript.
            // NEVER touch: memoria.json (Mi IA), Room memories, personal_learning, skills, policy.
            dao.clearMessages()
            workspace.clearHistorialJson()
            bridge.emitActivity(
                PipelineStage.IDLE,
                "Chat vaciado · aprendizaje y memoria de Mi IA intactos",
                LiveStatusLevel.OK,
            )
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            dao.clearLogs()
            _uiState.update {
                it.copy(
                    liveStage = PipelineStage.IDLE,
                    liveHeadline = "activo",
                    liveLevel = LiveStatusLevel.OK,
                )
            }
        }
    }

    private suspend fun refreshFolders() {
        val folders = workspace.listFolders(_uiState.value.hasNewSkillHighlight)
        val projects = projectBuilder.listGeneratedProjectSlugs()
        _uiState.update { it.copy(folders = folders, generatedProjects = projects) }
    }
}
