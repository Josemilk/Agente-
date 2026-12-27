package com.example.bridge

import com.example.PythonSkillRuntime
import org.json.JSONObject
import org.json.JSONArray

import android.util.Log
import com.example.data.ActivityLogEntity
import com.example.data.AgentDao
import com.example.data.ApprovalKind
import com.example.data.ApprovalStatus
import com.example.data.LiveStatusLevel
import com.example.data.MemoryNoteEntity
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
import kotlinx.coroutines.withContext

private const val TAG = "AgentBridge"

class AgentBridge(
    private val dao: AgentDao,
    private val workspace: WorkspaceRepository,
    private val tools: AgentTools,
    private val brain: AiBrain,
    val localEngine: LocalModelEngine,
    val downloader: ModelDownloader? = null,
    val appManager: DeviceAppManager? = null,
    val ecosystem: DeviceEcosystemController? = null,
    val projectBuilder: AndroidProjectBuilder? = null,
    val cloudCompiler: ApkCloudCompiler? = null,
    private val pythonRuntime: PythonSkillRuntime? = null,
) {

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

            val savedMemoriesText = savedMemories.joinToString("\n") { "- ${it.value}" }
            val cleanTurns = buildCleanChatTurns(recentChatRows.drop(1))
            val recentHistory = cleanTurns.joinToString("\n") { (role, txt) -> "$role: ${txt.take(280)}" }

            // Show current live security filters immediately when asked
            val asksToShowFilters =
                (lower.contains("filtro") || lower.contains("prohibido") || lower.contains("bloqueado")) &&
                    (lower.contains("muestra") || lower.contains("ver ") || lower.contains("cuál") ||
                        lower.contains("cual") || lower.contains("dime") || lower.contains("lista"))
            if (asksToShowFilters) {
                val blocked = workspace.readBlockedRules()
                val msg = if (blocked.isEmpty()) {
                    "Ahora mismo no hay módulos bloqueados en `taller/probador.py`.\n\nPuedes pedirme agregar uno (ej. «bloquea `socket`») o añadir una regla a `agente.md`."
                } else {
                    "Filtros activos en `taller/probador.py`:\n• ${blocked.joinToString("\n• ")}\n\nPara cambiarlos dime qué quieres permitir o bloquear y te pediré permiso antes de editarlos."
                }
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
                val res = localEngine.generateLocalReply(userText, agentSpec, recentHistory)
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
            val multiStepRequested = requiresMultiStepPlan(lower)
            val available = if (localRoute == null || multiStepRequested) {
                workspace.listAvailableToolsAndSkills()
            } else emptyList()
            if (multiStepRequested) {
                emitActivity(PipelineStage.PLANIFICADOR, "Construyendo plan multipaso verificable", LiveStatusLevel.THINKING)
                val taskPlan = brain.planTask(userText, available, attachmentContent)
                val allowed = setOf("web_search", "read_url", "calculate", "reason", "create_skill", "run_skill")
                val execution = AutonomousTaskRunner().execute(taskPlan, allowed) { toolName, input, dependencyOutputs ->
                    when (toolName) {
                        "create_skill" -> {
                            val runtime = pythonRuntime
                            if (runtime == null) {
                                JSONObject().put("ok", false).put("error", "El runtime Python no está disponible.")
                            } else {
                                val requestedName = input.optString("name").ifBlank { "habilidad_generada" }
                                val safeName = requestedName.lowercase().removeSuffix(".py")
                                    .replace(Regex("[^a-z0-9_]+"), "_").trim('_').take(64)
                                    .ifBlank { "habilidad_generada" }
                                val description = input.optString("description").ifBlank { userText }
                                val generated = brain.generatePythonToolCode(
                                    toolName = "$safeName.py",
                                    description = description,
                                    webContext = dependencyOutputs.toString().take(3000),
                                )
                                val staticCheck = tools.validarCodigoPython(generated)
                                if (!staticCheck.first) {
                                    JSONObject().put("ok", false).put("error", "La habilidad generada no pasó la validación: " + staticCheck.second)
                                } else {
                                    val sampleInput = JSONObject()
                                        .put("prompt", description)
                                        .put("attachment_name", attachmentName.orEmpty())
                                        .put("attachment_content", attachmentContent.orEmpty().take(3000))
                                    val test = JSONObject(withContext(Dispatchers.IO) {
                                        runtime.validateAndRun(generated, sampleInput.toString())
                                    })
                                    if (!test.optBoolean("ok")) {
                                        JSONObject().put("ok", false).put("error", "La prueba funcional falló: " + test.optString("error"))
                                    } else {
                                        val saved = workspace.saveFile("habilidades/$safeName.py", generated)
                                        if (saved.isFailure) {
                                            JSONObject().put("ok", false).put("error", "No se pudo guardar la habilidad: " + saved.exceptionOrNull()?.message)
                                        } else {
                                            val installed = withContext(Dispatchers.IO) { runtime.installSkill("$safeName.py", generated) }
                                            JSONObject().put("ok", true).put("result", JSONObject()
                                                .put("name", safeName)
                                                .put("installed_file", installed)
                                                .put("test_result", test.opt("result")))
                                        }
                                    }
                                }
                            }
                        }
                        "run_skill" -> {
                            val runtime = pythonRuntime
                            if (runtime == null) {
                                JSONObject().put("ok", false).put("error", "El runtime Python no está disponible.")
                            } else {
                                val skillName = input.optString("name").lowercase().removeSuffix(".py")
                                    .replace(Regex("[^a-z0-9_]+"), "_").trim('_')
                                if (skillName.isBlank()) {
                                    JSONObject().put("ok", false).put("error", "Falta el nombre de la habilidad.")
                                } else {
                                    val skillInput = JSONObject()
                                        .put("prompt", input.optString("prompt").ifBlank { userText })
                                        .put("attachment_name", attachmentName.orEmpty())
                                        .put("attachment_content", attachmentContent.orEmpty().take(3000))
                                    val result = executeSkillWithNativeTools("$skillName.py", skillInput)
                                    if (result.optBoolean("ok")) {
                                        JSONObject().put("ok", true).put("result", result.opt("result"))
                                    } else {
                                        JSONObject().put("ok", false).put("error", result.optString("error", "La habilidad no completó su ejecución."))
                                    }
                                }
                            }
                        }
                        "web_search" -> {
                            val result = tools.buscarInternet(input.optString("query").ifBlank { userText })
                            JSONObject().put("ok", result.success).put("result", result.output)
                        }
                        "read_url" -> {
                            val result = tools.leerPaginaWeb(input.optString("url"))
                            JSONObject().put("ok", result.success).put("result", result.output)
                        }
                        "calculate" -> {
                            val result = tools.calculadora(input.optString("expression"))
                            JSONObject().put("ok", result.success).put("result", result.output)
                        }
                        "reason" -> {
                            val context = buildString {
                                appendLine(input.optString("prompt"))
                                appendLine("Resultados de pasos anteriores:")
                                appendLine(dependencyOutputs.toString().take(10000))
                            }
                            val answer = brain.streamReply(context) { }
                            JSONObject().put("ok", answer.isNotBlank()).put("result", answer)
                        }
                        else -> JSONObject().put("ok", false).put("error", "Herramienta no registrada.")
                    }
                }
                emitActivity(
                    PipelineStage.HERRAMIENTAS,
                    "Plan multipaso " + if (execution.optBoolean("ok")) "completado" else "finalizado con incidencias",
                    if (execution.optBoolean("ok")) LiveStatusLevel.OK else LiveStatusLevel.WORKSHOP,
                )
                streamAndSaveAgentReply(
                    prompt = buildString {
                        appendLine("Objetivo del usuario: " + userText)
                        appendLine("Ejecución real del plan (JSON):")
                        appendLine(execution.toString().take(14000))
                        appendLine("Explica qué se completó y qué falló. Usa exclusivamente resultados observados. No afirmes éxito global si ok=false.")
                    },
                    toolBadge = "Plan autónomo · " + execution.optString("stage"),
                    agentSpec = agentSpec,
                    chatTurns = cleanTurns,
                    savedMemoriesText = savedMemoriesText,
                    onStreamingText = onStreamingText,
                    onLiveChange = onLiveChange,
                )
                return
            }

            val plan = localRoute ?: brain.planOrder(userText, available, attachmentContent, agentSpec, recentHistory)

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
                    val existingSkill = available.firstOrNull { it.startsWith("habilidades/") && it.endsWith("/$rawName") }
                    if (existingSkill != null) {
                        val runtime = pythonRuntime
                        if (runtime == null) {
                            saveErrorReply("El motor Python no está disponible; no voy a fingir que ejecuté $rawName.", onLiveChange)
                            return
                        }
                        emitActivity(PipelineStage.HABILIDADES, "Preparando ejecución real de $existingSkill", LiveStatusLevel.THINKING)
                        val skillCode = workspace.readFile(existingSkill)
                        if (skillCode.isNullOrBlank()) {
                            saveErrorReply("No pude leer la habilidad $existingSkill.", onLiveChange)
                            return
                        }
                        val installed = runCatching { withContext(Dispatchers.IO) { runtime.installSkill(rawName, skillCode) } }
                        if (installed.isFailure) {
                            saveErrorReply("La habilidad $rawName no pasó la validación de instalación: ${installed.exceptionOrNull()?.localizedMessage}", onLiveChange)
                            return
                        }
                        val input = JSONObject()
                            .put("prompt", userText)
                            .put("attachment_name", attachmentName ?: "")
                            .put("attachment_content", attachmentContent ?: "")
                        var execution = JSONObject(withContext(Dispatchers.IO) { runtime.executeSkill(rawName, input.toString()) })
                        if (!execution.optBoolean("ok", false)) {
                            val firstError = execution.optString("error", "error desconocido")
                            emitActivity(PipelineStage.TALLER, "Falló $rawName ($firstError). Intentando reparar la habilidad…", LiveStatusLevel.WORKSHOP)
                            onLiveChange(PipelineStage.TALLER, "Autorreparando $rawName…", LiveStatusLevel.WORKSHOP)
                            val blocked = workspace.readBlockedRules()
                            val repairedCode = brain.generatePythonToolCode(
                                toolName = rawName,
                                description = "Repara la habilidad existente para resolver esta petición: $userText",
                                webContext = "",
                                blockedRules = blocked,
                                previousError = firstError,
                                previousCode = skillCode,
                            )
                            val staticCheck = tools.validarCodigoPython(repairedCode, blocked)
                            val testResult = if (staticCheck.first) {
                                runCatching {
                                    JSONObject(withContext(Dispatchers.IO) {
                                        runtime.validateAndRun(repairedCode, input.toString())
                                    })
                                }.getOrNull()
                            } else null
                            if (staticCheck.first && testResult?.optBoolean("ok", false) == true) {
                                withContext(Dispatchers.IO) { runtime.installSkill(rawName, repairedCode) }
                                val saved = workspace.saveFile(existingSkill, repairedCode)
                                if (saved.isFailure) {
                                    withContext(Dispatchers.IO) { runtime.installSkill(rawName, skillCode) }
                                    saveErrorReply("La reparación pasó la prueba, pero no pude guardar el archivo: ${saved.exceptionOrNull()?.localizedMessage}", onLiveChange)
                                    return
                                }
                                execution = executeSkillWithNativeTools(rawName, input)
                            } else {
                                val repairError = testResult?.optString("error")?.takeIf { it.isNotBlank() }
                                    ?: staticCheck.second
                                saveErrorReply("La ejecución de $rawName falló y la autorreparación no superó las pruebas: $repairError", onLiveChange)
                                return
                            }
                        }
                        if (!execution.optBoolean("ok", false)) {
                            saveErrorReply("La habilidad $rawName sigue fallando después de la autorreparación: ${execution.optString("error", "error desconocido")}", onLiveChange)
                            return
                        }
                        val observedOutput = execution.opt("result")?.toString().orEmpty()
                        emitActivity(PipelineStage.HABILIDADES, "$rawName ejecutada correctamente; resultado recibido", LiveStatusLevel.OK)
                        streamAndSaveAgentReply(
                            prompt = buildString {
                                appendLine("La herramienta Python $rawName se ejecutó realmente.")
                                appendLine("Petición original: $userText")
                                appendLine("Resultado observado de la herramienta (no inventes datos que no aparezcan aquí):")
                                appendLine(observedOutput.take(6000))
                                appendLine("Explica el resultado al usuario en español y señala cualquier limitación.")
                            },
                            toolBadge = "Python · $rawName",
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
            var code = brain.generatePythonToolCode(
                toolName = approval.toolName,
                description = approval.description,
                webContext = webContext,
                blockedRules = liveBlocked,
            )
            workspace.saveFile("taller/${approval.toolName}", code)
            onWorkspaceDirty()

            // Step 5: Static policy validation PLUS actual execution in embedded CPython.
            onLiveChange(PipelineStage.PROBADOR, "Validando y ejecutando prueba real de ${approval.toolName}…", LiveStatusLevel.WORKSHOP)
            val smokeInput = JSONObject()
                .put("prompt", "Prueba de humo: devuelve un resultado breve que confirme que la habilidad funciona.")
                .put("attachment_name", "")
                .put("attachment_content", "")
                .toString()
            var ok = false
            var note = "El motor Python no está disponible."
            val runtime = pythonRuntime
            if (runtime == null) {
                saveErrorReply("No puedo certificar ${approval.toolName}: Chaquopy no está disponible en AgentBridge.", onLiveChange)
                return
            }

            for (attempt in 0..2) {
                val staticCheck = tools.validarCodigoPython(code, liveBlocked)
                if (!staticCheck.first) {
                    note = staticCheck.second
                } else {
                    val execution = runCatching { JSONObject(withContext(Dispatchers.IO) { runtime.validateAndRun(code, smokeInput) }) }.getOrNull()
                    ok = execution?.optBoolean("ok", false) == true
                    note = if (ok) {
                        "Prueba de ejecución real superada: ${execution?.opt("result")}"
                    } else {
                        execution?.optString("error")?.takeIf { it.isNotBlank() }
                            ?: "El motor Python no devolvió un resultado válido."
                    }
                }
                if (ok || attempt == 2) break
                emitActivity(PipelineStage.PROBADOR, "Intento ${attempt + 1} falló ($note). Generando corrección…", LiveStatusLevel.WORKSHOP)
                onLiveChange(PipelineStage.TALLER, "Autocorrigiendo ${approval.toolName}…", LiveStatusLevel.WORKSHOP)
                code = brain.generatePythonToolCode(
                    toolName = approval.toolName,
                    description = approval.description,
                    webContext = webContext,
                    blockedRules = liveBlocked,
                    previousError = note,
                    previousCode = code,
                )
                workspace.saveFile("taller/${approval.toolName}", code)
                onWorkspaceDirty()
            }

            if (!ok) {
                saveErrorReply("La habilidad ${approval.toolName} no superó la ejecución real después de 3 intentos. No se instalará ni se marcará como aprendida. Último error: $note", onLiveChange)
                return
            }

            // Step 6: Show created code & ask permission to move to habilidades/
            val statusText = if (ok) {
                "Creé y validé **${approval.toolName}** en `taller/`. ¿La muevo a `habilidades/` para que quede aprendida para siempre?"
            } else {
                "Creé **${approval.toolName}** en `taller/`, pero el probador dejó una nota: $note. ¿Quieres guardarla igual en `habilidades/` o editarla en la carpeta naranja?"
            }

            onLiveChange(PipelineStage.APROBACION, "Esperando permiso para mover ${approval.toolName}…", LiveStatusLevel.OK)
            emitActivity(PipelineStage.APROBACION, "Listo en taller/: ${approval.toolName} (${if (ok) "OK" else "revisar"})", if (ok) LiveStatusLevel.OK else LiveStatusLevel.WORKSHOP)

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
            val runtimeInstall = runCatching {
                withContext(Dispatchers.IO) {
                    requireNotNull(pythonRuntime) { "Chaquopy no está disponible." }
                        .installSkill(promoted.name, promoted.content)
                }
            }
            if (runtimeInstall.isFailure) {
                saveErrorReply("La habilidad quedó en el espacio de trabajo, pero no se pudo instalar en el registro ejecutable: ${runtimeInstall.exceptionOrNull()?.localizedMessage}", onLiveChange)
                return@onSuccess
            }
            onLiveChange(PipelineStage.HABILIDADES, "Ejecutando la tarea original con ${promoted.name}…", LiveStatusLevel.THINKING)
            val taskInput = JSONObject()
                .put("prompt", approval.originalPrompt)
                .put("attachment_name", "")
                .put("attachment_content", "")
            val taskResult = executeSkillWithNativeTools(promoted.name, taskInput)
            if (!taskResult.optBoolean("ok", false)) {
                saveErrorReply(
                    "La habilidad ${promoted.name} quedó instalada, pero la petición original no se completó. Error: ${taskResult.optString("error", "resultado no verificado")}",
                    onLiveChange,
                )
                onPromoted()
                return@onSuccess
            }
            val observed = taskResult.opt("result")?.toString().orEmpty()
            val msg = "Listo. Guardé e instalé **${promoted.name}** y ejecuté la petición original.\n\nResultado verificado:\n$observed"
            onLiveChange(PipelineStage.HABILIDADES, "Habilidad instalada y tarea ejecutada: ${promoted.name}", LiveStatusLevel.OK)
            emitActivity(PipelineStage.HABILIDADES, "Promovido y ejecutado: habilidades/${promoted.name}", LiveStatusLevel.OK)
            dao.insertMessage(
                MessageEntity(
                    sender = MessageSender.AGENT.name,
                    text = msg,
                    timestampMs = System.currentTimeMillis(),
                    toolBadge = "Python · ${promoted.name}",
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

    /**
     * Executes a Python skill and services declarative read-only native tool calls.
     * A skill can return {"tool_calls":[{"name":"web_search","args":{"query":"..."}}]}.
     * Tool results are fed back into the next skill invocation. Side-effecting tools
     * are deliberately not exposed through this bridge.
     */
    private suspend fun executeSkillWithNativeTools(
        skillName: String,
        input: JSONObject,
    ): JSONObject {
        val toolResults = JSONArray()
        val executed = linkedMapOf<String, JSONObject>()
        var totalCalls = 0

        repeat(5) { round ->
            val execution = JSONObject(
                withContext(Dispatchers.IO) {
                    requireNotNull(pythonRuntime) { "Chaquopy no está disponible." }
                        .executeSkill(skillName, input.toString())
                }
            )
            if (!execution.optBoolean("ok", false)) return execution

            val skillResult = execution.optJSONObject("result") ?: return execution
            val calls = skillResult.optJSONArray("tool_calls") ?: return execution
            if (calls.length() == 0) return execution

            for (index in 0 until calls.length()) {
                if (totalCalls >= 8) {
                    return JSONObject()
                        .put("ok", false)
                        .put("stage", "native_tools")
                        .put("error", "La habilidad superó el máximo de 8 llamadas nativas.")
                }
                val call = calls.optJSONObject(index) ?: continue
                val callId = call.optString("id").ifBlank { "round_${round}_call_$index" }
                val previous = executed[callId]
                if (previous != null) {
                    toolResults.put(previous)
                    continue
                }

                val name = call.optString("name").lowercase()
                val args = call.optJSONObject("args") ?: JSONObject()
                val result = when (name) {
                    "web_search" -> {
                        val query = args.optString("query").trim()
                        if (query.isBlank()) ToolExecutionResult(name, false, "Falta args.query.")
                        else tools.buscarInternet(query)
                    }
                    "read_url" -> {
                        val url = args.optString("url").trim()
                        if (url.isBlank()) ToolExecutionResult(name, false, "Falta args.url.")
                        else tools.leerPaginaWeb(url)
                    }
                    "calculate" -> {
                        val expression = args.optString("expression").trim()
                        if (expression.isBlank()) ToolExecutionResult(name, false, "Falta args.expression.")
                        else tools.calculadora(expression)
                    }
                    else -> ToolExecutionResult(name, false, "Herramienta nativa no permitida: $name")
                }
                val item = JSONObject()
                    .put("id", callId)
                    .put("name", name)
                    .put("success", result.success)
                    .put("output", result.output.take(5000))
                executed[callId] = item
                toolResults.put(item)
                totalCalls++
                emitActivity(
                    PipelineStage.HERRAMIENTAS,
                    "Skill $skillName -> $name: ${if (result.success) "OK" else "falló"}",
                    if (result.success) LiveStatusLevel.OK else LiveStatusLevel.WORKSHOP,
                )
            }
            input.put("tool_results", toolResults)
        }

        return JSONObject()
            .put("ok", false)
            .put("stage", "native_tools")
            .put("error", "La habilidad no finalizó después de 5 ciclos de ejecución de herramientas.")
            .put("tool_results", toolResults)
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

    private suspend fun streamAndSaveAgentReply(
        prompt: String,
        toolBadge: String?,
        agentSpec: String,
        chatTurns: List<Pair<String, String>>,
        savedMemoriesText: String,
        onStreamingText: (String) -> Unit,
        onLiveChange: (PipelineStage, String, LiveStatusLevel) -> Unit,
    ) {
        val reply = brain.streamReply(
            prompt = prompt,
            agentSpec = agentSpec,
            chatTurns = chatTurns,
            savedMemoriesText = savedMemoriesText,
        ) { partial ->
            onStreamingText(partial)
        }
        onStreamingText("")
        val finalText = reply.ifBlank { "No recibí respuesta del modelo. Intenta de nuevo." }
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

    private fun requiresMultiStepPlan(lower: String): Boolean {
        val indicators = listOf(
            "investiga y", "busca y", "compara", "analiza y", "averigua y",
            "prepara un informe", "elabora un informe", "planifica y",
            "paso a paso", "varias fuentes", "cruza la información",
        )
        return indicators.any { lower.contains(it) }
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
                        "Listo. Eliminé **`$value`** de `taller/probador.py`. Filtros activos ahora: ${if (list.isEmpty()) "ninguno" else list.joinToString(", ")}."
                    },
                    onFailure = { "No pude editar los filtros: ${it.localizedMessage}" },
                )
            }
            "ADD" -> {
                val res = workspace.updateBlockedRules(addItems = listOf(value), removeItems = emptyList())
                res.fold(
                    onSuccess = { list ->
                        emitActivity(PipelineStage.PROBADOR, "Filtro actualizado: bloqueado \"$value\"", LiveStatusLevel.OK)
                        "Listo. Agregué **`$value`** a `taller/probador.py`. Filtros activos ahora: ${list.joinToString(", ")}."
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
                    val page = tools.leerPaginaWeb(arg)
                    val prompt = "El usuario pidió: \"${approval.originalPrompt}\". Contenido extraído de $arg:\n${page.output}\nResume de forma clara, ordenada y directa en español (sin mostrar código)."
                    streamAndSaveAgentReply(prompt, null, agentSpec, cleanTurns, savedMemoriesText, onStreamingText, onLiveChange)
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
        if (isCreationOrder && !lower.contains("filtro") && !lower.contains("probador")) return null

        val explicitSecurityContext = lower.contains("filtro") ||
            lower.contains("probador") ||
            lower.contains("seguridad") ||
            lower.contains("regla") ||
            lower.contains("prohibido")

        val directCommand = Regex("^\\s*(?:bloquea|bloquear|desbloquea|desbloquear|permite|permitir|prohibe|prohíbe)\\s+").containsMatchIn(lower)
        if (!explicitSecurityContext && !directCommand) return null

        val removeMatch = Regex("(?i)(?:quita|elimina|saca|remueve|desbloquea|desbloquear|permite|permitir)\\s+(?:el\\s+|la\\s+|a\\s+)?[`'\"]?([a-zA-Z_][a-zA-Z0-9_]*)[`'\"]?(?:\\s+(?:de|en)\\s+(?:los\\s+|tus\\s+)?filtros?)?").find(userText)
        if (removeMatch != null && (explicitSecurityContext || lower.startsWith("desbloquea") || lower.startsWith("permite"))) {
            val token = removeMatch.groupValues[1].trim()
            if (token.lowercase() !in listOf("que", "el", "la", "los", "las", "un", "una", "tu", "tus", "filtro", "filtros", "regla", "reglas", "todo", "nada", "hacer", "usar", "ver", "crear", "buscar")) {
                return ActionProposal(
                    targetLabel = "Permitir $token",
                    explanation = "Eliminar '$token' de la lista PROHIBIDO en taller/probador.py",
                    question = "Solicitas **quitar `$token`** de mis filtros de seguridad (`taller/probador.py`). Esto permitirá usarlo en nuevas habilidades. ¿Me autorizas a hacer este cambio?",
                    payload = "REMOVE|$token",
                )
            }
        }

        val addMatch = Regex("(?i)(?:bloquea|bloquear|prohibe|prohíbe|agrega|agregar|añade|añadir)\\s+(?:el\\s+|la\\s+|a\\s+)?[`'\"]?([a-zA-Z_][a-zA-Z0-9_]*)[`'\"]?(?:\\s+(?:a|en)\\s+(?:los\\s+|tus\\s+)?filtros?)?").find(userText)
        if (addMatch != null && (explicitSecurityContext || lower.startsWith("bloquea") || lower.startsWith("prohib"))) {
            val token = addMatch.groupValues[1].trim()
            if (token.lowercase() !in listOf("que", "el", "la", "los", "las", "un", "una", "tu", "tus", "filtro", "filtros", "regla", "reglas", "esto", "eso", "una")) {
                return ActionProposal(
                    targetLabel = "Bloquear $token",
                    explanation = "Agregar '$token' a la lista PROHIBIDO en taller/probador.py",
                    question = "Solicitas **agregar `$token`** a mis filtros de seguridad (`taller/probador.py`) para impedir que se use en nuevas habilidades. ¿Me autorizas a aplicarlo?",
                    payload = "ADD|$token",
                )
            }
        }

        if ((lower.contains("agrega") || lower.contains("añade") || lower.contains("guarda") || lower.contains("pon") || lower.contains("edita")) &&
            lower.contains("regla")
        ) {
            val ruleText = userText.replace(Regex("(?i)^.*?(?:regla(?:\\s+de\\s+seguridad)?\\s*:?\\s*)"), "").trim()
            if (ruleText.length >= 4) {
                return ActionProposal(
                    targetLabel = "Nueva regla",
                    explanation = "Añadir regla a agente.md: $ruleText",
                    question = "Voy a añadir esta regla a `agente.md`:\n**\"$ruleText\"**\n\n¿Apruebas guardarla?",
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
            explanation = "Generar imagen con Gemini: \"$cleanPrompt\"",
            question = "Voy a generar la imagen para **\"${cleanPrompt.take(140)}\"** y devolvértela aquí en el chat. ¿Me autorizas?",
            payload = "AI|$cleanPrompt",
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

                else -> {
                    onLiveChange(PipelineStage.TALLER, "Generando imagen…", LiveStatusLevel.WORKSHOP)
                    emitActivity(PipelineStage.TALLER, "Generando imagen con Gemini: ${arg.take(60)}", LiveStatusLevel.WORKSHOP)
                    val bitmap = brain.generateImage(arg)
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        java.io.FileOutputStream(outFile).use { fos ->
                            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos)
                        }
                    }
                    val caption = "Imagen generada para: **${arg.take(140)}**"
                    dao.insertMessage(
                        MessageEntity(
                            sender = MessageSender.AGENT.name,
                            text = caption,
                            timestampMs = System.currentTimeMillis(),
                            toolBadge = "gemini-nano-banana-2.1",
                            imagePath = outFile.absolutePath,
                        )
                    )
                    workspace.appendHistorialJson("model", caption)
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
                val offerMsg = "No pude generar la imagen con IA porque este modelo en Firebase requiere el plan Blaze ($errMsg).\n\n¿Quieres que busque y descargue una imagen real de **\"$cleanQuery\"** desde internet?"
                onLiveChange(PipelineStage.APROBACION, "Esperando permiso…", LiveStatusLevel.WEB)
                emitActivity(PipelineStage.APROBACION, "Gemini imagen requiere Blaze · ofreciendo búsqueda web", LiveStatusLevel.WEB)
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
