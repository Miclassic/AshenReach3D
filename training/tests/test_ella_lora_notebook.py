import importlib.util
import json
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
MODULE_PATH = ROOT / "preflight_ella_lora.py"
SPEC = importlib.util.spec_from_file_location("preflight_ella_lora", MODULE_PATH)
PREFLIGHT = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(PREFLIGHT)


class EllaLoRANotebookDependencyTests(unittest.TestCase):
    def setUp(self):
        self.path = ROOT / "ella_ai_t4_colab.ipynb"
        self.notebook = json.loads(self.path.read_text(encoding="utf-8"))
        self.cells = {cell.get("metadata", {}).get("id"): "".join(cell.get("source", [])) for cell in self.notebook.get("cells", [])}

    def test_training_notebook_dependency_install_is_ordered_and_pinned(self):
        source = self.cells["install"]
        uninstall = source.index("'gradio', 'gradio-client'")
        install = source.index("'diffusers==0.32.2'")
        pip_check = source.index("'check']")
        self.assertLess(uninstall, install)
        self.assertLess(install, pip_check)
        self.assertIn("capture_output=True", source)
        self.assertIn("pip check diagnostics", source)
        self.assertIn("pip_check.stdout", source)
        self.assertIn("pip_check.stderr", source)
        # Colab preinstalls these optional packages with constraints incompatible
        # with the pinned training stack; Drive mount does not require gcsfs.
        for package in ("gradio", "gradio-client", "hf-gradio", "gcsfs", "bigframes"):
            self.assertIn("'" + package + "'", source)
        self.assertIn("'jedi'", source)
        for requirement in ("transformers==4.48.3", "huggingface_hub==0.36.2", "accelerate==1.3.0", "peft==0.14.0", "datasets==3.2.0", "bitsandbytes==0.45.1", "tensorboard", "jedi"):
            self.assertIn(requirement, source)

    def test_install_cell_is_valid_python_and_clone_is_idempotent(self):
        source = self.cells["install"]
        compile(source, str(self.path), "exec")
        self.assertIn("Reusing existing Diffusers v0.32.2 checkout.", source)

    def test_preflight_runs_before_drive_mount_and_training(self):
        ids = [cell.get("metadata", {}).get("id") for cell in self.notebook["cells"]]
        self.assertLess(ids.index("preflight"), ids.index("drive"))
        self.assertLess(ids.index("preflight"), ids.index("train"))
        self.assertIn("preflight_ella_lora.py", self.cells["preflight"])
        self.assertIn("--training-script", self.cells["preflight"])
        self.assertIn("if not torch.cuda.is_available()", self.cells["train"])
        self.assertIn("CPU preflight можно выполнить", self.cells["gpu"])

    def test_every_diffusers_training_flag_is_checked_by_preflight(self):
        flags = set(re.findall(r"'(--[a-zA-Z0-9_]+)(?:=|')", self.cells["train"]))
        flags.discard("--mixed_precision")
        self.assertTrue(flags)
        self.assertEqual(flags - PREFLIGHT.REQUIRED_FLAGS, set())

    def test_dataset_fingerprint_guards_checkpoint_resume(self):
        ids = [cell.get("metadata", {}).get("id") for cell in self.notebook["cells"]]
        self.assertLess(ids.index("run_config"), ids.index("train"))
        source = self.cells["run_config"]
        compile(source, str(self.path), "exec")
        self.assertIn("dataset_sha256", source)
        self.assertIn("saved_config != RUN_CONFIG", source)
        for key in ("center_crop", "gradient_checkpointing", "use_8bit_adam", "lr_scheduler", "checkpoints_total_limit", "report_to", "validation_prompt", "validation_epochs"):
            self.assertIn(f"'{key}'", source)
            self.assertIn(f"RUN_CONFIG['{key}']", self.cells["train"])
        self.assertIn("Найдены checkpoint без training_config.json", source)
        self.assertIn("INVALID_CHECKPOINTS", source)
        self.assertIn("if CHECKPOINTS:", self.cells["train"])

    def test_training_path_keeps_resume_and_manifest(self):
        self.assertIn("train_text_to_image_lora.py", self.cells["train"])
        self.assertIn("--resume_from_checkpoint=latest", self.cells["train"])
        self.assertIn("'report_to': 'tensorboard'", self.cells["run_config"])
        self.assertIn("'--report_to='+RUN_CONFIG['report_to']", self.cells["train"])
        ids = [cell.get("metadata", {}).get("id") for cell in self.notebook["cells"]]
        self.assertLess(ids.index("manifest"), ids.index("infer"))
        self.assertIn("ella_model_manifest.json", self.cells["manifest"])
        self.assertIn("'training_config':RUN_CONFIG", self.cells["manifest"])
        self.assertIn("'training_config_sha256'", self.cells["manifest"])


if __name__ == "__main__":
    unittest.main()
