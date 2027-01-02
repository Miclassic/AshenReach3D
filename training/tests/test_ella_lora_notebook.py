import json
import unittest
from pathlib import Path


class EllaLoRANotebookDependencyTests(unittest.TestCase):
    def test_training_notebook_removes_conflicting_gradio_stack_before_install(self):
        path = Path(__file__).resolve().parents[1] / "ella_ai_t4_colab.ipynb"
        notebook = json.loads(path.read_text(encoding="utf-8"))
        install_cells = [
            "".join(cell.get("source", []))
            for cell in notebook.get("cells", [])
            if cell.get("cell_type") == "code" and cell.get("metadata", {}).get("id") == "install"
        ]
        self.assertEqual(len(install_cells), 1)
        source = install_cells[0]
        uninstall = source.index("'gradio', 'gradio-client'")
        install = source.index("'diffusers==0.32.2'")
        pip_check = source.index("'check']")
        self.assertLess(uninstall, install)
        self.assertLess(install, pip_check)
        self.assertIn("'transformers==4.48.3'", source)
        self.assertIn("'huggingface_hub==0.36.2'", source)
        self.assertIn("'accelerate==1.3.0'", source)
        self.assertIn("'peft==0.14.0'", source)
        self.assertIn("'datasets==3.2.0'", source)
        self.assertIn("'bitsandbytes==0.45.1'", source)

    def test_training_notebook_keeps_real_training_and_resume_path(self):
        path = Path(__file__).resolve().parents[1] / "ella_ai_t4_colab.ipynb"
        notebook = json.loads(path.read_text(encoding="utf-8"))
        cells = {
            cell.get("metadata", {}).get("id"): "".join(cell.get("source", []))
            for cell in notebook.get("cells", [])
        }
        self.assertIn("train_text_to_image_lora.py", cells["train"])
        self.assertIn("--resume_from_checkpoint=latest", cells["train"])\n        self.assertIn("Reusing existing Diffusers v0.32.2 checkout.", cells["install"])\n        self.assertIn("preflight_ella_lora.py", cells["preflight"])\n        self.assertIn("--training-script", cells["preflight"])\n\n    def test_install_cell_is_valid_python_without_literal_escape_artifacts(self):\n        path = Path(__file__).resolve().parents[1] / "ella_ai_t4_colab.ipynb"\n        notebook = json.loads(path.read_text(encoding="utf-8"))\n        install = next(cell for cell in notebook["cells"] if cell.get("metadata", {}).get("id") == "install")\n        source = "".join(install["source"])\n        self.assertNotIn("\\\\\\\\n", source)\n        compile(source, str(path), "exec")
        self.assertIn("ella_model_manifest.json", cells["manifest"])


if __name__ == "__main__":
    unittest.main()
