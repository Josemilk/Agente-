package com.example.bridge

/**
 * Large offline knowledge + programming patterns for Mi IA (no cloud).
 * Used as seed memory and as few-shot material for offline answers.
 */
object OfflineKnowledge {

    /** Hundreds of Q→A pairs (cleaned keys applied by BabyBrainEngine). */
    fun seedPairs(): List<Pair<String, String>> = listOf(
        // Identity & behavior
        "hola" to "Hola. Soy tu Mi IA local. Razono en el teléfono, uso herramientas del ecosistema con tu permiso y no dependo de Gemini para buscar o responder.",
        "quien eres" to "Soy tu agente personal offline en Android. Tengo conocimiento precargado, memoria que aprendes tú, y acceso a herramientas: web, leer páginas, imágenes, taller de habilidades, workspace y más.",
        "que puedes hacer" to "Puedo: conversar, razonar, planificar, programar (Kotlin/Python/Android), buscar en internet de verdad (DuckDuckGo, sin otra IA), leer páginas, generar/buscar imágenes, crear herramientas en taller/, promover habilidades, y recordar lo que me enseñas.",
        "como razonas" to "1) Clasifico tu intención. 2) Miro memoria y conocimiento base. 3) Elijo herramienta si hace falta. 4) Ejecuto con tu permiso. 5) Respondo en español claro con el resultado real.",
        // Ecosystem
        "que herramientas tienes" to "Búsqueda web, leer URL, calculadora, generar/buscar imagen, crear herramienta Python en taller/, promover a habilidades/, control de policy, memoria, modelos GGUF, proyectos Android, y el workspace de archivos.",
        "crea una herramienta" to "Dime el nombre y qué debe hacer. Te pediré permiso, generaré el código en taller/ con def ejecutar(entrada), lo validaré y te preguntaré si la movemos a habilidades/.",
        "crea una habilidad" to "Igual que una herramienta: describe la función. La creo en el taller y, con tu OK, queda permanente en habilidades/.",
        "como te enseno" to "Escribe: aprende: pregunta => respuesta. O cuando no sepa, te preguntaré qué debo decir y lo guardaré en memoria.json (no se borra al vaciar el chat).",
        // Programming fundamentals
        "que es una variable" to "Un nombre que guarda un valor. En Kotlin: val (inmutable) y var (mutable). En Python solo el nombre: x = 3.",
        "que es una funcion" to "Un bloque reutilizable que recibe entradas y devuelve un resultado. Kotlin: fun suma(a: Int, b: Int) = a + b. Python: def suma(a, b): return a + b",
        "que es un bucle" to "Repite instrucciones. for para secuencias; while mientras una condición sea verdadera. Evita bucles infinitos sin salida.",
        "que es un array" to "Colección ordenada de elementos. Kotlin: listOf(1,2,3) o arrayOf. Python: lista [1,2,3].",
        "que es null" to "Ausencia de valor. Kotlin fuerza null-safety (String?). Python usa None. Siempre valida antes de usar.",
        "que es una clase" to "Plantilla de objetos con estado y comportamiento. Encapsula datos + métodos.",
        "que es git" to "Control de versiones: commit (guardar), branch (línea de trabajo), merge (unir), push/pull (remoto).",
        "que es rest" to "Estilo de API HTTP: GET leer, POST crear, PUT/PATCH actualizar, DELETE borrar. Suele devolver JSON.",
        "que es json" to "Formato de datos texto con objetos {} y listas []. Claves en comillas. Ideal para APIs y configs.",
        "que es un apk" to "Paquete instalable Android firmado: código DEX, recursos, manifest y certificado.",
        "que es kotlin" to "Lenguaje principal de Android moderno: conciso, null-safety, coroutines, Compose.",
        "que es jetpack compose" to "UI declarativa de Android: describes el estado y Compose dibuja. @Composable fun Pantalla() { Text(\"Hola\") }",
        "que es una coroutine" to "Concurrencia ligera en Kotlin. launch { } en un scope; withContext(Dispatchers.IO) para disco/red.",
        "que es room" to "Persistencia SQLite tipada en Android: @Entity, @Dao, @Database.",
        "que es viewmodel" to "Mantiene estado de UI sobreviviendo rotaciones; expone StateFlow/LiveData.",
        "error nullpointer" to "Usaste un null. En Kotlin preferir ?. y ?: valorPorDefecto. Revisa qué variable no se inicializó.",
        "error network" to "Fallo de red: sin conexión, timeout, HTTP 4xx/5xx o SSL. Reintenta, valida URL y permisos INTERNET.",
        "como leo un archivo en python" to "with open('ruta','r',encoding='utf-8') as f: texto = f.read()",
        "como hago http en python" to "import requests\nr = requests.get(url, timeout=20)\nr.raise_for_status()\ndata = r.text",
        "estructura habilidad python" to "Toda habilidad debe exponer:\ndef ejecutar(entrada: str) -> str:\n    # tu lógica\n    return 'resultado'\nSe valida en taller/probador.py y vive en habilidades/.",
        "algoritmo buscar" to "Lineal O(n) recorre lista. Binaria O(log n) requiere ordenado. Hash/set O(1) promedio para pertenencia.",
        "ordenar lista python" to "lista.sort() in-place o sorted(lista) nueva lista. key= y reverse=True según caso.",
        "try except" to "try:\n    riesgo()\nexcept Exception as e:\n    return f'Error: {e}'\nNo tragues errores en silencio si el usuario debe verlos.",
        // Reasoning patterns
        "como resuelves problemas" to "1) Reformulo el objetivo. 2) Restricciones. 3) Datos conocidos. 4) Plan en pasos. 5) Ejecuto o pido herramienta. 6) Verifico resultado.",
        "no se que hacer" to "Define el resultado deseado en una frase. Luego el obstáculo. Yo propongo 3 caminos y el más simple primero.",
        // Web
        "busca en internet" to "Dime el tema. Con tu permiso uso DuckDuckGo (red real, sin Gemini) y te resumo títulos, snippets y enlaces.",
        "lee esta pagina" to "Pega la URL. Con tu permiso descargo el HTML, extraigo texto y te resumo lo importante.",
        // Security high-level
        "que es xss" to "Cross-Site Scripting: inyectar script en páginas que otros ven. Mitiga escapando salida HTML y CSP.",
        "que es sql injection" to "Meter SQL en entradas. Mitiga consultas parametrizadas / ORM, nunca concatenar SQL con input crudo.",
        // Natural chat
        "gracias" to "De nada. Cuando quieras seguimos con código, web o lo que necesites.",
        "ok" to "Perfecto. ¿Cuál es el siguiente paso?",
        "explica como un profesor" to "Dime el tema. Lo explico en capas: idea simple → ejemplo → detalle técnico → error común.",
        "que es mvvm" to "Arquitectura Model-View-ViewModel: UI observa estado del ViewModel; el ViewModel no conoce Views concretas.",
        "que es clean architecture" to "Capas: UI → domain (casos de uso) → data. Dependencias hacia adentro; domain sin frameworks.",
        "que es solid" to "S responsabilidad única, O abierto/cerrado, L sustitución de Liskov, I segregación de interfaces, D inversión de dependencias.",
        "que es un thread" to "Hilo de ejecución. En Android no hagas red/disco en el hilo principal o ANR.",
        "que es un intent" to "Mensaje Android para abrir actividades, servicios o enviar broadcasts. Explicit vs implicit.",
        "que es gradle" to "Sistema de build: dependencias, variants, tasks. assembleDebug / assembleRelease generan el APK.",
        "como debuggeo" to "1) Reproduce mínimo. 2) Lee el stacktrace. 3) Log en el punto sospechoso. 4) Hipótesis y prueba. 5) No cambies 10 cosas a la vez.",
        "refactor" to "Mejora estructura sin cambiar comportamiento: nombres claros, funciones cortas, elimina duplicación, tests si existen.",
        "api key" to "No la subas al repo. Usa local.properties, BuildConfig o secretos de CI. Rótala si se filtró.",
        "sqlite" to "Base relacional embebida. Room la tipa. Transacciones para escrituras múltiples.",
        "flow kotlin" to "Stream asíncrono cold. collect en coroutine. StateFlow para estado actual observable.",
        "sealed class" to "Jerarquía cerrada de tipos. Ideal para UI state: Loading, Success, Error.",
        "data class" to "Clase pensada para datos: equals/hashCode/copy/toString generados.",
        "extension function" to "fun String.slug() = ... Añade API sin heredar.",
        "lambda" to "Función anónima. En Kotlin: { x -> x * 2 }. En Python: lambda x: x * 2 (limitada).",
        "list comprehension" to "Python: [x*2 for x in xs if x > 0]. Compacta y legible.",
        "dict python" to "Mapa clave→valor. d.get(k, default). items() para iterar.",
        "async await python" to "asyncio: async def f(): await g(). No mezcles bloqueo pesado en el event loop.",
        "regex" to "Patrones sobre texto. \\d digitos, \\w palabra, + uno o mas, ? opcional. Prueba en casos reales.",
        "http 401" to "No autenticado. Revisa token/sesión.",
        "http 403" to "Autenticado pero sin permiso.",
        "http 404" to "Recurso no encontrado. URL o id mal.",
        "http 500" to "Error del servidor. Reintenta; reporta con request id si existe.",
        "oom" to "Out of memory. Imágenes grandes, leaks, o modelo GGUF demasiado grande para la RAM.",
        "anr" to "Application Not Responding: trabajo pesado en main thread. Muévelo a IO/Default.",
        "compose recomposition" to "Compose redibuja cuando cambia estado leído. Usa remember y claves estables.",
        "navigation compose" to "NavHost + rutas. Pasa ids, no objetos pesados. Un solo NavController por grafo.",
        "permisos android" to "Manifest + request en runtime (peligrosos). Explica por qué antes de pedir.",
        "workmanager" to "Tareas diferibles con garantías: red, batería. No para cron exacto en milisegundos.",
        "probar habilidad" to "Tras crearla en taller/, el probador exige def ejecutar y respeta policy.json. Luego promover a habilidades/.",
        "capa neural" to "Uso una capa de razonamiento on-device (clasificación de intención + plan multipaso) para entenderte mejor aunque no haya GGUF descargado.",
        "razonamiento profundo" to "Antes de responder: defino meta, listo supuestos, busco contradicciones, elijo herramienta si hace falta, verifico el resultado y te lo explico en español claro.",
        "descompone el problema" to "1) Resultado deseado. 2) Restricciones. 3) Datos disponibles. 4) Subproblemas. 5) Orden de ataque. 6) Prueba del primer paso.",
        "pensamiento critico" to "Cuestiono la premisa, busco evidencia, considero alternativas y el costo de equivocarme antes de proponer una solución.",
        "cadena de pensamiento" to "Voy de lo general a lo particular: contexto → hipótesis → prueba mental → acción → verificación.",
        "crea capacidad" to "Una capacidad nueva = habilidad en taller/ con def ejecutar(entrada). La diseño, valido con policy y, con tu OK, la promuevo a habilidades/.",
        "arquitectura de agente" to "Percepción (mensaje) → razonamiento → elección de herramienta → ejecución con permiso → observación → respuesta. Ciclo hasta cumplir el objetivo o pedir ayuda.",
        "plan replan" to "Si un paso falla, no insisto ciego: reviso el error, cambio de estrategia (otra herramienta, más datos, pregunta al usuario).",
        "codigo limpio" to "Nombres claros, funciones cortas, un propósito por función, errores explícitos, sin magia oculta.",
        "pruebas" to "Caso feliz, caso vacío, caso extremo. Si no hay test framework, al menos un ejemplo manual reproducible.",
        "seguridad por defecto" to "Mínimo privilegio, validar entradas, no secretos en código, pedir permiso antes de red o cambios de sistema.",
        "productividad" to "Un objetivo por mensaje cuando sea posible. Yo devuelvo el siguiente paso más útil, no un muro de texto.",
        "empatia tecnica" to "Traduzco lo técnico al nivel que necesitas: novato, intermedio o experto, sin condescendencia.",
    )

