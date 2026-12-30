"""Policy inspection and authorized changes.

The user is the authority. This module never applies a change by itself
without an explicit approved=True from the agent loop / bridge.
"""
import json
import os
from datetime import datetime, timezone

from taller.probador import cargar_politica, listar_prohibidos


def _root():
    return os.path.dirname(os.path.abspath(__file__))


def _policy_file():
    return os.path.join(_root(), "policy.json")


def inspeccionar():
    p = cargar_politica()
    blocked = p["blocked_modules"]
    lines = [
        "Política activa del agente (fuente: policy.json):",
        f"- Versión: {p.get('version', 1)}",
        f"- Pedir permiso antes de cambiar reglas: {p.get('ask_before_any_policy_change', True)}",
        f"- Exigir def ejecutar(...): {p.get('require_ejecutar_function', True)}",
        f"- Módulos/tokens bloqueados ({len(blocked)}):",
    ]
    if blocked:
        for b in blocked:
            lines.append(f"  • {b}")
    else:
        lines.append("  (ninguno)")
    hints = p.get("allowed_modules_hint") or []
    if hints:
        lines.append("- Sugeridos para skills: " + ", ".join(hints))
    log = p.get("audit_log") or []
    if log:
        lines.append(f"- Últimos cambios de política: {len(log)} registrados")
        for entry in log[-5:]:
            lines.append(f"  · {entry.get('at', '?')}: {entry.get('action', '?')} {entry.get('target', '')}")
    lines.append("")
    lines.append(
        "Si quieres quitar o añadir una restricción, dímelo. "
        "Siempre pediré tu autorización explícita antes de modificar policy.json."
    )
    return "\n".join(lines)


def proponer_quitar(token: str) -> dict:
    token = (token or "").strip()
    blocked = listar_prohibidos()
    if not token:
        return {
            "ok": False,
            "needs_approval": False,
            "message": "Indica qué restricción quieres quitar (ej. subprocess, os, socket).",
        }
    if token not in blocked and token.lower() not in [b.lower() for b in blocked]:
        return {
            "ok": False,
            "needs_approval": False,
            "message": f"`{token}` no está en la lista de bloqueados. Activos: {', '.join(blocked) or 'ninguno'}.",
        }
    real = next(b for b in blocked if b.lower() == token.lower())
    return {
        "ok": True,
        "needs_approval": True,
        "action": "REMOVE",
        "target": real,
        "message": (
            f"Encontré la restricción **`{real}`** en policy.json.\n\n"
            f"Si la quitas, las nuevas habilidades podrán usar `{real}` "
            f"(riesgo: más poder, más superficie de error).\n\n"
            f"¿Me autorizas a eliminarla de la política?"
        ),
    }


def proponer_añadir(token: str) -> dict:
    token = (token or "").strip()
    if not token:
        return {"ok": False, "needs_approval": False, "message": "Indica qué token bloquear."}
    blocked = listar_prohibidos()
    if any(b.lower() == token.lower() for b in blocked):
        return {
            "ok": False,
            "needs_approval": False,
            "message": f"`{token}` ya está bloqueado.",
        }
    return {
        "ok": True,
        "needs_approval": True,
        "action": "ADD",
        "target": token,
        "message": (
            f"Voy a **bloquear `{token}`** en policy.json para que las habilidades no puedan usarlo.\n\n"
            f"¿Me autorizas?"
        ),
    }


def aplicar_cambio(action: str, target: str, aprobado: bool, motivo: str = "user") -> str:
    """Apply ADD/REMOVE only when aprobado is True."""
    if not aprobado:
        return "No apliqué ningún cambio: falta tu autorización explícita."
    path = _policy_file()
    p = cargar_politica()
    blocked = list(p["blocked_modules"])
    target = (target or "").strip()
    action = (action or "").upper().strip()

    if action == "REMOVE":
        before = len(blocked)
        blocked = [b for b in blocked if b.lower() != target.lower()]
        if len(blocked) == before:
            return f"`{target}` no estaba bloqueado. Sin cambios."
        msg = f"Eliminé **`{target}`** de blocked_modules."
    elif action == "ADD":
        if any(b.lower() == target.lower() for b in blocked):
            return f"`{target}` ya estaba bloqueado."
        blocked.append(target)
        msg = f"Añadí **`{target}`** a blocked_modules."
    else:
        return f"Acción desconocida: {action}"

    p["blocked_modules"] = blocked
    log = list(p.get("audit_log") or [])
    log.append({
        "at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "action": action,
        "target": target,
        "motivo": motivo,
    })
    p["audit_log"] = log[-50:]  # keep last 50

    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(p, f, ensure_ascii=False, indent=2)
        f.write("\n")

    # Keep taller/probador.py PROHIBIDO line in sync for any code that still parses it
    try:
        probador_path = os.path.join(_root(), "taller", "probador.py")
        if os.path.isfile(probador_path):
            text = open(probador_path, encoding="utf-8").read()
            new_line = "PROHIBIDO = [" + ", ".join(f'\"{b}\"' for b in blocked) + "]"
            import re
            if re.search(r"PROHIBIDO\s*=\s*\[[^\]]*\]", text):
                text = re.sub(r"PROHIBIDO\s*=\s*\[[^\]]*\]", new_line, text, count=1)
                open(probador_path, "w", encoding="utf-8").write(text)
    except Exception:
        pass

    return (
        f"{msg}\n\nFiltros activos ahora: "
        + (", ".join(blocked) if blocked else "ninguno")
        + ".\nCambio registrado en policy.json (audit_log)."
    )
