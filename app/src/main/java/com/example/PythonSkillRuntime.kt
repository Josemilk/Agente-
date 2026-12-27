package com.example

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform

/**
 * Embedded CPython adapter. Call from a background dispatcher: Python execution is
 * synchronous and may consume CPU. The AST policy is defense-in-depth, not a hard
 * sandbox; only execute generated skills which passed review and explicit tests.
 */
class PythonSkillRuntime(context: Context) {
    private val module = synchronized(Python::class.java) {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context.applicationContext))
        }
        Python.getModule("agent_runtime.runtime")
    }

    fun runtimeInfo(): String = module.callAttr("runtime_info").toString()

    fun validateAndRun(code: String, inputJson: String = "{}"): String =
        module.callAttr("validate_and_run", code, inputJson, 4.0).toString()
}
