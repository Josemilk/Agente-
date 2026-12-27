import os

BASE = os.path.join(os.path.dirname(__file__), "..", "datos")
os.makedirs(BASE, exist_ok=True)


def guardar(nombre, contenido):
    # Solo dentro de datos/, nunca fuera
    ruta = os.path.join(BASE, os.path.basename(nombre))
    with open(ruta, "w", encoding="utf-8") as f:
        f.write(contenido)
    return f"Guardado en {ruta}"


def leer(nombre):
    ruta = os.path.join(BASE, os.path.basename(nombre))
    with open(ruta, encoding="utf-8") as f:
        return f.read()
