import requests

# Pega aquí tu clave. Nunca la compartas ni la subas a GitHub.
API_KEY = "PEGA_TU_CLAVE_AQUI"
MODELO = "gemini-2.0-flash"


def pensar(instruccion):
    url = f"https://generativelanguage.googleapis.com/v1beta/models/{MODELO}:generateContent?key={API_KEY}"
    datos = {"contents": [{"parts": [{"text": instruccion}]}]}
    r = requests.post(url, json=datos, timeout=60)
    r.raise_for_status()
    return r.json()["candidates"][0]["content"]["parts"][0]["text"]