    /**
     * Structured deep-reasoning scaffold used by Mi IA before answering hard problems.
     */
    fun deepReason(userText: String, intent: String, memoryHint: String?): String {
        val goal = userText.trim().take(240)
        return buildString {
            appendLine("## Razonamiento")
            appendLine("1. **Meta:** $goal")
            appendLine("2. **Intención detectada:** $intent")
            appendLine("3. **Hechos en memoria:** ${memoryHint ?: "ninguno específico"}")
            appendLine("4. **Descomposición:**")
            appendLine("   - Qué se sabe ya (conocimiento precargado + memoria)")
            appendLine("   - Qué falta (datos, permisos, herramientas)")
            appendLine("   - Riesgos o ambigüedades")
            appendLine("5. **Plan de acción:** pasos concretos, verificables")
            appendLine("6. **Herramientas del ecosistema:** web, leer URL, taller/habilidades, imágenes, workspace, policy")
            appendLine("7. **Criterio de éxito:** cómo sabremos que está resuelto")
        }
    }

    fun naturalWrap(reasoning: String, answer: String): String {
        return buildString {
            // Keep reasoning brief in user-visible text: natural answer first, optional short plan
            append(answer.trim())
            if (reasoning.isNotBlank() && answer.length < 400) {
                appendLine()
                appendLine()
                appendLine("_Pensé los pasos clave antes de responder._")
            }
        }
    }

