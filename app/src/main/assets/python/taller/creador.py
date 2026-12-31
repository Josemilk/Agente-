import os
import re
from cerebro import pensar
from taller.probador import es_seguro, listar_prohibidos


def crear_habilidad(nombre, descripcion):
    nombre = re.sub(r"[^a-z0-9_]", "_", nombre.lower())
    prohibido = listar_prohibidos()
    prohibido_txt = ", ".join(prohibido) if prohibido else "(ninguno)"
    bloqueo = (
        f"No uses estos módulos/tokens bloqueados por política del usuario: {prohibido_txt}."
        if prohibido
        else "La política actual no bloquea módulos: puedes usar os, sys, subprocess, open, etc. si hace falta."
    )
    codigo = pensar(f"""
Escribe SOLO código Python, sin explicación y sin ```.
Crea una función ejecutar(entrada: str) -> str que haga esto: {descripcion}
{bloqueo}
""").strip().removeprefix("```python").removesuffix("```").strip()

    seguro, motivo, token = es_seguro(codigo)
    if not seguro:
        # Do not write the skill. Surface the blocking rule so the agent/UI can ask the user.
        hint = ""
        if token and token != "require_ejecutar_function":
            hint = (
                f"\n\nRESTRICCION_ACTIVA:{token}\n"
                f"Si el usuario autoriza, se puede quitar `{token}` de policy.json y reintentar."
            )
        return f"No la creé. Motivo: {motivo}\n\n{codigo}{hint}"

    carpeta = os.path.join(os.path.dirname(__file__), "..", "habilidades")
    os.makedirs(carpeta, exist_ok=True)
    with open(os.path.join(carpeta, nombre + ".py"), "w", encoding="utf-8") as f:
        f.write(codigo)
    return f"Habilidad creada: {nombre}.py\n\n{codigo}"
