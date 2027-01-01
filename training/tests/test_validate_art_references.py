import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from validate_art_references import validate_manifest


class ArtReferenceManifestTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        (self.root / "images").mkdir()
        (self.root / "images" / "lamp.png").write_bytes(b"test-image-bytes")
        self.manifest = self.root / "references.jsonl"

    def tearDown(self):
        self.temp.cleanup()

    def record(self, **overrides):
        item = {
            "id": "lamp_001",
            "file": "images/lamp.png",
            "source_url": "https://example.org/assets/lamp",
            "author": "Example Author",
            "license": "CC-BY-4.0",
            "license_url": "https://creativecommons.org/licenses/by/4.0/",
            "license_verified": True,
            "usage": "train",
            "category": "furniture",
            "caption_ru": "Старинная настольная лампа из металла и стекла",
            "tags": ["victorian", "metal", "warm-light"],
        }
        item.update(overrides)
        return item

    def write(self, *records):
        self.manifest.write_text(
            "".join(json.dumps(record, ensure_ascii=False) + "\n" for record in records),
            encoding="utf-8",
        )

    def test_accepts_verified_permissive_training_reference(self):
        self.write(self.record())
        training, study = validate_manifest(self.manifest, self.root)
        self.assertEqual(len(training), 1)
        self.assertEqual(study, [])
        self.assertEqual(len(training[0]["sha256"]), 64)

    def test_keeps_copyrighted_reference_out_of_training(self):
        self.write(self.record(
            license="ALL-RIGHTS-RESERVED",
            license_url="",
            license_verified=False,
            usage="study_only",
        ))
        training, study = validate_manifest(self.manifest, self.root)
        self.assertEqual(training, [])
        self.assertEqual(len(study), 1)

    def test_rejects_unverified_training_license(self):
        self.write(self.record(license_verified=False))
        with self.assertRaisesRegex(ValueError, "license_verified=true"):
            validate_manifest(self.manifest, self.root)

    def test_rejects_non_permissive_training_license(self):
        self.write(self.record(license="ALL-RIGHTS-RESERVED"))
        with self.assertRaisesRegex(ValueError, "not approved for training"):
            validate_manifest(self.manifest, self.root)

    def test_rejects_duplicate_ids(self):
        self.write(self.record(), self.record(file="images/lamp.png"))
        with self.assertRaisesRegex(ValueError, "duplicate id"):
            validate_manifest(self.manifest, self.root)

    def test_rejects_path_traversal(self):
        self.write(self.record(file="../outside.png"))
        with self.assertRaisesRegex(ValueError, "relative path"):
            validate_manifest(self.manifest, self.root)

    def test_rejects_hash_mismatch(self):
        self.write(self.record(sha256="0" * 64))
        with self.assertRaisesRegex(ValueError, "sha256 mismatch"):
            validate_manifest(self.manifest, self.root)

    def test_rejects_non_https_source(self):
        self.write(self.record(source_url="http://example.org/lamp"))
        with self.assertRaisesRegex(ValueError, "source_url must use HTTPS"):
            validate_manifest(self.manifest, self.root)


if __name__ == "__main__":
    unittest.main()
