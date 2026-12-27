"""Dynamic skill execution core for the Android Chaquopy runtime.

Generated skills use a deliberately small Python subset. This is defense in depth,
not a security boundary: Python running in the app process must never be treated as
a sandbox for hostile code. Sensitive Android actions remain native, permission-gated
Kotlin tools.
"""
from __future__ import annotations

import ast
import builtins as _builtins
import json
import math
import re
import statistics
import time
from datetime import date, datetime, timedelta
from decimal import Decimal
from typing import Any

_ALLOWED_IMPORTS = {
    "json", "math", "re", "statistics", "datetime", "decimal",
}
_FORBIDDEN_NAMES = {
    "open", "eval", "exec", "compile", "globals", "locals", "vars",
    "getattr", "setattr", "delattr", "input", "__import__", "breakpoint",
}
_MAX_CODE_CHARS = 60_000
_MAX_INPUT_CHARS = 40_000
_MAX_OUTPUT_CHARS = 80_000
_DEFAULT_TIMEOUT_SECONDS = 4.0


class SkillError(Exception):
    pass


class _Validator(ast.NodeVisitor):
    def __init__(self):
        self.errors: list[str] = []

    def visit_Import(self, node: ast.Import) -> None:
        for alias in node.names:
            if alias.name.split(".")[0] not in _ALLOWED_IMPORTS:
                self.errors.append("Importación no permitida: " + alias.name)

    def visit_ImportFrom(self, node: ast.ImportFrom) -> None:
        module = (node.module or "").split(".")[0]
        if module not in _ALLOWED_IMPORTS or node.level:
            self.errors.append("Importación no permitida: " + (node.module or "relativa"))

    def visit_Name(self, node: ast.Name) -> None:
        if node.id in _FORBIDDEN_NAMES or node.id.startswith("__"):
            self.errors.append("Identificador no permitido: " + node.id)

    def visit_Attribute(self, node: ast.Attribute) -> None:
        if node.attr.startswith("_"):
            self.errors.append("Acceso a atributo privado no permitido: " + node.attr)
        self.generic_visit(node)

    def visit_Call(self, node: ast.Call) -> None:
        if isinstance(node.func, ast.Name) and node.func.id in _FORBIDDEN_NAMES:
            self.errors.append("Llamada no permitida: " + node.func.id)
        self.generic_visit(node)

    def visit_While(self, node: ast.While) -> None:
        self.errors.append("Los bucles while no están permitidos en habilidades generadas.")
        self.generic_visit(node)

    def visit_AsyncFunctionDef(self, node: ast.AsyncFunctionDef) -> None:
        self.errors.append("Las funciones async no están permitidas en este runtime.")
        self.generic_visit(node)


def validate_code(code: str) -> dict[str, Any]:
    if not isinstance(code, str) or not code.strip():
        return {"ok": False, "error": "El código está vacío."}
    if len(code) > _MAX_CODE_CHARS:
        return {"ok": False, "error": "El código supera el tamaño máximo."}
    try:
        tree = ast.parse(code, mode="exec")
    except SyntaxError as exc:
        return {"ok": False, "error": f"Error de sintaxis: {exc}"}

    validator = _Validator()
    validator.visit(tree)
    functions = [n for n in tree.body if isinstance(n, (ast.FunctionDef, ast.AsyncFunctionDef))]
    if not any(fn.name == "ejecutar" and isinstance(fn, ast.FunctionDef) for fn in functions):
        validator.errors.append("Debe definir def ejecutar(entrada).")
    if validator.errors:
        return {"ok": False, "error": "; ".join(dict.fromkeys(validator.errors))}
    return {"ok": True, "error": "", "code_chars": len(code)}


def _safe_import(name, globals=None, locals=None, fromlist=(), level=0):
    root = name.split('.')[0]
    if level != 0 or root not in _ALLOWED_IMPORTS:
        raise ImportError('Importación no permitida: ' + name)
    return _builtins.__import__(name, globals, locals, fromlist, level)


