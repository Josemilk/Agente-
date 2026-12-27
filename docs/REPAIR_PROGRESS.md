# Plan de reparación y control de calidad — Agente Android

Estado: reparación activa en `feat/autonomous-python-runtime`.
Regla de seguimiento: una casilla solo se marca como completada cuando existe implementación y evidencia de prueba.

## A. Defectos detectados

- [x] A01. No existía integración Chaquopy en Gradle. Se añadió Chaquopy 17.2.0 y CPython 3.11.
- [x] A02. `PuentePython.iniciar()` solo almacenaba Context. Ahora inicia CPython con `Python.start(AndroidPlatform(...))`.
- [x] A03. El flujo principal generaba habilidades sin ejecutarlas. `AgentBridge` ahora prueba el código en CPython antes de ofrecer su promoción.
- [ ] A04. La validación Kotlin original solo contaba paréntesis y buscaba texto. Se añadió validación AST y ejecución real en CPython; queda retirar la validación textual antigua o dejarla solo como filtro preliminar.
- [x] A05. `taller/probador.py` no ejecutaba pruebas. El flujo principal ahora ejecuta una prueba funcional en el runtime Chaquopy y repara hasta 2 veces después del primer intento.
- [x] A06. `PROPOSE_TOOL` podía detectar una habilidad y responder con el LLM sin invocarla. Ahora ejecuta la habilidad, comprueba su resultado y lo entrega al modelo para explicarlo.
- [ ] A07. `planificador.py` heredado sigue generando texto con un máximo de cinco pasos; el flujo Kotlin principal ya utiliza `AiBrain.planTask` y `AutonomousTaskRunner` para DAG JSON, pero queda retirar el planificador heredado.
- [ ] A08. El creador Python heredado todavía escribe en rutas del paquete fuente. El flujo Kotlin principal guarda el taller en el almacenamiento privado de la app, pero hay que retirar o adaptar el flujo Python heredado.
- [x] A09. No había registro persistente de habilidades instaladas. Se añadió `filesDir/agent_skills/manifest.json` con SHA-256, versión de contrato y fecha de instalación.
- [ ] A10. No existía ciclo de observación y reparación. Ya hay autorreparación de una habilidad individual; el DAG todavía necesita reparación de pasos y replanificación.
- [ ] A11. No existían pruebas instrumentadas Android. Se añadió una prueba para iniciar CPython, instalar, ejecutar y verificar una habilidad; falta verla pasar en emulador CI.
- [ ] A12. Existen copias de Python en `assets/python` y `src/main/python`; falta definir una única fuente de verdad.
- [ ] A13. El manifiesto declara SMS, registro de llamadas, estado telefónico e instalación de APK. Pendiente auditar usos reales en código y retirar permisos no imprescindibles.
- [ ] A14. Falta verificar todos los IDs de modelos Gemini contra Firebase AI Logic y documentar los fallbacks disponibles.
- [x] A15. La compilación Android debug pasó en el run `52181912960` para `e8a10e30`; la prueba instrumentada seguía ejecutándose al último sondeo.
- [x] A19. El ViewModel construía AgentBridge directamente y no inyectaba Chaquopy. Corregido: ahora el AgentBridge usado por la aplicación recibe `PythonSkillRuntime`.
- [x] A20. La habilidad no podía pedir herramientas nativas. Se añadió un protocolo declarativo para `web_search`, `read_url` y `calculate`, con resultados reales devueltos a Python.
- [x] A21. Las habilidades podían pedir ciclos infinitos con `while` o `range` excesivo. Se rechazan bucles `while` y se limita `range` a 10000 iteraciones; no equivale a sandbox fuerte.
- [x] A16. El nombre de habilidad se normalizaba de forma distinta al instalar y ejecutar (`.py` se convertía en `_py`). Se corrigió la normalización.
- [x] A17. El planificador ignoraba la lista de habilidades disponibles. Ahora recibe y muestra las habilidades realmente registradas.
- [x] A18. El contrato de entrada generado no coincidía con el runtime. Ahora las habilidades reciben un diccionario JSON con `prompt`, `attachment_name` y `attachment_content`.

## B. Implementaciones y mejoras

