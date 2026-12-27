import unittest

from agent_runtime.task_engine import execute_plan, validate_plan


class TaskEngineTests(unittest.TestCase):
    def setUp(self):
        self.plan = {
            "schema_version": 1,
            "objective": "Buscar y resumir",
            "steps": [
                {"id": "buscar", "tool": "web.search", "input": {"q": "Chaquopy"}, "max_attempts": 2},
                {"id": "resumir", "tool": "llm.summarize", "input": {}, "depends_on": ["buscar"]},
            ],
        }

    def test_valid_dag(self):
        self.assertTrue(validate_plan(self.plan)["ok"])

    def test_cycle_rejected(self):
        self.plan["steps"][0]["depends_on"] = ["resumir"]
        self.assertFalse(validate_plan(self.plan)["ok"])

    def test_missing_dependency_rejected(self):
        self.plan["steps"][1]["depends_on"] = ["missing"]
        self.assertFalse(validate_plan(self.plan)["ok"])

    def test_malformed_dependency_type_is_rejected_without_crashing(self):
        self.plan["steps"][1]["depends_on"] = None
        verdict = validate_plan(self.plan)
        self.assertFalse(verdict["ok"])
        self.assertTrue(verdict["errors"])

    def test_dependency_output_flows_to_next_step(self):
        seen = []
        def executor(name, payload, dependencies):
            seen.append((name, dependencies))
            if name == "web.search":
                return {"ok": True, "result": {"url": "https://example.test"}}
            return {"ok": True, "result": {"summary": dependencies["buscar"]["url"]}}
        result = execute_plan(self.plan, executor)
        self.assertTrue(result["ok"])
        self.assertEqual(seen[1][1]["buscar"]["url"], "https://example.test")

    def test_failed_step_skips_dependents_and_never_reports_success(self):
        def executor(name, payload, dependencies):
            return {"ok": False, "error": "offline"}
        result = execute_plan(self.plan, executor)
        self.assertFalse(result["ok"])
        self.assertEqual(result["steps"][1]["status"], "skipped")

    def test_retry_is_bounded(self):
        attempts = {"n": 0}
        def executor(name, payload, dependencies):
            attempts["n"] += 1
            return {"ok": attempts["n"] == 2, "result": "ok"}
        result = execute_plan(self.plan, executor)
        self.assertTrue(result["ok"])
        self.assertEqual(attempts["n"], 3)  # first step retries once; dependent runs once


if __name__ == "__main__":
    unittest.main()
