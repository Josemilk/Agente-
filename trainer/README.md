# Entrenador LoRA para Agente-

Este servicio realiza el entrenamiento real. Android usa el modelo profesor seleccionado para generar ejemplos, los guarda en Room/SQLite y los envía a este servicio con GPU. El servicio entrena o continúa un adaptador LoRA por instalación (brain_id) y devuelve:

- `adapter.zip`: adaptador PEFT que queda guardado para continuar entrenamientos posteriores.
- `merged.gguf`: modelo combinado listo para descargar y cargar en el motor llama.cpp actual de Android.

## Requisitos

- Linux con GPU NVIDIA compatible con PyTorch y Unsloth.
- Python 3.10 o 3.11 recomendado.
- Espacio suficiente para el modelo base, checkpoints y GGUF combinado.
- El modelo Hugging Face debe ser compatible con Unsloth y corresponder a la arquitectura del GGUF que utiliza Android.
- Para modelos privados, configura `HF_TOKEN`.

## Instalación

```bash
python -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
export TRAINER_API_TOKEN='un-token-largo-y-aleatorio'
export PUBLIC_BASE_URL='https://tu-dominio'
export BRAIN_TRAINER_DATA='/srv/agente-brain'
uvicorn server:app --host 0.0.0.0 --port 8080
```

Coloca el servicio detrás de HTTPS (por ejemplo, Caddy o Nginx). No expongas el puerto sin TLS. La aplicación cifra el token de API con Android Keystore.

## Configuración Android

En **Motor de IA → Cerebro personal**:

1. URL del servidor: `https://tu-dominio` (sin añadir `/v1`; la app añade las rutas).
2. Modelo base Hugging Face: el ID exacto del repositorio del modelo que corresponde al GGUF cargado.
3. Token API: el valor de `TRAINER_API_TOKEN`.

En el chat, envía una orden como:

> Entrena mi IA personal en reparación de motores eléctricos, empezando por diagnóstico de fallas y procedimientos de seguridad.

El modelo profesor activo genera el dataset. Si hay un servidor configurado, la app envía los ejemplos, espera el entrenamiento LoRA, descarga el adaptador y el GGUF combinado. Si no hay servidor, conserva el dataset y la habilidad en SQLite como aprendizaje pendiente de entrenamiento.

## API

- `GET /health`
- `POST /v1/train` (Bearer token)
- `GET /v1/jobs/{job_id}` (Bearer token)
- `GET /v1/files/{job_id}/adapter.zip` (Bearer token)
- `GET /v1/files/{job_id}/merged.gguf` (Bearer token)

El entrenamiento es asíncrono. El ejemplo mantiene el estado de trabajos en memoria; en producción, añade una cola persistente (Redis/Celery) y almacenamiento de artefactos duradero para sobrevivir a reinicios.

## Datos y privacidad

Los ejemplos se transmiten al servidor que configures. No envíes datos privados de conversaciones sin revisar su contenido. El token se cifra en el dispositivo, pero los datos de entrenamiento viajan al servidor configurado. Room conserva trabajos, ejemplos, recuerdos y metadatos de adaptadores en el teléfono.
