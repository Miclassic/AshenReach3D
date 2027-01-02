import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from PIL import Image

from training.review_ella_art_with_qwen import (
    MODEL_ID, SCORE_FIELDS, apply_proposals, combine_reference_decision, load_existing_proposals, load_json_objects, normalize_review, parse_json_object,
)


class EllaQwenArtReviewTests(unittest.TestCase):
    def proposal(self, name="candidate.png", decision="accept"):
        raw = {
            "silhouette_readability": 5,
            "material_readability": 4,
            "palette_cohesion": 4,
            "painterly_surface": 4,
            "originality": 4,
            "style_match": "yes",
            "decision": decision,
            "issues": [],
            "rationale_ru": "Стилистически цельная работа.",
        }
        return normalize_review(raw, name)

    def test_parse_json_from_fenced_response(self):
        value = parse_json_object('Ответ:\n```json\n{"decision":"accept"}\n```')
        self.assertEqual(value["decision"], "accept")

    def test_normalize_enforces_style_and_score_thresholds(self):
        accepted = self.proposal()
        self.assertEqual(accepted["ai_decision"], "accept")
        low = normalize_review({
            "silhouette_readability": 5, "material_readability": 4,
            "palette_cohesion": 4, "painterly_surface": 2, "originality": 4,
            "style_match": "yes", "decision": "accept",
        }, "low.png")
        self.assertEqual(low["ai_decision"], "manual_review")
        mismatch = normalize_review({
            "silhouette_readability": 5, "material_readability": 5,
            "palette_cohesion": 5, "painterly_surface": 5, "originality": 5,
            "style_match": "no", "decision": "accept",
        }, "mismatch.png")
        self.assertEqual(mismatch["ai_decision"], "reject")


    def test_reference_comparison_never_overrides_first_pass_decision(self):
        accepted = self.proposal("accepted.png", "accept")
        manual = self.proposal("manual.png", "manual_review")
        rejected = self.proposal("rejected.png", "reject")

        # Even a negative peer comparison cannot erase a first-pass accept.
        compared_accept = combine_reference_decision(
            accepted, {"reference_match": "no", "reference_score": 1, "reason_ru": "different"}
        )
        self.assertEqual(compared_accept["ai_decision"], "accept")
        self.assertTrue(compared_accept["reference_is_informational_only"])

        # Uncertain or positive references cannot promote/reject other decisions.
        compared_manual = combine_reference_decision(
            manual, {"reference_match": "uncertain", "reference_score": 3}
        )
        self.assertEqual(compared_manual["ai_decision"], "manual_review")
        compared_rejected = combine_reference_decision(
            rejected, {"reference_match": "yes", "reference_score": 5}
        )
        self.assertEqual(compared_rejected["ai_decision"], "reject")

    def test_load_json_objects_accepts_comma_separated_objects_and_json_array(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            first = {"file_name": "one.png", "approved": False}
            second = {"file_name": "two.png", "approved": True}
            path = root / "quality_review.jsonl"
            path.write_text(json.dumps(first) + ",\n" + json.dumps(second), encoding="utf-8")
            self.assertEqual([row["file_name"] for row in load_json_objects(path)],
                             ["one.png", "two.png"])
            path.write_text(json.dumps([first, second]), encoding="utf-8")
            self.assertEqual([row["file_name"] for row in load_json_objects(path)],
                             ["one.png", "two.png"])
            # Handle files that contain literal backslash-n record separators.
            path.write_text(json.dumps(first) + r"\\n" + json.dumps(second), encoding="utf-8")
            self.assertEqual([row["file_name"] for row in load_json_objects(path)],
                             ["one.png", "two.png"])

    def test_apply_creates_non_overwriting_backup_before_rewrite(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            path = root / "quality_review.jsonl"
            original = json.dumps({"file_name": "ai.png", **{key: None for key in SCORE_FIELDS}})
            path.write_text(original + "\n", encoding="utf-8")
            result = apply_proposals(root, [self.proposal("ai.png")], auto_approve=True)
            backup = root / "quality_review.jsonl.pre_qwen.bak"
            self.assertEqual(backup.read_text(encoding="utf-8"), original + "\n")
            self.assertTrue(json.loads(path.read_text(encoding="utf-8"))["approved"])
            self.assertEqual(result["applied"], 1)

    def test_apply_preserves_existing_human_scores_and_auto_approves_only_accept(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            existing = {"file_name": "human.png", **{key: 5 for key in SCORE_FIELDS},
                        "approved": False, "reviewer_note": "human decision"}
            fresh = {"file_name": "ai.png", **{key: None for key in SCORE_FIELDS},
                     "approved": False, "reviewer_note": ""}
            (root / "quality_review.jsonl").write_text(
                json.dumps(existing) + "\n" + json.dumps(fresh) + "\n", encoding="utf-8"
            )
            accepted = self.proposal("ai.png", "accept")
            rejected = self.proposal("human.png", "reject")
            result = apply_proposals(root, [rejected, accepted], auto_approve=True)
            rows = [json.loads(line) for line in (root / "quality_review.jsonl").read_text().splitlines()]
            by_name = {row["file_name"]: row for row in rows}
            self.assertEqual(result["preserved_existing_reviews"], 1)
            self.assertTrue(by_name["ai.png"]["approved"])
            self.assertFalse(by_name["human.png"]["approved"])
            self.assertEqual(by_name["human.png"]["reviewer_note"], "human decision")
            self.assertEqual(by_name["ai.png"]["ai_review"]["status"], "unverified_model_proposal")

    def test_resume_uses_only_matching_image_hash_and_model(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            image_path = root / 'candidate.png'
            Image.new('RGB', (32, 32), (40, 90, 120)).save(image_path)
            row = self.proposal(image_path.name)
            row['model_id'] = MODEL_ID
            row['image_sha256'] = hashlib.sha256(image_path.read_bytes()).hexdigest()
            output = root / 'ai_art_review.jsonl'
            output.write_text(json.dumps(row) + '\n', encoding='utf-8')
            resumed = load_existing_proposals(output, [image_path])
            self.assertIn(image_path.name, resumed)
            row['image_sha256'] = '0' * 64
            output.write_text(json.dumps(row) + '\n', encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'image changed'):
                load_existing_proposals(output, [image_path])

    def test_invalid_model_score_is_rejected(self):
        raw = {key: 4 for key in SCORE_FIELDS}
        raw.update({"style_match": "yes", "decision": "accept"})
        raw["originality"] = 9
        with self.assertRaisesRegex(ValueError, "invalid score"):
            normalize_review(raw, "bad.png")


if __name__ == "__main__":
    unittest.main()
