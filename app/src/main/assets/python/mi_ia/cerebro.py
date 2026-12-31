import json, os, re

ARCHIVO = os.path.join(os.path.dirname(os.path.abspath(__file__)), "memoria.json")

def limpiar(texto):
    texto = texto.lower()
    texto = re.sub(r"[^a-záéíóúñ0-9 ]", "", texto)
    return texto.strip()

def cargar():
    if os.path.exists(ARCHIVO):
        with open(ARCHIVO, "r", encoding="utf-8") as f:
            return json.load(f)
    return {
        "hola": "Hola papá, estoy aprendiendo",
        "como te llamas": "Todavía no tengo nombre, ponme uno",
        "quien eres": "Soy tu IA bebé, tú me estás creando",
    }

def guardar(memoria):
    with open(ARCHIVO, "w", encoding="utf-8") as f:
        json.dump(memoria, f, ensure_ascii=False, indent=2)

def pensar(memoria, mensaje):
    mensaje = limpiar(mensaje)
    if mensaje in memoria:
        return memoria[mensaje]
    palabras = set(mensaje.split())
    mejor = None
    mejor_puntos = 0
    for pregunta in memoria:
        puntos = len(palabras & set(pregunta.split()))
        if puntos > mejor_puntos:
            mejor_puntos = puntos
            mejor = pregunta
    if mejor_puntos >= 2:
        return memoria[mejor]
    return None

def aprender(memoria, pregunta, respuesta):
    memoria[limpiar(pregunta)] = respuesta
    guardar(memoria)
