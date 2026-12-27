package com.example.bridge

import org.json.JSONArray
import org.json.JSONObject

/** Bounded dependency-aware executor. Generated plans can invoke only host-registered tools. */
class AutonomousTaskRunner(
    private val maxSteps: Int = 20,
    private val maxAttempts: Int = 3,
) {
    suspend fun execute(
        plan: JSONObject,
        allowedTools: Set<String>,
        executor: suspend (String, JSONObject, JSONObject) -> JSONObject,
    ): JSONObject {
        val validation = validate(plan, allowedTools)
        if (!validation.optBoolean("ok")) {
            return JSONObject().put("ok", false).put("stage", "validation")
                .put("errors", validation.optJSONArray("errors") ?: JSONArray())
        }
        val steps = plan.getJSONArray("steps")
        val pending = linkedMapOf<String, JSONObject>()
        for (index in 0 until steps.length()) {
            val step = steps.getJSONObject(index)
            pending[step.getString("id")] = step
        }
        val outcomes = linkedMapOf<String, JSONObject>()
        val trace = JSONArray()

        while (pending.isNotEmpty()) {
            val ready = pending.filterValues { step ->
                val deps = step.optJSONArray("depends_on") ?: JSONArray()
                (0 until deps.length()).all { outcomes.containsKey(deps.getString(it)) }
            }.keys.toList()
            if (ready.isEmpty()) {
                return JSONObject().put("ok", false).put("stage", "scheduler")
                    .put("error", "No se pudo resolver el orden de dependencias.")
                    .put("steps", trace)
            }
            for (id in ready) {
                val step = pending.remove(id) ?: continue
                val deps = step.optJSONArray("depends_on") ?: JSONArray()
                val failedDeps = (0 until deps.length()).map { deps.getString(it) }
                    .filter { outcomes[it]?.optBoolean("ok") != true }
                if (failedDeps.isNotEmpty()) {
                    val skipped = JSONObject().put("ok", false).put("error", "Dependencias fallidas: " + failedDeps.joinToString())
                    outcomes[id] = skipped
                    trace.put(JSONObject().put("id", id).put("tool", step.getString("tool"))
                        .put("status", "skipped").put("outcome", skipped))
                    continue
                }
                val dependencyOutputs = JSONObject()
                (0 until deps.length()).forEach { dep ->
                    val depId = deps.getString(dep)
                    dependencyOutputs.put(depId, outcomes[depId]?.opt("result"))
                }
                val input = JSONObject(step.optJSONObject("input")?.toString() ?: "{}")
                input.put("dependency_outputs", dependencyOutputs)
                val attempts = step.optInt("max_attempts", 1).coerceIn(1, maxAttempts)
                var result = JSONObject().put("ok", false).put("error", "No ejecutado.")
                var attempt = 0
                while (attempt < attempts && !result.optBoolean("ok")) {
                    attempt++
                    result = try {
                        executor(step.getString("tool"), input, dependencyOutputs)
                    } catch (error: Exception) {
                        JSONObject().put("ok", false).put("error", error.javaClass.simpleName + ": " + (error.message ?: "error"))
                    }
                    if (!result.has("ok")) result.put("ok", false)
                }
                outcomes[id] = result
                trace.put(JSONObject().put("id", id).put("tool", step.getString("tool"))
                    .put("status", if (result.optBoolean("ok")) "succeeded" else "failed")
                    .put("attempts", attempt).put("outcome", result))
            }
        }
        val success = outcomes.size == steps.length() && outcomes.values.all { it.optBoolean("ok") }
        val outputs = JSONObject()
        outcomes.filterValues { it.optBoolean("ok") }.forEach { (id, outcome) -> outputs.put(id, outcome.opt("result")) }
        return JSONObject().put("ok", success)
            .put("stage", if (success) "completed" else "execution")
            .put("objective", plan.optString("objective"))
            .put("steps", trace).put("outputs", outputs)
            .put("error", if (success) JSONObject.NULL else "Uno o más pasos no se completaron.")
    }

    private fun validate(plan: JSONObject, allowedTools: Set<String>): JSONObject {
        val errors = JSONArray()
        if (plan.optInt("schema_version", -1) != 1) errors.put("schema_version debe ser 1.")
        if (plan.optString("objective").isBlank()) errors.put("Falta objective.")
        val steps = plan.optJSONArray("steps")
        if (steps == null || steps.length() == 0) {
            errors.put("steps debe ser una lista no vacía.")
            return JSONObject().put("ok", false).put("errors", errors)
        }
        if (steps.length() > maxSteps) errors.put("El plan supera el máximo de " + maxSteps + " pasos.")
        val ids = linkedSetOf<String>()
        val dependencies = linkedMapOf<String, List<String>>()
        val idPattern = Regex("^[A-Za-z][A-Za-z0-9_-]{0,63}$")
        for (index in 0 until steps.length()) {
            val step = steps.optJSONObject(index)
            if (step == null) { errors.put("Paso " + index + " inválido."); continue }
            val id = step.optString("id")
            val tool = step.optString("tool")
            if (!idPattern.matches(id)) errors.put("ID inválido en paso " + index + ".")
            if (!ids.add(id)) errors.put("ID duplicado: " + id + ".")
            if (tool !in allowedTools) errors.put("Herramienta no registrada: " + tool + ".")
            if (step.optJSONObject("input") == null) errors.put("input inválido en " + id + ".")
            val attempts = step.optInt("max_attempts", 1)
            if (attempts !in 1..maxAttempts) errors.put("max_attempts inválido en " + id + ".")
            val rawDependencies = step.opt("depends_on")
            if (rawDependencies != null && rawDependencies !is JSONArray) {
                errors.put("depends_on debe ser un array en " + id + ".")
            }
            val depsArray = rawDependencies as? JSONArray ?: JSONArray()
            val deps = (0 until depsArray.length()).mapNotNull { index ->
                depsArray.optString(index).takeIf(String::isNotBlank)
            }
            dependencies[id] = deps
        }
        dependencies.forEach { (id, deps) ->
            deps.forEach { dep ->
                if (dep == id) errors.put("El paso " + id + " depende de sí mismo.")
                else if (dep !in ids) errors.put("Dependencia inexistente " + dep + " en " + id + ".")
            }
        }
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun visit(id: String) {
            if (id in visiting) { errors.put("Dependencia circular detectada en " + id + "."); return }
            if (id in visited) return
            visiting.add(id)
            dependencies[id].orEmpty().filter { it in dependencies }.forEach(::visit)
            visiting.remove(id)
            visited.add(id)
        }
        dependencies.keys.forEach(::visit)
        return JSONObject().put("ok", errors.length() == 0).put("errors", errors)
    }
}
