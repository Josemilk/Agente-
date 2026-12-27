import memoria
from cerebro import pensar
from planificador import hacer_plan
from aprobacion import pedir_permiso
from herramientas.buscar_internet import buscar
from taller.creador import crear_habilidad

pendiente = {}


def procesar(mensaje, aprobado=False):
    global pendiente
    memoria.guardar("usuario", mensaje)
    texto = mensaje.lower()

    # Si venías de un permiso y dijiste que sí
    if aprobado and pendiente:
        accion = pendiente
        pendiente = {}
        if accion["tipo"] == "crear":
            respuesta = crear_habilidad(accion["nombre"], accion["descripcion"])
            memoria.guardar("agente", respuesta)
            return respuesta

    # Comandos directos
    if texto.startswith("busca "):
        resultados = buscar(mensaje[6:])
        respuesta = pensar(f"Resume estos resultados para el usuario:\n{resultados}")
        memoria.guardar("agente", respuesta)
        return respuesta

    if texto.startswith("crea una habilidad"):
        descripcion = mensaje.replace("crea una habilidad", "").strip()
        nombre = pensar(f"Dame un nombre corto en snake_case para: {descripcion}. Solo el nombre.").strip()
        pendiente = {"tipo": "crear", "nombre": nombre, "descripcion": descripcion}
        return pedir_permiso(f"No tengo esa habilidad. ¿Busco cómo hacerla y creo '{nombre}'?\n\n{descripcion}")

    if texto.startswith("planifica "):
        return hacer_plan(mensaje[10:])

    # Conversación normal con memoria
    respuesta = pensar(f"Historial:\n{memoria.resumen()}\n\nResponde al último mensaje del usuario.")
    memoria.guardar("agente", respuesta)
    return respuesta
