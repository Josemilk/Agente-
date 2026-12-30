# Entrenador LoRA progresivo para Agente-

Este backend tiene dos modos: API continua para un servidor GPU siempre disponible y Kaggle por lotes para entrenar durante una sesión GPU temporal. Kaggle gratuito no proporciona una API FastAPI permanente; Android no puede consultar el notebook cuando está apagado.

## Protecciones de aprendizaje

- Adaptadores separados por cerebro, modelo base y tema.
- Continuación desde el último adaptador aceptado.
- Replay de ejemplos históricos para reducir el olvido.
- Validación determinista y comparación de eval_loss antes/después.
- Promoción solo si el loss no empeora más que LORA_EVAL_TOLERANCE (3% por defecto).
- Exportación GGUF antes de promover el adaptador.
- Persistencia de trabajos, métricas, historial y artefactos.

La validación por loss es una salvaguarda inicial, no una garantía de calidad. La validación actual usa ejemplos históricos; para producción se recomienda un conjunto de pruebas independiente, curado y congelado por habilidad.

## Kaggle: entrenamiento gratuito por lotes

Kaggle usa runtimes temporales. El estado solo sobrevive entre sesiones si se publica como una nueva versión de un Kaggle Dataset.

### 1. Preparar datasets

Crea un Dataset llamado agente-brain-inbox con la estructura:

    jobs/
      job-0001.json

Cada archivo JSON debe seguir este contrato:

    {
      "job_id": "job-0001",
      "brain_id": "install-id",
      "topic": "python",
      "base_model_id": "ORG/MODEL-HF-COMPATIBLE",
      "rank": 8,
      "examples": [
        {"instruction":"Explica una función","input":"Sumar dos números","output":"def sumar(a, b): return a + b"},
        {"instruction":"Explica una lista","input":"Crear lista","output":"numeros = [1, 2, 3]"},
        {"instruction":"Explica un bucle","input":"Recorrer lista","output":"for x in elementos: print(x)"},
        {"instruction":"Explica una condición","input":"Comprobar x","output":"if x > 0: print('positivo')"}
      ]
    }

Crea también un Dataset llamado agente-brain-state. Inicialmente puede estar vacío. Después de cada sesión publica el contenido de /kaggle/working/agente-brain-state como nueva versión. En la próxima sesión añade la última versión como input. Los inputs de Kaggle son de solo lectura; el script copia el estado a working antes de modificarlo.

### 2. Ejecutar el notebook

1. Crea un Notebook, activa GPU y añade agente-brain-inbox y agente-brain-state como inputs.
2. Instala dependencias desde el repositorio:

    !pip install -r /kaggle/input/<dataset-del-codigo>/trainer/requirements.txt

3. Ejecuta:

    !python /kaggle/input/<dataset-del-codigo>/trainer/server.py --kaggle-batch --input-dir /kaggle/input/agente-brain-inbox --state-dir /kaggle/input/agente-brain-state --output-dir /kaggle/working/agente-brain-state

Si aún no existe el Dataset de estado, omite --state-dir o usa una ruta inexistente. También puedes clonar el repositorio en el notebook y ejecutar trainer/server.py desde el checkout.

4. Revisa /kaggle/working/agente-brain-state/results/. Los trabajos aceptados incluyen adapter.zip y merged.gguf bajo trainer-data/<brain>/<base>/<topic>/runs/<job>/.
5. Publica la carpeta de salida como nueva versión del Dataset agente-brain-state.
6. Descarga el GGUF aceptado e impórtalo en Agente-. Conserva el Dataset para que el siguiente lote pueda continuar desde el adaptador anterior.

No mantengas el notebook despierto artificialmente ni lo uses como servidor web persistente. La GPU gratuita está sujeta a disponibilidad, cuotas y duración del runtime.

## API continua

Para un servidor Linux con GPU NVIDIA compatible:

    python -m venv .venv
    source .venv/bin/activate
    pip install -r requirements.txt
    export TRAINER_API_TOKEN='un-token-largo-y-aleatorio'
    export PUBLIC_BASE_URL='https://tu-dominio'
    export BRAIN_TRAINER_DATA='/srv/agente-brain'
    uvicorn server:app --host 0.0.0.0 --port 8080

Publica únicamente detrás de HTTPS. No incluyas el token en el repositorio.

Endpoints:
- GET /health
- POST /v1/train (Bearer token)
- GET /v1/jobs/{job_id} (Bearer token)
- GET /v1/files/{job_id}/adapter.zip (Bearer token)
- GET /v1/files/{job_id}/merged.gguf (Bearer token)

El estado de los trabajos se persiste en disco local. Para varios procesos se necesitará una base de datos/cola compartida y almacenamiento de objetos.

## Integración Android y límites

El modo API usa URL HTTPS, ID del modelo Hugging Face y token. El modo Kaggle por lotes no se conecta directamente con la URL configurada en Android: requiere exportar los jobs, ejecutar el notebook, versionar el Dataset de estado e importar los artefactos. Para automatizarlo desde Android haría falta un servicio externo siempre disponible o sincronización adicional.

Los ejemplos salen del teléfono cuando se envían a un entorno remoto. Revisa datos personales/confidenciales antes de subirlos. Los adaptadores y GGUF pueden contener información derivada de esos ejemplos.

Este cambio no ha sido ejecutado en una GPU Kaggle real. Hay que validar las versiones Unsloth/TRL/Transformers, la arquitectura del modelo, la memoria GPU y la exportación GGUF en la primera ejecución.

## Almacenamiento local en Android

Los modelos GGUF descargados/importados y los adaptadores LoRA se guardan en el directorio externo específico de la aplicación cuando Android lo ofrece: `Android/data/<paquete>/files/Documents/Agente/`. No requiere permiso general de almacenamiento. Si Android no proporciona ese volumen, la aplicación usa almacenamiento interno. Los modelos internos antiguos siguen apareciendo en la lista para permitir migrarlos/seguir usándolos. El directorio específico de la app puede quedar inaccesible desde algunos gestores de archivos y Android lo elimina al desinstalar la aplicación; exporta una copia antes de desinstalar.

Esto permite ejecutar inferencia con GGUF sin conexión y conservar los artefactos sin depender de Hugging Face, Kaggle ni un servidor una vez descargados. El entrenamiento LoRA en el teléfono no está implementado: llama.cpp se usa aquí para inferencia, no para ajustar pesos. El entrenamiento de este backend sigue necesitando una GPU externa (Kaggle u otra) o una futura implementación de entrenamiento móvil compatible con el hardware.
