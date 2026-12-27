package com.example

import android.content.Context
import com.example.bridge.AgentBridge
import com.example.bridge.AgentTools
import com.example.bridge.AiBrain
import com.example.bridge.LocalModelEngine
import com.example.data.AgentDatabase
import com.example.data.LiveStatusLevel
import com.example.data.PipelineStage
import com.example.data.WorkspaceRepository
import kotlinx.coroutines.runBlocking

/**
 * Puente Kotlin <-> Python. Chaquopy se inicia realmente antes de marcar el puente
 * como disponible. El runtime se conserva durante la vida del proceso Android.
 */
object PuentePython {
    const val PREFIJO_PERMISO = "PEDIR_PERMISO:"

    @Volatile
    private var initialized = false
    private lateinit var appContext: Context
    @Volatile
    private var pythonRuntime: PythonSkillRuntime? = null
    private var pendiente: PendingSkill? = null

    private data class PendingSkill(val nombre: String, val descripcion: String)

    @Synchronized
    fun iniciar(context: Context) {
        if (initialized) return
        val safeContext = context.applicationContext
        // This throws immediately if the embedded interpreter cannot start. Do not
        // report a false initialized state to the rest of the app.
        val runtime = PythonSkillRuntime(safeContext)
        appContext = safeContext
        pythonRuntime = runtime
        initialized = true
    }

    /** Diagnostic used by startup checks and instrumentation tests. */
    fun estadoRuntimePython(): String {
        check(initialized) { "Python todavía no está inicializado." }
        return requireNotNull(pythonRuntime).runtimeInfo()
    }

    /** Executes a candidate skill against a JSON test input using embedded CPython. */
    fun probarCodigoPython(codigo: String, entradaJson: String = "{}"): String {
        check(initialized) { "Llama a PuentePython.iniciar(context) primero." }
        return requireNotNull(pythonRuntime).validateAndRun(codigo, entradaJson)
    }

    fun instalarHabilidadPython(nombre: String, codigo: String): String {
        check(initialized) { "Llama a PuentePython.iniciar(context) primero." }
        return requireNotNull(pythonRuntime).installSkill(nombre, codigo)
    }

    fun ejecutarHabilidadPython(nombre: String, entradaJson: String = "{}"): String {
        check(initialized) { "Llama a PuentePython.iniciar(context) primero." }
        return requireNotNull(pythonRuntime).executeSkill(nombre, entradaJson)
    }

    fun listarHabilidadesPython(): List<String> {
        check(initialized) { "Llama a PuentePython.iniciar(context) primero." }
        return requireNotNull(pythonRuntime).listSkills()
    }

    fun crearPuente(context: Context): AgentBridge {
        iniciar(context)
        val db = AgentDatabase.getInstance(appContext)
        val workspace = WorkspaceRepository(appContext)
        val tools = AgentTools()
        val brain = AiBrain()
        val localEngine = LocalModelEngine(workspace)
        val downloader = com.example.bridge.ModelDownloader(appContext)
        val appManager = com.example.bridge.DeviceAppManager(appContext)
        val ecosystem = com.example.bridge.DeviceEcosystemController(appContext)
        val projectBuilder = com.example.bridge.AndroidProjectBuilder(appContext, workspace, brain)
        val cloudCompiler = com.example.bridge.ApkCloudCompiler(appContext)
        return AgentBridge(db.agentDao(), workspace, tools, brain, localEngine, downloader, appManager, ecosystem, projectBuilder, cloudCompiler, requireNotNull(pythonRuntime))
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
            if (!seguro) return@runBlocking "No la creé. Motivo: $motivo\n\n$code"
            val execution = probarCodigoPython(code, """{"input":"prueba de humo"}""")
            val parsed = org.json.JSONObject(execution)
            if (!parsed.optBoolean("ok", false)) {
                return@runBlocking "La habilidad no superó la prueba real de ejecución: ${parsed.optString("error")}\n\n$code"
            }
            workspace.saveFile("habilidades/${p.nombre}.py", code)
            return@runBlocking "Habilidad creada y ejecutada correctamente: ${p.nombre}.py\nResultado de prueba: ${parsed.opt("result")}"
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
