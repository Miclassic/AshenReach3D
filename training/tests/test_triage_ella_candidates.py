import json
import tempfile
import unittest
from pathlib import Path

from PIL import Image, ImageDraw

from training.triage_ella_candidates import rank_candidates, measure_image


class EllaCandidateTriageTests(unittest.TestCase):
    def test_ranks_all_images_without_approving_them(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            images = root / "images"
            images.mkdir()
            for index in range(3):
                image = Image.new("RGB", (512, 512), (20 + index * 50, 70, 110))
                draw = ImageDraw.Draw(image)
                draw.rectangle((30 + index * 10, 40, 470, 460), outline=(240, 190, 80), width=12)
                image.save(images / f"candidate_{index}.png")
            result = rank_candidates(root)
            self.assertEqual(result["candidate_count"], 3)
            self.assertEqual(len(result["ranked_candidates"]), 3)
            self.assertEqual(sorted(row["technical_rank"] for row in result["ranked_candidates"]), [1, 2, 3])
            self.assertTrue(all("approved" not in row for row in result["ranked_candidates"]))
            self.assertEqual(result["status"], "technical_triage_only")
            saved = json.loads((root / "technical_triage.json").read_text(encoding="utf-8"))
            self.assertEqual(saved["candidate_count"], 3)

    def test_reports_technical_flags_for_small_flat_image(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            images = root / "images"
            images.mkdir()
            Image.new("RGB", (128, 128), (80, 80, 80)).save(images / "flat.png")
            row = measure_image(images / "flat.png")
            self.assertIn("low_resolution", row["flags"])
            self.assertIn("possibly_blurry_or_flat", row["flags"])
            self.assertIn("low_tonal_information", row["flags"])

    def test_empty_candidate_directory_fails(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "images").mkdir()
            with self.assertRaisesRegex(ValueError, "No candidate images"):
                rank_candidates(root)


if __name__ == "__main__":
    unittest.main()
