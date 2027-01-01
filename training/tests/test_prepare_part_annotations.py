#!/usr/bin/env python3
from __future__ import annotations

import hashlib
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from prepare_part_annotations import validate_part_annotations


class PartAnnotationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.geometry_root = self.root / "geometry"
        self.asset = self.geometry_root / "chair"
        self.asset.mkdir(parents=True)
        self.output = self.root / "out"
        self.source_hash = "a" * 64
        self.part_ids = ["part_000_seat", "part_001_leg"]
        self.mask_paths = []
        masks = []
        for part_id in self.part_ids:
            path = Path("parts") / part_id / "view_00.png"
            full = self.asset / path
            full.parent.mkdir(parents=True, exist_ok=True)
            full.write_bytes(b"synthetic png placeholder")
            self.mask_paths.append(path.as_posix())
            masks.append({"part_id": part_id, "view_index": 0, "file": path.as_posix()})
        manifest = {
            "format": "ella_part_geometry_dataset",
            "version": 1,
            "source_file": "chair.glb",
            "source_sha256": self.source_hash,
            "part_count": 2,
            "parts": [
                {"part_id": self.part_ids[0], "triangle_count": 12},
                {"part_id": self.part_ids[1], "triangle_count": 8},
            ],
            "visible_part_masks": masks,
        }
        (self.asset / "parts_geometry.json").write_text(json.dumps(manifest), encoding="utf-8")
        self.annotation = {
            "asset_id": "chair",
            "source_sha256": self.source_hash,
            "usage": "train",
            "license": "CC-BY-4.0",
            "license_verified": True,
            "license_url": "https://example.org/license",
            "source_url": "https://example.org/chair.glb",
            "attribution": "Example artist, CC BY 4.0",
            "review_status": "reviewed",
            "reviewer": "human-reviewer",
            "annotation_scope": "all_parts",
            "parts": [
                {"part_id": self.part_ids[0], "semantic_label": "furniture.seat",
                 "label_ru": "Сиденье", "functional_role": "Опора для сидящего",
                 "description_ru": "Горизонтальная часть стула", "evidence_mask_files": [self.mask_paths[0]]},
                {"part_id": self.part_ids[1], "semantic_label": "furniture.leg",
                 "label_ru": "Ножка", "functional_role": "Поддерживает сиденье",
                 "description_ru": "Вертикальная опорная деталь", "evidence_mask_files": [self.mask_paths[1]]},
            ],
            "relations": [
                {"subject_part_id": self.part_ids[1], "predicate": "supports",
                 "object_part_id": self.part_ids[0], "evidence_view_indices": [0]},
            ],
        }
        self.annotations_path = self.root / "annotations.jsonl"

    def tearDown(self):
        self.temp.cleanup()

    def validate(self, annotation=None):
        row = annotation or self.annotation
        self.annotations_path.write_text(json.dumps(row, ensure_ascii=False) + "\n", encoding="utf-8")
        return validate_part_annotations(self.geometry_root, self.annotations_path)

    def test_reviewed_complete_licensed_annotation_enters_training(self):
        train, review, study = self.validate()
        self.assertEqual(len(train), 1)
        self.assertFalse(review)
        self.assertFalse(study)
        self.assertEqual(len(train[0]["parts"]), 2)
        self.assertEqual(train[0]["relations"][0]["predicate"], "supports")
        self.assertEqual(train[0]["parts"][0]["geometry"]["triangle_count"], 12)

    def test_draft_is_held_for_review_not_training(self):
        row = dict(self.annotation, review_status="draft")
        train, review, study = self.validate(row)
        self.assertFalse(train)
        self.assertEqual(len(review), 1)
        self.assertFalse(study)

    def test_study_only_is_never_training_even_if_license_is_restricted(self):
        row = dict(self.annotation, usage="study_only", license="ALL-RIGHTS-RESERVED",
                   license_verified=False, license_url=None)
        train, review, study = self.validate(row)
        self.assertFalse(train)
        self.assertFalse(review)
        self.assertEqual(len(study), 1)

    def test_rejects_source_hash_mismatch(self):
        row = dict(self.annotation, source_sha256="b" * 64)
        with self.assertRaisesRegex(ValueError, "source_sha256 does not match"):
            self.validate(row)

    def test_rejects_missing_part_in_all_parts_scope(self):
        row = dict(self.annotation, parts=self.annotation["parts"][:1])
        with self.assertRaisesRegex(ValueError, "must label every source mesh"):
            self.validate(row)

    def test_rejects_mask_belonging_to_another_part(self):
        row = json.loads(json.dumps(self.annotation))
        row["parts"][0]["evidence_mask_files"] = [self.mask_paths[1]]
        with self.assertRaisesRegex(ValueError, "not assigned"):
            self.validate(row)

    def test_rejects_missing_mask_file(self):
        row = json.loads(json.dumps(self.annotation))
        row["parts"][0]["evidence_mask_files"] = ["parts/part_000_seat/missing.png"]
        with self.assertRaisesRegex(ValueError, "not assigned"):
            self.validate(row)

    def test_rejects_unverified_training_license(self):
        row = dict(self.annotation, license_verified=False)
        with self.assertRaisesRegex(ValueError, "training requires a verified"):
            self.validate(row)

    def test_rejects_non_permissive_training_license(self):
        row = dict(self.annotation, license="ALL-RIGHTS-RESERVED")
        with self.assertRaisesRegex(ValueError, "training requires a verified"):
            self.validate(row)

    def test_cc_by_training_requires_attribution(self):
        row = dict(self.annotation, attribution=None)
        with self.assertRaisesRegex(ValueError, "require attribution"):
            self.validate(row)

    def test_rejects_relation_with_unknown_part(self):
        row = json.loads(json.dumps(self.annotation))
        row["relations"][0]["object_part_id"] = "missing_part"
        with self.assertRaisesRegex(ValueError, "both endpoints"):
            self.validate(row)

    def test_rejects_relation_without_shared_evidence_view(self):
        row = json.loads(json.dumps(self.annotation))
        row["relations"][0]["evidence_view_indices"] = [2]
        with self.assertRaisesRegex(ValueError, "evidence view"):
            self.validate(row)

    def test_rejects_path_traversal_asset_id(self):
        row = dict(self.annotation, asset_id="../chair")
        with self.assertRaisesRegex(ValueError, "safe relative path"):
            self.validate(row)

    def test_rejects_duplicate_asset_annotations(self):
        self.annotations_path.write_text(
            json.dumps(self.annotation) + "\n" + json.dumps(self.annotation) + "\n",
            encoding="utf-8",
        )
        with self.assertRaisesRegex(ValueError, "duplicate asset_id"):
            validate_part_annotations(self.geometry_root, self.annotations_path)


if __name__ == "__main__":
    unittest.main()