def _safe_range(*args):
    values = range(*args)
    try:
        if len(values) > 10_000:
            raise SkillError("range supera el límite de 10000 iteraciones.")
    except OverflowError as exc:
        raise SkillError("range supera el límite permitido.") from exc
    return values


def _limited_builtins() -> dict[str, Any]:
    return {
        '__import__': _safe_import,
        "abs": abs, "all": all, "any": any, "bool": bool, "dict": dict,
        "enumerate": enumerate, "filter": filter, "float": float, "int": int,
        "isinstance": isinstance, "len": len, "list": list, "map": map,
        "max": max, "min": min, "print": print, "range": _safe_range, "repr": repr,
        "reversed": reversed, "round": round, "set": set, "sorted": sorted,
        "str": str, "sum": sum, "tuple": tuple, "type": type, "zip": zip,
        "Exception": Exception, "ValueError": ValueError, "TypeError": TypeError,
    }


def validate_and_run(code: str, input_json: str = "{}", timeout_seconds: float = _DEFAULT_TIMEOUT_SECONDS) -> str:
    """Validate and execute one skill against a JSON input; always returns JSON."""
    verdict = validate_code(code)
    if not verdict["ok"]:
        return json.dumps({"ok": False, "stage": "validation", "error": verdict["error"]}, ensure_ascii=False)
    if len(input_json) > _MAX_INPUT_CHARS:
        return json.dumps({"ok": False, "stage": "input", "error": "Entrada demasiado grande."}, ensure_ascii=False)
    try:
        payload = json.loads(input_json or "{}")
    except Exception as exc:
        return json.dumps({"ok": False, "stage": "input", "error": f"JSON inválido: {exc}"}, ensure_ascii=False)

    safe_globals = {
        "__builtins__": _limited_builtins(),
        "json": json, "math": math, "re": re, "statistics": statistics,
        "date": date, "datetime": datetime, "timedelta": timedelta, "Decimal": Decimal,
    }
    started = time.monotonic()
    try:
        compiled = compile(code, "<agent-skill>", "exec")
        exec(compiled, safe_globals, safe_globals)
        fn = safe_globals.get("ejecutar")
        if not callable(fn):
            raise SkillError("No se encontró una función ejecutar(entrada).")
        # Cooperative deadline check: this is not a hard process-level timeout.
        result = fn(payload)
        if time.monotonic() - started > max(0.1, float(timeout_seconds)):
            raise SkillError("La habilidad excedió el tiempo permitido.")
        if not isinstance(result, (str, int, float, bool, list, dict, type(None))):
            result = str(result)
        encoded = json.dumps({"ok": True, "result": result}, ensure_ascii=False, default=str)
        if len(encoded) > _MAX_OUTPUT_CHARS:
            raise SkillError("La salida supera el tamaño máximo.")
        return encoded
    except Exception as exc:
        return json.dumps({
            "ok": False, "stage": "execution",
            "error": f"{type(exc).__name__}: {exc}",
        }, ensure_ascii=False)


def runtime_info() -> str:
    import platform
    import sys
    return json.dumps({
        "ok": True, "python": sys.version.split()[0],
        "implementation": platform.python_implementation(),
        "runtime": "Chaquopy",
    }, ensure_ascii=False)


def execute_skill_file(skill_path: str, input_json: str = "{}") -> str:
    """Load a persisted skill from the app-private skills directory."""
    import os
    root = os.path.realpath(os.path.join(os.path.dirname(skill_path), "."))
    target = os.path.realpath(skill_path)
    if not target.startswith(root + os.sep) or not target.endswith(".py"):
        return json.dumps({"ok": False, "stage": "load", "error": "Ruta de habilidad no válida."}, ensure_ascii=False)
    try:
        with open(target, "r", encoding="utf-8") as handle:
            code = handle.read(_MAX_CODE_CHARS + 1)
    except Exception as exc:
        return json.dumps({"ok": False, "stage": "load", "error": str(exc)}, ensure_ascii=False)
    return validate_and_run(code, input_json)
