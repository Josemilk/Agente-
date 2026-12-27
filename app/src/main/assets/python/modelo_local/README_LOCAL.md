# Modelo local: llama.cpp / Qwen 3.6 (GGUF cuantizado)

Esta carpeta prepara la ruta de inferencia local offline del agente.

- **Estado actual:** Modo **API** activo (Gemini vía Firebase AI Logic).
- **Formato previsto:** `Qwen3.6-*.Q4_K_M.gguf` (cuantizado para Android).
- **Por qué no se incluye el binario en la APK:** Un modelo GGUF cuantizado pesa cientos de MB o varios GB; incluirlo dentro de la APK rompería el tamaño e instalación móvil.
- **Cómo conectarlo después:** Desde el menú `...` → **Motor de IA**, elige tu archivo `.gguf` almacenado en el dispositivo y actualiza `qwen3_6_gguf_config.json`.
