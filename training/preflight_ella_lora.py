#!/usr/bin/env python3
"""CPU-only preflight for the pinned Ella Painter LoRA training stack."""
from __future__ import annotations

import argparse
import importlib
import importlib.metadata
import subprocess
import sys
from pathlib import Path

EXPECTED = {
    "diffusers": "0.32.2",
    "transformers": "4.48.3",
    "huggingface-hub": "0.36.2",
    "accelerate": "1.3.0",
    "peft": "0.14.0",
    "datasets": "3.2.0",
    "bitsandbytes": "0.45.1",
}
REQUIRED_SOURCE_MARKERS = (
    "accelerator.save_state(save_path)",
    "accelerator.load_state(os.path.join(args.output_dir, path))",
    "StableDiffusionPipeline.save_lora_weights(",
)
REQUIRED_FLAGS = {
    "--pretrained_model_name_or_path",
    "--train_data_dir",
    "--image_column",
    "--caption_column",
    "--resolution",
    "--train_batch_size",
    "--gradient_accumulation_steps",
    "--gradient_checkpointing",
    "--use_8bit_adam",
    "--rank",
    "--learning_rate",
    "--lr_scheduler",
    "--lr_warmup_steps",
    "--center_crop",
    "--checkpoints_total_limit",
    "--seed",
    "--output_dir",
    "--max_train_steps",
    "--checkpointing_steps",
    "--resume_from_checkpoint",
    "--validation_prompt",
    "--num_validation_images",
    "--validation_epochs",
    "--report_to",
}


def check_versions() -> list[str]:
    errors = []
    for package, expected in EXPECTED.items():
        try:
            actual = importlib.metadata.version(package)
        except importlib.metadata.PackageNotFoundError:
            errors.append(f"{package}: not installed (expected {expected})")
            continue
        if actual != expected:
            errors.append(f"{package}: found {actual}, expected {expected}")
    return errors


def check_imports() -> list[str]:
    errors = []
    modules = ("torch", "diffusers", "transformers", "accelerate", "peft", "datasets", "bitsandbytes", "tensorboard")
    for module in modules:
        try:
            importlib.import_module(module)
        except Exception as exc:  # report native/CUDA loader failures before training
            errors.append(f"import {module} failed: {type(exc).__name__}: {exc}")
    try:
        from accelerate.utils import LoggerType
        LoggerType("tensorboard")
        import torch.utils.tensorboard  # noqa: F401
    except Exception as exc:
        errors.append(f"TensorBoard tracker unavailable: {type(exc).__name__}: {exc}")
    return errors


def check_training_cli(training_script: Path) -> list[str]:
    if not training_script.is_file():
        return [f"training script not found: {training_script}"]
    try:
        result = subprocess.run(
            [sys.executable, str(training_script), "--help"],
            check=False, capture_output=True, text=True, timeout=180,
        )
    except Exception as exc:
        return [f"training script --help could not run: {type(exc).__name__}: {exc}"]
    if result.returncode != 0:
        return [f"training script --help exited {result.returncode}: {(result.stderr or result.stdout)[-4000:]}"]
    help_text = result.stdout
    missing = sorted(flag for flag in REQUIRED_FLAGS if flag not in help_text)
    errors = [f"training script is missing expected CLI flags: {', '.join(missing)}"] if missing else []
    source = training_script.read_text(encoding="utf-8")
    missing_source = [marker for marker in REQUIRED_SOURCE_MARKERS if marker not in source]
    if missing_source:
        errors.append("training script checkpoint/LoRA save contract changed: " + ", ".join(missing_source))
    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--training-script", type=Path, required=True)
    args = parser.parse_args()

    errors = check_versions() + check_imports() + check_training_cli(args.training_script)
    try:
        import torch
        print(f"Python: {sys.version.split()[0]}")
        print(f"PyTorch: {torch.__version__}")
        print(f"CUDA available: {torch.cuda.is_available()}")
        if torch.cuda.is_available():
            print(f"GPU: {torch.cuda.get_device_name(0)}")
    except Exception as exc:
        errors.append(f"PyTorch runtime check failed: {type(exc).__name__}: {exc}")

    if errors:
        print("PREFLIGHT FAILED")
        for error in errors:
            print(f"- {error}")
        return 1
    print("PREFLIGHT PASSED: pinned imports and training CLI are usable; no model was downloaded and no training was started.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
