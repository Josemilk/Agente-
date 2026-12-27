import json
import unittest

from agent_runtime.runtime import validate_and_run, validate_code


class SkillRuntimeTests(unittest.TestCase):
    def test_valid_skill_executes(self):
        code = "def ejecutar(entrada):\n    return {'saludo': 'hola', 'entrada': entrada}\n"
        result = json.loads(validate_and_run(code, '{"n": 7}'))
        self.assertTrue(result["ok"])
        self.assertEqual(result["result"]["entrada"], {"n": 7})

    def test_syntax_error_is_rejected(self):
        result = validate_code("def ejecutar(:\n    pass")
        self.assertFalse(result["ok"])
        self.assertIn("sintaxis", result["error"].lower())

    def test_missing_entrypoint_is_rejected(self):
        result = json.loads(validate_and_run("def run(x):\n    return x", "{}"))
        self.assertFalse(result["ok"])
        self.assertEqual(result["stage"], "validation")

    def test_runtime_error_is_reported_not_marked_success(self):
        code = "def ejecutar(entrada):\n    return variable_que_no_existe(entrada)\n"
        result = json.loads(validate_and_run(code, "{}"))
        self.assertFalse(result["ok"])
        self.assertEqual(result["stage"], "execution")

    def test_allowlisted_import_executes(self):
        code = "import math\ndef ejecutar(entrada):\n    return math.sqrt(81)\n"
        result = json.loads(validate_and_run(code, "{}"))
        self.assertTrue(result["ok"])
        self.assertEqual(result["result"], 9.0)

    def test_unbounded_while_loop_is_rejected(self):
        result = validate_code("def ejecutar(entrada):\\n    while True:\\n        pass")
        self.assertFalse(result["ok"])
        self.assertIn("while", result["error"].lower())

    def test_range_iteration_limit_is_enforced(self):
        code = "def ejecutar(entrada):\\n    return list(range(10001))"
        result = json.loads(validate_and_run(code, "{}"))
        self.assertFalse(result["ok"])
        self.assertIn("10000", result["error"])

    def test_dangerous_import_is_rejected(self):
        result = validate_code("import os\ndef ejecutar(entrada):\n    return 1")
        self.assertFalse(result["ok"])
        self.assertIn("Importación no permitida", result["error"])


if __name__ == "__main__":
    unittest.main()