- [x] B01. Chaquopy 17.2.0 y CPython 3.11 integrados; ABIs arm64-v8a, armeabi-v7a, x86_64 y x86.
- [x] B02. Motor Python con validación AST, allowlist de imports, límites de tamaño y errores JSON estructurados.
- [x] B03. Inicializador Kotlin Chaquopy y adaptador de ejecución.
- [x] B04. Conectar el runtime al flujo principal de AgentBridge.
- [x] B05. Ejecutar prueba funcional real antes de promocionar una habilidad.
- [x] B06. Ejecutar habilidades aprendidas y entregar al modelo el resultado observado.
- [x] B07. Persistir habilidades en almacenamiento privado con manifiesto SHA-256.
- [x] B08. Planificador JSON integrado al flujo Kotlin: `AiBrain.planTask` genera DAG y `AutonomousTaskRunner` valida dependencias, ejecuta pasos y propaga resultados. El motor Python equivalente permanece disponible para pruebas.
- [ ] B09. Ciclo completo planificar → ejecutar → observar → reparar → verificar para tareas multipaso. El DAG propaga salidas, reintenta pasos y omite dependientes fallidos; faltan reparación del código/plan y replanificación contextual.
- [ ] B10. Catálogo tipado de herramientas nativas Kotlin con contratos uniformes y registro dinámico.
- [ ] B11. Integración MCP opcional para herramientas externas; todavía no implementada.
- [x] B12. Pruebas unitarias Python añadidas y ejecutadas correctamente en GitHub Actions; prueba instrumentada Android añadida, pendiente de ejecución en emulador.
- [x] B13. CI compila APK debug y publica artefacto. En el run `52181912960` (commit `e8a10e30`), `android-debug` y `python-tests` pasaron; el job instrumentado estaba en ejecución al último sondeo. La APK debug se produjo, pero aún no se declara validación completa.
- [ ] B14. Auditoría de permisos, confirmación de acciones externas/irreversibles y registro de operaciones.
- [ ] B15. Unificar `assets/python` y `src/main/python`.
- [ ] B16. Verificar catálogo de modelos Gemini y fallback.
- [ ] B17. Probar en Android real: arranque, creación, ejecución, fallo, reparación y reinicio.
- [ ] B18. Medir tamaño APK, memoria, tiempos, cancelación y comportamiento sin conexión.
- [x] B19. Añadido catálogo nativo inicial de herramientas de solo lectura: búsqueda web, lectura de URL y calculadora. Las habilidades pueden encadenarlas mediante `tool_calls` y `tool_results` (máximo 5 ciclos y 8 llamadas).
- [x] B20. Después de aprobar la promoción de una habilidad, AgentBridge ejecuta automáticamente la petición original y muestra el resultado observado.
- [x] B21. Añadidos límites básicos de CPU para bucles generados (`while` rechazado y `range` máximo 10000).
- [x] B22. Motor de ejecución de planes DAG en Python: valida esquema, IDs, dependencias y ciclos; ejecuta en orden, transfiere resultados entre pasos, limita tamaño/reintentos y registra éxitos, fallos y omisiones.
- [x] B23. Motor DAG Kotlin integrado con `AgentBridge`/`AiBrain`; el planificador recibe herramientas disponibles y puede generar, probar, instalar y ejecutar habilidades Python mediante `create_skill`/`run_skill`. La reparación automática de pasos multipaso sigue pendiente.
- [ ] B24. Federación multi-IA: conectores configurables por proveedor, protocolos compatibles, selección por tarea, traspaso de contexto y verificación cruzada.
- [ ] B25. MCP cliente real, descubrimiento de servidores/herramientas y permisos por servidor.
- [ ] B26. Navegador automatizado con sesiones, control de descargas, formularios y seguimiento de estado; el lector web actual solo extrae texto HTTP.
- [ ] B27. Detector de complejidad para enrutar tareas compuestas al DAG sin depender de frases literales. Se amplía en el commit siguiente y se prueba con casos positivos/negativos.

## C. Evidencia CI

- En el run `52181118589` (commit `9f609855`) el job `python-tests` terminó correctamente.
- La compilación Android del run `52181118589` terminó correctamente y publicó el artefacto `agente-debug-apk`; la prueba instrumentada está pendiente.
- No declarar instrumentación ni APK final validada en dispositivo hasta que el job instrumentado y las pruebas funcionales estén verdes.
- Se detectó y corrigió una integración omitida: el ViewModel de producción construía AgentBridge directamente, por lo que no recibía el runtime aunque MainActivity inicializara Chaquopy.
- Se añadió un artefacto `agente-debug-apk` al workflow.
- Se añadió job `android-instrumented` para ejecutar el ciclo de vida de una habilidad en un emulador Android.

## D. Criterios de aceptación finales

1. La APK compila desde checkout limpio en GitHub Actions.
2. CPython inicia desde Kotlin y reporta su versión real.
3. Una habilidad generada se ejecuta y devuelve resultado comprobable.
4. Errores de sintaxis y ejecución se reportan como fallos, nunca como éxito.
5. La habilidad persiste después de reiniciar la aplicación.
6. El chat principal invoca habilidades instaladas en lugar de fingir que las utilizó.
7. El planificador crea planes ejecutables con dependencias y estado por paso.
8. El agente no marca una tarea como terminada sin verificar sus resultados.
9. Las acciones externas o irreversibles respetan permisos y consentimiento.
10. Pruebas Python, compilación Android e instrumentación Android pasan en CI.
11. La app registra qué herramienta se ejecutó, con qué entrada, qué salida y qué error.
12. Una habilidad no confiable no puede acceder libremente a datos, credenciales, APIs privadas ni funciones del dispositivo.

