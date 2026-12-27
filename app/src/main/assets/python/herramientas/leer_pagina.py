import requests
from bs4 import BeautifulSoup


def leer(url):
    r = requests.get(url, headers={"User-Agent": "Mozilla/5.0"}, timeout=30)
    sopa = BeautifulSoup(r.text, "html.parser")
    return sopa.get_text(" ", strip=True)[:6000]
