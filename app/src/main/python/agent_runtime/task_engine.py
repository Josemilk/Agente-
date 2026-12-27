"""Deterministic multi-step task orchestration for Agent-.

The planner validates a declarative DAG. Execution is delegated to a host-provided
tool executor; this module never grants generated skills direct device/network access.
"""
from __future__ import annotations

import json
import re
import time
from typing import Any, Callable

_MAX_STEPS = 30
_MAX_ATTEMPTS = 3
_ID = re.compile(r"^[a-zA-Z][a-zA-Z0-9_-]{0,63}$")
_TOOL = re.compile(r"^[a-zA-Z][a-zA-Z0-9_.-]{0,95}$")


class PlanError(ValueError):
    pass


def validate_plan(plan: dict[str, Any]) -> dict[str, Any]:
    errors: list[str] = []
    if not isinstance(plan, dict):
        return {"ok": False, "errors": ["El plan debe ser un objeto JSON."]}
    if plan.get("schema_version") != 1:
        errors.append("schema_version debe ser 1.")
    if not isinstance(plan.get("objective"), str) or not plan["objective"].strip():
        errors.append("Falta objective.")
    steps = plan.get("steps")
    if not isinstance(steps, list) or not steps:
        errors.append("steps debe ser una lista no vacía.")
        return {"ok": False, "errors": errors}
    if len(steps) > _MAX_STEPS:
        errors.append(f"El plan supera el máximo de {_MAX_STEPS} pasos.")

    by_id: dict[str, dict[str, Any]] = {}
    for index, step in enumerate(steps):
        if not isinstance(step, dict):
            errors.append(f"El paso {index} no es un objeto.")
            continue
        sid, tool = step.get("id"), step.get("tool")
        if not isinstance(sid, str) or not _ID.fullmatch(sid):
            errors.append(f"ID inválido en paso {index}.")
            continue
        if sid in by_id:
            errors.append(f"ID duplicado: {sid}.")
        by_id[sid] = step
        if not isinstance(tool, str) or not _TOOL.fullmatch(tool):
            errors.append(f"Herramienta inválida en {sid}.")
        if not isinstance(step.get("input", {}), dict):
            errors.append(f"input debe ser objeto JSON en {sid}.")
        deps = step.get("depends_on", [])
        if not isinstance(deps, list) or any(not isinstance(dep, str) for dep in deps):
            errors.append(f"depends_on inválido en {sid}.")
        attempts = step.get("max_attempts", 1)
        if not isinstance(attempts, int) or isinstance(attempts, bool) or not 1 <= attempts <= _MAX_ATTEMPTS:
            errors.append(f"max_attempts debe estar entre 1 y {_MAX_ATTEMPTS} en {sid}.")

    for sid, step in by_id.items():
        deps = step.get("depends_on", [])
        if not isinstance(deps, list):
            continue
        for dep in deps:
            if dep == sid:
                errors.append(f"El paso {sid} depende de sí mismo.")
            elif dep not in by_id:
                errors.append(f"Dependencia inexistente {dep} en {sid}.")

    # Detect dependency cycles only when references are structurally valid.
    visiting: set[str] = set()
    visited: set[str] = set()

    def visit(sid: str) -> None:
        if sid in visiting:
            errors.append(f"Dependencia circular detectada en {sid}.")
            return
        if sid in visited:
            return
        visiting.add(sid)
        deps = by_id[sid].get("depends_on", [])
        if not isinstance(deps, list):
            deps = []
        for dep in deps:
            if dep in by_id:
                visit(dep)
        visiting.remove(sid)
        visited.add(sid)

    for sid in by_id:
        visit(sid)
    return {"ok": not errors, "errors": list(dict.fromkeys(errors)), "step_count": len(steps)}


def execute_plan(
    plan: dict[str, Any],
    tool_executor: Callable[[str, dict[str, Any], dict[str, Any]], dict[str, Any]],
    *,
    max_steps: int = _MAX_STEPS,
) -> dict[str, Any]:
    """Run steps in dependency order and report only observed tool outcomes.

    tool_executor(tool_name, input_payload, dependency_outputs) must return
    {"ok": bool, "result": JSON-serializable value, ...}.
    """
    verdict = validate_plan(plan)
    if not verdict["ok"]:
        return {"ok": False, "stage": "validation", "errors": verdict["errors"], "steps": []}
    steps = plan["steps"]
    if len(steps) > min(_MAX_STEPS, max(1, int(max_steps))):
        return {"ok": False, "stage": "limits", "error": "El plan excede el límite de ejecución.", "steps": []}

    pending = {step["id"]: step for step in steps}
    outcomes: dict[str, dict[str, Any]] = {}
    trace: list[dict[str, Any]] = []
    while pending:
        ready = [
            sid for sid, step in pending.items()
            if all(dep in outcomes for dep in step.get("depends_on", []))
        ]
        if not ready:
            return {"ok": False, "stage": "scheduler", "error": "No se pudo resolver el orden de dependencias.", "steps": trace}
        for sid in ready:
            step = pending.pop(sid)
            deps = step.get("depends_on", [])
            failed = [dep for dep in deps if not outcomes[dep].get("ok")]
            if failed:
                outcome = {"ok": False, "stage": "skipped", "error": "Dependencias fallidas: " + ", ".join(failed)}
                outcomes[sid] = outcome
                trace.append({"id": sid, "tool": step["tool"], "status": "skipped", **outcome})
                continue

            dependency_outputs = {dep: outcomes[dep].get("result") for dep in deps}
            attempts = step.get("max_attempts", 1)
            started = time.monotonic()
            outcome: dict[str, Any] = {"ok": False, "error": "No se ejecutó."}
            for attempt in range(1, attempts + 1):
                try:
                    candidate = tool_executor(step["tool"], step.get("input", {}), dependency_outputs)
                    if not isinstance(candidate, dict) or not isinstance(candidate.get("ok"), bool):
                        candidate = {"ok": False, "error": "La herramienta devolvió un contrato inválido."}
                    # Enforce JSON serializability before accepting a tool result.
                    json.dumps(candidate.get("result"), ensure_ascii=False, default=None)
                    outcome = candidate
                except Exception as exc:  # tool boundary: preserve the real failure
                    outcome = {"ok": False, "error": f"{type(exc).__name__}: {exc}"}
                if outcome["ok"]:
                    break
            outcomes[sid] = outcome
            trace.append({
                "id": sid, "tool": step["tool"],
                "status": "succeeded" if outcome["ok"] else "failed",
                "attempts": attempt, "elapsed_ms": round((time.monotonic() - started) * 1000),
                **outcome,
            })

    success = all(item.get("ok") for item in outcomes.values()) and len(outcomes) == len(steps)
    return {
        "ok": success,
        "stage": "completed" if success else "execution",
        "objective": plan["objective"],
        "steps": trace,
        "outputs": {sid: item.get("result") for sid, item in outcomes.items() if item.get("ok")},
        "error": None if success else "Uno o más pasos no se completaron correctamente.",
    }


def execute_plan_json(plan_json: str, tool_executor: Callable[..., dict[str, Any]]) -> str:
    try:
        plan = json.loads(plan_json)
    except Exception as exc:
        return json.dumps({"ok": False, "stage": "input", "error": f"JSON inválido: {exc}"}, ensure_ascii=False)
    return json.dumps(execute_plan(plan, tool_executor), ensure_ascii=False, default=str)
