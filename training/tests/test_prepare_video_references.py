import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from prepare_video_references import extract_video_references, sample_timestamps


class VideoReferenceExtractionTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.video = self.root / "sample.mp4"
        self.video.write_bytes(b"synthetic-video-source")
        self.output = self.root / "out"

    def tearDown(self):
        self.temp.cleanup()

    def mocked_run(self, command, **kwargs):
        if command[0] == "ffprobe":
            payload = {
                "format": {"duration": "2.2"},
                "streams": [{"codec_type": "video", "width": 320, "height": 240}],
            }
            return SimpleNamespace(stdout=json.dumps(payload), stderr="", returncode=0)
        if command[0] == "ffmpeg":
            Path(command[-1]).write_bytes(b"synthetic-jpeg-frame")
            return SimpleNamespace(stdout="", stderr="", returncode=0)
        raise AssertionError(f"unexpected command: {command}")

    def extract(self, **overrides):
        args = {
            "source_url": "https://example.org/video/sample",
            "author": "Example Author",
            "license_name": "CC-BY-4.0",
            "usage": "train",
            "category": "environment",
            "caption_ru": "Старинная улица с движущимися прохожими",
            "tags": ["street", "architecture", "motion"],
            "license_url": "https://creativecommons.org/licenses/by/4.0/",
            "license_verified": True,
        }
        args.update(overrides)
        with patch("prepare_video_references.subprocess.run", side_effect=self.mocked_run):
            return extract_video_references(
                self.video, self.output, sample_fps=1.0, max_frames=48, **args
            )

    def test_samples_timestamped_frames_and_writes_training_manifest(self):
        report = self.extract()
        self.assertEqual(report["frame_count"], 3)
        manifest = self.output / "video_frames_train.jsonl"
        rows = [json.loads(line) for line in manifest.read_text(encoding="utf-8").splitlines()]
        self.assertEqual([row["timestamp_seconds"] for row in rows], [0.0, 1.0, 2.0])
        self.assertTrue(all((self.output / row["file"]).is_file() for row in rows))
        self.assertTrue(all(len(row["sha256"]) == 64 for row in rows))
        self.assertTrue(all(row["license_verified"] is True for row in rows))
        self.assertTrue((self.output / "sample" / "video_report.json").is_file())

    def test_repeated_extraction_replaces_own_manifest_rows(self):
        self.extract()
        self.extract()
        manifest = self.output / "video_frames_train.jsonl"
        rows = [json.loads(line) for line in manifest.read_text(encoding="utf-8").splitlines()]
        self.assertEqual(len(rows), 3)
        self.assertEqual(len({row["id"] for row in rows}), 3)

    def test_study_only_video_does_not_enter_training_manifest(self):
        report = self.extract(
            usage="study_only",
            license_name="ALL-RIGHTS-RESERVED",
            license_url="",
            license_verified=False,
        )
        self.assertEqual(report["usage"], "study_only")
        self.assertFalse((self.output / "video_frames_train.jsonl").exists())
        self.assertTrue((self.output / "video_frames_study_only.jsonl").is_file())

    def test_rejects_unapproved_training_license_before_extraction(self):
        with self.assertRaisesRegex(ValueError, "not approved for training"):
            self.extract(license_name="ALL-RIGHTS-RESERVED")

    def test_rejects_non_https_source(self):
        with self.assertRaisesRegex(ValueError, "source_url must use HTTPS"):
            self.extract(source_url="http://example.org/video")

    def test_rejects_video_over_duration_limit(self):
        with patch(
            "prepare_video_references.probe_video",
            return_value=(601.0, {"streams": [{"codec_type": "video"}]}),
        ):
            with self.assertRaisesRegex(ValueError, "exceeds limit"):
                self.extract()

    def test_caps_frame_count_with_even_temporal_coverage(self):
        timestamps = sample_timestamps(20.0, 1.0, 4)
        self.assertEqual(len(timestamps), 4)
        self.assertEqual(timestamps[0], 0.0)
        self.assertGreater(timestamps[-1], 19.0)

    def test_rejects_invalid_sampling_rate(self):
        with self.assertRaisesRegex(ValueError, "sample_fps"):
            sample_timestamps(5.0, 11.0, 10)


if __name__ == "__main__":
    unittest.main()
