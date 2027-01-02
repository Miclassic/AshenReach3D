import json
import tempfile
import unittest
from pathlib import Path

from PIL import Image, ImageDraw

from training.review_ella_dataset import prepare, finalize, verify_finalized
from training.generate_ella_dataset import PROMPTS, build_style
from training.review_ella_art_with_qwen import select_reference_anchors, combine_reference_decision

class EllaDatasetReviewTests(unittest.TestCase):
    def test_prompt_catalog_covers_five_art_categories(self):
        self.assertEqual(len(PROMPTS), 40)
        self.assertEqual({row[0] for row in PROMPTS}, {"prop", "furniture", "architecture", "material", "environment"})

    def test_generator_uses_the_versioned_ella_profile(self):
        profile = {
            "profile_id": "ella.painterly", "version": "0.2.0",
            "core": {"palette": "muted_warm_cold", "wear_intensity": 0.35, "edge_policy": "chamfer_soft"}
        }
        style = build_style(profile)
        self.assertIn("muted teal", style)
        self.assertIn("softly chamfered", style)
        with self.assertRaisesRegex(ValueError, "Expected docs/profiles"):
            build_style({"profile_id": "other", "version": "0.1.0", "core": {}})

    def make_candidates(self, root: Path, count: int = 20) -> Path:
        candidates = root / "candidates"
        images = candidates / "images"
        images.mkdir(parents=True)
        rights = []
        reviews = []
        for index in range(count):
            name = f"candidate_{index:03d}.png"
            image = Image.new("RGB", (320, 320), (25 + index * 7, 65 + index * 3, 105 + index * 4))
            draw = ImageDraw.Draw(image)
            draw.rectangle((30 + index, 40, 240, 260), outline=(230, 180, 90), width=7)
            image.save(images / name)
            (images / f"candidate_{index:03d}.txt").write_text(
                "Original painterly industrial object with aged metal and dark wood.",
                encoding="utf-8")
            rights.append({
                "file_name": name, "source": "generated test fixture",
                "license": "reviewed model terms", "rights_basis": "license_allows_ml_training",
                "rights_verified": True, "attribution": "test fixture"
            })
            reviews.append({
                "file_name": name, "silhouette_readability": 4,
                "material_readability": 4, "palette_cohesion": 4,
                "painterly_surface": 4, "originality": 4,
                "approved": True, "reviewer_note": "test approval"
            })
        (candidates / "rights_manifest.jsonl").write_text(
            "".join(json.dumps(row) + "\n" for row in rights), encoding="utf-8")
        (candidates / "quality_review.jsonl").write_text(
            "".join(json.dumps(row) + "\n" for row in reviews), encoding="utf-8")
        return candidates

    def test_reference_anchor_selection_prefers_diverse_categories(self):
        proposals = [
            {"file_name": "001_prop_lamp.png", "style_match": "yes", "mean_score": 4.8, "painterly_surface": 5, "originality": 5},
            {"file_name": "002_prop_bottle.png", "style_match": "yes", "mean_score": 4.7, "painterly_surface": 5, "originality": 4},
            {"file_name": "003_furniture_chair.png", "style_match": "yes", "mean_score": 4.5, "painterly_surface": 4, "originality": 4},
            {"file_name": "004_environment_dock.png", "style_match": "yes", "mean_score": 4.4, "painterly_surface": 4, "originality": 4},
        ]
        self.assertEqual(
            select_reference_anchors(proposals, max_refs=3),
            ["001_prop_lamp.png", "003_furniture_chair.png", "004_environment_dock.png"],
        )

    def test_reference_pass_cannot_promote_borderline_candidate(self):
        proposal = {
            "file_name": "candidate.png", "mean_score": 4.0, "style_match": "yes",
            "silhouette_readability": 4, "material_readability": 4,
            "palette_cohesion": 4, "painterly_surface": 4, "originality": 4,
            "ai_decision": "manual_review",
        }
        result = combine_reference_decision(
            proposal, {"reference_match": "yes", "reference_score": 5, "reason_ru": "Согласованный стиль."}
        )
        self.assertEqual(result["ai_decision"], "manual_review")
        self.assertEqual(result["reference_score"], 5)
        self.assertTrue(result["reference_is_informational_only"])

    def test_uncertain_reference_preserves_manual_review(self):
        proposal = {
            "file_name": "candidate.png", "mean_score": 4.1, "style_match": "uncertain",
            "silhouette_readability": 4, "material_readability": 4,
            "palette_cohesion": 4, "painterly_surface": 4, "originality": 4,
            "ai_decision": "manual_review",
        }
        result = combine_reference_decision(
            proposal, {"reference_match": "uncertain", "reference_score": 3, "reason_ru": "Недостаточно уверенности."}
        )
        self.assertEqual(result["ai_decision"], "manual_review")

    def test_reference_mismatch_does_not_override_first_pass(self):
        proposal = {
            "file_name": "candidate.png", "mean_score": 4.2, "style_match": "yes",
            "silhouette_readability": 4, "material_readability": 4,
            "palette_cohesion": 4, "painterly_surface": 4, "originality": 5,
            "ai_decision": "manual_review",
        }
        result = combine_reference_decision(
            proposal, {"reference_match": "no", "reference_score": 1, "reason_ru": "Чуждый стиль."}
        )
        self.assertEqual(result["ai_decision"], "manual_review")

    def test_prepare_creates_contact_sheet_and_review_template(self):
        with tempfile.TemporaryDirectory() as temp:
            candidates = self.make_candidates(Path(temp), count=2)
            (candidates / "quality_review.jsonl").unlink()
            result = prepare(candidates)
            self.assertEqual(result["candidate_count"], 2)
            self.assertTrue((candidates / "contact_sheet.jpg").is_file())
            self.assertTrue((candidates / "quality_review.jsonl").is_file())

    def test_finalize_copies_only_approved_and_verified_images(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            candidates = self.make_candidates(root)
            dataset = root / "dataset"
            result = finalize(candidates, dataset, min_approved=20)
            self.assertEqual(result["approved_count"], 20)
            self.assertEqual(len(list((dataset / "images").glob("*.png"))), 20)
            self.assertEqual(verify_finalized(dataset, min_images=20)["status"], "verified")

    def test_unverified_rights_block_finalization(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            candidates = self.make_candidates(root)
            path = candidates / "rights_manifest.jsonl"
            rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]
            rows[0]["rights_verified"] = False
            path.write_text("".join(json.dumps(row) + "\n" for row in rows), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "rights_verified"):
                finalize(candidates, root / "dataset", min_approved=20)

    def test_low_art_score_blocks_approval(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            candidates = self.make_candidates(root)
            path = candidates / "quality_review.jsonl"
            rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]
            rows[0]["painterly_surface"] = 2
            path.write_text("".join(json.dumps(row) + "\n" for row in rows), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "minimum artistic score"):
                finalize(candidates, root / "dataset", min_approved=20)

    def test_tampered_image_fails_final_verification(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            candidates = self.make_candidates(root)
            dataset = root / "dataset"
            finalize(candidates, dataset, min_approved=20)
            target = next((dataset / "images").glob("*.png"))
            target.write_bytes(target.read_bytes() + b"changed")
            with self.assertRaisesRegex(ValueError, "changed after quality approval"):
                verify_finalized(dataset, min_images=20)

if __name__ == "__main__":
    unittest.main()
