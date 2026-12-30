"""Kaggle GPU entrypoint for Agente- progressive LoRA training."""
from __future__ import annotations

import os
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
subprocess.check_call([
    sys.executable, "-m", "pip", "install", "--quiet", "-r", str(HERE / "requirements.txt")
])

# Kaggle attaches the private versioned state Dataset under this mount.
input_root = Path("/kaggle/input/agente-brain-state")
jobs_dir = input_root
state_dir = input_root
output_dir = Path("/kaggle/working/agente-brain-state")

sys.path.insert(0, str(HERE))
from server import kaggle_batch  # noqa: E402

result = kaggle_batch(jobs_dir, output_dir, state_dir)
if result != 0:
    raise SystemExit(result)

# Fail the kernel if no request result was written or every request failed.
results = output_dir / "results"
result_files = list(results.glob("*.json"))
if not result_files:
    errors = list(results.glob("*.error.txt"))
    raise RuntimeError("No se generaron resultados de entrenamiento: " +
                       "; ".join(p.read_text(errors="replace") for p in errors))
print(f"Entrenamiento finalizado. Resultados: {len(result_files)}")
print(f"Artefactos y estado persistente: {output_dir}")
