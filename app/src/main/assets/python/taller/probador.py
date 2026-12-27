import ast

PROHIBIDO = ["os", "sys", "subprocess", "shutil", "socket", "eval", "exec", "open", "__import__"]


def es_seguro(codigo):
    try:
        arbol = ast.parse(codigo)
    except SyntaxError as e:
        return False, f"Error de sintaxis: {e}"
    for nodo in ast.walk(arbol):
        if isinstance(nodo, (ast.Import, ast.ImportFrom)):
            nombres = [a.name.split(".")[0] for a in nodo.names]
            if isinstance(nodo, ast.ImportFrom) and nodo.module:
                nombres.append(nodo.module.split(".")[0])
            for n in nombres:
                if n in PROHIBIDO:
                    return False, f"Import prohibido: {n}"
        if isinstance(nodo, ast.Name) and nodo.id in PROHIBIDO:
            return False, f"Uso prohibido: {nodo.id}"
    if "def ejecutar" not in codigo:
        return False, "La habilidad debe tener una función ejecutar(entrada)"
    return True, "OK"