## F. Próxima arquitectura autónoma\n\n1. Convertir `AgentPlanDecision` en un plan JSON versionado con `steps`, `depends_on`, `input`, `tool`, `max_attempts` y estados persistentes.\n2. Añadir un registro de herramientas Kotlin con esquema de entrada/salida, capacidades, timeout, cancelación, idempotencia y nivel de permiso.\n3. Conectar el DAG a las herramientas reales y permitir que una habilidad solicite operaciones mediante llamadas declarativas; cada salida debe conservarse como evidencia.\n4. Añadir conectores de proveedores IA intercambiables. La comunicación multi-IA requiere endpoints, credenciales y cuotas configuradas por el usuario; no asumir que un modelo puede invocar otro directamente.\n5. Implementar MCP sobre JSON-RPC/stdio o HTTP según el transporte del servidor, con descubrimiento y aprobación de herramientas.\n6. Añadir navegador con automatización real; `OkHttp`/extracción HTML no equivale a controlar un navegador interactivo.\n7. Mantener cola persistente de tareas, reanudación tras cierre de proceso, límites de ejecución y trazabilidad.\n\n## E. Límites técnicos y seguridad

- No es técnicamente realista prometer que un agente Android resolverá literalmente cualquier tarea: depende de conectividad, APIs, credenciales, permisos, modelos, cuotas y capacidades del dispositivo.
- La validación AST y la allowlist son defensa en profundidad, no un aislamiento fuerte. Chaquopy ejecuta Python dentro del proceso de la app. Para código no confiable se requiere aislamiento en otro proceso o en un servicio remoto con límites reales.
- El runtime no debe entregar a las habilidades generadas acceso directo a Android, SMS, llamadas, archivos privados o credenciales. Las acciones sensibles deben pasar por herramientas Kotlin con permisos explícitos.
- El objetivo de autonomía es que el agente busque alternativas, construya herramientas, pruebe, corrija y verifique; no que ignore consentimiento, seguridad o controles de los servicios externos.


## G. Requisitos de autonomía completa — brechas verificadas

El estado actual es un prototipo funcional con ejecución de habilidades y planes DAG, no un agente universal terminado. Para cerrar la brecha se exige implementar y probar, sin marcar como terminado por documentación:

- [ ] Enrutamiento general de tareas complejas al planificador, con detección semántica y fallback cuando el JSON del plan sea inválido.
- [ ] Persistencia de tareas/planes/pasos y recuperación tras cierre forzado, reinicio o pérdida de red.
- [ ] Reparación de pasos fallidos: conservar error y evidencia, generar corrección acotada, revalidar y reejecutar; si no funciona, replanificar el DAG.
- [ ] Catálogo de herramientas tipado y dinámico: JSON Schema de entrada/salida, capacidades, timeout, cancelación, idempotencia, permisos y auditoría.
- [ ] Navegación interactiva real basada en Android WebView o motor compatible: sesiones, navegación, formularios, clics, descargas, extracción y recuperación ante errores. No simular interacción mediante HTTP.
- [ ] Descubrimiento de proveedores/servicios para capacidades ausentes (imagen, audio, vídeo, documentos, búsqueda, traducción, etc.), adaptadores intercambiables y comprobación de disponibilidad/coste/cuotas.
- [ ] Federación multi-IA por API cuando exista y por interfaz web cuando esté permitido; protocolo común de mensajes/contexto, delegación, timeout, resultados tipados y verificación cruzada. No asumir que cualquier web permite automatización ni evadir CAPTCHA/controles.
- [ ] Cliente MCP con transportes soportados, descubrimiento, negociación de capacidades, permisos y registro de servidores confiables.
- [ ] Memoria de estrategias: registrar qué herramienta/servicio funcionó, para qué clase de tarea, versión, limitaciones y fecha de verificación.
- [ ] Seguridad de ejecución: eliminar el supuesto de que AST es sandbox; aislar código generado y pasar todas las operaciones externas por herramientas host con permisos explícitos.
- [ ] Pruebas de contrato, integración, instrumentación y dispositivo físico; medir latencia, consumo, tamaño APK, reanudación y comportamiento offline.

Criterio transversal: el agente debe persistir en buscar alternativas razonables y comunicar bloqueos externos reales. No debe afirmar que completó una acción que no verificó. Las acciones irreversibles, financieras, de mensajería o con datos privados requieren autorización específica y trazabilidad.
