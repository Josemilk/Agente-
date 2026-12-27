package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PythonSkillRuntimeInstrumentedTest {

    @Test
    fun embeddedPythonStartsInstallsAndExecutesPersistentSkill() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtime = PythonSkillRuntime(context)

        val info = JSONObject(runtime.runtimeInfo())
        assertTrue(info.optBoolean("ok"))
        assertEquals("Chaquopy", info.optString("runtime"))

        val source = """
            def ejecutar(entrada):
                return {"echo": entrada.get("prompt", "")}
        """.trimIndent()

        runtime.installSkill("instrumentation_echo.py", source)
        val input = JSONObject().put("prompt", "ping").toString()
        val result = JSONObject(runtime.executeSkill("instrumentation_echo.py", input))

        assertTrue(result.optBoolean("ok"))
        assertEquals("ping", result.getJSONObject("result").getString("echo"))
        assertTrue(runtime.listSkills().contains("instrumentation_echo"))
        assertTrue(runtime.skillManifest().contains("instrumentation_echo"))
    }
}
