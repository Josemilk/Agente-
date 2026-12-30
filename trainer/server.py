"""Agente- LoRA trainer with persistent jobs and Kaggle batch mode.

Kaggle is an ephemeral notebook runtime, not a permanent API host. In batch mode,
requests are read from an input directory and artifacts/state are written to an
output directory that must be versioned as a Kaggle Dataset by the owner.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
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
LOCK = threading.RLock()
STATE_FILE = ROOT / "jobs.json"
EVAL_TOLERANCE = float(os.environ.get("LORA_EVAL_TOLERANCE", "0.03"))
REPLAY_LIMIT = int(os.environ.get("LORA_REPLAY_LIMIT", "1200"))

app = FastAPI(title="Agente Personal Brain LoRA Trainer", version="2.0.0")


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


def safe_name(value: str) -> str:
    return re.sub(r"[^a-zA-Z0-9_.-]+", "_", value).strip("._")[:80] or "default"


def persist_jobs() -> None:
    tmp = STATE_FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(JOBS, ensure_ascii=False, indent=2), encoding="utf-8")
    tmp.replace(STATE_FILE)


def load_jobs() -> None:
    if STATE_FILE.is_file():
        try:
            data = json.loads(STATE_FILE.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                JOBS.update(data)
        except (OSError, ValueError):
            pass


load_jobs()


def require_token(authorization: str | None = Header(default=None)) -> None:
    if not API_TOKEN:
        raise HTTPException(503, "El servidor no tiene TRAINER_API_TOKEN configurado.")
    if authorization != "Bearer " + API_TOKEN:
        raise HTTPException(401, "Token de entrenador inválido.")


@app.get("/health")
def health():
    return {"ok": True, "service": "agente-personal-brain-lora", "mode": "api"}


@app.post("/v1/train", status_code=202, dependencies=[Depends(require_token)])
def start_training(payload: TrainRequest, background: BackgroundTasks):
    with LOCK:
        existing = JOBS.get(payload.job_id)
        if existing and existing.get("status") in {"queued", "running", "completed"}:
            return {"job_id": payload.job_id, "status": existing["status"]}
        JOBS[payload.job_id] = {
            "job_id": payload.job_id, "brain_id": payload.brain_id,
            "topic": payload.topic, "base_model_id": payload.base_model_id,
            "status": "queued", "error": None,
        }
        persist_jobs()
    background.add_task(run_training, payload)
    return {"job_id": payload.job_id, "status": "queued"}


@app.get("/v1/jobs/{job_id}", dependencies=[Depends(require_token)])
def get_job(job_id: str):
    with LOCK:
        result = JOBS.get(job_id)
        if not result:
            raise HTTPException(404, "Trabajo no encontrado.")
        result = dict(result)
    if result.get("status") == "completed":
        result["adapter_url"] = f"{PUBLIC_BASE_URL}/v1/files/{job_id}/adapter.zip"
        result["merged_gguf_url"] = f"{PUBLIC_BASE_URL}/v1/files/{job_id}/merged.gguf"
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


def format_row(item: dict[str, str], eos: str) -> str:
    return ("### Instrucción\n" + item["instruction"] + "\n### Entrada\n" +
            item["input"] + "\n### Respuesta esperada\n" + item["output"] + eos)


def run_training(payload: TrainRequest) -> None:
    job_id = payload.job_id
    model_scope = hashlib.sha256(payload.base_model_id.encode()).hexdigest()[:16]
    topic_scope = safe_name(payload.topic.lower())
    brain_model_dir = ROOT / safe_name(payload.brain_id) / model_scope / topic_scope
    output_dir = brain_model_dir / "runs" / safe_name(job_id)
    adapter_dir = output_dir / "adapter"
    output_dir.mkdir(parents=True, exist_ok=True)
    adapter_dir.mkdir(parents=True, exist_ok=True)

    with LOCK:
        JOBS[job_id].update({"status": "running", "topic_scope": topic_scope})
        persist_jobs()

    try:
        from datasets import Dataset
        from peft import PeftModel
        from trl import SFTConfig, SFTTrainer
        from unsloth import FastLanguageModel

        max_seq_length = 2048
        model, tokenizer = FastLanguageModel.from_pretrained(
            model_name=payload.base_model_id, max_seq_length=max_seq_length,
            dtype=None, load_in_4bit=True,
        )
        latest_adapter = brain_model_dir / "latest-adapter"
        has_previous = (latest_adapter / "adapter_config.json").is_file()
        if has_previous:
            model = PeftModel.from_pretrained(model, str(latest_adapter), is_trainable=True)
            FastLanguageModel.for_training(model)
        else:
            model = FastLanguageModel.get_peft_model(
                model, r=payload.rank,
                target_modules=["q_proj", "k_proj", "v_proj", "o_proj",
                                "gate_proj", "up_proj", "down_proj"],
                lora_alpha=payload.rank * 2, lora_dropout=0.05, bias="none",
                use_gradient_checkpointing="unsloth", random_state=3407,
            )

        # Replay only training examples. Keep a separate frozen holdout that is
        # never added to the optimizer dataset on later incremental runs.
        history_file = brain_model_dir / "replay.jsonl"
        validation_file = brain_model_dir / "validation.jsonl"

        def read_jsonl(path: Path) -> list[dict[str, str]]:
            rows: list[dict[str, str]] = []
            if path.is_file():
                for line in path.read_text(encoding="utf-8").splitlines():
                    try:
                        row = json.loads(line)
                        if all(k in row for k in ("instruction", "input", "output")):
                            rows.append(row)
                    except ValueError:
                        continue
            return rows

        historical = read_jsonl(history_file)
        eval_rows = read_jsonl(validation_file)
        current = [item.model_dump() for item in payload.examples]
        known = {json.dumps(x, sort_keys=True, ensure_ascii=False)
                 for x in historical + eval_rows}
        fresh = [x for x in current
                 if json.dumps(x, sort_keys=True, ensure_ascii=False) not in known]

        if not eval_rows:
            # Establish the validation set once; subsequent jobs never rotate it.
            seed_rows = historical + fresh
            eval_count = max(1, min(len(seed_rows) // 5, 100))
            historical = seed_rows[:-eval_count]
            eval_rows = seed_rows[-eval_count:]
        else:
            historical = historical + fresh

        train_rows = historical[-REPLAY_LIMIT:]
        if len(train_rows) < 2 or not eval_rows:
            raise RuntimeError("No hay suficientes ejemplos para entrenamiento y validación.")
        # Persist the holdout even when this candidate is rejected, so later runs
        # are evaluated against exactly the same examples.
        validation_file.parent.mkdir(parents=True, exist_ok=True)
        validation_file.write_text("".join(json.dumps(x, ensure_ascii=False) + "\\n"
                                           for x in eval_rows), encoding="utf-8")

        eos = tokenizer.eos_token or ""
        train_ds = Dataset.from_list([{"text": format_row(x, eos)} for x in train_rows])
        eval_ds = Dataset.from_list([{"text": format_row(x, eos)} for x in eval_rows])
        args = SFTConfig(
            output_dir=str(output_dir / "checkpoints"),
            dataset_text_field="text", max_seq_length=max_seq_length,
            per_device_train_batch_size=1, gradient_accumulation_steps=4,
            learning_rate=1e-4, num_train_epochs=2, logging_steps=5,
            save_strategy="no", report_to="none", optim="adamw_8bit",
            seed=3407, eval_strategy="epoch",
        )
        trainer = SFTTrainer(model=model, tokenizer=tokenizer,
                             train_dataset=train_ds, eval_dataset=eval_ds, args=args)
        before = trainer.evaluate()
        before_loss = float(before["eval_loss"])
        trainer.train()
        after = trainer.evaluate()
        after_loss = float(after["eval_loss"])
        accepted = after_loss <= before_loss * (1.0 + EVAL_TOLERANCE)

        metrics = {
            "eval_loss_before": before_loss, "eval_loss_after": after_loss,
            "tolerance": EVAL_TOLERANCE, "accepted": accepted,
            "train_examples": len(train_rows), "validation_examples": len(eval_rows),
            "replay_examples": len(historical), "new_examples": len(fresh),
        }
        (output_dir / "metrics.json").write_text(
            json.dumps(metrics, indent=2), encoding="utf-8")

        if not accepted:
            with LOCK:
                JOBS[job_id].update({"status": "rejected", "metrics": metrics,
                                     "error": "El loss de validación empeoró; se conserva el adaptador anterior."})
                persist_jobs()
            return

        model.save_pretrained(str(adapter_dir))
        tokenizer.save_pretrained(str(adapter_dir))
        # Export GGUF before promotion: a failed export must not replace the known-good adapter.
        gguf_dir = output_dir / "gguf"
        gguf_dir.mkdir(exist_ok=True)
        model.save_pretrained_gguf(str(gguf_dir), tokenizer, quantization_method="q4_k_m")
        gguf_files = list(gguf_dir.rglob("*.gguf"))
        if not gguf_files:
            raise RuntimeError("No se generó el GGUF combinado.")
        shutil.copy2(gguf_files[0], output_dir / "merged.gguf")
        with zipfile.ZipFile(output_dir / "adapter.zip", "w", zipfile.ZIP_DEFLATED) as archive:
            for file in adapter_dir.rglob("*"):
                if file.is_file():
                    archive.write(file, file.relative_to(adapter_dir))

        # Atomic promotion and replay history update, only after successful validation/export.
        latest_tmp = brain_model_dir / "latest-adapter.tmp"
        if latest_tmp.exists():
            shutil.rmtree(latest_tmp)
        shutil.copytree(adapter_dir, latest_tmp)
        latest = brain_model_dir / "latest-adapter"
        old = brain_model_dir / "latest-adapter.previous"
        if old.exists():
            shutil.rmtree(old)
        if latest.exists():
            latest.rename(old)
        latest_tmp.rename(latest)
        if old.exists():
            shutil.rmtree(old)
        history_file.parent.mkdir(parents=True, exist_ok=True)
        history_file.write_text("".join(json.dumps(x, ensure_ascii=False) + "\n"
                                        for x in combined), encoding="utf-8")
        with LOCK:
            JOBS[job_id].update({"status": "completed", "artifact_dir": str(output_dir),
                                 "metrics": metrics, "error": None})
            persist_jobs()
    except Exception as exc:
        with LOCK:
            JOBS[job_id].update({"status": "failed", "error": str(exc)[:2000]})
            persist_jobs()


def kaggle_batch(input_dir: Path, output_dir: Path, state_dir: Path | None) -> int:
    """Run queued JSON requests offline; output_dir is the versioned state/artifact bundle."""
    output_dir.mkdir(parents=True, exist_ok=True)
    if state_dir and state_dir.exists() and state_dir.resolve() != output_dir.resolve():
        shutil.copytree(state_dir, output_dir, dirs_exist_ok=True)
    global ROOT, STATE_FILE
    JOBS.clear()
    ROOT = output_dir / "trainer-data"
    ROOT.mkdir(parents=True, exist_ok=True)
    STATE_FILE = ROOT / "jobs.json"
    load_jobs()
    inbox = input_dir / "jobs"
    results = output_dir / "results"
    results.mkdir(parents=True, exist_ok=True)
    if not inbox.exists():
        print(f"No existe carpeta de entrada: {inbox}")
        return 0
    count = 0
    for request_file in sorted(inbox.glob("*.json")):
        try:
            payload = TrainRequest.model_validate_json(request_file.read_text(encoding="utf-8"))
            with LOCK:
                if JOBS.get(payload.job_id, {}).get("status") == "completed":
                    continue
                JOBS[payload.job_id] = {"job_id": payload.job_id, "status": "queued"}
                persist_jobs()
            run_training(payload)
            result = dict(JOBS[payload.job_id])
            if result.get("status") == "completed":
                result["artifact_dir"] = str(Path(result["artifact_dir"]).relative_to(output_dir))
            (results / f"{safe_name(payload.job_id)}.json").write_text(
                json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
            count += 1
        except Exception as exc:
            (results / f"{request_file.stem}.error.txt").write_text(str(exc), encoding="utf-8")
    print(f"Procesados: {count}. Bundle persistente: {output_dir}")
    return 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--kaggle-batch", action="store_true")
    parser.add_argument("--input-dir", default="/kaggle/input/agente-brain-inbox")
    parser.add_argument("--output-dir", default="/kaggle/working/agente-brain-state")
    parser.add_argument("--state-dir", default="/kaggle/input/agente-brain-state")
    args = parser.parse_args()
    if args.kaggle_batch:
        state = Path(args.state_dir)
        kaggle_batch(Path(args.input_dir), Path(args.output_dir),
                     state if state.exists() else None)
    else:
        import uvicorn
        uvicorn.run("server:app", host="0.0.0.0",
                    port=int(os.environ.get("PORT", "8080")))