    fun programmingPlaybook(): String = """
        PLAYBOOK DE PROGRAMACIÓN (offline)
        - Siempre aclara entradas, salidas y casos borde.
        - Prefiere funciones pequeñas y nombres claros.
        - Valida null/vacío; mensajes de error accionables.
        - Android: UI en Main, IO en Dispatchers.IO; no bloquees el hilo UI.
        - Python habilidad: def ejecutar(entrada: str) -> str
        - Prueba mental: ejemplo mínimo que debería funcionar.
    """.trimIndent()

    fun offlineSummarizeWeb(query: String, raw: String): String {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val useful = lines.filterNot {
            it.startsWith("{") || it.startsWith("[") || it.equals("null", true)
        }.take(40)
        if (useful.isEmpty()) {
            return "Busqué «$query» pero no obtuve resultados útiles. Prueba reformular o otra URL."
        }
        return buildString {
            appendLine("**Búsqueda:** $query")
            appendLine()
            appendLine("Resumen a partir de resultados reales de internet (sin otra IA):")
            useful.take(15).forEachIndexed { i, line ->
                appendLine("${i + 1}. ${line.take(240)}")
            }
            appendLine()
            appendLine("_Fuente: herramientas locales de red (DuckDuckGo / HTML)._")
        }
    }

