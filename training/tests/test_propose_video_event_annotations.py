import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from propose_video_event_annotations import (
    choose_frames, extract_json_payload, normalize_candidates, model_family,
)


class VideoEventProposalTests(unittest.TestCase):
    def setUp(self):
        self.frames = [
            {"id": f"clip_{i:04d}", "timestamp_seconds": float(i),
             "video_sha256": "a" * 64, "usage": "train",
             "file": f"clip/frame_{i:04d}.jpg"}
            for i in range(6)
        ]

    def test_model_family_dispatch(self):
        self.assertEqual(model_family("Qwen/Qwen3-VL-4B-Instruct"), "qwen3")
        self.assertEqual(model_family("Qwen/Qwen2.5-VL-7B-Instruct"), "qwen2.5")
        with self.assertRaises(ValueError):
            model_family("some/unknown-model")

    def test_extracts_json_from_markdown_fence(self):
        self.assertEqual(extract_json_payload('before ```json\n[{"action":"walk"}]\n```'),
                         [{"action": "walk"}])

    def test_rejects_non_json_model_output(self):
        with self.assertRaisesRegex(ValueError, "does not contain"):
            extract_json_payload("I cannot identify any event.")

    def test_frame_selection_is_evenly_spaced_and_bounded(self):
        selected = choose_frames(self.frames, 4)
        self.assertEqual([row["id"] for row in selected],
                         ["clip_0000", "clip_0002", "clip_0003", "clip_0005"])
        with self.assertRaises(ValueError):
            choose_frames(self.frames, 9)

    def test_normalizes_proposals_as_draft_only(self):
        raw = [{
            "start_seconds": 1.0, "end_seconds": 2.0,
            "subject_id": "person_01", "action": "opens",
            "object_id": "door_01", "relation": "interacts_with",
            "state_before": "closed", "state_after": "open",
            "caption_ru": "Человек открывает дверь",
            "evidence_frame_ids": ["clip_0001", "clip_0002"],
        }]
        candidates = normalize_candidates(raw, "clip", self.frames, "model:test")
        self.assertEqual(len(candidates), 1)
        self.assertEqual(candidates[0]["review_status"], "draft")
        self.assertEqual(candidates[0]["usage"], "train")
        self.assertEqual(candidates[0]["video_sha256"], "a" * 64)

    def test_rejects_evidence_outside_predicted_event_window(self):
        raw = [{
            "start_seconds": 4.0, "end_seconds": 5.0,
            "subject_id": "person_01", "action": "opens",
            "caption_ru": "Человек открывает дверь",
            "evidence_frame_ids": ["clip_0001"],
        }]
        self.assertEqual(normalize_candidates(raw, "clip", self.frames, "model:test"), [])

    def test_rejects_event_past_exact_video_duration(self):
        frames = [dict(row, video_duration_seconds=4.5) for row in self.frames]
        raw = [{
            "start_seconds": 4.0, "end_seconds": 5.0,
            "subject_id": "person_01", "action": "opens",
            "caption_ru": "Человек открывает дверь",
            "evidence_frame_ids": ["clip_0004", "clip_0005"],
        }]
        self.assertEqual(normalize_candidates(raw, "clip", frames, "model:test"), [])

    def test_rejects_evidence_ids_not_in_selected_frames(self):
        raw = [{
            "start_seconds": 1.0, "end_seconds": 2.0,
            "subject_id": "person_01", "action": "opens",
            "caption_ru": "Человек открывает дверь",
            "evidence_frame_ids": ["not_a_frame"],
        }]
        self.assertEqual(normalize_candidates(raw, "clip", self.frames[:2], "model:test"), [])

    def test_does_not_promote_one_sided_state_transition(self):
        raw = [{
            "start_seconds": 1.0, "end_seconds": 2.0,
            "subject_id": "person_01", "action": "opens",
            "state_before": "closed", "state_after": None,
            "caption_ru": "Человек открывает дверь",
            "evidence_frame_ids": ["clip_0001"],
        }]
        row = normalize_candidates(raw, "clip", self.frames, "model:test")[0]
        self.assertIsNone(row["state_before"])
        self.assertIsNone(row["state_after"])

    def test_rejects_clip_ids_outside_event_schema(self):
        with self.assertRaisesRegex(ValueError, "clip ID"):
            normalize_candidates([], "../clip", self.frames, "model:test")


if __name__ == "__main__":
    unittest.main()
