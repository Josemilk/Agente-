package com.example.bridge

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutonomousTaskRunnerTest {
    private fun plan(): JSONObject = JSONObject()
        .put("schema_version", 1)
        .put("objective", "test")
        .put("steps", JSONArray()
            .put(JSONObject().put("id", "first").put("tool", "echo")
                .put("input", JSONObject().put("value", "hello"))
                .put("depends_on", JSONArray()).put("max_attempts", 2))
            .put(JSONObject().put("id", "second").put("tool", "summarize")
                .put("input", JSONObject()).put("depends_on", JSONArray().put("first"))
                .put("max_attempts", 1)))

    @Test
    fun executesDependenciesAndPropagatesOutputs() = runTest {
        val seen = mutableListOf<String>()
        val result = AutonomousTaskRunner().execute(plan(), setOf("echo", "summarize")) { tool, _, deps ->
            seen += tool
            if (tool == "echo") JSONObject().put("ok", true).put("result", "hello")
            else JSONObject().put("ok", deps.optString("first") == "hello").put("result", "summary")
        }
        assertTrue(result.optBoolean("ok"))
        assertEquals(listOf("echo", "summarize"), seen)
    }

    @Test
    fun rejectsUnknownToolsAndCycles() = runTest {
        val unknown = AutonomousTaskRunner().execute(plan(), setOf("echo")) { _, _, _ ->
            JSONObject().put("ok", true)
        }
        assertFalse(unknown.optBoolean("ok"))
        assertEquals("validation", unknown.optString("stage"))

        val cyclic = plan()
        cyclic.getJSONArray("steps").getJSONObject(0)
            .put("depends_on", JSONArray().put("second"))
        val cycleResult = AutonomousTaskRunner().execute(cyclic, setOf("echo", "summarize")) { _, _, _ ->
            JSONObject().put("ok", true)
        }
        assertFalse(cycleResult.optBoolean("ok"))
    }

    @Test
    fun failedDependencySkipsDependentStep() = runTest {
        val seen = mutableListOf<String>()
        val result = AutonomousTaskRunner().execute(plan(), setOf("echo", "summarize")) { tool, _, _ ->
            seen += tool
            JSONObject().put("ok", false).put("error", "simulated failure")
        }
        assertFalse(result.optBoolean("ok"))
        assertEquals(listOf("echo"), seen)
        assertEquals("skipped", result.getJSONArray("steps").getJSONObject(1).optString("status"))
    }

    @Test
    fun rejectsMalformedDependencyField() = runTest {
        val malformed = plan()
        malformed.getJSONArray("steps").getJSONObject(1).put("depends_on", JSONObject())
        val result = AutonomousTaskRunner().execute(malformed, setOf("echo", "summarize")) { _, _, _ ->
            JSONObject().put("ok", true)
        }
        assertFalse(result.optBoolean("ok"))
        assertEquals("validation", result.optString("stage"))
    }
}
