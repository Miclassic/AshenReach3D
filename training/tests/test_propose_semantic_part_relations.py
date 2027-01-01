#!/usr/bin/env python3
from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from propose_semantic_part_relations import (
    candidate_pairs, choose_pair_views, load_resume_state, normalize_relation, read_annotations,
    save_review_contact_sheet, write_checkpoint,
)


class SemanticRelationProposalTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.folder = self.root / "chair"
        self.folder.mkdir()
        (self.folder / "views_rgb").mkdir()
        (self.folder / "parts").mkdir()
        self.parts = [
            {"part_id": "seat", "source_object_name": "chair", "world_bounds_min": [0, 0, 1],
             "world_bounds_max": [1, 1, 1.2]},
            {"part_id": "leg", "source_object_name": "chair", "world_bounds_min": [0.1, 0.1, 0],
             "world_bounds_max": [0.2, 0.2, 1]},
            {"part_id": "wall", "source_object_name": "room", "world_bounds_min": [8, 8, 0],
             "world_bounds_max": [9, 9, 3]},
        ]
        self.masks = {"seat": {}, "leg": {}, "wall": {}}
        self.rgb = {}
        for view in range(4):
            rgb = self.folder / "views_rgb" / f"view_{view}.png"
            rgb.write_bytes(b"rgb")
            self.rgb[view] = rgb
            for part in self.parts:
                part_id = part["part_id"]
                relative = f"parts/{part_id}_{view}.png"
                path = self.folder / relative
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(b"mask")
                self.masks[part_id][view] = relative
        self.asset = {"asset_id": "chair", "folder": self.folder, "parts": self.parts,
                      "rgb": self.rgb, "masks": self.masks}
        self.record = {
            "format": "ella_semantic_part_annotation_proposal", "version": 1,
            "asset_id": "chair", "source_sha256": "a" * 64, "review_status": "draft",
            "usage": "study_only", "license": "UNVERIFIED", "license_verified": False,
            "parts": [{"part_id": p["part_id"], "label_ru": p["part_id"]} for p in self.parts],
            "relations": [],
        }

    def tearDown(self):
        self.temp.cleanup()


    def test_review_contact_sheet_persists_rgb_and_pair_overlay(self):
        from PIL import Image, ImageDraw
        rgb_path = self.rgb[0]
        Image.new("RGB", (64, 48), (90, 100, 110)).save(rgb_path)
        mask_a = self.folder / self.masks["seat"][0]
        mask_b = self.folder / self.masks["leg"][0]
        mask_a_image = Image.new("L", (64, 48), 0)
        mask_b_image = Image.new("L", (64, 48), 0)
        ImageDraw.Draw(mask_a_image).rectangle((4, 4, 24, 44), fill=255)
        ImageDraw.Draw(mask_b_image).rectangle((40, 4, 60, 44), fill=255)
        mask_a_image.save(mask_a)
        mask_b_image.save(mask_b)
        self.asset["rgb"] = {0: rgb_path}
        self.asset["masks"]["seat"] = {0: self.masks["seat"][0]}
        self.asset["masks"]["leg"] = {0: self.masks["leg"][0]}
        evidence = choose_pair_views(self.asset, "seat", "leg", 1)
        result = save_review_contact_sheet(evidence, self.root / "review", "chair",
                                           "seat", "leg")
        self.assertTrue(result.is_file())
        self.assertGreater(result.stat().st_size, 0)
        with Image.open(result) as sheet:
            self.assertEqual(sheet.format, "JPEG")
            self.assertEqual(sheet.size[0], 960)
            self.assertGreater(sheet.size[1], 400)
            cyan_pixel = sheet.getpixel((590, 250))
            magenta_pixel = sheet.getpixel((840, 250))
            self.assertGreater(cyan_pixel[1], cyan_pixel[0])
            self.assertGreater(cyan_pixel[2], cyan_pixel[0])
            self.assertGreater(magenta_pixel[0], magenta_pixel[1])
            self.assertGreater(magenta_pixel[2], magenta_pixel[1])

    def test_candidate_pairs_prioritize_same_source_and_are_bounded(self):
        pairs = candidate_pairs(self.asset, {"seat", "leg", "wall"}, 1)
        self.assertEqual(len(pairs), 1)
        self.assertEqual({pairs[0][0]["part_id"], pairs[0][1]["part_id"]}, {"seat", "leg"})

    def test_candidate_pairs_reject_nonpositive_limit(self):
        with self.assertRaises(ValueError):
            candidate_pairs(self.asset, {"seat", "leg"}, 0)

    def test_pair_views_require_both_masks_and_rgb(self):
        chosen = choose_pair_views(self.asset, "seat", "leg", 2)
        self.assertEqual([row["view"] for row in chosen], [0, 3])
        self.assertTrue(all(row["rgb"].is_file() and row["mask_a"].is_file() and row["mask_b"].is_file()
                            for row in chosen))
        del self.asset["masks"]["leg"][3]
        self.assertEqual([row["view"] for row in choose_pair_views(self.asset, "seat", "leg", 8)], [0, 1, 2])

    def test_relation_normalization_checks_endpoints_predicate_and_evidence(self):
        evidence = choose_pair_views(self.asset, "seat", "leg", 2)
        relation = normalize_relation({"relation": {
            "subject_part_id": "leg", "predicate": "supports", "object_part_id": "seat",
            "confidence": 0.82, "uncertainty_ru": "Соединение не видно"}},
            self.parts[0], self.parts[1], evidence)
        self.assertEqual(relation["predicate"], "supports")
        self.assertEqual(relation["subject_part_id"], "leg")
        self.assertEqual(relation["evidence_view_indices"], [0, 3])
        self.assertEqual(relation["model_confidence_unverified"], 0.82)
        invalid = normalize_relation({"relation": {
            "subject_part_id": "wall", "predicate": "supports", "object_part_id": "seat"}},
            self.parts[0], self.parts[1], evidence)
        self.assertIsNone(invalid)

    def test_unhashable_model_predicate_is_rejected(self):
        evidence = choose_pair_views(self.asset, "seat", "leg", 1)
        result = normalize_relation({"relation": {
            "subject_part_id": "leg", "predicate": ["supports"], "object_part_id": "seat"}},
            self.parts[0], self.parts[1], evidence)
        self.assertIsNone(result)

    def test_resume_restores_relations_and_skips_completed_pairs(self):
        relation = {
            "subject_part_id": "leg", "predicate": "supports", "object_part_id": "seat",
            "evidence_view_indices": [0, 2], "model_confidence_unverified": 0.82,
            "uncertainty_ru": "Соединение не видно",
        }
        output = self.root / "output" / "relations.jsonl"
        report_rows = [{"asset_id": "chair", "part_a": "seat", "part_b": "leg", "status": "draft"}]
        write_checkpoint(output, [self.record], {"chair": [relation]}, report_rows,
                         "Qwen/Qwen3-VL-4B-Instruct")
        restored, report, completed = load_resume_state(
            output, [self.record], {"chair": self.asset}, "Qwen/Qwen3-VL-4B-Instruct")
        self.assertEqual(restored["chair"][0]["predicate"], "supports")
        self.assertEqual(report, report_rows)
        self.assertIn(("chair", "leg", "seat"), completed)

    def test_resume_rejects_changed_model_id(self):
        output = self.root / "output" / "relations.jsonl"
        write_checkpoint(output, [self.record], {"chair": []}, [],
                         "Qwen/Qwen3-VL-4B-Instruct")
        with self.assertRaisesRegex(ValueError, "model_id differs"):
            load_resume_state(output, [self.record], {"chair": self.asset},
                              "Qwen/Qwen3-VL-8B-Instruct")

    def test_resume_rejects_relation_evidence_without_both_masks(self):
        relation = {
            "subject_part_id": "leg", "predicate": "supports", "object_part_id": "seat",
            "evidence_view_indices": [99],
        }
        output = self.root / "output" / "relations.jsonl"
        write_checkpoint(output, [self.record], {"chair": [relation]}, [],
                         "Qwen/Qwen3-VL-4B-Instruct")
        with self.assertRaisesRegex(ValueError, "invalid relation evidence view"):
            load_resume_state(output, [self.record], {"chair": self.asset},
                              "Qwen/Qwen3-VL-4B-Instruct")

    def test_null_relation_is_not_forced(self):
        self.assertIsNone(normalize_relation({"relation": None}, self.parts[0], self.parts[1], []))

    def test_read_annotations_rejects_non_draft_or_verified_records(self):
        path = self.root / "annotations.jsonl"
        path.write_text(json.dumps(self.record) + "\n", encoding="utf-8")
        self.assertEqual(len(read_annotations(path)), 1)
        invalid = dict(self.record)
        invalid["usage"] = "train"
        path.write_text(json.dumps(invalid) + "\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "only unverified draft"):
            read_annotations(path)

    def test_checkpoint_preserves_draft_gate_and_writes_report(self):
        relation = {
            "subject_part_id": "leg", "predicate": "supports", "object_part_id": "seat",
            "evidence_view_indices": [0, 2], "model_confidence_unverified": 0.82,
            "uncertainty_ru": "Соединение не видно",
        }
        output = self.root / "output" / "relations.jsonl"
        write_checkpoint(output, [self.record], {"chair": [relation]},
                         [{"asset_id": "chair", "status": "draft"}], "Qwen/Qwen3-VL-4B-Instruct")
        saved = json.loads(output.read_text(encoding="utf-8").strip())
        report = json.loads(output.with_name("relations_report.json").read_text(encoding="utf-8"))
        self.assertEqual(saved["relations"][0]["predicate"], "supports")
        self.assertEqual(saved["review_status"], "draft")
        self.assertEqual(saved["usage"], "study_only")
        self.assertFalse(saved["license_verified"])
        self.assertEqual(report["relations"], 1)
        self.assertFalse(output.with_name("relations.jsonl.tmp").exists())


if __name__ == "__main__":
    unittest.main()
