import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from propose_image_asset_annotations import extract_json_payload, normalize_proposals, model_family


class ImageAssetProposalTests(unittest.TestCase):
    def setUp(self):
        self.digest = "a" * 64
        self.raw = [{
            "name": "Старинный стул",
            "category": "furniture",
            "caption_ru": "Деревянный стул с высокой спинкой и четырьмя ножками.",
            "overall_shape": "Вертикальная конструкция с плоским сиденьем.",
            "silhouette": "Высокая спинка, узкое сиденье, четыре тонкие опоры.",
            "proportions": "Спинка выше сиденья примерно вдвое.",
            "materials": [{"name": "дерево", "color": "тёмно-коричневый",
                           "surface": "матовая", "visual_evidence": "видимая древесная фактура"}],
            "parts": [{"part_id": "back", "name": "спинка", "shape": "решётчатая",
                       "material": "дерево", "position_relation": "над сиденьем",
                       "functional_role": "поддержка спины", "visual_evidence": "вертикальные планки"}],
            "spatial_relations": [{"subject_part": "спинка", "relation": "над", "object_part": "сиденье"}],
            "detail_level": "medium", "style_observations": "выразительный силуэт",
            "uncertainties": "задние соединения частично скрыты"
        }]

    def test_model_family_dispatch(self):
        self.assertEqual(model_family("Qwen/Qwen3-VL-4B-Instruct"), "qwen3")
        self.assertEqual(model_family("Qwen/Qwen2.5-VL-7B-Instruct"), "qwen2.5")
        with self.assertRaises(ValueError):
            model_family("some/unknown-model")

    def test_extracts_json_array_from_fenced_output(self):
        self.assertEqual(extract_json_payload('Ответ:\n```json\n[{"name":"Стул"}]\n```'),
                         [{"name": "Стул"}])

    def test_rejects_non_json_output(self):
        with self.assertRaisesRegex(ValueError, "does not contain"):
            extract_json_payload("На изображении предмет.")

    def test_normalizes_parts_materials_and_relations_as_draft(self):
        rows = normalize_proposals(self.raw, "chair_ref", self.digest, "model:test")
        self.assertEqual(len(rows), 1)
        row = rows[0]
        self.assertEqual(row["review_status"], "draft")
        self.assertEqual(row["category"], "furniture")
        self.assertEqual(row["parts"][0]["name"], "спинка")
        self.assertEqual(row["materials"][0]["name"], "дерево")
        self.assertEqual(row["spatial_relations"][0]["relation"], "над")
        self.assertEqual(row["image_sha256"], self.digest)

    def test_drops_incomplete_candidates(self):
        rows = normalize_proposals([{"name": "Стул"}, {"caption_ru": "Описание"}],
                                   "chair_ref", self.digest, "model:test")
        self.assertEqual(rows, [])

    def test_caps_collection_sizes_and_text(self):
        raw = dict(self.raw[0])
        raw["parts"] = [{"name": f"part{i}", "visual_evidence": "x" * 500} for i in range(50)]
        rows = normalize_proposals([raw], "chair_ref", self.digest, "model:test")
        self.assertLessEqual(len(rows[0]["parts"]), 32)
        self.assertLessEqual(len(rows[0]["parts"][0]["visual_evidence"]), 300)

    def test_rejects_unsafe_reference_id_and_hash(self):
        with self.assertRaisesRegex(ValueError, "safe identifier"):
            normalize_proposals(self.raw, "../bad", self.digest, "model:test")
        with self.assertRaisesRegex(ValueError, "SHA-256"):
            normalize_proposals(self.raw, "chair_ref", "bad", "model:test")

    def test_unknown_category_and_detail_are_normalized(self):
        raw = [{"name": "Object", "caption_ru": "Видимый предмет",
                "category": "invented", "detail_level": "ultra"}]
        row = normalize_proposals(raw, "ref", self.digest, "model:test")[0]
        self.assertEqual(row["category"], "unknown")
        self.assertEqual(row["detail_level"], "unknown")


if __name__ == "__main__":
    unittest.main()
