package com.example

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Embedded CPython adapter and persistent, app-private skill store.
 *
 * The validator is defense-in-depth, not a hard security sandbox. Skills do not
 * receive Android Context, filesystem handles, network clients, or device APIs.
 */
class PythonSkillRuntime(context: Context) {
    private val appContext = context.applicationContext
    private val python = synchronized(Python::class.java) {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(appContext))
        }
        Python.getInstance()
    }
    private val module = python.getModule("agent_runtime.runtime")
    private val skillsDir = File(appContext.filesDir, "agent_skills")
    private val manifestFile = File(skillsDir, "manifest.json")

    fun runtimeInfo(): String = module.callAttr("runtime_info").toString()

    fun validateAndRun(code: String, inputJson: String = "{}"): String =
        module.callAttr("validate_and_run", code, inputJson, 4.0).toString()

    fun installSkill(name: String, code: String): String {
        val safeName = name.lowercase().removeSuffix(".py").replace(Regex("[^a-z0-9_]+"), "_").trim('_')
        require(safeName.isNotBlank() && safeName.length <= 64) { "Nombre de habilidad inválido." }
        val validation = JSONObject(validateAndRun(code, """{"prompt":"Prueba de instalación","attachment_name":"","attachment_content":""}"""))
        require(validation.optBoolean("ok")) {
            "La habilidad no superó la prueba de ejecución: ${validation.optString("error")}"
        }
        skillsDir.mkdirs()
        val target = File(skillsDir, "$safeName.py")
        val temp = File(skillsDir, "$safeName.py.tmp")
        temp.writeText(code, Charsets.UTF_8)
        if (target.exists() && !target.delete()) {
            temp.delete()
            error("No se pudo reemplazar la versión anterior.")
        }
        if (!temp.renameTo(target)) {
            temp.delete()
            error("No se pudo instalar la habilidad.")
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(code.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val manifest = runCatching {
            if (manifestFile.isFile) JSONObject(manifestFile.readText(Charsets.UTF_8)) else JSONObject()
        }.getOrDefault(JSONObject())
        manifest.put(
            safeName,
            JSONObject()
                .put("file", target.name)
                .put("sha256", digest)
                .put("contract_version", 1)
                .put("installed_at_ms", System.currentTimeMillis())
        )
        val manifestTemp = File(skillsDir, "manifest.json.tmp")
        manifestTemp.writeText(manifest.toString(2), Charsets.UTF_8)
        if (manifestFile.exists() && !manifestFile.delete()) {
            manifestTemp.delete()
            error("Habilidad instalada, pero no se pudo actualizar el manifiesto.")
        }
        if (!manifestTemp.renameTo(manifestFile)) {
            manifestTemp.delete()
            error("Habilidad instalada, pero no se pudo guardar el manifiesto.")
        }
        return target.name
    }

    fun skillManifest(): String =
        if (manifestFile.isFile) manifestFile.readText(Charsets.UTF_8) else "{}"

    fun executeSkill(name: String, inputJson: String = "{}"): String {
        val safeName = name.lowercase().removeSuffix(".py")
            .replace(Regex("[^a-z0-9_]+"), "_").trim('_')
        require(safeName.isNotBlank()) { "Nombre de habilidad inválido." }
        val target = File(skillsDir, "$safeName.py")
        require(target.isFile) { "No existe la habilidad $safeName." }
        return module.callAttr("execute_skill_file", target.absolutePath, inputJson).toString()
    }

    fun listSkills(): List<String> =
        skillsDir.listFiles { file -> file.isFile && file.extension == "py" }
            ?.map { it.nameWithoutExtension }
            ?.sorted()
            ?: emptyList()
}
