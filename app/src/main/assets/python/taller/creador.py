import os
import re
from cerebro import pensar
from taller.probador import es_seguro


def crear_habilidad(nombre, descripcion):
    nombre = re.sub(r"[^a-z0-9_]", "_", nombre.lower())
    codigo = pensar(f"""
Escribe SOLO código Python, sin explicación y sin ```.
Crea una función ejecutar(entrada: str) -> str que haga esto: {descripcion}
Solo puedes usar: requests, bs4, json, re, math, datetime.
Nada de os, sys, subprocess, open, eval, exec.
""").strip().removeprefix("```python").removesuffix("```").strip()

    seguro, motivo = es_seguro(codigo)
    if not seguro:
        return f"No la creé. Motivo: {motivo}\n\n{codigo}"

    carpeta = os.path.join(os.path.dirname(__file__), "..", "habilidades")
    with open(os.path.join(carpeta, nombre + ".py"), "w", encoding="utf-8") as f:
        f.write(codigo)
    return f"Habilidad creada: {nombre}.py\n\n{codigo}"
