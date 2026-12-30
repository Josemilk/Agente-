import hashlib
import os
import shutil
import threading
import zipfile
from pathlib import Path
from typing import Any

from fastapi import BackgroundTasks, Depends, FastAPI, Header, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

ROOT = Path(os.environ.get("BRAIN_TRAINER_DATA", "./trainer-data")).resolve()
ROOT.mkdir(parents=True, exist_ok=True)
PUBLIC_BASE_URL = os.environ.get("PUBLIC_BASE_URL", "").rstrip("/")
API_TOKEN = os.environ.get("TRAINER_API_TOKEN", "")
JOBS: dict[str, dict[str, Any]] = {}
LOCK = threading.Lock()

app = FastAPI(title="Agente Personal Brain LoRA Trainer", version="1.0.0")


class Example(BaseModel):
    instruction: str = Field(min_length=1, max_length=4000)
    input: str = Field(min_length=1, max_length=8000)
    output: str = Field(min_length=1, max_length=8000)


class TrainRequest(BaseModel):
    job_id: str = Field(min_length=1, max_length=80)
    brain_id: str = Field(min_length=1, max_length=80)
    topic: str = Field(min_length=1, max_length=180)
    base_model_id: str = Field(min_length=3, max_length=200)
    rank: int = Field(default=8, ge=4, le=32)
    examples: list[Example] = Field(min_length=4, max_length=500)


def require_token(authorization: str | None = Header(default=None)) -> None:
    if not API_TOKEN:
        raise HTTPException(503, "El servidor no tiene TRAINER_API_TOKEN configurado.")
    if authorization != "Bearer " + API_TOKEN:
        raise HTTPException(401, "Token de entrenador inválido.")


@app.get("/health")
def health():
    return {"ok": True, "service": "agente-personal-brain-lora"}


@app.post("/v1/train", status_code=202, dependencies=[Depends(require_token)])
def start_training(payload: TrainRequest, background: BackgroundTasks):
    key = payload.job_id
    with LOCK:
        if key in JOBS and JOBS[key].get("status") in {"queued", "running"}:
            return {"job_id": key, "status": JOBS[key]["status"]}
        JOBS[key] = {
            "job_id": key,
            "brain_id": payload.brain_id,
            "topic": payload.topic,
            "base_model_id": payload.base_model_id,
            "rank": payload.rank,
            "status": "queued",
            "error": None,
        }
    background.add_task(run_training, payload)
    return {"job_id": key, "status": "queued"}


@app.get("/v1/jobs/{job_id}", dependencies=[Depends(require_token)])
def get_job(job_id: str):
    with LOCK:
        job = JOBS.get(job_id)
        if not job:
            raise HTTPException(404, "Trabajo no encontrado en este proceso.")
        result = dict(job)
    if result.get("status") == "completed":
        prefix = PUBLIC_BASE_URL
        result["adapter_url"] = f"{prefix}/v1/files/{job_id}/adapter.zip"
        result["merged_gguf_url"] = f"{prefix}/v1/files/{job_id}/merged.gguf"
    return result


@app.get("/v1/files/{job_id}/{artifact}", dependencies=[Depends(require_token)])
def get_artifact(job_id: str, artifact: str):
    if artifact not in {"adapter.zip", "merged.gguf"}:
        raise HTTPException(404, "Artefacto no permitido.")
    with LOCK:
        job = JOBS.get(job_id)
        if not job or job.get("status") != "completed":
            raise HTTPException(404, "Artefacto aún no disponible.")
        path = Path(job["artifact_dir"]) / artifact
    if not path.is_file():
        raise HTTPException(404, "Archivo no encontrado.")
    return FileResponse(path, media_type="application/octet-stream", filename=artifact)


