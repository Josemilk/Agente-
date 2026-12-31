package com.example

import android.content.Context
import com.example.bridge.AgentBridge
import com.example.bridge.AgentTools
import com.example.bridge.AiBrain
import com.example.bridge.BabyBrainEngine
import com.example.bridge.LocalModelEngine
import com.example.data.AgentDatabase
import com.example.data.LiveStatusLevel
import com.example.data.PipelineStage
import com.example.data.WorkspaceRepository
import kotlinx.coroutines.runBlocking

/**
 * Puente Kotlin <-> arquitectura Python del agente.
 * Mantiene el mismo contrato (iniciar / enviarMensaje / PEDIR_PERMISO:)
 * conectado a Mi IA local (offline), herramientas nativas y opcionalmente Gemini.
 */
object PuentePython {
    const val PREFIJO_PERMISO = "PEDIR_PERMISO:"

    @Volatile
    private var initialized = false
    private lateinit var appContext: Context
    private var pendiente: PendingSkill? = null

    private data class PendingSkill(val nombre: String, val descripcion: String)

    fun iniciar(context: Context) {
        if (!initialized) {
            appContext = context.applicationContext
            initialized = true
        }
    }

    fun crearPuente(context: Context): AgentBridge {
        iniciar(context)
        val db = AgentDatabase.getInstance(appContext)
        val workspace = WorkspaceRepository(appContext)
        val tools = AgentTools()
        val brain = AiBrain()
        val localEngine = LocalModelEngine(workspace)
        val downloader = com.example.bridge.ModelDownloader(appContext)
        val personalBrainTrainer = com.example.bridge.PersonalBrainTrainer(appContext)
        val appManager = com.example.bridge.DeviceAppManager(appContext)
        val ecosystem = com.example.bridge.DeviceEcosystemController(appContext)
        val projectBuilder = com.example.bridge.AndroidProjectBuilder(appContext, workspace, brain)
        val cloudCompiler = com.example.bridge.ApkCloudCompiler(appContext)
        val babyBrain = BabyBrainEngine(appContext)
        return AgentBridge(db.agentDao(), workspace, tools, brain, localEngine, babyBrain, downloader, appManager, ecosystem, projectBuilder, cloudCompiler, personalBrainTrainer)
    }

    fun esSolicitudPermiso(respuesta: String): Boolean =
        respuesta.startsWith(PREFIJO_PERMISO)

    fun enviarMensaje(mensaje: String, aprobado: Boolean): String = runBlocking {
        check(initialized) { "Llama a PuentePython.iniciar(context) primero." }
        val workspace = WorkspaceRepository(appContext)
        val tools = AgentTools()
        val brain = AiBrain()
        val texto = mensaje.lowercase().trim()

        val p = pendiente
        if (aprobado && p != null) {
            pendiente = null
            val code = brain.generatePythonToolCode(
                toolName = "${p.nombre}.py",
                description = p.descripcion,
                webContext = "",
            )
            val liveBlocked = workspace.readBlockedRules()
            val (seguro, motivo) = tools.validarCodigoPython(code, liveBlocked)
            if (!seguro) {
                return@runBlocking "No la creé. Motivo: $motivo\n\n$code"
            }
            workspace.saveFile("habilidades/${p.nombre}.py", code)
            return@runBlocking "Habilidad creada: ${p.nombre}.py\n\n$code"
        }

        val db = AgentDatabase.getInstance(appContext)
        val agentSpec = workspace.readAgentSpec()
        val recentHistory = db.agentDao().getRecentMessages(10)
            .asReversed()
            .joinToString("\n") { m ->
                val role = if (m.sender == com.example.data.MessageSender.USER.name) "usuario" else "agente"
                "$role: ${m.text.take(400)}"
            }

        if (texto.startsWith("busca ")) {
            val res = tools.buscarInternet(mensaje.substring(6).trim())
            return@runBlocking brain.streamReply(
                prompt = "Resume estos resultados para el usuario:\n${res.output}",
                agentSpec = agentSpec,
                memoryHistory = recentHistory,
            ) {}
        }

        if (texto.startsWith("crea una habilidad")) {
            val desc = mensaje.replace(Regex("(?i)crea una habilidad"), "").trim()
            val nombre = desc.lowercase()
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .take(28)
                .ifEmpty { "nueva_habilidad" }
            pendiente = PendingSkill(nombre, desc)
            return@runBlocking "${PREFIJO_PERMISO}No tengo esa habilidad. ¿Busco cómo hacerla y creo '$nombre'?\n\n$desc"
        }

        if (texto.startsWith("planifica ")) {
            val tarea = mensaje.substring(10).trim()
            return@runBlocking brain.streamReply(
                prompt = "Divide esta tarea en pasos cortos y numerados, máximo 5:\n$tarea",
                agentSpec = agentSpec,
                memoryHistory = recentHistory,
            ) {}
        }

        db.agentDao().insertLog(
            com.example.data.ActivityLogEntity(
                stage = PipelineStage.HERRAMIENTAS.name,
                message = "PuentePython leyendo agente.md y memoria.db",
                level = LiveStatusLevel.THINKING.name,
                timestampMs = System.currentTimeMillis(),
            )
        )
        brain.streamReply(
            prompt = mensaje,
            agentSpec = agentSpec,
            memoryHistory = recentHistory,
        ) {}
    }
}
