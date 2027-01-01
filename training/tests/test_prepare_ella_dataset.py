import json
import tempfile
import unittest
from pathlib import Path
from PIL import Image
from training.prepare_ella_dataset import validate_dataset

class PrepareEllaDatasetTests(unittest.TestCase):
    def make_dataset(self, root: Path, count: int = 2) -> Path:
        images = root / "images"
        images.mkdir(parents=True)
        rights = []
        for index in range(count):
            name = f"object_{index:03d}.png"
            Image.new("RGB", (320, 320), (index * 30, 80, 120)).save(images / name)
            (images / f"object_{index:03d}.txt").write_text(
                "A hand-painted mechanical object with aged metal and wood.", encoding="utf-8")
            rights.append({"file_name": name, "source": "created for Ella dataset",
                           "license": "user_owned", "rights_basis": "created_by_user",
                           "rights_verified": True})
        (root / "rights_manifest.jsonl").write_text(
            "".join(json.dumps(row) + "\n" for row in rights), encoding="utf-8")
        return root

    def test_valid_dataset_creates_training_records(self):
        with tempfile.TemporaryDirectory() as temp:
            records = validate_dataset(self.make_dataset(Path(temp)), min_images=2)
            self.assertEqual(len(records), 2)
            self.assertEqual(records[0]["file_name"], "images/object_000.png")
            self.assertTrue(records[0]["text"].startswith("ella_painterly_style, "))

    def test_unverified_rights_are_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            dataset = self.make_dataset(Path(temp), count=1)
            manifest = dataset / "rights_manifest.jsonl"
            row = json.loads(manifest.read_text(encoding="utf-8"))
            row["rights_verified"] = False
            manifest.write_text(json.dumps(row) + "\n", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "rights_verified must be true"):
                validate_dataset(dataset, min_images=1)

    def test_missing_caption_is_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            dataset = self.make_dataset(Path(temp), count=1)
            (dataset / "images" / "object_000.txt").unlink()
            with self.assertRaisesRegex(ValueError, "missing caption"):
                validate_dataset(dataset, min_images=1)

    def test_invalid_rights_basis_is_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            dataset = self.make_dataset(Path(temp), count=1)
            manifest = dataset / "rights_manifest.jsonl"
            row = json.loads(manifest.read_text(encoding="utf-8"))
            row["rights_basis"] = "unknown"
            manifest.write_text(json.dumps(row) + "\n", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "unsupported rights_basis"):
                validate_dataset(dataset, min_images=1)

if __name__ == "__main__":
    unittest.main()
