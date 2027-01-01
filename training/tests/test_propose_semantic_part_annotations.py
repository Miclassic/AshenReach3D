#!/usr/bin/env python3
from __future__ import annotations
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from propose_semantic_part_annotations import (build_record, choose_views, index_assets, load_resume_records, normalize, parse_json, safe_path, write_checkpoint)
from prepare_part_annotations import validate_part_annotations

class SemanticPartProposalTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.asset_dir = self.root / "chair"
        self.asset_dir.mkdir()
        self.part_id = "part_000_seat"
        (self.asset_dir / "views_rgb").mkdir()
        (self.asset_dir / "parts" / self.part_id).mkdir(parents=True)
        for view in range(4):
            (self.asset_dir / "views_rgb" / f"view_{view:02d}.png").write_bytes(b"rgb")
            (self.asset_dir / "parts" / self.part_id / f"view_{view:02d}.png").write_bytes(b"mask")
        manifest = {
            "format": "ella_part_geometry_dataset", "version": 1,
            "source_file": "chair.glb", "source_sha256": "a" * 64,
            "parts": [{"part_id": self.part_id, "triangle_count": 12}],
            "rgb_views": [{"view_index": i, "file": f"views_rgb/view_{i:02d}.png"} for i in range(4)],
            "visible_part_masks": [
                {"part_id": self.part_id, "view_index": i, "file": f"parts/{self.part_id}/view_{i:02d}.png"}
                for i in range(4)
            ],
        }
        (self.asset_dir / "parts_geometry.json").write_text(json.dumps(manifest), encoding="utf-8")
        self.asset = index_assets(self.root)[0]
        self.part = self.asset["parts"][0]

    def tearDown(self):
        self.temp.cleanup()

    def test_aligned_views_are_selected_deterministically(self):
        chosen = choose_views(self.asset, self.part_id, 2)
        self.assertEqual([x["view"] for x in chosen], [0, 3])
        self.assertTrue(all(x["rgb"].is_file() and x["mask"].is_file() for x in chosen))

    def test_missing_part_evidence_returns_empty(self):
        self.assertEqual(choose_views(self.asset, "not_a_part"), [])

    def test_invalid_view_limit_rejected(self):
        with self.assertRaises(ValueError):
            choose_views(self.asset, self.part_id, 9)

    def test_model_proposal_normalizes_and_keeps_mask_provenance(self):
        evidence = choose_views(self.asset, self.part_id, 2)
        raw = {"semantic_label": "chair_seat", "label_ru": "Сиденье",
               "functional_role": "Опора для сидящего человека",
               "description_ru": "Плоская прямоугольная деталь",
               "confidence": 0.83, "uncertainty_ru": "Нижняя сторона скрыта"}
        result = normalize(raw, self.part, evidence)
        self.assertEqual(result["part_id"], self.part_id)
        self.assertEqual(result["evidence_mask_files"], [x["mask_relative"] for x in evidence])
        self.assertEqual(result["model_confidence_unverified"], 0.83)

    def test_incomplete_model_output_is_rejected(self):
        raw = {"semantic_label": "", "label_ru": "Сиденье", "functional_role": "Опора",
               "description_ru": "Плоская деталь"}
        self.assertIsNone(normalize(raw, self.part, choose_views(self.asset, self.part_id)))

    def test_record_is_always_draft_and_study_only(self):
        label = normalize({"semantic_label": "chair_seat", "label_ru": "Сиденье",
            "functional_role": "Опора", "description_ru": "Плоская деталь"},
            self.part, choose_views(self.asset, self.part_id))
        record = build_record(self.asset, [label], "Qwen/Qwen3-VL-4B-Instruct")
        self.assertEqual(record["review_status"], "draft")
        self.assertEqual(record["usage"], "study_only")
        self.assertFalse(record["license_verified"])
        self.assertEqual(record["annotation_scope"], "all_parts")

    def test_generated_draft_is_accepted_but_never_enters_training(self):
        evidence = choose_views(self.asset, self.part_id)
        label = normalize({"semantic_label": "chair_seat", "label_ru": "Сиденье",
            "functional_role": "Опора", "description_ru": "Плоская деталь"},
            self.part, evidence)
        record = build_record(self.asset, [label], "Qwen/Qwen3-VL-4B-Instruct")
        annotations = self.root / "draft.jsonl"
        annotations.write_text(json.dumps(record, ensure_ascii=False) + "\n", encoding="utf-8")
        training, review, study_only = validate_part_annotations(self.root, annotations)
        self.assertEqual(training, [])
        self.assertEqual(review, [])
        self.assertEqual(len(study_only), 1)
        self.assertEqual(study_only[0]["usage"], "study_only")

    def test_resume_round_trip_keeps_only_validated_draft_labels(self):
        evidence = choose_views(self.asset, self.part_id, 2)
        label = normalize({"semantic_label": "chair_seat", "label_ru": "Сиденье",
            "functional_role": "Опора", "description_ru": "Плоская деталь"},
            self.part, evidence)
        record = build_record(self.asset, [label], "Qwen/Qwen3-VL-4B-Instruct")
        output = self.root / "proposals.jsonl"
        output.write_text(json.dumps(record, ensure_ascii=False) + "\n", encoding="utf-8")
        resumed = load_resume_records(output, [self.asset], "Qwen/Qwen3-VL-4B-Instruct")
        self.assertEqual(list(resumed[self.asset["asset_id"]]), [self.part_id])
        self.assertEqual(resumed[self.asset["asset_id"]][self.part_id]["label_ru"], "Сиденье")

    def test_resume_rejects_changed_source_hash(self):
        evidence = choose_views(self.asset, self.part_id)
        label = normalize({"semantic_label": "chair_seat", "label_ru": "Сиденье",
            "functional_role": "Опора", "description_ru": "Плоская деталь"},
            self.part, evidence)
        record = build_record(self.asset, [label], "Qwen/Qwen3-VL-4B-Instruct")
        record["source_sha256"] = "b" * 64
        output = self.root / "proposals.jsonl"
        output.write_text(json.dumps(record) + "\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "source GLB hash changed"):
            load_resume_records(output, [self.asset], "Qwen/Qwen3-VL-4B-Instruct")

    def test_resume_rejects_model_change(self):
        output = self.root / "proposals.jsonl"
        label = normalize({"semantic_label": "chair_seat", "label_ru": "Сиденье",
            "functional_role": "Опора", "description_ru": "Плоская деталь"},
            self.part, choose_views(self.asset, self.part_id))
        record = build_record(self.asset, [label], "Qwen/Qwen3-VL-4B-Instruct")
        output.write_text(json.dumps(record) + "\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "model_id differs"):
            load_resume_records(output, [self.asset], "Qwen/Qwen3-VL-8B-Instruct")

    def test_checkpoint_writes_partial_jsonl_and_progress_report(self):
        evidence = choose_views(self.asset, self.part_id, 1)
        label = normalize({"semantic_label": "chair_seat", "label_ru": "Сиденье",
            "functional_role": "Опора", "description_ru": "Плоская деталь"},
            self.part, evidence)
        output = self.root / "checkpoint" / "draft.jsonl"
        write_checkpoint(output, [self.asset], {self.asset["asset_id"]: {self.part_id: label}},
                         [{"asset_id": self.asset["asset_id"], "part_id": self.part_id, "status": "draft"}],
                         "Qwen/Qwen3-VL-4B-Instruct")
        rows = [json.loads(line) for line in output.read_text(encoding="utf-8").splitlines()]
        report = json.loads(output.with_name("draft_report.json").read_text(encoding="utf-8"))
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["usage"], "study_only")
        self.assertEqual(report["parts"][0]["status"], "draft")
        self.assertFalse(output.with_name("draft.jsonl.tmp").exists())

    def test_non_object_rgb_record_is_rejected(self):
        manifest_path = self.asset_dir / "parts_geometry.json"
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        manifest["rgb_views"][0] = []
        manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "RGB view record"):
            index_assets(self.root)

    def test_non_object_mask_record_is_rejected(self):
        manifest_path = self.asset_dir / "parts_geometry.json"
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        manifest["visible_part_masks"][0] = []
        manifest_path.write_text(json.dumps(manifest), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "mask record"):
            index_assets(self.root)

    def test_parser_accepts_json_fenced_in_markdown(self):
        fence = chr(96) * 3
        self.assertEqual(parse_json(fence + "json\n{\"label\":\"seat\"}\n" + fence)["label"], "seat")

    def test_path_traversal_is_rejected(self):
        with self.assertRaises(ValueError):
            safe_path("../outside.png", "test")

if __name__ == "__main__":
    unittest.main()
