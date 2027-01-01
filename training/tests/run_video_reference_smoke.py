#!/usr/bin/env python3
"""End-to-end smoke test for timestamped video extraction using local FFmpeg."""
import json
import subprocess
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from prepare_video_references import extract_video_references
from validate_art_references import validate_manifest


def main():
    with tempfile.TemporaryDirectory(prefix="ella-video-smoke-") as temp:
        root = Path(temp)
        video = root / "synthetic.mp4"
        subprocess.run([
            "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
            "-f", "lavfi", "-i", "color=c=0x789abc:s=96x64:d=2.2:r=2",
            "-an", "-c:v", "libx264", "-pix_fmt", "yuv420p", str(video),
        ], check=True, capture_output=True, text=True)
        output = root / "frames"
        report = extract_video_references(
            video, output,
            source_url="https://example.org/synthetic-video",
            author="Ella CI synthetic fixture",
            license_name="CC0-1.0",
            license_url="https://creativecommons.org/publicdomain/zero/1.0/",
            license_verified=True,
            usage="train",
            category="environment",
            caption_ru="Синтетический тестовый видеокадр",
            tags=["synthetic", "ci", "video"],
            sample_fps=1.0,
            max_frames=8,
        )
        manifest = output / report["manifest"]
        training, study_only = validate_manifest(manifest, output)
        assert report["frame_count"] >= 2, report
        assert len(training) == report["frame_count"], len(training)
        assert not study_only
        assert all((output / item["file"]).is_file() for item in training)
        assert all(len(item["sha256"]) == 64 for item in training)
        print(json.dumps({
            "status": "success",
            "frames": len(training),
            "timestamps": [item["timestamp_seconds"] for item in training],
            "validated_by_art_reference_manifest": True,
        }))


if __name__ == "__main__":
    main()
