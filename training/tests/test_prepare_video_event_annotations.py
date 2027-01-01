import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from prepare_video_event_annotations import validate_event_annotations


class TemporalEventAnnotationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.frames = self.root / "frames.jsonl"
        self.annotations = self.root / "events.jsonl"
        self.output = self.root / "out"
        self.video_hash = "a" * 64
        self.frame_rows = [
            {
                "id": "street_0000", "file": "street/frame_0000.jpg",
                "video_source_file": "street.mp4", "video_sha256": self.video_hash,
                "timestamp_seconds": 0.0, "video_duration_seconds": 2.2, "usage": "train",
                "source_url": "https://example.org/street", "author": "Author",
                "license": "CC-BY-4.0", "license_url": "https://creativecommons.org/licenses/by/4.0/",
                "license_verified": True,
            },
            {
                "id": "street_0001", "file": "street/frame_0001.jpg",
                "video_source_file": "street.mp4", "video_sha256": self.video_hash,
                "timestamp_seconds": 1.0, "video_duration_seconds": 2.2, "usage": "train",
                "source_url": "https://example.org/street", "author": "Author",
                "license": "CC-BY-4.0", "license_url": "https://creativecommons.org/licenses/by/4.0/",
                "license_verified": True,
            },
            {
                "id": "street_0002", "file": "street/frame_0002.jpg",
                "video_source_file": "street.mp4", "video_sha256": self.video_hash,
                "timestamp_seconds": 2.0, "video_duration_seconds": 2.2, "usage": "train",
                "source_url": "https://example.org/street", "author": "Author",
                "license": "CC-BY-4.0", "license_url": "https://creativecommons.org/licenses/by/4.0/",
                "license_verified": True,
            },
        ]
        self.event = {
            "event_id": "event_001", "clip_id": "street",
            "video_sha256": self.video_hash, "start_seconds": 0.5,
            "end_seconds": 1.5, "subject_id": "person_01",
            "action": "opens", "object_id": "door_01",
            "state_before": "closed", "state_after": "open",
            "relation": "interacts_with", "caption_ru": "Человек открывает дверь",
            "annotator": "human-reviewer", "review_status": "reviewed",
            "evidence_frame_ids": ["street_0000", "street_0001", "street_0002"],
        }
        self.write_jsonl(self.frames, self.frame_rows)
        self.write_jsonl(self.annotations, [self.event])

    def tearDown(self):
        self.temp.cleanup()

    @staticmethod
    def write_jsonl(path, rows):
        path.write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows), encoding="utf-8")

    def validate(self, event=None, frames=None, **kwargs):
        self.write_jsonl(self.frames, self.frame_rows if frames is None else frames)
        self.write_jsonl(self.annotations, [self.event if event is None else event])
        return validate_event_annotations(self.frames, self.annotations, **kwargs)

    def test_clip_and_event_ids_allow_extractor_safe_slug_hyphens(self):
        event = dict(self.event, event_id="street-side_event-001", clip_id="street-side",\n                     evidence_frame_ids=["street-side_0000", "street-side_0001", "street-side_0002"])
        frames = [dict(row, **{"id": row["id"].replace("street", "street-side"),
                               "file": row["file"].replace("street/", "street-side/")})
                  for row in self.frame_rows]
        training, study = self.validate(event, frames)
        self.assertEqual(len(training), 1)
        self.assertEqual(training[0]["clip_id"], "street-side")

    def test_validated_event_preserves_time_state_and_evidence(self):
        training, study = self.validate()
        self.assertEqual(len(training), 1)
        self.assertFalse(study)
        row = training[0]
        self.assertEqual((row["start_seconds"], row["end_seconds"]), (0.5, 1.5))
        self.assertEqual((row["state_before"], row["state_after"]), ("closed", "open"))
        self.assertEqual(row["evidence_frame_ids"], self.event["evidence_frame_ids"])
        self.assertEqual(row["license"], "CC-BY-4.0")

    def test_study_only_source_never_enters_training_events(self):
        frames = [dict(row, usage="study_only", license="ALL-RIGHTS-RESERVED",
                       license_verified=False, license_url=None) for row in self.frame_rows]
        event = dict(self.event, review_status="draft")
        training, study = self.validate(event, frames)
        self.assertFalse(training)
        self.assertEqual(len(study), 1)
        self.assertEqual(study[0]["usage"], "study_only")

    def test_rejects_video_hash_mismatch(self):
        event = dict(self.event, video_sha256="b" * 64)
        with self.assertRaisesRegex(ValueError, "does not match frame manifest"):
            self.validate(event)

    def test_rejects_evidence_from_another_clip(self):
        frames = self.frame_rows + [{
            **self.frame_rows[0], "id": "other_0000", "file": "other/frame.jpg"
        }]
        event = dict(self.event, evidence_frame_ids=["other_0000"])
        with self.assertRaisesRegex(ValueError, "does not belong to this clip"):
            self.validate(event, frames)

    def test_rejects_evidence_outside_event_window(self):
        event = dict(self.event, evidence_frame_ids=["street_0000"])
        with self.assertRaisesRegex(ValueError, "outside event interval"):
            self.validate(event, evidence_tolerance_seconds=0.1)

    def test_exact_video_duration_rejects_event_after_last_frame_tolerance(self):
        event = dict(self.event, end_seconds=2.3)
        with self.assertRaisesRegex(ValueError, "beyond available clip evidence"):
            self.validate(event)

    def test_training_requires_reviewed_annotation(self):
        event = dict(self.event, review_status="draft")
        with self.assertRaisesRegex(ValueError, "must be reviewed"):
            self.validate(event)

    def test_state_transition_requires_both_states(self):
        event = dict(self.event, state_after=None)
        with self.assertRaisesRegex(ValueError, "must be supplied together"):
            self.validate(event)

    def test_rejects_event_past_available_video_evidence(self):
        event = dict(self.event, end_seconds=10.0)
        with self.assertRaisesRegex(ValueError, "beyond available clip evidence"):
            self.validate(event)


if __name__ == "__main__":
    unittest.main()
