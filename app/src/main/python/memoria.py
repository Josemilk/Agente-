import json
import os

ARCHIVO = os.path.join(os.path.dirname(__file__), "historial.json")


def guardar(quien, texto):
    historial = leer()
    historial.append({"quien": quien, "texto": texto})
    with open(ARCHIVO, "w", encoding="utf-8") as f:
        json.dump(historial[-100:], f, ensure_ascii=False)


def leer():
    if not os.path.exists(ARCHIVO):
        return []
    with open(ARCHIVO, encoding="utf-8") as f:
        return json.load(f)


def resumen():
    return "\n".join(f"{h['quien']}: {h['texto']}" for h in leer()[-10:])
