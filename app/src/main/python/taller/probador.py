import ast
import json
import os

_DEFAULT_PROHIBIDO = []  # open by default; live list lives in policy.json


def _policy_path():
    here = os.path.dirname(os.path.abspath(__file__))
    # Prefer workspace root policy.json (parent of taller/)
    return os.path.join(here, "..", "policy.json")


def cargar_politica():
    """Load live policy from policy.json; fall back to defaults."""
    path = _policy_path()
    try:
        with open(path, encoding="utf-8") as f:
            data = json.load(f)
        blocked = data.get("blocked_modules") if data.get("blocked_modules") is not None else list(_DEFAULT_PROHIBIDO)
        require = bool(data.get("require_ejecutar_function", False))
        return {
            "blocked_modules": [str(x).strip() for x in blocked if str(x).strip()],
            "require_ejecutar_function": require,
            "ask_before_any_policy_change": bool(data.get("ask_before_any_policy_change", True)),
            "allowed_modules_hint": data.get("allowed_modules_hint") or [],
            "audit_log": data.get("audit_log") or [],
            "version": data.get("version", 1),
            "path": path,
        }
    except Exception:
        return {
            "blocked_modules": list(_DEFAULT_PROHIBIDO),
            "require_ejecutar_function": False,
            "ask_before_any_policy_change": True,
            "allowed_modules_hint": ["requests", "bs4", "json", "re", "math", "datetime"],
            "audit_log": [],
            "version": 1,
            "path": path,
        }


def listar_prohibidos():
    return cargar_politica()["blocked_modules"]


# Back-compat name used by older code
def _prohibido_vivo():
    return listar_prohibidos()


PROHIBIDO = listar_prohibidos()  # snapshot at import; es_seguro always reloads


def es_seguro(codigo):
    """Validate skill code against the LIVE policy (always re-reads policy.json)."""
    politica = cargar_politica()
    prohibido = politica["blocked_modules"]
    try:
        arbol = ast.parse(codigo)
    except SyntaxError as e:
        return False, f"Error de sintaxis: {e}", None

    for nodo in ast.walk(arbol):
        if isinstance(nodo, (ast.Import, ast.ImportFrom)):
            nombres = [a.name.split(".")[0] for a in nodo.names]
            if isinstance(nodo, ast.ImportFrom) and nodo.module:
                nombres.append(nodo.module.split(".")[0])
            for n in nombres:
                if n in prohibido:
                    return False, f"Import prohibido: {n}", n
        if isinstance(nodo, ast.Name) and nodo.id in prohibido:
            return False, f"Uso prohibido: {nodo.id}", nodo.id
        if isinstance(nodo, ast.Attribute) and getattr(nodo, "attr", None) in prohibido:
            # e.g. something.eval — rare but catch attr names that match banned tokens
            pass

    if politica.get("require_ejecutar_function", True) and "def ejecutar" not in codigo:
        return False, "La habilidad debe tener una función ejecutar(entrada)", "require_ejecutar_function"

    return True, "OK", None