def run_training(payload: TrainRequest) -> None:
    job_id = payload.job_id
    model_scope = hashlib.sha256(payload.base_model_id.encode("utf-8")).hexdigest()[:16]
    brain_model_dir = ROOT / payload.brain_id / model_scope
    output_dir = brain_model_dir / job_id
    adapter_dir = output_dir / "adapter"
    gguf_dir = output_dir / "gguf"
    output_dir.mkdir(parents=True, exist_ok=True)
    adapter_dir.mkdir(parents=True, exist_ok=True)
    gguf_dir.mkdir(parents=True, exist_ok=True)

    with LOCK:
        JOBS[job_id]["status"] = "running"

    try:
        from unsloth import FastLanguageModel
        from datasets import Dataset
        from peft import PeftModel
        from trl import SFTTrainer, SFTConfig

        max_seq_length = 2048
        model, tokenizer = FastLanguageModel.from_pretrained(
            model_name=payload.base_model_id,
            max_seq_length=max_seq_length,
            dtype=None,
            load_in_4bit=True,
        )

        # Continue the user's previous adapter when it exists; otherwise start a clean adapter.
        latest_adapter = brain_model_dir / "latest-adapter"
        if (latest_adapter / "adapter_config.json").is_file():
            model = PeftModel.from_pretrained(model, str(latest_adapter), is_trainable=True)
            FastLanguageModel.for_training(model)
        else:
            model = FastLanguageModel.get_peft_model(
                model,
                r=payload.rank,
                target_modules=["q_proj", "k_proj", "v_proj", "o_proj", "gate_proj", "up_proj", "down_proj"],
                lora_alpha=payload.rank * 2,
                lora_dropout=0.05,
                bias="none",
                use_gradient_checkpointing="unsloth",
                random_state=3407,
            )

        rows = []
        for item in payload.examples:
            text = (
                "### Instrucción\n" + item.instruction +
                "\n### Entrada\n" + item.input +
                "\n### Respuesta esperada\n" + item.output +
                (tokenizer.eos_token or "")
            )
            rows.append({"text": text})

        dataset = Dataset.from_list(rows)
        args = SFTConfig(
            output_dir=str(output_dir / "checkpoints"),
            dataset_text_field="text",
            max_seq_length=max_seq_length,
            per_device_train_batch_size=1,
            gradient_accumulation_steps=4,
            learning_rate=2e-4,
            num_train_epochs=2,
            logging_steps=5,
            save_strategy="no",
            report_to="none",
            optim="adamw_8bit",
            seed=3407,
        )
        trainer = SFTTrainer(
            model=model,
            tokenizer=tokenizer,
            train_dataset=dataset,
            args=args,
        )
        trainer.train()

        # Keep the PEFT adapter so the next training request can continue from it.
        model.save_pretrained(str(adapter_dir))
        tokenizer.save_pretrained(str(adapter_dir))
        latest_tmp = brain_model_dir / "latest-adapter.tmp"
        if latest_tmp.exists():
            shutil.rmtree(latest_tmp)
        shutil.copytree(adapter_dir, latest_tmp)
        latest = brain_model_dir / "latest-adapter"
        if latest.exists():
            shutil.rmtree(latest)
        latest_tmp.rename(latest)

        # The Android llama.cpp wrapper currently loads full GGUF models, so export a merged GGUF.
        model.save_pretrained_gguf(str(gguf_dir), tokenizer, quantization_method="q4_k_m")
        gguf_files = list(gguf_dir.rglob("*.gguf"))
        if not gguf_files:
            raise RuntimeError("Unsloth terminó, pero no produjo un archivo GGUF combinado.")
        shutil.copy2(gguf_files[0], output_dir / "merged.gguf")

        with zipfile.ZipFile(output_dir / "adapter.zip", "w", zipfile.ZIP_DEFLATED) as archive:
            for file in adapter_dir.rglob("*"):
                if file.is_file():
                    archive.write(file, file.relative_to(adapter_dir))

        with LOCK:
            JOBS[job_id].update({
                "status": "completed",
                "artifact_dir": str(output_dir),
                "rank": payload.rank,
                "error": None,
            })
    except Exception as exc:
        with LOCK:
            JOBS[job_id].update({"status": "failed", "error": str(exc)[:2000]})


if __name__ == "__main__":
    import uvicorn
    uvicorn.run("server:app", host="0.0.0.0", port=int(os.environ.get("PORT", "8080")))
