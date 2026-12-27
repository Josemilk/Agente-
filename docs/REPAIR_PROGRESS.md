# Plan de reparación y control de calidad — Agente Android

Estado: trabajo iniciado en la rama `feat/autonomous-python-runtime`.
Este documento es la lista maestra. Marcar como DONE únicamente después de ejecutar y revisar la prueba correspondiente.

## A. Defectos confirmados en el código base
- [x] A01. No había plugin ni runtime Chaquopy en Gradle.
- [x] A02. `PuentePython.iniciar()` solo guardaba el Context; no iniciaba CPython.
- [ ] A03. El flujo principal `AgentBridge` genera herramientas sin ejecutarlas; el puente legado `PuentePython.enviarMensaje` ya prueba candidatos, pero no es el flujo usado por el chat principal.
- [ ] A04. La validación Kotlin comprobaba paréntesis y presencia textual de `def ejecutar`, no ejecución real.
- [ ] A05. El probador Python solo parseaba AST y comprobaba una lista pequeña de nombres; no ejecutaba pruebas.
- [ ] A06. La ruta PROPOSE_TOOL detectaba una habilidad existente, pero respondía con el LLM en vez de invocar el archivo Python.
- [ ] A07. `planificador.py` solo devolvía texto con hasta cinco pasos; no orquestaba herramientas ni resultados.
- [ ] A08. El creador Python escribía en el directorio del paquete fuente; en Android APK ese directorio no es un almacén persistente editable.
- [ ] A09. No hay un registro dinámico persistente de habilidades instaladas.
- [ ] A10. No hay bucle de observación, reparación y reintento basado en resultados de ejecución.
- [ ] A11. No hay suite de pruebas de integración del runtime Chaquopy en Android.
- [ ] A12. Hay copias duplicadas del código Python en `assets/python` y `src/main/python`; debe definirse cuál es la fuente de verdad.
- [ ] A13. El manifiesto declara permisos de SMS, registro de llamadas e instalación de APK; falta auditar necesidad, consentimiento y exposición mínima.
- [ ] A14. Verificar IDs reales de modelos Gemini contra Firebase AI Logic; no asumir que nombres experimentales existen.
- [ ] A15. No se ha confirmado en este cambio una compilación completa de APK ni una ejecución en dispositivo.

## B. Implementaciones y mejoras sugeridas
- [x] B01. Integrar Chaquopy 17.2.0 con CPython 3.11 y ABI arm64-v8a/armeabi-v7a/x86_64/x86.
- [x] B02. Añadir núcleo Python con validación AST, allowlist de imports, entrada/salida JSON y errores estructurados.
- [x] B03. Añadido inicializador Kotlin `Python.start(AndroidPlatform(...))` y adaptador Chaquopy.
- [ ] B04. Conectar el ejecutor Python al flujo real de creación de herramientas de `AgentBridge`.
- [ ] B05. Ejecutar una prueba funcional antes de promocionar una herramienta en el flujo principal (el camino legado ya realiza smoke test).
- [ ] B06. Ejecutar habilidades existentes y pasar sus resultados observados al planificador/LLM.
- [x] B07 (parcial). Persistencia en `filesDir/agent_skills`, instalación y ejecución por nombre; faltan manifiestos/versionado y conexión al flujo principal de AgentBridge.
- [ ] B08. Implementar planificador JSON con pasos, dependencias, entradas/salidas y estado por paso.
- [ ] B09. Implementar ciclo planificar → ejecutar → observar → corregir → verificar, con límite de iteraciones y presupuesto.
- [ ] B10. Añadir catálogo de herramientas nativas Kotlin y contratos tipados.
- [ ] B11. Añadir MCP como integración opcional de herramientas remotas.
- [ ] B12. Añadir pruebas Python (pytest/unittest) y pruebas instrumentadas Android.
- [ ] B13. Añadir CI para compilar debug/release, ejecutar pruebas y publicar artefacto APK.
- [ ] B14. Añadir auditoría de permisos, confirmación explícita para acciones externas/irreversibles y registro de operaciones.
- [ ] B15. Unificar o eliminar la copia obsoleta de `assets/python`.
- [ ] B16. Verificar catálogo y disponibilidad de modelos Gemini y manejar fallos de proveedor.
- [ ] B17. Probar en Android real: arranque Python, crear skill, ejecutar, fallo intencional, reparar y re-ejecutar.
- [ ] B18. Medir tamaño APK, memoria, tiempo límite, cancelación y comportamiento sin conexión.

## Progreso de esta rama
- Rama: `feat/autonomous-python-runtime`
- Último cambio: motor CPython integrado, API de instalación/ejecución persistente, pruebas unitarias Python y workflow de CI.
- Estado CI: aún no hay ejecución visible confirmada; no afirmar que la APK compila hasta revisar Actions.
- Integración pendiente crítica: `AgentBridge.processUserOrder` sigue usando el flujo Kotlin anterior; la ruta `PROPOSE_TOOL` todavía no llama al nuevo ejecutor. El adaptador se expone por `PuentePython`, pero no está conectado al orquestador principal.

## Progreso de esta rama
- Rama: `feat/autonomous-python-runtime`
- Implementado: plugin Chaquopy 17.2.0, CPython 3.11, adaptador Kotlin, almacenamiento privado de skills, ejecución Python, pruebas unitarias y workflow CI.
- CI: todavía no hay ejecución confirmada; no afirmar que la APK compila hasta revisar GitHub Actions.
- Integración pendiente crítica: `AgentBridge.processUserOrder` sigue usando el flujo anterior; `PROPOSE_TOOL` aún no invoca el runtime nuevo. El adaptador se expone mediante `PuentePython`, pero el chat principal aún no está conectado.

## C. Criterios de aceptación (no marcar completo por generar archivos)
1. La APK compila desde un checkout limpio en GitHub Actions.
2. CPython arranca desde Kotlin y devuelve versión/implementación reales.
3. Una habilidad creada se ejecuta y devuelve un resultado verificable.
4. Una habilidad con error de sintaxis o runtime falla con error real, no con un falso OK.
5. Una habilidad instalada sobrevive al cierre/reinicio de la app y puede actualizarse.
6. El agente invoca habilidades existentes en vez de fingir su uso mediante texto del LLM.
7. Los planes contienen llamadas ejecutables y cada paso registra entrada, salida, error y estado.
8. El agente no declara completada una tarea sin comprobar el resultado.
9. Las operaciones con efectos externos requieren permisos adecuados; el código Python generado no obtiene acceso irrestricto al dispositivo.
10. Todas las pruebas pasan en CI y se valida al menos una instalación en dispositivo Android.

## Límites técnicos explícitos
- No existe una promesa realista de resolver literalmente cualquier tarea: el agente depende de modelos, red, credenciales, APIs, permisos, hardware y políticas de los servicios externos.
- El código Python que se ejecuta dentro del proceso Android NO queda aislado de forma fuerte por una allowlist AST. Para código no confiable se necesita aislamiento fuera del proceso (servicio remoto/VM/contendor) o un runtime con límites de seguridad reales.
- El agente puede perseguir objetivos de forma persistente y buscar alternativas, pero no debe saltarse permisos del usuario, controles de seguridad ni restricciones legales.
