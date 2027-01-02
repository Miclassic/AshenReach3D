import json
import unittest
from pathlib import Path


class EllaLoRANotebookDependencyTests(unittest.TestCase):
    def setUp(self):
        self.path = Path(__file__).resolve().parents[1] / "ella_ai_t4_colab.ipynb"
        self.notebook = json.loads(self.path.read_text(encoding="utf-8"))
        self.cells = {
            cell.get("metadata", {}).get("id"): "".join(cell.get("source", []))
            for cell in self.notebook.get("cells", [])
        }

    def test_training_notebook_dependency_install_is_ordered_and_pinned(self):
        source = self.cells["install"]
        uninstall = source.index("'gradio', 'gradio-client'")
        install = source.index("'diffusers==0.32.2'")
        pip_check = source.index("'check']")
        self.assertLess(uninstall, install)
        self.assertLess(install, pip_check)
        for requirement in ("transformers==4.48.3", "huggingface_hub==0.36.2", "accelerate==1.3.0", "peft==0.14.0", "datasets==3.2.0", "bitsandbytes==0.45.1"):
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

    def test_training_path_keeps_resume_and_manifest(self):
        self.assertIn("train_text_to_image_lora.py", self.cells["train"])
        self.assertIn("--resume_from_checkpoint=latest", self.cells["train"])
        self.assertIn("ella_model_manifest.json", self.cells["manifest"])


if __name__ == "__main__":
    unittest.main()