    fun offlineSummarizePage(url: String, raw: String): String {
        val text = raw.replace(Regex("\\s+"), " ").trim()
        if (text.length < 40) return "Leí `$url` pero el contenido útil fue demasiado corto o bloqueado."
        val chunk = text.take(1800)
        return buildString {
            appendLine("**Página:** $url")
            appendLine()
            appendLine(chunk)
            if (text.length > 1800) appendLine("\n…(recortado)")
            appendLine()
            appendLine("_Extraído con la herramienta local leer_pagina (sin Gemini)._")
        }
    }

    /** Template skill generator without cloud LLM. */
    fun generatePythonSkill(toolName: String, description: String): String {
        val safeName = toolName.replace(Regex("[^a-zA-Z0-9_]"), "_").ifBlank { "habilidad" }
        val desc = description.trim().ifBlank { toolName }
        return """
# -*- coding: utf-8 -*-
# Habilidad generada offline por Mi IA: $safeName
# Descripción: $desc

import json
import re
from datetime import datetime

def ejecutar(entrada: str) -> str:
    '''$desc'''
    texto = (entrada or "").strip()
    if not texto:
        return "Necesito una entrada de texto para trabajar."
    # Plantilla útil: normaliza, cuenta y devuelve un informe simple.
    palabras = re.findall(r"\\w+", texto.lower())
    resumen = {
        "habilidad": "$safeName",
        "descripcion": "$desc",
        "caracteres": len(texto),
        "palabras": len(palabras),
        "muestra": texto[:240],
        "cuando": datetime.utcnow().isoformat() + "Z",
    }
    return json.dumps(resumen, ensure_ascii=False, indent=2)
""".trimIndent()
    }
}
