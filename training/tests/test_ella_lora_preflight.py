import importlib.util
import tempfile
import unittest
from pathlib import Path


MODULE_PATH = Path(__file__).resolve().parents[1] / "preflight_ella_lora.py"
SPEC = importlib.util.spec_from_file_location("preflight_ella_lora", MODULE_PATH)
PREFLIGHT = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(PREFLIGHT)


class EllaLoRAPreflightTests(unittest.TestCase):
    def test_training_cli_contract_matches_expected_flags_and_save_paths(self):
        with tempfile.TemporaryDirectory() as directory:
            script = Path(directory) / "train.py"
            source = "print(" + repr(" ".join(sorted(PREFLIGHT.REQUIRED_FLAGS))) + ")" + chr(10)
            source += chr(10).join("# " + marker for marker in PREFLIGHT.REQUIRED_SOURCE_MARKERS)
            script.write_text(source, encoding="utf-8")
            self.assertEqual(PREFLIGHT.check_training_cli(script), [])

    def test_missing_training_script_fails_closed(self):
        missing = Path(tempfile.gettempdir()) / "ella_missing_training_script.py"
        self.assertTrue(PREFLIGHT.check_training_cli(missing))

    def test_expected_dependency_versions_are_pinned(self):
        self.assertEqual(PREFLIGHT.EXPECTED["diffusers"], "0.32.2")
        self.assertEqual(PREFLIGHT.EXPECTED["transformers"], "4.48.3")
        self.assertEqual(PREFLIGHT.EXPECTED["huggingface-hub"], "0.36.2")
        self.assertEqual(PREFLIGHT.EXPECTED["bitsandbytes"], "0.45.1")


if __name__ == "__main__":
    unittest.main()
