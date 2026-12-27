import requests
from bs4 import BeautifulSoup


def buscar(consulta):
    r = requests.get(
        "https://html.duckduckgo.com/html/",
        params={"q": consulta},
        headers={"User-Agent": "Mozilla/5.0"},
        timeout=30,
    )
    sopa = BeautifulSoup(r.text, "html.parser")
    resultados = []
    for a in sopa.select(".result__a")[:5]:
        resultados.append(a.get_text() + " -> " + a.get("href", ""))
    return "\n".join(resultados) or "Sin resultados"
