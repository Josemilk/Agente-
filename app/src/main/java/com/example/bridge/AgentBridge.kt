package com.example.bridge

import android.util.Log
import com.example.data.ActivityLogEntity
import com.example.data.AgentDao
import com.example.data.ApprovalKind
import com.example.data.ApprovalStatus
import com.example.data.LiveStatusLevel
import com.example.data.MemoryNoteEntity
import com.example.data.BrainTrainingJobEntity
import com.example.data.BrainTrainingExampleEntity
import com.example.data.PersonalAdapterEntity
import com.example.data.PersonalMemoryEntity
import com.example.data.PersonalSkillEntity
import com.example.data.MessageEntity
import com.example.data.MessageSender
import com.example.data.PipelineStage
import com.example.data.ToolApprovalData
import com.example.data.WorkspaceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.File

private const val TAG = "AgentBridge"

class AgentBridge(
    private val dao: AgentDao,
    private val workspace: WorkspaceRepository,
    private val tools: AgentTools,
    private val brain: AiBrain,
    val localEngine: LocalModelEngine,
    val babyBrain: BabyBrainEngine,
    val downloader: ModelDownloader? = null,
    val appManager: DeviceAppManager? = null,
    val ecosystem: DeviceEcosystemController? = null,
    val projectBuilder: AndroidProjectBuilder? = null,
    val cloudCompiler: ApkCloudCompiler? = null,
    val personalBrainTrainer: PersonalBrainTrainer? = null,
    val imageGen: ImageGenerationService? = null,
    val videoGen: VideoGenerationService? = null,
) {


    private suspend fun executePersonalBrainTraining(
        userText: String,
        topic: String,
        agentSpec: String,
        recentHistory: String,
        localConfig: com.example.data.LocalModelConfig,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
    ) {
        val jobId = java.util.UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val settings = personalBrainTrainer?.settings()
        val baseModelId = settings?.baseModelId.orEmpty()
        val localTeacher = localConfig.engine == "local_gguf" && localConfig.ggufFileUri.isNotBlank()
        val teacherName = if (localTeacher) "llama.cpp · " + localConfig.targetModel else "Gemini · Firebase AI Logic"
        dao.insertBrainTrainingJob(
            BrainTrainingJobEntity(
                id = jobId, topic = topic, userRequest = userText, teacherModel = teacherName,
                baseModelId = baseModelId, status = "GENERATING_DATASET", examplesCount = 0,
                remoteJobId = null, adapterPath = null, mergedModelPath = null, error = null,
                createdAtMs = now, updatedAtMs = now,
            )
        )
        onLiveChange(PipelineStage.HABILIDADES, "El modelo profesor prepara ejemplos para tu cerebro…", LiveStatusLevel.THINKING)
        emitActivity(PipelineStage.HABILIDADES, "Generando dataset personal: " + topic, LiveStatusLevel.THINKING)
        var generatedExamplesCount = 0

        try {
            val examples = if (localTeacher) {
                if (!localEngine.isModelLoaded) {
                    localEngine.loadGguf(localConfig.ggufFileUri, localConfig.contextLength, localConfig.threads).getOrThrow()
                }
                val prompt = "Eres un profesor experto que crea datos supervisados para una IA personal.\n" +
                    "Tema: " + topic + "\nPetición: " + userText + "\n" +
                    "Genera 8 ejemplos diversos y correctos. Devuelve exclusivamente JSON válido con estructura " +
                    "{\"examples\":[{\"instruction\":\"...\",\"input\":\"...\",\"output\":\"...\"}]}. " +
                    "Incluye conceptos, procedimientos, casos prácticos y errores frecuentes."
                val raw = localEngine.generateLocalReply(prompt, agentSpec, recentHistory, maxTokens = 1400).getOrThrow().text
                brain.parsePersonalTrainingExamples(raw, topic, 8)
            } else {
                brain.generatePersonalTrainingExamples(topic, userText, recentHistory, 8)
            }

            generatedExamplesCount = examples.size
            val createdAt = System.currentTimeMillis()
            dao.insertBrainTrainingExamples(examples.map { example ->
                BrainTrainingExampleEntity(
                    jobId = jobId, instruction = example.instruction, input = example.input,
                    output = example.output, source = teacherName, approved = true, createdAtMs = createdAt,
                )
            })
            dao.insertPersonalSkill(
                PersonalSkillEntity(
                    name = topic.take(100), description = userText.take(1000),
                    instructions = examples.take(4).joinToString("\n") { it.instruction + " " + it.input + " -> " + it.output }.take(5000),
                    enabled = true, createdAtMs = createdAt, updatedAtMs = createdAt,
                )
            )
            dao.insertPersonalMemory(
                PersonalMemoryEntity(
                    category = "Conocimiento aprendido",
                    content = "El usuario pidió aprender: " + topic + ". Dataset con " + examples.size + " ejemplos generado por " + teacherName,
                    source = "teacher_training", confidence = 0.85f,
                    createdAtMs = createdAt, lastAccessedAtMs = createdAt,
                )
            )
            dao.updateBrainTrainingJob(jobId, "DATASET_READY", examples.size, null, null, null, null, createdAt)

            val trainer = personalBrainTrainer
            if (trainer == null || trainer.settings().endpoint.isBlank()) {
                val reply = "He preparado y guardado en SQLite " + examples.size + " ejemplos sobre **" + topic +
                    "**, usando como profesor **" + teacherName + "**. También registré esta habilidad en tu cerebro personal.\n\n" +
                    "Para convertir estos ejemplos en un adaptador LoRA real, configura el servidor de entrenamiento y el identificador Hugging Face del modelo base en Motor de IA → Cerebro personal. El dataset ya está guardado."
                dao.insertMessage(MessageEntity(sender = MessageSender.AGENT.name, text = reply, timestampMs = System.currentTimeMillis(), toolBadge = "Cerebro personal · dataset listo"))
                workspace.appendHistorialJson("model", reply)
                onLiveChange(PipelineStage.IDLE, "Dataset guardado · falta configurar entrenador LoRA", LiveStatusLevel.OK)
                emitActivity(PipelineStage.IDLE, "Dataset guardado: " + jobId, LiveStatusLevel.OK)
                return
            }

            dao.updateBrainTrainingJob(jobId, "TRAINING", examples.size, null, null, null, null, System.currentTimeMillis())
            onLiveChange(PipelineStage.HABILIDADES, "Entrenando adaptador LoRA para " + topic + "…", LiveStatusLevel.THINKING)
            emitActivity(PipelineStage.HABILIDADES, "Servidor LoRA: entrenamiento iniciado para " + topic, LiveStatusLevel.THINKING)
            val result = trainer.train(jobId, topic, baseModelId, 8, examples)
            val adapterFile = trainer.downloadAdapter(result.adapterUrl, jobId)
            val modelName = "personal-" + topic.lowercase().replace(Regex("[^a-z0-9]+"), "-").take(32) + ".gguf"
            val merged = trainer.downloadMergedModel(result.mergedGgufUrl, modelName)
            val completedAt = System.currentTimeMillis()
            dao.insertPersonalAdapter(
                PersonalAdapterEntity(
                    name = "Personal · " + topic, topic = topic,
                    baseModelId = baseModelId.ifBlank { trainer.settings().baseModelId },
                    adapterPath = adapterFile.absolutePath, mergedModelPath = merged.absolutePath,
                    rank = result.rank, status = "COMPLETED", createdAtMs = completedAt,
                )
            )
            dao.updateBrainTrainingJob(jobId, "COMPLETED", examples.size, result.remoteJobId, adapterFile.absolutePath, merged.absolutePath, null, completedAt)
            val reply = "Entrenamiento LoRA completado para **" + topic + "**.\n\n" +
                "- Profesor: " + teacherName + "\n- Ejemplos: " + examples.size + "\n- Rango LoRA: " + result.rank +
                "\n- Adaptador guardado en el almacenamiento privado.\n- Modelo GGUF combinado descargado: " + merged.name +
                ".\n\nEl GGUF ya puede seleccionarse en la lista de modelos locales. El adaptador se conserva para continuar el entrenamiento en el servidor."
            dao.insertMessage(MessageEntity(sender = MessageSender.AGENT.name, text = reply, timestampMs = System.currentTimeMillis(), toolBadge = "LoRA · entrenamiento completado"))
            workspace.appendHistorialJson("model", reply)
            onLiveChange(PipelineStage.IDLE, "Entrenamiento LoRA completado", LiveStatusLevel.OK)
            emitActivity(PipelineStage.IDLE, "LoRA completado: " + topic, LiveStatusLevel.OK)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            dao.updateBrainTrainingJob(jobId, "FAILED", generatedExamplesCount, null, null, null, e.localizedMessage ?: "Error desconocido", System.currentTimeMillis())
            val reply = "No pude completar el entrenamiento de **" + topic + "**: " + (e.localizedMessage ?: "error desconocido") +
                ". Los ejemplos que ya se hubieran guardado permanecen en SQLite."
            dao.insertMessage(MessageEntity(sender = MessageSender.AGENT.name, text = reply, timestampMs = System.currentTimeMillis(), toolBadge = "Cerebro personal · error"))
            workspace.appendHistorialJson("model", reply)
            onLiveChange(PipelineStage.IDLE, "Entrenamiento no completado", LiveStatusLevel.ERROR)
            emitActivity(PipelineStage.IDLE, "Error de entrenamiento personal: " + e.localizedMessage, LiveStatusLevel.ERROR)
        }
    }

    private fun detectPersonalBrainTrainingTopic(text: String): String? {
        val lower = text.lowercase()
        val asksToTrain = listOf("entrena", "enséñale", "enseñale", "ensena", "enseña", "enséñame", "enseñame", "aprende", "adiestra").any { lower.contains(it) }
        val targetsBrain = listOf("mi ia", "mi i.a", "mi cerebro", "ia personal", "inteligencia artificial personal", "modelo personal", "cerebro personal").any { lower.contains(it) }
        if (!asksToTrain || !targetsBrain) return null
        val topic = text.replace(Regex("(?i)entrena(r)?( a)? (mi )?(ia|i\\.a\\.|cerebro|modelo personal)( personal)?( en)?"), "")
            .replace(Regex("(?i)ens[eé]ñale a mi (ia|cerebro)( personal)?( sobre| en)?"), "")
            .replace(Regex("(?i)mi (ia|cerebro|modelo personal) (en|sobre)"), "")
            .trim(' ', '.', ':', '-', '¿', '?')
        return topic.ifBlank { text }.take(180)
    }

    private fun isPersonalCorrection(lower: String): Boolean =
        listOf("corrige", "corrección:", "eso está mal", "eso esta mal", "te equivocaste", "la respuesta correcta", "no, lo correcto", "no es así", "no es asi")
            .any { lower.startsWith(it) || lower.contains(" " + it) }

    private fun buildPersonalKnowledgeContext(
        query: String,
        memories: List<PersonalMemoryEntity>,
        examples: List<com.example.data.PersonalLearningEntity>,
        skills: List<PersonalSkillEntity>,
    ): String {
        val tokens = Regex("[\\p{L}\\p{N}]{3,}").findAll(query.lowercase()).map { it.value }.toSet()
        if (tokens.isEmpty()) return ""
        data class Candidate(val text: String, val score: Int, val time: Long)
        val candidates = mutableListOf<Candidate>()
        memories.filter { it.confidence >= 0.3f }.forEach { item ->
            val words = Regex("[\\p{L}\\p{N}]{3,}").findAll(item.content.lowercase()).map { it.value }.toSet()
            val score = tokens.count { it in words }
            if (score > 0) candidates += Candidate("[Memoria/" + item.category + "] " + item.content, score, item.lastAccessedAtMs)
        }
        examples.forEach { item ->
            val combined = item.category + " " + item.input + " " + item.expectedResponse
            val words = Regex("[\\p{L}\\p{N}]{3,}").findAll(combined.lowercase()).map { it.value }.toSet()
            val score = tokens.count { it in words }
            if (score > 0) candidates += Candidate("[Aprendizaje/" + item.category + "] " + item.input + " → " + item.expectedResponse, score, item.createdAtMs)
        }
        skills.forEach { item ->
            val combined = item.name + " " + item.description + " " + item.instructions
            val words = Regex("[\\p{L}\\p{N}]{3,}").findAll(combined.lowercase()).map { it.value }.toSet()
            val score = tokens.count { it in words }
            if (score > 0) candidates += Candidate("[Habilidad/" + item.name + "] " + item.instructions, score, item.updatedAtMs)
        }
        return candidates.sortedWith(compareByDescending<Candidate> { it.score }.thenByDescending { it.time })
            .take(8).joinToString("\n") { it.text.take(900) }.take(5000)
    }

    suspend fun emitActivity(
        stage: PipelineStage,
        message: String,
        level: LiveStatusLevel,
    ) {
        dao.insertLog(
            ActivityLogEntity(
                stage = stage.name,
                message = message,
                level = level.name,
                timestampMs = System.currentTimeMillis(),
            )
        )
    }

    suspend fun processUserOrder(
        userText: String,
        attachmentName: String?,
        attachmentContent: String?,
        onStreamingText: (String) -> Unit,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
    ) {
        val now = System.currentTimeMillis()
        onLiveChange(PipelineStage.PLANIFICADOR, "Pensando…", LiveStatusLevel.THINKING)

        dao.insertMessage(
            MessageEntity(
                sender = MessageSender.USER.name,
                text = userText,
                timestampMs = now,
                attachmentName = attachmentName,
            )
        )

        try {
            val lower = userText.lowercase().trim()
            val (agentSpec, savedMemories, recentChatRows, localCfg) = coroutineScope {
                launch(Dispatchers.IO) { workspace.appendHistorialJson("user", userText) }
                launch(Dispatchers.IO) { captureUserMemoryFact(userText, lower) }
                val specDef = async(Dispatchers.IO) { workspace.readAgentSpec() }
                val memDef = async(Dispatchers.IO) { dao.getRecentMemories() }
                val chatDef = async(Dispatchers.IO) { dao.getRecentMessages(12) }
                val cfgDef = async(Dispatchers.IO) { localEngine.loadConfig() }
                Quadruple(specDef.await(), memDef.await(), chatDef.await(), cfgDef.await())
            }

            var savedMemoriesText = savedMemories.joinToString("\n") { "- ${it.value}" }
            val cleanTurns = buildCleanChatTurns(recentChatRows.drop(1))
            val recentHistory = cleanTurns.joinToString("\n") { (role, txt) -> "$role: ${txt.take(280)}" }

            val personalMemories = dao.getRecentPersonalMemories(160)
            val personalExamplesForContext = dao.getRecentPersonalLearning(100)
            val personalSkills = dao.getEnabledPersonalSkills()
            val rankedPersonalContext = buildPersonalKnowledgeContext(userText, personalMemories, personalExamplesForContext, personalSkills)
            if (rankedPersonalContext.isNotBlank()) {
                savedMemoriesText += "\n" + rankedPersonalContext
            }
            val enrichedHistory = buildString {
                append(recentHistory)
                if (rankedPersonalContext.isNotBlank()) {
                    append("\n\nMemoria y habilidades personales recuperadas:\n")
                    append(rankedPersonalContext)
                }
            }

            val trainingTopic = detectPersonalBrainTrainingTopic(userText)
            if (trainingTopic != null) {
                executePersonalBrainTraining(userText, trainingTopic, agentSpec, enrichedHistory, localCfg, onLiveChange)
                return
            }

            if (isPersonalCorrection(lower)) {
                val previousUser = recentChatRows.drop(1).firstOrNull { it.sender == MessageSender.USER.name }?.text.orEmpty()
                if (previousUser.isNotBlank()) {
                    val correctedAt = System.currentTimeMillis()
                    dao.deprioritizeCorrectedConversationMemory(previousUser.take(100))
                    val existingKnowledge = dao.findPersonalLearningByInput(previousUser.take(4000))
                    if (existingKnowledge != null) {
                        dao.correctPersonalLearning(existingKnowledge.id, "Corrección", userText.take(4000), correctedAt)
                    } else {
                        dao.insertPersonalLearning(
                            com.example.data.PersonalLearningEntity(
                                category = "Corrección",
                                input = previousUser.take(4000),
                                expectedResponse = userText.take(4000),
                                createdAtMs = correctedAt,
                            )
                        )
                    }
                    dao.insertPersonalMemory(
                        PersonalMemoryEntity(
                            category = "Corrección",
                            content = "Pregunta: " + previousUser.take(700) + ". Corrección del usuario: " + userText.take(1200),
                            source = "user_correction",
                            confidence = 0.95f,
                            createdAtMs = correctedAt,
                            lastAccessedAtMs = correctedAt,
                        )
                    )
                }
            }

                        // Show current live security policy when asked
            val asksToShowFilters =
                lower.contains("restricciones") ||
                    lower.contains("restricción") ||
                    lower.contains("restriccion") ||
                    ((lower.contains("filtro") || lower.contains("prohibido") || lower.contains("bloqueado") ||
                        lower.contains("política") || lower.contains("politica")) &&
                        (lower.contains("muestra") || lower.contains("ver ") || lower.contains("cuál") ||
                            lower.contains("cual") || lower.contains("dime") || lower.contains("lista") ||
                            lower.contains("revisa") || lower.contains("mostrar")))
            if (asksToShowFilters) {
                val msg = workspace.describePolicy()
                dao.insertMessage(
                    MessageEntity(
                        sender = MessageSender.AGENT.name,
                        text = msg,
                        timestampMs = System.currentTimeMillis(),
                    )
                )
                workspace.appendHistorialJson("model", msg)
                onLiveChange(PipelineStage.IDLE, "activo", LiveStatusLevel.OK)
                return
            }

// Approval-gated security filter edits (probador.py PROHIBIDO & agente.md rules)
            val filterProposal = detectSecurityFilterEdit(userText, lower)
            if (filterProposal != null) {
                insertApprovalRequest(
                    kind = ApprovalKind.EDIT_SECURITY_FILTER,
                    toolName = filterProposal.targetLabel,
                    description = filterProposal.explanation,
                    originalPrompt = userText,
                    question = filterProposal.question,
                    payload = filterProposal.payload,
                    onLiveChange = onLiveChange,
                )
                return
            }

            // 1. Approval-gated direct .apk URL download & install (highest priority over local APK picker)
            val apkUrlProposal = detectApkUrlInstall(userText, lower)
            if (apkUrlProposal != null) {
                insertApprovalRequest(
                    kind = ApprovalKind.INSTALL_APK_URL,
                    toolName = apkUrlProposal.targetLabel,
                    description = apkUrlProposal.explanation,
                    originalPrompt = userText,
                    question = apkUrlProposal.question,
                    payload = apkUrlProposal.payload,
                    onLiveChange = onLiveChange,
                )
                return
            }

            // 2. Approval-gated full Android app project generation (Kotlin/Compose + Gradle + GitHub Actions APK)
            val buildAppProposal = detectBuildAndroidApp(userText, lower)
            if (buildAppProposal != null) {
                insertApprovalRequest(
                    kind = ApprovalKind.BUILD_ANDROID_APP,
                    toolName = buildAppProposal.targetLabel,
                    description = buildAppProposal.explanation,
                    originalPrompt = userText,
                    question = buildAppProposal.question,
                    payload = buildAppProposal.payload,
                    onLiveChange = onLiveChange,
                )
                return
            }

            // 3. Approval-gated real AI image generation (Gemini Nano Banana 2.1)
            val imageProposal = detectImageGenerationOrder(userText, lower, recentChatRows)
            if (imageProposal != null) {
                insertApprovalRequest(
                    kind = ApprovalKind.GENERATE_IMAGE,
                    toolName = imageProposal.targetLabel,
                    description = imageProposal.explanation,
                    originalPrompt = userText,
                    question = imageProposal.question,
                    payload = imageProposal.payload,
                    onLiveChange = onLiveChange,
                )
                return
            }

            // 4. Approval-gated Python tool / skill creation (including compound & plural orders)
            val createToolOrder = detectCreateToolOrder(userText, lower)
            if (createToolOrder != null) {
                val (toolName, desc) = createToolOrder
                val question = "Voy a buscar en internet cómo hacerlo y crear la herramienta **$toolName** en `taller/`:\n\n$desc\n\n¿Me autorizas a crearla?"
                onLiveChange(PipelineStage.APROBACION, "Esperando permiso…", LiveStatusLevel.WORKSHOP)
                emitActivity(PipelineStage.APROBACION, "PEDIR_PERMISO → $toolName", LiveStatusLevel.WORKSHOP)
                dao.insertMessage(
                    MessageEntity(
                        sender = MessageSender.AGENT.name,
                        text = question,
                        timestampMs = System.currentTimeMillis(),
                        approvalToolName = toolName,
                        approvalDescription = desc,
                        approvalOriginalPrompt = userText,
                        approvalKind = ApprovalKind.CREATE_TOOL.name,
                        approvalStatus = ApprovalStatus.PENDING.name,
                    )
                )
                workspace.appendHistorialJson("model", question)
                return
            }

            // 4. Approval-gated device ecosystem actions (Accessibility, Notifications, SMS, Call Log, local APK picker)
            val sysProposal = SystemControlHandler.detectProposal(userText, lower)
            if (sysProposal != null) {
                insertApprovalRequest(
                    kind = ApprovalKind.SYSTEM_CONTROL,
                    toolName = sysProposal.targetLabel,
                    description = sysProposal.explanation,
                    originalPrompt = userText,
                    question = sysProposal.question,
                    payload = sysProposal.payload,
                    onLiveChange = onLiveChange,
                )
                return
            }

            // 5. Approval-gated device app management (list, open, settings, uninstall, Play Store)
            val appProposal = detectDeviceAppAction(userText, lower)
            if (appProposal != null) {
                insertApprovalRequest(
                    kind = ApprovalKind.MANAGE_APP,
                    toolName = appProposal.targetLabel,
                    description = appProposal.explanation,
                    originalPrompt = userText,
                    question = appProposal.question,
                    payload = appProposal.payload,
                    onLiveChange = onLiveChange,
                )
                return
            }

            // 6. Web search order anywhere in the message -> ask permission and run real web search
            val webQuery = detectWebSearchOrder(userText, lower)
            if (webQuery != null) {
                insertApprovalRequest(
                    kind = ApprovalKind.RUN_TASK,
                    toolName = "Búsqueda web",
                    description = "Buscar en internet: \"$webQuery\"",
                    originalPrompt = userText,
                    question = "Voy a buscar en internet sobre **\"$webQuery\"** y resumirte los resultados. ¿Me das permiso para hacerlo?",
                    payload = "WEB_SEARCH|$webQuery",
                    onLiveChange = onLiveChange,
                )
                return
            }

            // 6b. Follow-up web/URL order referencing a link already mentioned in recent chat
            val followUpUrl = detectFollowUpUrlOrder(userText, lower, recentChatRows)
            if (followUpUrl != null) {
                val (kind, proposal) = followUpUrl
                insertApprovalRequest(
                    kind = kind,
                    toolName = proposal.targetLabel,
                    description = proposal.explanation,
                    originalPrompt = userText,
                    question = proposal.question,
                    payload = proposal.payload,
                    onLiveChange = onLiveChange,
                )
                return
            }

            // Direct exact command: "planifica <tarea>"
            if (lower.startsWith("planifica ")) {
                val tarea = userText.substring(10).trim()
                emitActivity(PipelineStage.PLANIFICADOR, "Planificando: \"$tarea\"", LiveStatusLevel.THINKING)
                streamAndSaveAgentReply(
                    prompt = "Divide esta tarea en pasos cortos y numerados, máximo 5:\n$tarea",
                    toolBadge = null,
                    agentSpec = agentSpec,
                    chatTurns = cleanTurns,
                    savedMemoriesText = savedMemoriesText,
                    onStreamingText = onStreamingText,
                    onLiveChange = onLiveChange,
                )
                return
            }

            // Direct order: download / install a real GGUF local model
            val wantsModelDownload =
                (lower.contains("descarga") || lower.contains("baja") || lower.contains("instala")) &&
                    (lower.contains("modelo") || lower.contains("qwen") || lower.contains("gguf") || lower.contains("llama"))
            if (wantsModelDownload) {
                val explicitUrl = Regex("https?://\\S+\\.gguf", RegexOption.IGNORE_CASE)
                    .find(userText)?.value
                val preset = when {
                    lower.contains("1.5b") || lower.contains("1_5b") -> PRESET_GGUF_MODELS[2]
                    lower.contains("0.5b") || lower.contains("2.5") -> PRESET_GGUF_MODELS[1]
                    else -> PRESET_GGUF_MODELS[0]
                }
                val targetUrl = explicitUrl ?: preset.downloadUrl
                val targetName = explicitUrl?.substringAfterLast("/")?.takeIf { it.endsWith(".gguf", true) }
                    ?: preset.fileName
                val sizeInfo = if (explicitUrl != null) "URL personalizada" else preset.sizeLabel

                val question = "PEDIR_PERMISO: ¿Descargo e instalo **$targetName** ($sizeInfo) desde internet y lo cargo en `llama.cpp`?"
                onLiveChange(PipelineStage.APROBACION, "Esperando permiso…", LiveStatusLevel.WEB)
                emitActivity(PipelineStage.APROBACION, "PEDIR_PERMISO descarga → $targetName", LiveStatusLevel.WEB)
                dao.insertMessage(
                    MessageEntity(
                        sender = MessageSender.AGENT.name,
                        text = question.removePrefix("PEDIR_PERMISO:").trim(),
                        timestampMs = System.currentTimeMillis(),
                        approvalToolName = targetName,
                        approvalDescription = "Descargar $targetName ($sizeInfo) e instalar en llama.cpp",
                        approvalOriginalPrompt = userText,
                        approvalKind = ApprovalKind.DOWNLOAD_MODEL.name,
                        approvalStatus = ApprovalStatus.PENDING.name,
                        approvalModelUrl = targetUrl,
                    )
                )
                workspace.appendHistorialJson("model", question)
                return
            }

                        // Mi IA local: reason + optional companion LLM (30B/GGUF) + tools with approval
            if (localCfg.engine == "mi_ia") {
                emitActivity(PipelineStage.PLANIFICADOR, "Mi IA razonando…", LiveStatusLevel.THINKING)
                onLiveChange(PipelineStage.PLANIFICADOR, "Razonando…", LiveStatusLevel.THINKING)

                val neural = NeuralReasoner.understand(userText, hasAttachment = !attachmentContent.isNullOrBlank())
                emitActivity(
                    PipelineStage.PLANIFICADOR,
                    "Comprensión ${(neural.confidence * 100).toInt()}% · ${neural.intent} · ${neural.paraphrase.take(80)}",
                    LiveStatusLevel.THINKING,
                )

                // File attachment reasoning
                if (!attachmentContent.isNullOrBlank() && (
                    neural.intent == "FILE_ANALYZE" || lower.contains("archivo") || lower.contains("adjunto") ||
                        lower.contains("analiza") || lower.contains("lee") || lower.contains("resume")
                    )
                ) {
                    val analysis = buildString {
                        appendLine("He analizado el archivo **${attachmentName ?: "adjunto"}**.")
                        appendLine()
                        appendLine(attachmentContent.take(3500))
                        appendLine()
                        appendLine("**Qué entendí que quieres:** ${neural.paraphrase}")
                        appendLine("**Plan:**")
                        neural.plan.forEachIndexed { i, s -> appendLine("${i + 1}. $s") }
                        appendLine()
                        appendLine("Si quieres otra acción (buscar, transformar, crear habilidad con este contenido), dímelo.")
                    }
                    dao.insertMessage(
                        MessageEntity(
                            sender = MessageSender.AGENT.name,
                            text = analysis,
                            timestampMs = System.currentTimeMillis(),
                            toolBadge = "mi_ia · archivo",
                        )
                    )
                    workspace.appendHistorialJson("model", analysis)
                    onLiveChange(PipelineStage.IDLE, "Archivo analizado", LiveStatusLevel.OK)
                    return
                }

                // Video generation
                if (neural.intent == "GENERATE_VIDEO" || lower.contains("genera un video") || lower.contains("genera un vídeo") || lower.contains("haz un video") || lower.contains("haz un vídeo")) {
                    val prompt = neural.entities["prompt"] ?: userText
                    insertApprovalRequest(
                        kind = ApprovalKind.GENERATE_IMAGE,
                        toolName = "Generar vídeo",
                        description = "Vídeo local FLUX frames → MP4: $prompt",
                        originalPrompt = userText,
                        question = "Voy a generar un **vídeo local** (fotogramas FLUX + ensamblado MP4 en el teléfono) sobre **"${prompt.take(120)}"**. ¿Me autorizas?",
                        payload = "VIDEO|$prompt",
                        onLiveChange = onLiveChange,
                    )
                    return
                }

                // WhatsApp / notifications
                if (neural.intent == "WHATSAPP_READ" || (lower.contains("whatsapp") && (lower.contains("lee") || lower.contains("mensaje") || lower.contains("notific")))) {
                    insertApprovalRequest(
                        kind = ApprovalKind.RUN_TASK,
                        toolName = "WhatsApp · notificaciones",
                        description = "Leer notificaciones recientes (WhatsApp si el listener está activo)",
                        originalPrompt = userText,
                        question = "Puedo leer **notificaciones recientes** (incl. WhatsApp si activaste el listener). No accedo al historial privado cifrado sin Accessibility. ¿Me autorizas a leer notificaciones?",
                        payload = "WHATSAPP_READ|",
                        onLiveChange = onLiveChange,
                    )
                    return
                }
                if (neural.intent == "WHATSAPP_REPLY" || (lower.contains("whatsapp") && (lower.contains("responde") || lower.contains("contesta")))) {
                    insertApprovalRequest(
                        kind = ApprovalKind.RUN_TASK,
                        toolName = "WhatsApp · abrir y responder",
                        description = "Abrir WhatsApp para que confirmes el mensaje",
                        originalPrompt = userText,
                        question = "Puedo **abrir WhatsApp** y proponerte un texto de respuesta. El envío final lo confirmas tú en WhatsApp (no envío oculto). ¿Sigo?",
                        payload = "WHATSAPP_OPEN|$userText",
                        onLiveChange = onLiveChange,
                    )
                    return
                }

                // Open / list apps
                if (neural.intent == "LIST_APPS" || lower.contains("apps instaladas") || lower.contains("aplicaciones instaladas")) {
                    insertApprovalRequest(
                        kind = ApprovalKind.RUN_TASK,
                        toolName = "Listar apps",
                        description = "Listar aplicaciones instaladas lanzables",
                        originalPrompt = userText,
                        question = "¿Me autorizas a listar las apps instaladas en el teléfono?",
                        payload = "LIST_APPS|",
                        onLiveChange = onLiveChange,
                    )
                    return
                }
                if (neural.intent == "OPEN_APP" || (lower.startsWith("abre ") || lower.startsWith("abrir "))) {
                    val appQ = neural.entities["app"] ?: userText.removePrefix("abre ").removePrefix("Abrir ").trim()
                    insertApprovalRequest(
                        kind = ApprovalKind.RUN_TASK,
                        toolName = "Abrir app",
                        description = "Abrir $appQ",
                        originalPrompt = userText,
                        question = "¿Abro **$appQ**?",
                        payload = "OPEN_APP_QUERY|$appQ",
                        onLiveChange = onLiveChange,
                    )
                    return
                }

                // Image requests from Mi IA → FLUX/SDXL path (no Gemini)
                val imgProposalEarly = detectImageGenerationOrder(userText, lower, recentChatRows)
                if (imgProposalEarly != null) {
                    insertApprovalRequest(
                        kind = ApprovalKind.GENERATE_IMAGE,
                        toolName = imgProposalEarly.targetLabel,
                        description = imgProposalEarly.explanation,
                        originalPrompt = userText,
                        question = imgProposalEarly.question,
                        payload = imgProposalEarly.payload,
                        onLiveChange = onLiveChange,
                    )
                    return
                }

                val result = babyBrain.replyDetailed(userText)
                if (result.reasoningNote.isNotBlank()) {
                    emitActivity(PipelineStage.PLANIFICADOR, result.reasoningNote.take(120), LiveStatusLevel.THINKING)
                }
                when (result.intent) {
                    "CREATE_TOOL" -> {
                        val order = detectCreateToolOrder(userText, lower)
                        if (order != null) {
                            val (toolName, desc) = order
                            insertApprovalRequest(
                                kind = ApprovalKind.CREATE_TOOL,
                                toolName = toolName,
                                description = desc,
                                originalPrompt = userText,
                                question = "Voy a crear la herramienta **$toolName** en taller/ (código offline, sin Gemini). ¿Me autorizas?",
                                payload = toolName,
                                onLiveChange = onLiveChange,
                            )
                        } else {
                            dao.insertMessage(
                                MessageEntity(
                                    sender = MessageSender.AGENT.name,
                                    text = "Para crear una herramienta dime: «crea una herramienta llamada X que haga Y».",
                                    timestampMs = System.currentTimeMillis(),
                                    toolBadge = "mi_ia",
                                )
                            )
                            onLiveChange(PipelineStage.IDLE, "Mi IA", LiveStatusLevel.OK)
                        }
                        return
                    }
                    "WEB_SEARCH" -> {
                        val q = result.toolQuery ?: userText
                        insertApprovalRequest(
                            kind = ApprovalKind.RUN_TASK,
                            toolName = "Búsqueda web",
                            description = "Buscar en internet: \"$q\"",
                            originalPrompt = userText,
                            question = result.reply,
                            payload = "WEB_SEARCH|$q",
                            onLiveChange = onLiveChange,
                        )
                        return
                    }
                    "READ_URL" -> {
                        val url = result.toolQuery ?: userText
                        insertApprovalRequest(
                            kind = ApprovalKind.RUN_TASK,
                            toolName = "Leer página web",
                            description = "Leer $url",
                            originalPrompt = userText,
                            question = result.reply,
                            payload = "READ_URL|$url",
                            onLiveChange = onLiveChange,
                        )
                        return
                    }
                    else -> {
                        // Prefer companion GGUF (e.g. 30B MoE) when installed & path known
                        val companion = resolveCompanionLlm(localCfg)
                        if (companion != null) {
                            emitActivity(PipelineStage.HERRAMIENTAS, "Mi IA + LLM ${companion.first}", LiveStatusLevel.THINKING)
                            if (!localEngine.isModelLoaded || localEngine.activeLoadedFileName != File(companion.second).name) {
                                localEngine.loadGguf(companion.second, localCfg.contextLength.coerceAtLeast(2048), localCfg.threads)
                                    .onFailure { err ->
                                        Log.w(TAG, "Companion LLM load failed: ${err.message}")
                                    }
                            }
                            if (localEngine.isModelLoaded) {
                                val memCount = runCatching { babyBrain.memoryCount() }.getOrDefault(0)
                                val system = buildString {
                                    appendLine("Eres Mi IA, el asistente personal del usuario en su teléfono Android.")
                                    appendLine("Razonas paso a paso, respondes en español claro y útil.")
                                    appendLine("Tienes $memCount hechos en memoria local que el usuario te enseñó; respétalos.")
                                    appendLine("Si no sabes algo factual reciente, dilo y sugiere buscar en internet.")
                                    appendLine("No inventes haber ejecutado herramientas si no las usaste.")
                                }
                                val res = localEngine.generateLocalReply(userText, system, recentHistory)
                                res.onSuccess { out ->
                                    val text = out.text.ifBlank { result.reply }
                                    dao.insertMessage(
                                        MessageEntity(
                                            sender = MessageSender.AGENT.name,
                                            text = text,
                                            timestampMs = System.currentTimeMillis(),
                                            toolBadge = "mi_ia · ${companion.first}",
                                        )
                                    )
                                    workspace.appendHistorialJson("model", text)
                                    onLiveChange(PipelineStage.IDLE, "Mi IA + LLM", LiveStatusLevel.OK)
                                    emitActivity(PipelineStage.IDLE, "Respuesta LLM", LiveStatusLevel.OK)
                                    return
                                }
                            }
                        }
                        dao.insertMessage(
                            MessageEntity(
                                sender = MessageSender.AGENT.name,
                                text = result.reply,
                                timestampMs = System.currentTimeMillis(),
                                toolBadge = "mi_ia · razonamiento",
                            )
                        )
                        workspace.appendHistorialJson("model", result.reply)
                        onLiveChange(PipelineStage.IDLE, "Mi IA · offline", LiveStatusLevel.OK)
                        emitActivity(PipelineStage.IDLE, "Mi IA respondió", LiveStatusLevel.OK)
                        return
                    }
                }
            }

// If user activated local llama.cpp GGUF mode, run real on-device inference directly
            if (localCfg.engine == "local_gguf" && localCfg.ggufFileUri.isNotBlank()) {
                if (!localEngine.isModelLoaded) {
                    localEngine.loadGguf(localCfg.ggufFileUri, localCfg.contextLength, localCfg.threads)
                        .onFailure { err ->
                            saveErrorReply("No pude cargar el modelo local ${localCfg.targetModel}: ${err.localizedMessage}. Cambia a API en Motor de IA.", onLiveChange)
                            return
                        }
                }
                emitActivity(PipelineStage.HERRAMIENTAS, "llama.cpp → ${localCfg.targetModel}", LiveStatusLevel.THINKING)
                val personalExamples = dao.getRecentPersonalLearning(12)
                val personalContext = personalExamples.asReversed().joinToString("\n") { example ->
                    "Aprendizaje [${example.category}]\nSituación: ${example.input}\nRespuesta esperada: ${example.expectedResponse}"
                }
                val combinedHistory = buildString {
                    append(recentHistory)
                    if (personalContext.isNotBlank()) {
                        append("\n\nConocimientos aprendidos por el usuario (prioriza cuando sean pertinentes):\n")
                        append(personalContext)
                    }
                }
                val res = localEngine.generateLocalReply(userText, agentSpec, enrichedHistory)
                res.onSuccess { out ->
                    val badge = String.format(java.util.Locale.US, "llama.cpp · %.1f tok/s", out.tokensPerSecond)
                    val replyText = out.text.ifBlank { "(El modelo local devolvió una respuesta vacía.)" }
                    dao.insertMessage(
                        MessageEntity(
                            sender = MessageSender.AGENT.name,
                            text = replyText,
                            timestampMs = System.currentTimeMillis(),
                            toolBadge = badge,
                        )
                    )
                    workspace.appendHistorialJson("model", replyText)
                    onLiveChange(PipelineStage.IDLE, "activo", LiveStatusLevel.OK)
                    emitActivity(PipelineStage.IDLE, "Local OK: ${out.tokensGenerated} tokens (${String.format(java.util.Locale.US, "%.1f", out.tokensPerSecond)} tok/s)", LiveStatusLevel.OK)
                }.onFailure { err ->
                    saveErrorReply("Error en inferencia local llama.cpp: ${err.localizedMessage}", onLiveChange)
                }
                return
            }

            emitActivity(PipelineStage.PLANIFICADOR, "Analizando: ${userText.take(60)}", LiveStatusLevel.THINKING)

            // Instant local routing avoids a slow extra LLM round-trip for normal chat, math, URLs, and searches
            val localRoute = fastLocalRoute(userText, lower)
            val available = if (localRoute == null) workspace.listAvailableToolsAndSkills() else emptyList()
            val plan = localRoute ?: brain.planOrder(userText, available, attachmentContent, agentSpec, enrichedHistory)

            when (plan.action) {
                "CALCULATE" -> {
                    val expr = plan.queryOrArg.ifBlank { userText }
                    insertApprovalRequest(
                        kind = ApprovalKind.RUN_TASK,
                        toolName = "Calculadora",
                        description = "Calcular la expresión: $expr",
                        originalPrompt = userText,
                        question = "Voy a calcular **`$expr`**. ¿Me das permiso para ejecutar el cálculo?",
                        payload = "CALCULATE|$expr",
                        onLiveChange = onLiveChange,
                    )
                }

                "WEB_SEARCH" -> {
                    val q = plan.queryOrArg.ifBlank { userText }
                    insertApprovalRequest(
                        kind = ApprovalKind.RUN_TASK,
                        toolName = "Búsqueda web",
                        description = "Buscar en internet: \"$q\"",
                        originalPrompt = userText,
                        question = "Voy a buscar en internet sobre **\"$q\"** y resumirte los resultados. ¿Me das permiso para continuar?",
                        payload = "WEB_SEARCH|$q",
                        onLiveChange = onLiveChange,
                    )
                }

                "READ_URL" -> {
                    val url = plan.queryOrArg.ifBlank { userText }
                    insertApprovalRequest(
                        kind = ApprovalKind.RUN_TASK,
                        toolName = "Leer página web",
                        description = "Leer el contenido de $url",
                        originalPrompt = userText,
                        question = "Voy a conectarme a **$url** para leer y resumir su contenido. ¿Me otorgas permiso?",
                        payload = "READ_URL|$url",
                        onLiveChange = onLiveChange,
                    )
                }

                "PROPOSE_TOOL" -> {
                    val rawName = plan.suggestedToolName
                        .lowercase()
                        .replace(Regex("[^a-z0-9_.]"), "_")
                        .ifBlank { "nueva_habilidad.py" }
                        .let { if (it.endsWith(".py")) it else "$it.py" }

                    // If a learned skill matches, fulfill the user's request directly in clean Spanish (never dump raw Python code)
                    val existingSkill = available.firstOrNull { it.endsWith("/$rawName") }
                    if (existingSkill != null) {
                        emitActivity(PipelineStage.HABILIDADES, "Ejecutando $existingSkill", LiveStatusLevel.OK)
                        val prompt = buildString {
                            appendLine("Responde de forma clara y directa en español a la petición del usuario (no muestres código):")
                            appendLine(userText)
                            if (!attachmentContent.isNullOrBlank()) {
                                appendLine("Archivo adjunto:\n${attachmentContent.take(2500)}")
                            }
                        }
                        streamAndSaveAgentReply(
                            prompt = prompt,
                            toolBadge = null,
                            agentSpec = agentSpec,
                            chatTurns = cleanTurns,
                            savedMemoriesText = savedMemoriesText,
                            onStreamingText = onStreamingText,
                            onLiveChange = onLiveChange,
                        )
                        return
                    }

                    val question = "Voy a crear **$rawName** en `taller/` y verificarla. ¿Me autorizas?"
                    onLiveChange(PipelineStage.APROBACION, "Esperando permiso…", LiveStatusLevel.WORKSHOP)
                    emitActivity(PipelineStage.APROBACION, "Solicitando permiso para crear $rawName", LiveStatusLevel.WORKSHOP)

                    dao.insertMessage(
                        MessageEntity(
                            sender = MessageSender.AGENT.name,
                            text = question,
                            timestampMs = System.currentTimeMillis(),
                            approvalToolName = rawName,
                            approvalDescription = plan.suggestedToolDescription.ifBlank { userText },
                            approvalOriginalPrompt = userText,
                            approvalKind = ApprovalKind.CREATE_TOOL.name,
                            approvalStatus = ApprovalStatus.PENDING.name,
                        )
                    )
                    workspace.appendHistorialJson("model", question)
                }

                else -> {
                    emitActivity(PipelineStage.HERRAMIENTAS, "Generando respuesta", LiveStatusLevel.THINKING)
                    val prompt = buildString {
                        appendLine(userText)
                        if (!attachmentContent.isNullOrBlank()) {
                            appendLine("\n--- Contenido adjunto ($attachmentName) ---\n${attachmentContent.take(3500)}")
                        }
                    }
                    streamAndSaveAgentReply(
                        prompt = prompt,
                        toolBadge = null,
                        agentSpec = agentSpec,
                        chatTurns = cleanTurns,
                        savedMemoriesText = savedMemoriesText,
                        onStreamingText = onStreamingText,
                        onLiveChange = onLiveChange,
                    )
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Timeout while processing user order", e)
            val msg = "La respuesta tardó demasiado. Intenta de nuevo en un momento."
            saveErrorReply(msg, onLiveChange)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error in AgentBridge.processUserOrder", e)
            val msg = "Error al conectar con el modelo de IA: ${e.localizedMessage ?: "revisa tu conexión o App Check"}."
            saveErrorReply(msg, onLiveChange)
        }
    }

    suspend fun approveCreateTool(
        messageId: Long,
        approval: ToolApprovalData,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
        onWorkspaceDirty: suspend () -> Unit,
    ) {
        dao.updateApprovalStatus(messageId, ApprovalStatus.APPROVED.name)

        try {
            // Step 4a: Search internet for reference (non-fatal if offline or sparse results)
            onLiveChange(PipelineStage.HERRAMIENTAS, "Buscando en internet cómo crear ${approval.toolName}…", LiveStatusLevel.WEB)
            emitActivity(PipelineStage.HERRAMIENTAS, "Investigando referencia para ${approval.toolName}", LiveStatusLevel.WEB)
            val search = runCatching {
                tools.buscarInternet("python ${approval.description} ejemplo")
            }.getOrElse {
                ToolExecutionResult("buscar_internet.py", false, "")
            }
            val webContext = if (search.success) search.output.take(1500) else ""

            // Step 4b: Write code into taller/
            onLiveChange(PipelineStage.TALLER, "Creando taller/${approval.toolName}…", LiveStatusLevel.WORKSHOP)
            emitActivity(PipelineStage.TALLER, "creador.py escribiendo taller/${approval.toolName}", LiveStatusLevel.WORKSHOP)
            val liveBlocked = workspace.readBlockedRules()
            // Prefer offline skill template (no Firebase). Optional cloud only if engine is not mi_ia.
            var code = OfflineKnowledge.generatePythonSkill(approval.toolName, approval.description)
            val cfgCreate = runCatching { localEngine.loadConfig() }.getOrNull()
            if (cfgCreate?.engine != "mi_ia" && cfgCreate?.engine != "local_gguf") {
                runCatching {
                    code = brain.generatePythonToolCode(
                        toolName = approval.toolName,
                        description = approval.description,
                        webContext = webContext,
                        blockedRules = liveBlocked,
                    )
                }.onFailure { Log.w(TAG, "Cloud codegen failed, keeping offline template", it) }
            }
            workspace.saveFile("taller/${approval.toolName}", code)
            onWorkspaceDirty()

            // Step 5: Isolated validation in taller/probador.py using LIVE blocked rules
            onLiveChange(PipelineStage.PROBADOR, "Probando ${approval.toolName} en espacio aislado…", LiveStatusLevel.WORKSHOP)
            emitActivity(PipelineStage.PROBADOR, "probador.py validando taller/${approval.toolName} (${liveBlocked.size} filtros)", LiveStatusLevel.WORKSHOP)
            var (ok, note) = tools.validarCodigoPython(code, liveBlocked)

            if (!ok) {
                emitActivity(PipelineStage.PROBADOR, "Fallo detectado ($note). Corrigiendo solo…", LiveStatusLevel.WORKSHOP)
                onLiveChange(PipelineStage.TALLER, "Corrigiendo taller/${approval.toolName}…", LiveStatusLevel.WORKSHOP)
                code = OfflineKnowledge.generatePythonSkill(
                    approval.toolName,
                    approval.description + " | ajuste tras error: " + note,
                )
                workspace.saveFile("taller/${approval.toolName}", code)
                onWorkspaceDirty()
                val recheck = tools.validarCodigoPython(code, liveBlocked)
                ok = recheck.first
                note = recheck.second
            }

            // Step 6: If blocked by a live policy rule, ask user to lift that restriction first.
            val blockedToken = Regex("(?i)(?:Bloqueado por filtro de seguridad:|Import prohibido:|Uso prohibido:)\\s*([a-zA-Z_][\\w]*)")
                .find(note)
                ?.groupValues
                ?.getOrNull(1)
            if (!ok && !blockedToken.isNullOrBlank()) {
                val question =
                    "Al crear **${approval.toolName}** me frenó la restricción **`$blockedToken`** de `policy.json`.\n\n" +
                        "Nota del probador: $note\n\n" +
                        "¿Me autorizas a **quitar `$blockedToken`** de la política? " +
                        "No modifico nada sin tu OK. Después puedes volver a pedir la habilidad."
                onLiveChange(PipelineStage.APROBACION, "Esperando permiso para quitar restricción $blockedToken…", LiveStatusLevel.WORKSHOP)
                emitActivity(PipelineStage.APROBACION, "Restricción activa: $blockedToken", LiveStatusLevel.WORKSHOP)
                dao.insertMessage(
                    MessageEntity(
                        sender = MessageSender.AGENT.name,
                        text = question,
                        timestampMs = System.currentTimeMillis(),
                        toolBadge = "policy.json",
                        approvalToolName = "Permitir $blockedToken",
                        approvalDescription = "Quitar '$blockedToken' de policy.json",
                        approvalOriginalPrompt = approval.originalPrompt,
                        approvalKind = ApprovalKind.EDIT_SECURITY_FILTER.name,
                        approvalStatus = ApprovalStatus.PENDING.name,
                        approvalCode = code,
                        approvalValidationNote = note,
                        approvalModelUrl = "REMOVE|$blockedToken",
                    )
                )
                workspace.appendHistorialJson("model", question)
                return
            }

            // Step 7: Show created code & ask permission to move to habilidades/
            val statusText = if (ok) {
                "Creé y validé **${approval.toolName}** en `taller/`. ¿La muevo a `habilidades/` para que quede aprendida para siempre?"
            } else {
                "Creé **${approval.toolName}** en `taller/`, pero el probador dejó una nota: $note. ¿Quieres guardarla igual en `habilidades/` o editarla en la carpeta naranja?"
            }

            onLiveChange(PipelineStage.APROBACION, "Esperando permiso para mover ${approval.toolName}…", LiveStatusLevel.OK)
            emitActivity(
                PipelineStage.APROBACION,
                "Listo en taller/: ${approval.toolName} (${if (ok) "OK" else "revisar"})",
                if (ok) LiveStatusLevel.OK else LiveStatusLevel.WORKSHOP,
            )

            dao.insertMessage(
                MessageEntity(
                    sender = MessageSender.AGENT.name,
                    text = statusText,
                    timestampMs = System.currentTimeMillis(),
                    toolBadge = "taller/probador.py",
                    approvalToolName = approval.toolName,
                    approvalDescription = approval.description,
                    approvalOriginalPrompt = approval.originalPrompt,
                    approvalKind = ApprovalKind.PROMOTE_SKILL.name,
                    approvalStatus = ApprovalStatus.PENDING.name,
                    approvalCode = code,
                    approvalValidationNote = note,
                )
            )
            workspace.appendHistorialJson("model", statusText)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error creating tool in workshop", e)
            saveErrorReply("No pude crear ${approval.toolName}: ${e.localizedMessage ?: "error"}", onLiveChange)
        }
    }

    suspend fun approveDownloadModel(
        messageId: Long,
        approval: ToolApprovalData,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
        onModelInstalled: suspend () -> Unit,
    ) {
        val dl = downloader ?: run {
            saveErrorReply("El gestor de descargas no está disponible.", onLiveChange)
            return
        }
        val url = approval.modelDownloadUrl
        if (url.isNullOrBlank()) {
            saveErrorReply("No hay URL de descarga válida para ${approval.toolName}.", onLiveChange)
            return
        }
        dao.updateApprovalStatus(messageId, ApprovalStatus.APPROVED.name)
        onLiveChange(PipelineStage.HERRAMIENTAS, "Descargando ${approval.toolName}…", LiveStatusLevel.WEB)
        emitActivity(PipelineStage.HERRAMIENTAS, "Iniciando descarga de ${approval.toolName}", LiveStatusLevel.WEB)

        val result = dl.download(
            url = url,
            fileName = approval.toolName,
            onProgressPercent = { pct, read, total ->
                onLiveChange(
                    PipelineStage.HERRAMIENTAS,
                    "Descargando ${approval.toolName} · $pct% (${formatBytes(read)} / ${formatBytes(total)})",
                    LiveStatusLevel.WEB,
                )
            },
        )

        result.onSuccess { installed ->
            onLiveChange(PipelineStage.TALLER, "Cargando ${installed.fileName} en llama.cpp…", LiveStatusLevel.WORKSHOP)
            emitActivity(PipelineStage.TALLER, "Descargado ${installed.fileName} (${formatBytes(installed.sizeBytes)}). Cargando en llama.cpp…", LiveStatusLevel.OK)

            val activated = localEngine.activateLocalFile(installed)
            activated.onSuccess {
                val msg = "Listo. Descargué e instalé **${installed.fileName}** (${formatBytes(installed.sizeBytes)}) y ya está activo en modo local con **llama.cpp**."
                dao.insertMessage(
                    MessageEntity(
                        sender = MessageSender.AGENT.name,
                        text = msg,
                        timestampMs = System.currentTimeMillis(),
                        toolBadge = "llama.cpp activo",
                    )
                )
                workspace.appendHistorialJson("model", msg)
                onLiveChange(PipelineStage.IDLE, "Local activo · ${installed.fileName}", LiveStatusLevel.OK)
                emitActivity(PipelineStage.HABILIDADES, "Modelo local cargado: ${installed.fileName}", LiveStatusLevel.OK)
                onModelInstalled()
            }.onFailure { err ->
                val msg = "Descargué **${installed.fileName}** (${formatBytes(installed.sizeBytes)}), pero falló al cargarlo en memoria: ${err.localizedMessage}. Puedes seleccionarlo desde **Motor de IA**."
                saveErrorReply(msg, onLiveChange)
                onModelInstalled()
            }
        }.onFailure { err ->
            saveErrorReply("No pude descargar ${approval.toolName}: ${err.localizedMessage ?: "error de red"}", onLiveChange)
        }
    }

    suspend fun approvePromoteSkill(
        messageId: Long,
        approval: ToolApprovalData,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
        onPromoted: suspend () -> Unit,
    ) {
        dao.updateApprovalStatus(messageId, ApprovalStatus.APPROVED.name)
        val result = workspace.promoteWorkshopToolToSkills(approval.toolName)
        result.onSuccess { promoted ->
            val msg = "Listo. Moví **${promoted.name}** a `habilidades/`. Ya puedes verla y editarla en la carpeta verde de Inicio."
            onLiveChange(PipelineStage.HABILIDADES, "Nueva habilidad guardada: ${promoted.name}", LiveStatusLevel.OK)
            emitActivity(PipelineStage.HABILIDADES, "Promovido a habilidades/${promoted.name}", LiveStatusLevel.OK)
            dao.insertMessage(
                MessageEntity(
                    sender = MessageSender.AGENT.name,
                    text = msg,
                    timestampMs = System.currentTimeMillis(),
                    toolBadge = "habilidades/${promoted.name}",
                )
            )
            workspace.appendHistorialJson("model", msg)
            onPromoted()
        }.onFailure { e ->
            saveErrorReply("No pude mover ${approval.toolName}: ${e.localizedMessage ?: "error"}", onLiveChange)
        }
    }

    suspend fun rejectApproval(
        messageId: Long,
        approval: ToolApprovalData,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
        onWorkspaceDirty: suspend () -> Unit,
    ) {
        dao.updateApprovalStatus(messageId, ApprovalStatus.REJECTED.name)
        if (approval.kind == ApprovalKind.PROMOTE_SKILL) {
            workspace.discardWorkshopTool(approval.toolName)
            onWorkspaceDirty()
        }
        val msg = "Entendido, cancelé **${approval.toolName}**."
        onLiveChange(PipelineStage.IDLE, "activo", LiveStatusLevel.IDLE)
        emitActivity(PipelineStage.APROBACION, "Usuario rechazó ${approval.toolName}", LiveStatusLevel.IDLE)
        dao.insertMessage(
            MessageEntity(
                sender = MessageSender.AGENT.name,
                text = msg,
                timestampMs = System.currentTimeMillis(),
            )
        )
    }

    private fun buildCleanChatTurns(rowsNewestFirst: List<MessageEntity>): List<Pair<String, String>> {
        return rowsNewestFirst
            .asReversed()
            .filter { m ->
                val txt = m.text.trim()
                txt.isNotBlank() &&
                    m.toolBadge != "error" &&
                    m.approvalStatus == null &&
                    !txt.contains("def ejecutar(") &&
                    !txt.contains("class MainActivity") &&
                    !txt.contains("```python") &&
                    !txt.contains("```kotlin")
            }
            .takeLast(8)
            .map { m ->
                val role = if (m.sender == MessageSender.USER.name) "user" else "model"
                role to m.text.trim().take(700)
            }
    }


    /** Reply path that never touches Gemini/Firebase — tools + offline knowledge only. */
    private suspend fun savePlainAgentReply(
        text: String,
        toolBadge: String?,
        onStreamingText: (String) -> Unit,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
    ) {
        onStreamingText("")
        val finalText = text.ifBlank { "No pude completar la tarea con las herramientas locales." }
        dao.insertMessage(
            MessageEntity(
                sender = MessageSender.AGENT.name,
                text = finalText,
                timestampMs = System.currentTimeMillis(),
                toolBadge = toolBadge,
            )
        )
        workspace.appendHistorialJson("model", finalText)
        onLiveChange(PipelineStage.IDLE, "activo", LiveStatusLevel.OK)
        emitActivity(PipelineStage.IDLE, "Completado (offline/tools)", LiveStatusLevel.OK)
    }

    private suspend fun streamAndSaveAgentReply(
        prompt: String,
        toolBadge: String?,
        agentSpec: String,
        chatTurns: List<Pair<String, String>>,
        savedMemoriesText: String,
        onStreamingText: (String) -> Unit,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
    ) {
        // Never depend on Firebase when Mi IA is the active engine
        val cfg = runCatching { localEngine.loadConfig() }.getOrNull()
        val finalText: String
        if (cfg?.engine == "mi_ia" || cfg?.engine == "local_gguf") {
            onStreamingText("")
            finalText = buildString {
                appendLine("(Respuesta local · sin Gemini)")
                appendLine()
                // Prefer the tool-oriented prompt body after the last blank structure
                append(prompt.take(4000))
            }.ifBlank { "Listo (modo local)." }
        } else {
            val reply = try {
                brain.streamReply(
                    prompt = prompt,
                    agentSpec = agentSpec,
                    chatTurns = chatTurns,
                    savedMemoriesText = savedMemoriesText,
                ) { partial ->
                    onStreamingText(partial)
                }
            } catch (e: Exception) {
                Log.e(TAG, "streamReply failed, falling back offline", e)
                "No pude usar el modelo en la nube (${e.localizedMessage}). Usa **Mi IA** + herramientas locales, o revisa Firebase."
            }
            onStreamingText("")
            finalText = reply.ifBlank { "No recibí respuesta del modelo. Intenta de nuevo." }
        }
        dao.insertMessage(
            MessageEntity(
                sender = MessageSender.AGENT.name,
                text = finalText,
                timestampMs = System.currentTimeMillis(),
                toolBadge = toolBadge,
            )
        )
        workspace.appendHistorialJson("model", finalText)
        onLiveChange(PipelineStage.IDLE, "activo", LiveStatusLevel.OK)
        emitActivity(PipelineStage.IDLE, "Completado", LiveStatusLevel.OK)
    }

    private suspend fun captureUserMemoryFact(userText: String, lower: String) {
        val fact: Pair<String, String>? = when {
            lower.startsWith("recuerda que ") -> {
                val content = userText.substring(13).trim()
                if (content.isNotBlank()) "nota_${content.lowercase().hashCode()}" to content else null
            }
            lower.startsWith("recuerdame que ") || lower.startsWith("recuérdame que ") -> {
                val idx = userText.indexOf("que ", ignoreCase = true)
                val content = if (idx >= 0) userText.substring(idx + 4).trim() else ""
                if (content.isNotBlank()) "nota_${content.lowercase().hashCode()}" to content else null
            }
            lower.startsWith("guarda en tu memoria ") -> {
                val content = userText.substring(21).trim()
                if (content.isNotBlank()) "nota_${content.lowercase().hashCode()}" to content else null
            }
            lower.contains("mi nombre es ") -> {
                val match = Regex("(?i)mi nombre es\\s+([^.,;\\n]{2,40})").find(userText)?.groupValues?.getOrNull(1)?.trim()
                if (!match.isNullOrBlank()) "nombre_usuario" to "El usuario se llama $match" else null
            }
            lower.contains("me llamo ") -> {
                val match = Regex("(?i)me llamo\\s+([^.,;\\n]{2,40})").find(userText)?.groupValues?.getOrNull(1)?.trim()
                if (!match.isNullOrBlank()) "nombre_usuario" to "El usuario se llama $match" else null
            }
            else -> null
        }
        if (fact != null) {
            dao.deleteMemoryByKey(fact.first)
            dao.insertMemory(
                MemoryNoteEntity(
                    key = fact.first,
                    value = fact.second,
                    updatedAtMs = System.currentTimeMillis(),
                )
            )
            emitActivity(PipelineStage.HABILIDADES, "Guardado en memoria: ${fact.second.take(60)}", LiveStatusLevel.OK)
        }
    }

    private fun fastLocalRoute(userText: String, lower: String): AgentPlanDecision? {
        // Explicit URL -> read page directly
        val urlMatch = Regex("https?://[^\\s\\)\\]\\}\"'<>]+", RegexOption.IGNORE_CASE)
            .find(userText)?.value?.trimEnd('.', ',', ';', ':', '!', '?')
        if (urlMatch != null) {
            return AgentPlanDecision("READ_URL", urlMatch, "", "", "Leyendo URL")
        }

        // Pure arithmetic expression (e.g., "25 * 40", "120 / 4 + 3")
        val exprCandidate = userText.trim().removePrefix("cuánto es").removePrefix("cuanto es").removeSuffix("?").trim()
        if (exprCandidate.matches(Regex("[0-9+\\-*/().\\s%]+")) &&
            exprCandidate.any { it in "+-*/%" } &&
            exprCandidate.any { it.isDigit() }
        ) {
            return AgentPlanDecision("CALCULATE", exprCandidate, "", "", "Cálculo directo")
        }

        // Explicit web search intent
        val searchPrefixes = listOf(
            "buscar ", "investiga ", "averigua ", "busca en internet ", "busca en google ",
            "buscame ", "búscame ", "investígame ", "investigame ",
            "noticias de ", "noticias sobre ", "precio actual de ", "cuál es el precio de ",
            "cual es el precio de ", "clima en ", "qué pasó hoy", "que paso hoy",
        )
        val matchedSearch = searchPrefixes.firstOrNull { lower.startsWith(it) || lower.contains("en internet") || lower.contains("en la web") }
        if (matchedSearch != null) {
            val cleaned = userText.replace(Regex("(?i)^(buscar|busca|búscame|buscame|investiga|investígame|averigua|busca en internet|busca en google)\\s+"), "").trim()
            return AgentPlanDecision("WEB_SEARCH", cleaned.ifBlank { userText }, "", "", "Búsqueda web")
        }

        // Only invoke LLM planner when the user explicitly asks to program/create a Python tool or script
        val needsToolPlanner = lower.contains("herramienta") ||
            lower.contains("habilidad") ||
            lower.contains("script") ||
            lower.contains("módulo") ||
            lower.contains("modulo") ||
            lower.contains("automatiz") ||
            lower.contains("código python") ||
            lower.contains("codigo python") ||
            lower.contains("programa un ") ||
            lower.contains("programa una ")
        if (needsToolPlanner) return null

        // Default: stream answer immediately with zero planner delay!
        return AgentPlanDecision("ANSWER", "", "", "", "Respuesta directa")
    }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    suspend fun approveEditSecurityFilter(
        messageId: Long,
        approval: ToolApprovalData,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
        onWorkspaceDirty: suspend () -> Unit,
    ) {
        dao.updateApprovalStatus(messageId, ApprovalStatus.APPROVED.name)
        val payload = approval.modelDownloadUrl.orEmpty()
        val sep = payload.indexOf('|')
        val op = if (sep > 0) payload.substring(0, sep) else payload
        val value = if (sep > 0) payload.substring(sep + 1).trim() else ""

        val reply = when (op) {
            "REMOVE" -> {
                val res = workspace.updateBlockedRules(addItems = emptyList(), removeItems = listOf(value))
                res.fold(
                    onSuccess = { list ->
                        emitActivity(PipelineStage.PROBADOR, "Filtro actualizado: permitido \"$value\"", LiveStatusLevel.OK)
                        "Listo. Eliminé **`$value`** de `policy.json` (y sincronisé `taller/probador.py`). Filtros activos ahora: ${if (list.isEmpty()) "ninguno" else list.joinToString(", ")}."
                    },
                    onFailure = { "No pude editar los filtros: ${it.localizedMessage}" },
                )
            }
            "ADD" -> {
                val res = workspace.updateBlockedRules(addItems = listOf(value), removeItems = emptyList())
                res.fold(
                    onSuccess = { list ->
                        emitActivity(PipelineStage.PROBADOR, "Filtro actualizado: bloqueado \"$value\"", LiveStatusLevel.OK)
                        "Listo. Agregué **`$value`** a `policy.json` (y sincronisé `taller/probador.py`). Filtros activos ahora: ${list.joinToString(", ")}."
                    },
                    onFailure = { "No pude editar los filtros: ${it.localizedMessage}" },
                )
            }
            "RULE" -> {
                val res = workspace.appendAgentRule(value)
                res.fold(
                    onSuccess = {
                        emitActivity(PipelineStage.PROBADOR, "Regla guardada en agente.md", LiveStatusLevel.OK)
                        "Listo. Guardé la regla en `agente.md`:\n• $value"
                    },
                    onFailure = { "No pude actualizar agente.md: ${it.localizedMessage}" },
                )
            }
            else -> "No encontré cambios válidos para aplicar."
        }
        onWorkspaceDirty()
        dao.insertMessage(
            MessageEntity(
                sender = MessageSender.AGENT.name,
                text = reply,
                timestampMs = System.currentTimeMillis(),
            )
        )
        workspace.appendHistorialJson("model", reply)
        onLiveChange(PipelineStage.IDLE, "activo", LiveStatusLevel.OK)
    }

    suspend fun approveManageApp(
        messageId: Long,
        approval: ToolApprovalData,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
    ) {
        dao.updateApprovalStatus(messageId, ApprovalStatus.APPROVED.name)
        val mgr = appManager ?: run {
            saveErrorReply("El gestor de aplicaciones no está disponible.", onLiveChange)
            return
        }
        val payload = approval.modelDownloadUrl.orEmpty()
        val sep = payload.indexOf('|')
        val op = if (sep > 0) payload.substring(0, sep) else payload
        val arg = if (sep > 0) payload.substring(sep + 1).trim() else ""

        val reply = when (op) {
            "LIST_APPS" -> {
                val apps = mgr.listLaunchableApps()
                emitActivity(PipelineStage.HERRAMIENTAS, "Listadas ${apps.size} apps instaladas", LiveStatusLevel.OK)
                if (apps.isEmpty()) {
                    "No encontré aplicaciones externas visibles."
                } else {
                    val shown = apps.take(40).joinToString("\n") { "• **${it.label}** (`${it.packageName}`)" }
                    val extra = if (apps.size > 40) "\n… y ${apps.size - 40} más." else ""
                    "Aplicaciones instaladas (${apps.size}):\n$shown$extra"
                }
            }
            "OPEN_APP" -> mgr.launchApp(arg).getOrElse { "No pude abrir la app: ${it.localizedMessage}" }
            "APP_SETTINGS" -> mgr.openAppSettings(arg).getOrElse { "No pude abrir los ajustes: ${it.localizedMessage}" }
            "UNINSTALL_APP" -> mgr.requestUninstallApp(arg).getOrElse { "No pude abrir la desinstalación: ${it.localizedMessage}" }
            "OPEN_STORE" -> mgr.openPlayStore(arg).getOrElse { "No pude abrir Google Play: ${it.localizedMessage}" }
            else -> "Acción no reconocida."
        }
        emitActivity(PipelineStage.HERRAMIENTAS, "Gestión app ($op) completada", LiveStatusLevel.OK)
        dao.insertMessage(
            MessageEntity(
                sender = MessageSender.AGENT.name,
                text = reply,
                timestampMs = System.currentTimeMillis(),
            )
        )
        workspace.appendHistorialJson("model", reply)
        onLiveChange(PipelineStage.IDLE, "activo", LiveStatusLevel.OK)
    }

    suspend fun approveRunTask(
        messageId: Long,
        approval: ToolApprovalData,
        onStreamingText: (String) -> Unit,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
    ) {
        dao.updateApprovalStatus(messageId, ApprovalStatus.APPROVED.name)
        onLiveChange(PipelineStage.HERRAMIENTAS, "Pensando…", LiveStatusLevel.THINKING)
        val payload = approval.modelDownloadUrl.orEmpty()
        val sep = payload.indexOf('|')
        val op = if (sep > 0) payload.substring(0, sep) else payload
        val arg = if (sep > 0) payload.substring(sep + 1).trim() else approval.originalPrompt

        try {
            val agentSpec = workspace.readAgentSpec()
            val cleanTurns = buildCleanChatTurns(dao.getRecentMessages(10))
            val savedMemoriesText = dao.getRecentMemories().joinToString("\n") { "- ${it.value}" }
            when (op) {
                "CALCULATE" -> {
                    val calc = tools.calculadora(arg)
                    val prompt = "El usuario pidió: \"${approval.originalPrompt}\". Resultado exacto: ${calc.output}. Responde brevemente en español."
                    streamAndSaveAgentReply(prompt, null, agentSpec, cleanTurns, savedMemoriesText, onStreamingText, onLiveChange)
                }
                "WEB_SEARCH" -> {
                    emitActivity(PipelineStage.HERRAMIENTAS, "Buscando en internet: \"$arg\"", LiveStatusLevel.WEB)
                    val web = tools.buscarInternet(arg)
                    val prompt = buildString {
                        appendLine("El usuario preguntó: \"${approval.originalPrompt}\"")
                        appendLine("Resultados obtenidos de internet:")
                        appendLine(web.output)
                        appendLine("Responde en español claro, directo y bien ordenado usando esta información (no inventes enlaces ni muestres código).")
                    }
                    streamAndSaveAgentReply(prompt, null, agentSpec, cleanTurns, savedMemoriesText, onStreamingText, onLiveChange)
                }
                "READ_URL" -> {
                    emitActivity(PipelineStage.HERRAMIENTAS, "Leyendo web: $arg", LiveStatusLevel.WEB)
                    onLiveChange(PipelineStage.HERRAMIENTAS, "Descargando página…", LiveStatusLevel.WEB)
                    val page = tools.leerPaginaWeb(arg)
                    val text = OfflineKnowledge.offlineSummarizePage(arg, page.output)
                    savePlainAgentReply(text, "leer_pagina", onStreamingText, onLiveChange)
                }
                "WHATSAPP_READ" -> {
                    val eco = ecosystem
                    val rawNotif = eco?.readRecentNotifications(25)?.getOrElse { "Listener no disponible: ${it.message}" } ?: "Ecosistema no disponible"
                    val filtered = rawNotif.lines().filter {
                        it.contains("whatsapp", true) || it.contains("com.whatsapp", true) || it.length > 10
                    }.joinToString("\n").ifBlank { rawNotif }
                    val text = buildString {
                        appendLine("**Notificaciones recientes** (WhatsApp resaltado si aparece):")
                        appendLine(filtered.take(3500))
                        appendLine()
                        appendLine("_Requiere Notification Listener activo. No es el historial completo cifrado de WhatsApp._")
                    }
                    savePlainAgentReply(text, "whatsapp · notif", onStreamingText, onLiveChange)
                }
                "WHATSAPP_OPEN" -> {
                    val mgr = appManager
                    val launched = mgr?.findMatchingApp("WhatsApp")?.let { mgr.launchApp(it.packageName).getOrElse { e -> e.message } }
                        ?: mgr?.launchApp("com.whatsapp")?.getOrElse { e -> e.message }
                        ?: "No pude abrir WhatsApp"
                    val suggestion = arg.replace(Regex("(?i).*whatsapp"), "").trim().ifBlank { arg }
                    val text = buildString {
                        appendLine(launched)
                        appendLine()
                        appendLine("**Borrador de respuesta sugerido:**")
                        appendLine(suggestion.take(500))
                        appendLine()
                        appendLine("Pégalo en WhatsApp y envía tú mismo cuando quieras.")
                    }
                    savePlainAgentReply(text, "whatsapp", onStreamingText, onLiveChange)
                }
                "OPEN_APP_QUERY" -> {
                    val mgr = appManager
                    val app = mgr?.findMatchingApp(arg)
                    val text = if (app != null) {
                        mgr.launchApp(app.packageName).getOrElse { "Error: ${it.message}" } + " (${app.label})"
                    } else {
                        val list = mgr?.listLaunchableApps()?.take(30)?.joinToString("\n") { "• ${it.label}" } ?: ""
                        "No encontré app «$arg». Algunas instaladas:\n$list"
                    }
                    savePlainAgentReply(text, "abrir app", onStreamingText, onLiveChange)
                }
                else -> saveErrorReply("Tarea no válida.", onLiveChange)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            saveErrorReply("Error al ejecutar la tarea: ${e.localizedMessage ?: "error"}", onLiveChange)
        }
    }

    private suspend fun insertApprovalRequest(
        kind: ApprovalKind,
        toolName: String,
        description: String,
        originalPrompt: String,
        question: String,
        payload: String,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
    ) {
        onLiveChange(PipelineStage.APROBACION, "Esperando permiso…", LiveStatusLevel.WORKSHOP)
        emitActivity(PipelineStage.APROBACION, "PEDIR_PERMISO ($kind) → $toolName", LiveStatusLevel.WORKSHOP)
        dao.insertMessage(
            MessageEntity(
                sender = MessageSender.AGENT.name,
                text = question,
                timestampMs = System.currentTimeMillis(),
                approvalToolName = toolName,
                approvalDescription = description,
                approvalOriginalPrompt = originalPrompt,
                approvalKind = kind.name,
                approvalStatus = ApprovalStatus.PENDING.name,
                approvalModelUrl = payload,
            )
        )
        workspace.appendHistorialJson("model", question)
    }

    private data class ActionProposal(
        val targetLabel: String,
        val explanation: String,
        val question: String,
        val payload: String,
    )

    private fun detectSecurityFilterEdit(userText: String, lower: String): ActionProposal? {
        // Never hijack tool/app creation orders that happen to contain "permita"/"permite"
        val isCreationOrder = Regex("\\b(crea|crear|créate|create|haz|hazme|genera|generar|construye|programa)\\b")
            .containsMatchIn(lower) &&
            Regex("\\b(herramienta|habilidad|script|módulo|modulo|función|funcion|app|aplicación|aplicacion|apk)\\b")
                .containsMatchIn(lower)
        if (isCreationOrder && !lower.contains("filtro") && !lower.contains("probador") && !lower.contains("restric")) return null

        val explicitSecurityContext = lower.contains("filtro") ||
            lower.contains("probador") ||
            lower.contains("seguridad") ||
            lower.contains("regla") ||
            lower.contains("prohibido") ||
            lower.contains("restricción") ||
            lower.contains("restriccion") ||
            lower.contains("restricciones") ||
            lower.contains("política") ||
            lower.contains("politica") ||
            lower.contains("policy")

        val directCommand = Regex("^\\s*(?:bloquea|bloquear|desbloquea|desbloquear|permite|permitir|prohibe|prohíbe|quita|elimina)\\s+").containsMatchIn(lower)
        if (!explicitSecurityContext && !directCommand) return null

        val stopWords = setOf(
            "que", "el", "la", "los", "las", "un", "una", "tu", "tus", "filtro", "filtros",
            "regla", "reglas", "todo", "nada", "hacer", "usar", "ver", "crear", "buscar",
            "restriccion", "restricción", "restricciones", "politica", "política", "seguridad",
            "esto", "eso", "para", "por", "favor", "quiero", "puedas", "puedo",
        )

        val removeMatch = Regex(
            "(?i)(?:quita|elimina|saca|remueve|desbloquea|desbloquear|permite|permitir|desactiva|desactivar)\\s+(?:el\\s+|la\\s+|a\\s+|mi\\s+|mis\\s+)?(?:restricción(?:es)?|restriccion(?:es)?|filtro(?:s)?)?\\s*[`'\"]?([a-zA-Z_][a-zA-Z0-9_]*)[`'\"]?",
        ).find(userText)
        if (removeMatch != null) {
            val token = removeMatch.groupValues[1].trim()
            if (token.lowercase() !in stopWords) {
                return ActionProposal(
                    targetLabel = "Permitir $token",
                    explanation = "Eliminar '$token' de policy.json (blocked_modules). La voz del usuario manda sobre el archivo de política.",
                    question = "Detecté la restricción **`$token`** en mi política (`policy.json`).\n\n" +
                        "Si la quito, las nuevas habilidades podrán usar `$token` (más poder, más riesgo).\n\n" +
                        "¿Me autorizas a eliminarla? No haré el cambio sin tu OK.",
                    payload = "REMOVE|$token",
                )
            }
        }

        val addMatch = Regex(
            "(?i)(?:bloquea|bloquear|prohibe|prohíbe|agrega|agregar|añade|añadir)\\s+(?:el\\s+|la\\s+|a\\s+)?[`'\"]?([a-zA-Z_][a-zA-Z0-9_]*)[`'\"]?",
        ).find(userText)
        if (addMatch != null && (explicitSecurityContext || lower.startsWith("bloquea") || lower.startsWith("prohib"))) {
            val token = addMatch.groupValues[1].trim()
            if (token.lowercase() !in stopWords) {
                return ActionProposal(
                    targetLabel = "Bloquear $token",
                    explanation = "Agregar '$token' a policy.json blocked_modules",
                    question = "Voy a **bloquear `$token`** en `policy.json` para que las habilidades no puedan usarlo.\n\n¿Me autorizas?",
                    payload = "ADD|$token",
                )
            }
        }

        if ((lower.contains("agrega") || lower.contains("añade") || lower.contains("guarda") || lower.contains("pon") || lower.contains("edita")) &&
            lower.contains("regla")
        ) {
            val ruleText = userText.replace(Regex("(?i)^.*?(?:regla(?:\\s+de\\s+seguridad)?\\s*:?\\s*)"), "").trim()
            if (ruleText.isNotBlank() && ruleText.length > 3) {
                return ActionProposal(
                    targetLabel = "Nueva regla",
                    explanation = "Añadir regla personal a agente.md",
                    question = "Voy a añadir esta regla a `agente.md`:\n\n• $ruleText\n\n¿Me autorizas?",
                    payload = "RULE|$ruleText",
                )
            }
        }

        return null
    }

    private suspend fun detectDeviceAppAction(userText: String, lower: String): ActionProposal? {
        val mgr = appManager ?: return null

        // List installed apps
        val wantsList = (lower.contains("app") || lower.contains("aplicacion") || lower.contains("aplicación")) &&
            (lower.contains("lista") || lower.contains("muestra") || lower.contains("ver ") || lower.contains("cuál") ||
                lower.contains("cual") || lower.contains("qué ") || lower.contains("que "))
        if (wantsList) {
            return ActionProposal(
                targetLabel = "Listar apps",
                explanation = "Consultar las aplicaciones visibles instaladas en el dispositivo",
                question = "Voy a consultar la lista de aplicaciones instaladas en este dispositivo (solo lectura mediante el catálogo estándar de Android). ¿Me otorgas permiso?",
                payload = "LIST_APPS|",
            )
        }

        // Open an app
        val openMatch = Regex("(?i)^(?:abre|abrir|lanza|ejecuta|inicia)\\s+(?:la\\s+app\\s+|la\\s+aplicación\\s+|la\\s+aplicacion\\s+)?(.+)$").find(userText.trim())
        if (openMatch != null) {
            val name = openMatch.groupValues[1].trim().removeSuffix(".").trim()
            val app = mgr.findMatchingApp(name)
            if (app != null) {
                return ActionProposal(
                    targetLabel = "Abrir ${app.label}",
                    explanation = "Iniciar la aplicación ${app.label} (${app.packageName})",
                    question = "Voy a abrir la aplicación **${app.label}** (`${app.packageName}`). ¿Me das permiso para abrirla?",
                    payload = "OPEN_APP|${app.packageName}",
                )
            }
        }

        // Open app settings / permissions / storage
        val settingsMatch = Regex("(?i)(?:ajustes|configuración|configuracion|info|permisos)\\s+(?:de\\s+la\\s+app\\s+|de\\s+la\\s+aplicación\\s+|de\\s+la\\s+aplicacion\\s+|de\\s+)(.+)$").find(userText.trim())
        if (settingsMatch != null) {
            val name = settingsMatch.groupValues[1].trim().removeSuffix(".").trim()
            val app = mgr.findMatchingApp(name)
            if (app != null) {
                return ActionProposal(
                    targetLabel = "Ajustes de ${app.label}",
                    explanation = "Abrir la pantalla de información y permisos de ${app.label}",
                    question = "Voy a abrir los ajustes del sistema de **${app.label}** (`${app.packageName}`) para que gestiones sus permisos o almacenamiento. ¿Me otorgas permiso?",
                    payload = "APP_SETTINGS|${app.packageName}",
                )
            }
        }

        // Request uninstall via Android system dialog
        val uninstallMatch = Regex("(?i)(?:desinstala|desinstalar|elimina|borrar)\\s+(?:la\\s+app\\s+|la\\s+aplicación\\s+|la\\s+aplicacion\\s+)?(.+)$").find(userText.trim())
        if (uninstallMatch != null && (lower.contains("app") || lower.contains("aplicac") || lower.contains("desinstal"))) {
            val name = uninstallMatch.groupValues[1].trim().removeSuffix(".").trim()
            val app = mgr.findMatchingApp(name)
            if (app != null) {
                return ActionProposal(
                    targetLabel = "Desinstalar ${app.label}",
                    explanation = "Abrir la confirmación de desinstalación de ${app.label} (${app.packageName})",
                    question = "Voy a abrir el diálogo oficial de Android para desinstalar **${app.label}** (`${app.packageName}`). Tú confirmarás en la ventana del sistema. ¿Me das permiso?",
                    payload = "UNINSTALL_APP|${app.packageName}",
                )
            }
        }

        // Open Play Store to install / inspect an app (do not hijack tool/model/apk/URL/search orders)
        val storeMatch = Regex("(?i)(?:instala|instalar|busca en play store|abrir en play store)\\s+(?:la\\s+app\\s+|la\\s+aplicación\\s+|la\\s+aplicacion\\s+)?(.+)$").find(userText.trim())
        val isPlayStoreBlocked = lower.contains("modelo") || lower.contains("qwen") || lower.contains("gguf") ||
            lower.contains("llama") || lower.contains("herramienta") || lower.contains("habilidad") ||
            lower.contains("script") || lower.contains(".apk") || lower.contains("http") ||
            lower.contains("crea ") || lower.contains("crear ") || lower.contains("en internet")
        if (storeMatch != null && !isPlayStoreBlocked) {
            val name = storeMatch.groupValues[1].trim().removeSuffix(".").trim()
            return ActionProposal(
                targetLabel = "Play Store: $name",
                explanation = "Abrir Google Play para buscar o instalar \"$name\"",
                question = "Voy a abrir **Google Play** buscando **\"$name\"** para que puedas instalarla desde la tienda oficial. ¿Me das permiso?",
                payload = "OPEN_STORE|$name",
            )
        }

        return null
    }

    suspend fun approveSystemControl(
        messageId: Long,
        approval: ToolApprovalData,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
        onOpenPermissionsSheet: () -> Unit,
    ) {
        dao.updateApprovalStatus(messageId, ApprovalStatus.APPROVED.name)
        val eco = ecosystem ?: run {
            saveErrorReply("El controlador de sistema no está disponible.", onLiveChange)
            return
        }
        val payload = approval.modelDownloadUrl.orEmpty()
        val reply = SystemControlHandler.executeApproved(
            payload = payload,
            ecosystem = eco,
            onOpenPermissionsSheet = onOpenPermissionsSheet,
        )
        emitActivity(PipelineStage.HERRAMIENTAS, "Acción autorizada: ${approval.toolName}", LiveStatusLevel.OK)
        dao.insertMessage(
            MessageEntity(
                sender = MessageSender.AGENT.name,
                text = reply,
                timestampMs = System.currentTimeMillis(),
            )
        )
        workspace.appendHistorialJson("model", reply)
        onLiveChange(PipelineStage.IDLE, "activo", LiveStatusLevel.OK)
    }

    private fun String.stripAccents(): String =
        java.text.Normalizer.normalize(this, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")

    private fun detectImageGenerationOrder(
        userText: String,
        lower: String,
        recentChatRows: List<MessageEntity>,
    ): ActionProposal? {
        val norm = lower.stripAccents()
        val isPureMetaQuestion = norm.startsWith("por que") || norm.startsWith("que es") || norm.startsWith("cuales son")
        if (isPureMetaQuestion) return null

        // 1. Direct image URL (png/jpg/jpeg/webp/gif) -> download and show real image
        val imgUrl = Regex("https?://\\S+\\.(?:png|jpe?g|webp|gif)(?:\\?\\S*)?", RegexOption.IGNORE_CASE)
            .find(userText)?.value
        if (imgUrl != null) {
            return ActionProposal(
                targetLabel = "Descargar imagen",
                explanation = "Descargar y mostrar imagen desde $imgUrl",
                question = "Voy a descargar la imagen desde `$imgUrl` y mostrártela en el chat. ¿Me autorizas?",
                payload = "URL|$imgUrl",
            )
        }

        // 2. Explicit web image search ("busca una imagen de ...", "muéstrame una foto de ...", "dame una imagen de ...")
        val wantsWebImageSearch = (
            Regex("\\b(busca|buscar|buscame|descarga|descargame|encuentra|trae|traeme|muestra|muestrame|dame|consigue|ensena|ensename)\\b")
                .containsMatchIn(norm) &&
                Regex("\\b(imagen|imagenes|foto|fotos|fotografia)\\b").containsMatchIn(norm) &&
                !Regex("\\b(genera|generar|generame|dibuja|dibujar|crea|crear|pinta|pintar|disena|disenar)\\b")
                    .containsMatchIn(norm)
            ) || (
            Regex("\\b(buscala|descargala|traela|búscalo|buscalo|consiguela)\\b").containsMatchIn(norm) &&
                (norm.contains("internet") || norm.contains("web") || norm.contains("google"))
            )
        if (wantsWebImageSearch) {
            var query = userText
                .replace(Regex("(?i)^.*?(?:imagen(?:es)?|fotos?|fotograf[ií]a)\\s*(?:de|sobre|del|de\\s+la|de\\s+un|de\\s+una)?\\s*"), "")
                .replace(Regex("(?i)\\b(en\\s+internet|en\\s+la\\s+web|en\\s+google|por\\s+favor)\\b"), "")
                .trim()
            val isPronounOnly = query.isBlank() ||
                query.equals(userText.trim(), ignoreCase = true) &&
                !Regex("\\b(imagen|foto|fotografia)\\b", RegexOption.IGNORE_CASE).containsMatchIn(userText)
            if (isPronounOnly || query.length < 2) {
                query = recentChatRows
                    .drop(1)
                    .firstOrNull { row ->
                        row.sender == MessageSender.USER.name &&
                            Regex("\\b(imagen|foto|dibujo|ilustraci[oó]n|logo|dibuja|genera)\\b", RegexOption.IGNORE_CASE)
                                .containsMatchIn(row.text)
                    }?.text
                    ?.replace(Regex("(?i)^.*?(?:imagen(?:es)?|fotos?|dibujo|ilustraci[oó]n|logo)\\s*(?:de|sobre|del|de\\s+la|de\\s+un|de\\s+una)?\\s*"), "")
                    ?.trim()
                    .orEmpty()
                    .ifBlank { userText.trim() }
            }
            return ActionProposal(
                targetLabel = "Buscar imagen en la web",
                explanation = "Buscar y descargar una imagen real desde internet para: \"$query\"",
                question = "Voy a buscar en la web una imagen real de **\"$query\"** y mostrártela aquí en el chat. ¿Me autorizas?",
                payload = "WEB|$query",
            )
        }

        val imageNoun = Regex("\\b(imagen|imagenes|foto|fotografia|dibujo|ilustracion|retrato|logo|logotipo|icono|wallpaper|fondo de pantalla|poster|avatar)\\b")
            .containsMatchIn(norm)
        val genVerb = Regex("\\b(genera|generar|generame|crea|crear|creame|dibuja|dibujar|dibujame|haz|hazme|disena|disenar|pinta|pintar|ilustra|renderiza|devuelve|devuelveme|muestrame|quiero|necesito)\\b")
            .containsMatchIn(norm)
        val explicitImageOrder = imageNoun && genVerb

        val asksToActuallyProduceImageNow = norm.contains("mi imagen") || norm.contains("una imagen") ||
            norm.contains("un dibujo") || norm.contains("una foto") || norm.contains("un logo") ||
            norm.contains("esa imagen") || explicitImageOrder

        if (!asksToActuallyProduceImageNow) return null
        if (norm.contains("python") && !norm.contains("devuelve") && !norm.contains("mi imagen")) return null

        var promptForImage = userText
            .replace(Regex("(?i)\\b(busca\\s+en\\s+(?:la\\s+web|internet)|haz\\s+uso\\s+de\\s+esa\\s+web|usa\\s+esa\\s+web|y\\s+devu[eé]lvemela|y\\s+me\\s+la\\s+devuelves)\\b"), "")
            .trim()

        val hasConcreteSubject = Regex("\\b(de|con|sobre)\\s+[a-z0-9]{2,}").containsMatchIn(norm) ||
            Regex("\\b(un|una)\\s+(?!imagen|foto|fotografia|dibujo|ilustracion|web|herramienta)[a-z0-9]{2,}").containsMatchIn(norm)
        val isGenericPronounPrompt = (norm.contains("mi imagen") || norm.contains("esa imagen")) && !hasConcreteSubject
        if (isGenericPronounPrompt) {
            val previousSubject = recentChatRows
                .drop(1)
                .firstOrNull { row ->
                    row.sender == MessageSender.USER.name &&
                        row.text.length > 6 &&
                        Regex("\\b(imagen|foto|dibujo|ilustraci[oó]n|logo|dibuja|genera)\\b", RegexOption.IGNORE_CASE)
                            .containsMatchIn(row.text) &&
                        !row.text.lowercase().stripAccents().contains("por que")
                }?.text
            if (!previousSubject.isNullOrBlank()) {
                promptForImage = previousSubject
            }
        }

        val cleanPrompt = promptForImage.trim().ifBlank { userText.trim() }
        return ActionProposal(
            targetLabel = "Generar imagen",
            explanation = "Generar imagen (FLUX/SDXL): \"$cleanPrompt\"",
            question = "Voy a generar la imagen para **\"${cleanPrompt.take(140)}\"** y devolvértela aquí en el chat. ¿Me autorizas?",
            payload = "FLUX|$cleanPrompt",
        )
    }

    private fun detectCreateToolOrder(userText: String, lower: String): Pair<String, String>? {
        val norm = lower.stripAccents()
        val actionVerb = Regex("\\b(crea|crear|create|creame|createlas|crealas|cree|haz|hazme|hazte|hazlas|haga|fabrica|construye|construir|genera|generar|desarrolla|desarrollar|programa|programar|agrega|agregar|anade|anadir|inventa|arma|necesito|quiero)\\b")
            .containsMatchIn(norm)
        val toolNoun = Regex("\\b(herramienta|herramientas|habilidad|habilidades|script|scripts|modulo|modulos|funcion|funciones|utilidad|plugin|automatizacion|bot|programa en python|codigo en python)\\b")
            .containsMatchIn(norm)
        if (!actionVerb || !toolNoun) return null

        // Ignore pure meta-questions about how tools work without asking to build one
        val isPureQuestion = norm.startsWith("por que") ||
            norm.startsWith("que es") ||
            norm.startsWith("cuales son")
        if (isPureQuestion) return null

        val desc = userText
            .replace(Regex("(?i)^.*?(?:herramientas?|habilidades?|scripts?|m[oó]dulos?|funci[oó]n|funciones|utilidad|plugin|automatizaci[oó]n|bot)\\s*(?:en\\s+python\\s*)?(?:llamada|titulada|que|para|de|:)?\\s*"), "")
            .trim()
            .ifBlank { userText.trim() }

        val slugBase = desc.lowercase()
            .stripAccents()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(28)
            .ifBlank { "nueva_herramienta" }

        return "$slugBase.py" to desc
    }

    private fun detectWebSearchOrder(userText: String, lower: String): String? {
        val norm = lower.stripAccents()
        val searchRegex = Regex(
            "(?i)(?:^|\\b)(?:buscame|busca|buscar|busques|investiga|investigar|investigame|averigua|averiguar|consulta)\\s+(?:en\\s+(?:internet|la\\s+web|google)\\s+)?(?:sobre\\s+|acerca\\s+de\\s+)?(.+)"
        )
        val explicitWebPhrase = norm.contains("en internet") || norm.contains("en la web") || norm.contains("en google")
        val match = searchRegex.find(userText.trim().stripAccents())
        val isSearchOrder = when {
            norm.startsWith("busca ") || norm.startsWith("buscar ") ||
                norm.startsWith("buscame ") || norm.startsWith("investiga ") ||
                norm.startsWith("investigame ") || norm.startsWith("averigua ") -> true
            match != null && explicitWebPhrase -> true
            match != null && Regex("\\b(quiero que|necesito que|por favor|puedes|ve y|anda y)\\b").containsMatchIn(norm) -> true
            else -> false
        }
        if (!isSearchOrder) return null

        // Preserve accented Spanish query text from the original userText
        val query = userText
            .replace(Regex("(?i)^.*?(?:b[uú]scame|busca|buscar|busques|investiga|investigar|invest[ií]game|averigua|averiguar|consulta)\\s+"), "")
            .replace(Regex("(?i)\\b(en\\s+internet|en\\s+la\\s+web|en\\s+google|por\\s+favor)\\b"), "")
            .replace(Regex("(?i)^(?:sobre|acerca\\s+de)\\s+"), "")
            .trim()
            .trim('?', '¿', '.', ',')
        return query.takeIf { it.length >= 2 }
    }

    private fun detectFollowUpUrlOrder(
        userText: String,
        lower: String,
        recentChatRows: List<MessageEntity>,
    ): Pair<ApprovalKind, ActionProposal>? {
        if (lower.contains("http://") || lower.contains("https://")) return null
        val norm = lower.stripAccents()
        val refRegex = Regex(
            "\\b(?:esa\\s+(?:web|pagina|url)|ese\\s+(?:sitio|enlace|link)|esos\\s+resultados|ese\\s+resultado|esa\\s+fuente)\\b"
        )
        val verbRegex = Regex(
            "\\b(?:usa|usar|utiliza|utilizar|lee|leer|abre|abrir|entra|entrar|consulta|consultar|visita|visitar|revisa|revisar|haz\\s+uso)\\b"
        )
        if (!refRegex.containsMatchIn(norm) || !verbRegex.containsMatchIn(norm)) return null

        val urlRegex = Regex("https?://[^\\s\\)\\]\\}\"'<>]+", RegexOption.IGNORE_CASE)
        val recentUrl = recentChatRows
            .drop(1)
            .firstNotNullOfOrNull { row ->
                urlRegex.find(row.text)?.value?.trimEnd('.', ',', ';', ':', '!', '?')
            } ?: return null

        val isImageUrl = Regex("\\.(?:png|jpe?g|webp|gif)(?:\\?.*)?$", RegexOption.IGNORE_CASE)
            .containsMatchIn(recentUrl)
        return if (isImageUrl) {
            ApprovalKind.GENERATE_IMAGE to ActionProposal(
                targetLabel = "Descargar imagen",
                explanation = "Descargar y mostrar imagen desde $recentUrl",
                question = "Voy a descargar la imagen desde `$recentUrl` y mostrártela aquí en el chat. ¿Me autorizas?",
                payload = "URL|$recentUrl",
            )
        } else {
            ApprovalKind.RUN_TASK to ActionProposal(
                targetLabel = "Leer página web",
                explanation = "Conectarse y usar el contenido de $recentUrl",
                question = "Voy a conectarme a **$recentUrl** para leer su contenido y resolver tu petición. ¿Me otorgas permiso?",
                payload = "READ_URL|$recentUrl",
            )
        }
    }

    private fun detectApkUrlInstall(userText: String, lower: String): ActionProposal? {
        val url = Regex("https?://\\S+\\.apk(?:\\?\\S*)?", RegexOption.IGNORE_CASE)
            .find(userText)?.value ?: return null
        val fileName = url.substringAfterLast("/").substringBefore("?").ifBlank { "app.apk" }
        return ActionProposal(
            targetLabel = "Instalar $fileName",
            explanation = "Descargar e instalar $fileName desde $url",
            question = "Voy a descargar **$fileName** desde `$url` y abrir el instalador oficial de Android para que confirmes la instalación. ¿Me otorgas permiso?",
            payload = url,
        )
    }

    private fun detectBuildAndroidApp(userText: String, lower: String): ActionProposal? {
        val actionVerb = Regex("\\b(crea|crear|genera|generar|haz|hazme|construye|construir|desarrolla|desarrollar|programa|programar|compila|compilar)\\b")
            .containsMatchIn(lower)
        val appTarget = Regex("\\b(app|aplicación|aplicacion|apk)\\b").containsMatchIn(lower)
        val androidContext = lower.contains("android") || lower.contains("apk") ||
            lower.contains("kotlin") || lower.contains("compose") ||
            Regex("\\b(una app|mi app|la app|una aplicación|una aplicacion)\\b").containsMatchIn(lower)
        val isDownloadOrInstallOnly = (lower.contains("instala") || lower.contains("descarga") || lower.contains("desinstala") || lower.contains("abre ")) &&
            !actionVerb
        if (!actionVerb || !appTarget || !androidContext || isDownloadOrInstallOnly) return null

        val extractedTitle = Regex(
            "(?i)(?:llamada|titulada|de nombre|nombre)\\s+[`'\"]?([\\p{L}0-9 _-]{2,28})[`'\"]?"
        ).find(userText)?.groupValues?.getOrNull(1)?.trim()
            ?: Regex(
                "(?i)(?:app|aplicación|aplicacion|apk)(?:\\s+android)?\\s+(?:de|para|que)\\s+([\\p{L}0-9 _-]{2,24})"
            ).find(userText)?.groupValues?.getOrNull(1)?.trim()
            ?: "MiApp"

        val cleanTitle = extractedTitle.split(" ").take(3).joinToString(" ").take(24).ifBlank { "MiApp" }
        return ActionProposal(
            targetLabel = "App: $cleanTitle",
            explanation = "Generar proyecto Android completo (Kotlin + Jetpack Compose + Gradle + GitHub Actions APK + ZIP)",
            question = "Voy a crear un **proyecto Android completo** llamado **$cleanTitle** (código Kotlin/Jetpack Compose, Gradle, `AndroidManifest.xml`, workflow de GitHub Actions para compilar la APK real y paquete `.zip`). ¿Me autorizas a crearlo?",
            payload = "$cleanTitle::$userText",
        )
    }

    suspend fun approveBuildAndroidApp(
        messageId: Long,
        approval: ToolApprovalData,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
        onWorkspaceDirty: suspend () -> Unit,
        onOpenApkCompiler: () -> Unit,
    ) {
        dao.updateApprovalStatus(messageId, ApprovalStatus.APPROVED.name)
        val builder = projectBuilder ?: run {
            saveErrorReply("El generador de proyectos Android no está disponible.", onLiveChange)
            return
        }
        val payload = approval.modelDownloadUrl.orEmpty()
        val sep = payload.indexOf("::")
        val title = if (sep > 0) payload.substring(0, sep).trim() else approval.toolName.removePrefix("App:").trim()
        val description = if (sep > 0) payload.substring(sep + 2).trim() else approval.originalPrompt

        onLiveChange(PipelineStage.TALLER, "Creando proyecto Android…", LiveStatusLevel.WORKSHOP)
        emitActivity(PipelineStage.TALLER, "Generando proyecto Android: $title", LiveStatusLevel.WORKSHOP)

        val result = builder.createProject(title, description)
        result.fold(
            onSuccess = { proj ->
                onWorkspaceDirty()
                val cloudNote = if (cloudCompiler?.isConfigured() == true) {
                    val pushRes = cloudCompiler.pushProjectToGitHub(
                        java.io.File(workspace.workspaceRoot, proj.relativeDir)
                    )
                    pushRes.fold(
                        onSuccess = { "\n\n$it" },
                        onFailure = { "\n\nNo pude subirlo automáticamente a GitHub: ${it.localizedMessage}" },
                    )
                } else {
                    "\n\nPara **compilar la APK real**, abre **⋯ → Compilador APK**: puedes exportarlo en **ZIP** (Android Studio) o conectar tu repositorio/token de **GitHub Actions**."
                }
                val filePreview = proj.filesWritten.joinToString("\n") { "• `${it.substringAfter("proyectos_android/${proj.slug}/")}`" }
                val msg = "Listo. Creé el proyecto Android **${proj.appTitle}** en `${proj.relativeDir}` (${proj.filesWritten.size} archivos):\n$filePreview$cloudNote"
                emitActivity(PipelineStage.HABILIDADES, "Proyecto Android creado: ${proj.slug}", LiveStatusLevel.OK)
                dao.insertMessage(
                    MessageEntity(
                        sender = MessageSender.AGENT.name,
                        text = msg,
                        timestampMs = System.currentTimeMillis(),
                        toolBadge = "proyectos_android/${proj.slug}",
                    )
                )
                workspace.appendHistorialJson("model", msg)
                onLiveChange(PipelineStage.IDLE, "activo", LiveStatusLevel.OK)
                onOpenApkCompiler()
            },
            onFailure = { err ->
                saveErrorReply("No pude crear el proyecto Android: ${err.localizedMessage ?: "error"}", onLiveChange)
            },
        )
    }

    suspend fun approveInstallApkUrl(
        messageId: Long,
        approval: ToolApprovalData,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
    ) {
        dao.updateApprovalStatus(messageId, ApprovalStatus.APPROVED.name)
        val compiler = cloudCompiler ?: run {
            saveErrorReply("El descargador de APKs no está disponible.", onLiveChange)
            return
        }
        val eco = ecosystem ?: run {
            saveErrorReply("El instalador de APKs no está disponible.", onLiveChange)
            return
        }
        val url = approval.modelDownloadUrl.orEmpty().trim()
        onLiveChange(PipelineStage.HERRAMIENTAS, "Descargando APK…", LiveStatusLevel.WEB)
        emitActivity(PipelineStage.HERRAMIENTAS, "Descargando APK desde $url", LiveStatusLevel.WEB)

        val dlRes = compiler.downloadApkFromUrl(url) { pct ->
            onLiveChange(PipelineStage.HERRAMIENTAS, "Descargando APK · $pct%", LiveStatusLevel.WEB)
        }
        dlRes.fold(
            onSuccess = { apkFile ->
                val installRes = runCatching {
                    if (!eco.canRequestPackageInstalls()) {
                        eco.openUnknownAppSourcesSettings()
                        "Descargué **${apkFile.name}**. Activa «Instalar apps desconocidas» para Agente y vuelve a intentar."
                    } else {
                        eco.launchApkInstaller(apkFile)
                    }
                }
                val msg = installRes.getOrElse {
                    "Descargué **${apkFile.name}**, pero no pude abrir el instalador: ${it.localizedMessage}"
                }
                emitActivity(PipelineStage.HERRAMIENTAS, "APK lista: ${apkFile.name}", if (installRes.isSuccess) LiveStatusLevel.OK else LiveStatusLevel.ERROR)
                dao.insertMessage(
                    MessageEntity(
                        sender = MessageSender.AGENT.name,
                        text = msg,
                        timestampMs = System.currentTimeMillis(),
                        toolBadge = apkFile.name,
                    )
                )
                workspace.appendHistorialJson("model", msg)
                onLiveChange(PipelineStage.IDLE, "activo", LiveStatusLevel.OK)
            },
            onFailure = { err ->
                saveErrorReply("No pude descargar la APK: ${err.localizedMessage ?: "error de red"}", onLiveChange)
            },
        )
    }

    suspend fun approveGenerateImage(
        messageId: Long,
        approval: ToolApprovalData,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
    ) {
        dao.updateApprovalStatus(messageId, ApprovalStatus.APPROVED.name)
        val rawPayload = approval.modelDownloadUrl.orEmpty().ifBlank { "AI|${approval.originalPrompt}" }
        val sep = rawPayload.indexOf('|')
        val mode = if (sep > 0) rawPayload.substring(0, sep) else "AI"
        val arg = if (sep > 0) rawPayload.substring(sep + 1).trim() else rawPayload

        val imgDir = java.io.File(workspace.workspaceRoot, "datos/imagenes").apply { mkdirs() }
        val outFile = java.io.File(imgDir, "img_${System.currentTimeMillis()}.png")

        try {
            when (mode) {
                "URL" -> {
                    onLiveChange(PipelineStage.HERRAMIENTAS, "Descargando imagen…", LiveStatusLevel.WEB)
                    emitActivity(PipelineStage.HERRAMIENTAS, "Descargando imagen desde $arg", LiveStatusLevel.WEB)
                    tools.descargarImagenUrl(arg, outFile).getOrThrow()
                    val caption = "Imagen descargada desde `$arg`."
                    dao.insertMessage(
                        MessageEntity(
                            sender = MessageSender.AGENT.name,
                            text = caption,
                            timestampMs = System.currentTimeMillis(),
                            toolBadge = "imagen web",
                            imagePath = outFile.absolutePath,
                        )
                    )
                    workspace.appendHistorialJson("model", caption)
                }

                "WEB" -> {
                    onLiveChange(PipelineStage.HERRAMIENTAS, "Buscando imagen en la web…", LiveStatusLevel.WEB)
                    emitActivity(PipelineStage.HERRAMIENTAS, "Buscando imagen web para: ${arg.take(60)}", LiveStatusLevel.WEB)
                    val (file, sourceUrl) = tools.buscarYDescargarImagen(arg, outFile).getOrThrow()
                    val caption = "Imagen encontrada en la web para **${arg.take(120)}**\nFuente: $sourceUrl"
                    dao.insertMessage(
                        MessageEntity(
                            sender = MessageSender.AGENT.name,
                            text = caption,
                            timestampMs = System.currentTimeMillis(),
                            toolBadge = "Wikimedia Commons",
                            imagePath = file.absolutePath,
                        )
                    )
                    workspace.appendHistorialJson("model", caption)
                }

                "VIDEO" -> {
                    val gen = videoGen ?: error("Servicio de vídeo no disponible")
                    onLiveChange(PipelineStage.TALLER, "Generando vídeo (frames FLUX)…", LiveStatusLevel.WORKSHOP)
                    emitActivity(PipelineStage.TALLER, "Vídeo local: ${arg.take(60)}", LiveStatusLevel.WORKSHOP)
                    val dir = java.io.File(workspace.workspaceRoot, "datos/videos").apply { mkdirs() }
                    val result = gen.generateFromPrompt(arg, dir, frameCount = 5).getOrThrow()
                    val caption = buildString {
                        appendLine("Vídeo generado localmente (**FLUX frames → MP4**).")
                        appendLine("Prompt: **${arg.take(140)}**")
                        appendLine("Archivo: `${result.videoFile.absolutePath}`")
                        appendLine("Fotogramas: ${result.frameFiles.size}")
                    }
                    dao.insertMessage(
                        MessageEntity(
                            sender = MessageSender.AGENT.name,
                            text = caption,
                            timestampMs = System.currentTimeMillis(),
                            toolBadge = "video · flux",
                            imagePath = result.frameFiles.firstOrNull()?.absolutePath,
                        )
                    )
                    workspace.appendHistorialJson("model", caption)
                    emitActivity(PipelineStage.HABILIDADES, "Vídeo: ${result.videoFile.name}", LiveStatusLevel.OK)
                    onLiveChange(PipelineStage.IDLE, "vídeo listo", LiveStatusLevel.OK)
                }
                "FLUX", "SDXL", "AI" -> {
                    val engine = when (mode.uppercase()) {
                        "SDXL" -> ImageGenerationService.Engine.SDXL
                        else -> ImageGenerationService.Engine.FLUX
                    }
                    val gen = imageGen ?: error("Servicio de imágenes no disponible")
                    onLiveChange(PipelineStage.TALLER, "Generando imagen ($mode)…", LiveStatusLevel.WORKSHOP)
                    emitActivity(PipelineStage.TALLER, "Generando con $mode: ${arg.take(60)}", LiveStatusLevel.WORKSHOP)
                    val result = gen.generate(arg, outFile.parentFile ?: outFile, engine).getOrThrow()
                    // Prefer generated file path
                    val finalFile = result.file
                    if (finalFile.absolutePath != outFile.absolutePath && outFile.exists()) {
                        outFile.delete()
                    }
                    val gallery = gen.saveToGallery(finalFile).getOrNull()
                    val caption = buildString {
                        append("Imagen generada (**${result.engineUsed}**) para: **${arg.take(140)}**")
                        if (gallery != null) append("\nGuardada también en Galería → Pictures/Agente.")
                        append("\nToca la imagen o usa «descargar imagen» para volver a copiarla.")
                    }
                    dao.insertMessage(
                        MessageEntity(
                            sender = MessageSender.AGENT.name,
                            text = caption,
                            timestampMs = System.currentTimeMillis(),
                            toolBadge = result.engineUsed,
                            imagePath = finalFile.absolutePath,
                        )
                    )
                    workspace.appendHistorialJson("model", caption)
                }
                else -> {
                    // Fallback: treat as FLUX
                    val gen = imageGen ?: error("Servicio de imágenes no disponible")
                    onLiveChange(PipelineStage.TALLER, "Generando imagen…", LiveStatusLevel.WORKSHOP)
                    val result = gen.generate(arg, outFile.parentFile ?: outFile, ImageGenerationService.Engine.FLUX).getOrThrow()
                    dao.insertMessage(
                        MessageEntity(
                            sender = MessageSender.AGENT.name,
                            text = "Imagen generada (**${result.engineUsed}**) para: **${arg.take(140)}**",
                            timestampMs = System.currentTimeMillis(),
                            toolBadge = result.engineUsed,
                            imagePath = result.file.absolutePath,
                        )
                    )
                }
            }
            emitActivity(PipelineStage.HABILIDADES, "Imagen guardada: ${outFile.name}", LiveStatusLevel.OK)
            onLiveChange(PipelineStage.IDLE, "activo", LiveStatusLevel.OK)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error handling image request ($mode)", e)
            val errMsg = e.localizedMessage ?: "error de conexión o permisos"
            if (mode == "AI") {
                val cleanQuery = arg
                    .replace(Regex("(?i)^.*?(?:imagen(?:es)?|fotos?|dibujo|ilustraci[oó]n|logo)\\s*(?:de|sobre|del|de\\s+la|de\\s+un|de\\s+una)?\\s*"), "")
                    .trim()
                    .ifBlank { arg.take(60) }
                val offerMsg = "No pude generar la imagen ($errMsg).\n\n¿Quieres que busque y descargue una imagen real de **\"$cleanQuery\"** desde internet?"
                onLiveChange(PipelineStage.APROBACION, "Esperando permiso…", LiveStatusLevel.WEB)
                emitActivity(PipelineStage.APROBACION, "Fallo generación · ofreciendo búsqueda web", LiveStatusLevel.WEB)
                dao.insertMessage(
                    MessageEntity(
                        sender = MessageSender.AGENT.name,
                        text = offerMsg,
                        timestampMs = System.currentTimeMillis(),
                        approvalToolName = "Buscar imagen en la web",
                        approvalDescription = "Buscar imagen real en internet: \"$cleanQuery\"",
                        approvalOriginalPrompt = approval.originalPrompt,
                        approvalKind = ApprovalKind.GENERATE_IMAGE.name,
                        approvalStatus = ApprovalStatus.PENDING.name,
                        approvalModelUrl = "WEB|$cleanQuery",
                    )
                )
                workspace.appendHistorialJson("model", offerMsg)
            } else {
                saveErrorReply("No pude obtener la imagen: $errMsg", onLiveChange)
            }
        }
    }


    /**
     * Prefer a large GGUF installed on device as Mi IA companion brain.
     * Returns (displayName, absolutePath) or null.
     */
    private fun resolveCompanionLlm(localCfg: com.example.data.LocalModelConfig): Pair<String, String>? {
        val preferredNames = listOf(
            "Qwen3-Coder-30B",
            "Qwen3-Coder-30B-A3B",
            "qwen3-coder-30b",
            "30B-A3B",
            "Foundation-Sec-8B",
            "dolphin-2.9.4",
            "Qwen2.5-Coder-7B",
            "qwen2.5-coder-7b",
            "Qwen2.5-1.5B",
            "Qwen3-0.6B",
        )
        val dir = downloader?.modelsDir ?: return null
        if (!dir.isDirectory) return null
        val files = dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", true) && it.length() > 1_000_000L }
            ?.sortedByDescending { it.length() }
            ?: return null
        if (localCfg.ggufFileUri.isNotBlank()) {
            val f = File(localCfg.ggufFileUri)
            if (f.exists() && f.length() > 1_000_000L) return localCfg.targetModel to f.absolutePath
        }
        for (pref in preferredNames) {
            val hit = files.firstOrNull { it.name.contains(pref, ignoreCase = true) }
            if (hit != null) return hit.name to hit.absolutePath
        }
        val biggest = files.firstOrNull() ?: return null
        return biggest.name to biggest.absolutePath
    }

    private suspend fun saveErrorReply(
        message: String,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
    ) {
        onLiveChange(PipelineStage.IDLE, message, LiveStatusLevel.ERROR)
        emitActivity(PipelineStage.IDLE, message, LiveStatusLevel.ERROR)
        dao.insertMessage(
            MessageEntity(
                sender = MessageSender.AGENT.name,
                text = message,
                timestampMs = System.currentTimeMillis(),
                toolBadge = "error",
            )
        )
    }
}
