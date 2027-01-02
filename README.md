# Agente — IA personal en Android

Aplicación Android de **agente IA local** orientada a autonomía en el teléfono:

- **Mi IA**: motor offline con memoria (`memoria.json`), razonamiento precargado y aprendizaje del usuario
- **Herramientas del ecosistema**: búsqueda web real (DuckDuckGo), lectura de páginas, calculadora, generación/búsqueda de imágenes, taller de habilidades Python, policy editable
- **Modelos GGUF** (opcional): descarga e inferencia on-device con llama.cpp
- **Workspace**: archivos, historial, skills, proyectos Android

La voz de mando es del **usuario**: cambios de política y acciones sensibles piden aprobación explícita.

## Firmas de compilación (fijas en CI)

Mientras no se rotan los secretos de GitHub Actions, los APKs de **release** llevan siempre el mismo certificado:

| Tipo | Algoritmo | Huella |
|------|-----------|--------|
| **Release** | SHA-1 | `41:3B:82:57:69:08:25:BA:2F:E6:59:3D:73:7A:3C:FE:0A:04:C5:A8` |
| **Release** | SHA-256 | `2B:AB:1E:4A:CB:03:4F:90:DB:4B:C6:71:51:B3:D1:F0:EF:ED:CB:B0:00:F5:27:27:85:5C:37:91:1D:64:72:33` |
| **Debug** (repo `signing/debug.keystore`) | SHA-1 | `A7:1C:26:AD:11:B9:2A:CF:2C:BA:DC:93:12:F8:21:C5:EA:FE:3F:5D` |
| **Debug** | SHA-256 | `63:38:08:DB:10:38:C8:68:74:D4:B0:3F:E1:10:94:44:7A:F1:08:01:6D:B3:08:5F:17:65:BF:BB:D2:2F:9F:07` |

- Alias release: configurado en secretos (`KEY_ALIAS`)
- Artifactos CI: `Agente-release-apk` y `Agente-debug-apk` (retención 30 días)

## Rama de trabajo

Desarrollo activo en `feature/kaggle-progressive-lora`.
