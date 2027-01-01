#!/usr/bin/env python3
"""Extract timestamped still frames from a reviewed local video for Ella datasets.

This tool does not download videos, infer scene semantics, or grant training rights.
It only extracts frames and preserves provenance/licensing metadata.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import re
import subprocess
from pathlib import Path
from urllib.parse import urlparse

TRAINING_LICENSES = {"CC0", "CC0-1.0", "CC-BY-4.0", "PUBLIC-DOMAIN"}
USAGES = {"train", "study_only"}
CATEGORIES = {
    "architecture", "environment", "prop", "furniture", "material",
    "lighting", "composition", "character", "surface_detail",
}
VIDEO_SUFFIXES = {".mp4", ".mkv", ".mov", ".webm"}


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def is_https(value: str) -> bool:
    parsed = urlparse(value)
    return parsed.scheme == "https" and bool(parsed.netloc)


def probe_video(path: Path, ffprobe: str = "ffprobe") -> tuple[float, dict]:
    command = [
        ffprobe, "-v", "error", "-show_entries",
        "format=duration:stream=codec_type,width,height", "-of", "json", str(path),
    ]
    result = subprocess.run(command, check=True, capture_output=True, text=True)
    try:
        metadata = json.loads(result.stdout)
        duration = float(metadata["format"]["duration"])
    except (KeyError, TypeError, ValueError, json.JSONDecodeError) as exc:
        raise ValueError("ffprobe returned invalid video metadata") from exc
    streams = metadata.get("streams", [])
    if duration <= 0 or not any(item.get("codec_type") == "video" for item in streams):
        raise ValueError("input does not contain a valid video stream with positive duration")
    return duration, metadata


def sample_timestamps(duration: float, sample_fps: float, max_frames: int) -> list[float]:
    if not math.isfinite(duration) or duration <= 0:
        raise ValueError("duration must be finite and positive")
    if not math.isfinite(sample_fps) or not 0 < sample_fps <= 10:
        raise ValueError("sample_fps must be greater than 0 and no more than 10")
    if max_frames < 1:
        raise ValueError("max_frames must be positive")
    count = max(1, int(math.ceil(duration * sample_fps)))
    if count > max_frames:
        count = max_frames
        if count == 1:
            return [0.0]
        return [round((duration - min(0.001, duration / 2)) * i / (count - 1), 3)
                for i in range(count)]
    return [round(i / sample_fps, 3) for i in range(count)]


def safe_slug(value: str) -> str:
    slug = re.sub(r"[^A-Za-z0-9_-]+", "_", value).strip("_")
    return slug[:80] or "video"


def extract_video_references(
    video: Path,
    output_dir: Path,
    *,
    source_url: str,
    author: str,
    license_name: str,
    usage: str,
    category: str,
    caption_ru: str,
    tags: list[str],
    license_url: str = "",
    license_verified: bool = False,
    sample_fps: float = 1.0,
    max_frames: int = 48,
    max_duration: float = 600.0,
    ffmpeg: str = "ffmpeg",
    ffprobe: str = "ffprobe",
) -> dict:
    video = video.resolve()
    output_dir = output_dir.resolve()
    if not video.is_file() or video.suffix.lower() not in VIDEO_SUFFIXES:
        raise ValueError("video must be an existing MP4, MKV, MOV, or WEBM file")
    if not is_https(source_url):
        raise ValueError("source_url must use HTTPS")
    if not author.strip() or not caption_ru.strip() or not tags:
        raise ValueError("author, caption_ru, and at least one tag are required")
    if usage not in USAGES:
        raise ValueError("usage must be train or study_only")
    if category not in CATEGORIES:
        raise ValueError(f"unsupported category: {category}")
    normalized_license = license_name.strip().upper()
    if not normalized_license:
        raise ValueError("license is required")
    if usage == "train":
        if normalized_license not in TRAINING_LICENSES:
            raise ValueError(f"license {normalized_license} is not approved for training")
        if not license_verified or not is_https(license_url):
            raise ValueError("training requires license_verified and an HTTPS license_url")

    duration, probe = probe_video(video, ffprobe)
    if duration > max_duration:
        raise ValueError(f"video duration {duration:.3f}s exceeds limit {max_duration:.3f}s")

    clip_id = safe_slug(video.stem)
    clip_dir = output_dir / clip_id
    clip_dir.mkdir(parents=True, exist_ok=True)
    video_hash = sha256_file(video)
    timestamps = sample_timestamps(duration, sample_fps, max_frames)
    records = []

    for index, timestamp in enumerate(timestamps):
        frame_name = f"frame_{index:04d}_{int(timestamp * 1000):09d}ms.jpg"
        frame_path = clip_dir / frame_name
        command = [
            ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
            "-ss", f"{timestamp:.3f}", "-i", str(video),
            "-frames:v", "1", "-q:v", "2", str(frame_path),
        ]
        subprocess.run(command, check=True, capture_output=True, text=True)
        if not frame_path.is_file() or frame_path.stat().st_size == 0:
            raise RuntimeError(f"ffmpeg did not create frame: {frame_path.name}")
        record = {
            "id": f"{clip_id}_{index:04d}",
            "file": f"{clip_id}/{frame_name}",
            "source_url": source_url,
            "author": author,
            "license": normalized_license,
            "usage": usage,
            "category": category,
            "caption_ru": f"{caption_ru.strip()} (кадр {timestamp:.3f} с)",
            "tags": tags,
            "sha256": sha256_file(frame_path),
            "video_source_file": video.name,
            "video_sha256": video_hash,
            "video_duration_seconds": round(duration, 3),
            "timestamp_seconds": timestamp,
        }
        if license_url:
            record["license_url"] = license_url
        if license_verified:
            record["license_verified"] = True
        records.append(record)

    expected_frames = {record["file"].split("/", 1)[1] for record in records}
    for stale_frame in clip_dir.glob("frame_*.jpg"):
        if stale_frame.name not in expected_frames:
            stale_frame.unlink()

    manifest_name = "video_frames_train.jsonl" if usage == "train" else "video_frames_study_only.jsonl"
    manifest_path = output_dir / manifest_name
    preserved = []
    if manifest_path.is_file():
        for line in manifest_path.read_text(encoding="utf-8").splitlines():
            if not line.strip():
                continue
            existing = json.loads(line)
            if not str(existing.get("id", "")).startswith(f"{clip_id}_"):
                preserved.append(existing)
    with manifest_path.open("w", encoding="utf-8") as stream:
        for record in preserved + records:
            stream.write(json.dumps(record, ensure_ascii=False) + "\n")

    report = {
        "format": "ella_video_frame_extraction",
        "version": 1,
        "source_video": video.name,
        "source_video_sha256": video_hash,
        "duration_seconds": round(duration, 3),
        "sample_fps": sample_fps,
        "frame_count": len(records),
        "usage": usage,
        "category": category,
        "manifest": manifest_name,
        "note": "Frames are extracted only; no semantic video understanding or license verification is performed.",
    }
    (clip_dir / "video_report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    return report


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--video", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--source-url", required=True)
    parser.add_argument("--author", required=True)
    parser.add_argument("--license", dest="license_name", required=True)
    parser.add_argument("--license-url", default="")
    parser.add_argument("--license-verified", action="store_true")
    parser.add_argument("--usage", choices=sorted(USAGES), required=True)
    parser.add_argument("--category", choices=sorted(CATEGORIES), required=True)
    parser.add_argument("--caption-ru", required=True)
    parser.add_argument("--tag", action="append", dest="tags", required=True)
    parser.add_argument("--sample-fps", type=float, default=1.0)
    parser.add_argument("--max-frames", type=int, default=48)
    parser.add_argument("--max-duration", type=float, default=600.0)
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--ffprobe", default="ffprobe")
    args = parser.parse_args(argv)
    try:
        report = extract_video_references(
            args.video, args.output, source_url=args.source_url, author=args.author,
            license_name=args.license_name, usage=args.usage, category=args.category,
            caption_ru=args.caption_ru, tags=args.tags, license_url=args.license_url,
            license_verified=args.license_verified, sample_fps=args.sample_fps,
            max_frames=args.max_frames, max_duration=args.max_duration,
            ffmpeg=args.ffmpeg, ffprobe=args.ffprobe,
        )
    except (OSError, ValueError, subprocess.CalledProcessError, RuntimeError) as exc:
        parser.error(str(exc))
    print(json.dumps(report, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
