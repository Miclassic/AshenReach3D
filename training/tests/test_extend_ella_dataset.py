import json
import tempfile
import unittest
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from extend_ella_dataset import validate_existing


class ExtendDatasetSafetyTests(unittest.TestCase):
    def _fixture(self, root, rights_name):
        images = root / "images"
        images.mkdir()
        name = "001_prop_test.png"
        (images / name).write_bytes(b"png")
        (images / "001_prop_test.txt").write_text("caption", encoding="utf-8")
        (root / "generation_manifest.json").write_text(
            json.dumps({"candidate_count": 1, "model": "test/model"}), encoding="utf-8"
        )
        (root / "rights_manifest.jsonl").write_text(
            json.dumps({"file_name": rights_name}) + "\n", encoding="utf-8"
        )

    def test_rejects_mismatched_rights_file_set(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._fixture(root, "wrong.png")
            with self.assertRaisesRegex(ValueError, "Rights manifest does not match"):
                validate_existing(root)

    def test_accepts_matching_files_and_caption(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._fixture(root, "001_prop_test.png")
            manifest, images, rights = validate_existing(root)
            self.assertEqual(manifest["candidate_count"], 1)
            self.assertEqual([p.name for p in images], ["001_prop_test.png"])
            self.assertEqual(rights[0]["file_name"], "001_prop_test.png")


if __name__ == "__main__":
    unittest.main()
