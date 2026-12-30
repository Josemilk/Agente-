import memoria
from cerebro import pensar
from planificador import hacer_plan
from aprobacion import pedir_permiso
from herramientas.buscar_internet import buscar
from taller.creador import crear_habilidad
import politica

pendiente = {}


def procesar(mensaje, aprobado=False):
    global pendiente
    memoria.guardar("usuario", mensaje)
    texto = mensaje.lower().strip()

    # Complete a pending authorized action
    if aprobado and pendiente:
        accion = pendiente
        pendiente = {}
        if accion.get("tipo") == "crear":
            respuesta = crear_habilidad(accion["nombre"], accion["descripcion"])
            # If creation hit a policy wall, offer to lift that restriction (still needs another approval)
            if "RESTRICCION_ACTIVA:" in respuesta:
                for line in respuesta.splitlines():
                    if line.startswith("RESTRICCION_ACTIVA:"):
                        token = line.split(":", 1)[1].strip()
                        prop = politica.proponer_quitar(token)
                        if prop.get("needs_approval"):
                            pendiente = {
                                "tipo": "politica",
                                "action": "REMOVE",
                                "target": token,
                                "retry_crear": accion,
                            }
                            memoria.guardar("agente", respuesta + "\n\n" + prop["message"])
                            return respuesta + "\n\n" + prop["message"]
            memoria.guardar("agente", respuesta)
            return respuesta
        if accion.get("tipo") == "politica":
            respuesta = politica.aplicar_cambio(
                accion.get("action", ""),
                accion.get("target", ""),
                aprobado=True,
                motivo="user_approved",
            )
            retry = accion.get("retry_crear")
            if retry:
                otra = crear_habilidad(retry["nombre"], retry["descripcion"])
                respuesta = respuesta + "\n\nReintento de habilidad:\n" + otra
            memoria.guardar("agente", respuesta)
            return respuesta

    # Inspect live restrictions
    if any(
        k in texto
        for k in (
            "revisa tus restricciones",
            "revisa las restricciones",
            "qué restricciones",
            "que restricciones",
            "muestra filtros",
            "lista filtros",
            "ver filtros",
            "ver restricciones",
            "muestra restricciones",
            "política activa",
            "politica activa",
            "qué tienes bloqueado",
            "que tienes bloqueado",
        )
    ):
        respuesta = politica.inspeccionar()
        memoria.guardar("agente", respuesta)
        return respuesta

    # User asks to remove a restriction → always ask first
    if any(k in texto for k in ("quita restricción", "quita restriccion", "elimina restricción", "elimina restriccion",
                                 "desbloquea ", "permite ", "quita el filtro", "quitar restricción", "quitar restriccion",
                                 "desactiva restricción", "desactiva restriccion", "quita de prohibido")):
        # try extract token
        import re
        m = re.search(
            r"(?:quita|elimina|desbloquea|permite|desactiva|quitar|eliminar)\\s+(?:la\\s+)?(?:restricción|restriccion|filtro)?\\s*`?([a-zA-Z_][\\w]*)`?",
            mensaje,
            flags=re.I,
        )
        token = m.group(1) if m else ""
        if not token:
            # fallback: last word-like token
            parts = re.findall(r"[a-zA-Z_][\\w]*", mensaje)
            stop = {"quita", "elimina", "desbloquea", "permite", "desactiva", "restriccion", "restricción",
                    "filtro", "la", "el", "de", "prohibido", "por", "favor", "quiero", "que"}
            candidates = [p for p in parts if p.lower() not in stop]
            token = candidates[-1] if candidates else ""
        prop = politica.proponer_quitar(token)
        if prop.get("needs_approval"):
            pendiente = {"tipo": "politica", "action": "REMOVE", "target": prop["target"]}
            return pedir_permiso(prop["message"])
        memoria.guardar("agente", prop["message"])
        return prop["message"]

    if texto.startswith("busca "):
        resultados = buscar(mensaje[6:])
        respuesta = pensar(f"Resume estos resultados para el usuario:\n{resultados}")
        memoria.guardar("agente", respuesta)
        return respuesta

    if texto.startswith("crea una habilidad"):
        descripcion = mensaje.replace("crea una habilidad", "").strip()
        nombre = pensar(
            f"Dame un nombre corto en snake_case para: {descripcion}. Solo el nombre."
        ).strip()
        pendiente = {"tipo": "crear", "nombre": nombre, "descripcion": descripcion}
        return pedir_permiso(
            f"No tengo esa habilidad. ¿Busco cómo hacerla y creo '{nombre}'?\n\n{descripcion}"
        )

    if texto.startswith("planifica "):
        return hacer_plan(mensaje[10:])

    respuesta = pensar(
        f"Historial:\n{memoria.resumen()}\n\nResponde al último mensaje del usuario."
    )
    memoria.guardar("agente", respuesta)
    return respuesta
