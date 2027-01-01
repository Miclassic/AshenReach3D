#!/usr/bin/env python3
"""Validate human-reviewed temporal event annotations against extracted video frames.

This tool does not recognize actions automatically. It validates annotations authored
by a person or produced by a separately verified annotation system.
"""
from __future__ import annotations

import argparse
import json
import math
import re
from pathlib import Path

ID_PATTERN = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}$")
USAGES = {"train", "study_only"}
REVIEW_STATES = {"draft", "reviewed"}


def _read_jsonl(path: Path) -> list[dict]:
    rows = []
    for line_no, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not raw.strip() or raw.lstrip().startswith("#"):
            continue
        try:
            item = json.loads(raw)
        except json.JSONDecodeError as exc:
            raise ValueError(f"{path}:{line_no}: invalid JSON: {exc.msg}") from exc
        if not isinstance(item, dict):
            raise ValueError(f"{path}:{line_no}: each record must be a JSON object")
        rows.append(item)
    return rows


def _required_text(item: dict, key: str, line_no: int) -> str:
    value = item.get(key)
    if not isinstance(value, str) or not value.strip():
        raise ValueError(f"line {line_no}: {key} must be a non-empty string")
    return value.strip()


def validate_event_annotations(
    frame_manifest: Path,
    annotations: Path,
    *,
    evidence_tolerance_seconds: float = 1.0,
) -> tuple[list[dict], list[dict]]:
    if evidence_tolerance_seconds < 0:
        raise ValueError("evidence_tolerance_seconds must not be negative")

    frames = _read_jsonl(frame_manifest)
    frame_by_id = {}
    frames_by_clip = {}
    for line_no, frame in enumerate(frames, 1):
        frame_id = _required_text(frame, "id", line_no)
        file_value = _required_text(frame, "file", line_no)
        file_parts = Path(file_value).parts
        if len(file_parts) < 2 or Path(file_value).is_absolute() or ".." in file_parts:
            raise ValueError(f"frame {frame_id}: file must be a relative clip/frame path")
        clip_id = file_parts[0]
        timestamp = frame.get("timestamp_seconds")
        if not isinstance(timestamp, (int, float)) or isinstance(timestamp, bool):
            raise ValueError(f"frame {frame_id}: timestamp_seconds must be numeric")
        if frame_id in frame_by_id:
            raise ValueError(f"duplicate frame id: {frame_id}")
        frame_by_id[frame_id] = frame
        frames_by_clip.setdefault(clip_id, []).append(frame)

    training, study_only = [], []
    seen_events = set()
    for line_no, event in enumerate(_read_jsonl(annotations), 1):
        event_id = _required_text(event, "event_id", line_no)
        if not ID_PATTERN.fullmatch(event_id):
            raise ValueError(f"line {line_no}: invalid event_id")
        if event_id in seen_events:
            raise ValueError(f"line {line_no}: duplicate event_id {event_id}")
        seen_events.add(event_id)

        clip_id = _required_text(event, "clip_id", line_no)
        clip_frames = frames_by_clip.get(clip_id, [])
        if not clip_frames:
            raise ValueError(f"line {line_no}: no extracted frames found for clip {clip_id}")
        clip_file = str(clip_frames[0].get("video_source_file", ""))
        video_hash = _required_text(event, "video_sha256", line_no).lower()
        known_hashes = {str(frame.get("video_sha256", "")).lower() for frame in clip_frames}
        if video_hash not in known_hashes or len(video_hash) != 64:
            raise ValueError(f"line {line_no}: video_sha256 does not match frame manifest")

        start = event.get("start_seconds")
        end = event.get("end_seconds")
        if (not isinstance(start, (int, float)) or isinstance(start, bool)
                or not isinstance(end, (int, float)) or isinstance(end, bool)):
            raise ValueError(f"line {line_no}: start_seconds and end_seconds must be numeric")
        duration_values = {
            float(frame["video_duration_seconds"])
            for frame in clip_frames if frame.get("video_duration_seconds") is not None
        }
        if len(duration_values) > 1 or any(not math.isfinite(value) or value <= 0 for value in duration_values):
            raise ValueError(f"line {line_no}: inconsistent source video duration metadata")
        if duration_values:
            duration_limit = next(iter(duration_values))
        else:
            # Backward compatibility for frame manifests created before duration metadata existed.
            duration = max(float(frame.get("timestamp_seconds", 0)) for frame in clip_frames)
            duration_limit = duration + evidence_tolerance_seconds
        if not math.isfinite(float(start)) or not math.isfinite(float(end)) or start < 0 or end < start:
            raise ValueError(f"line {line_no}: invalid event time interval")
        if end > duration_limit:
            raise ValueError(f"line {line_no}: event ends beyond available clip evidence")

        subject_id = _required_text(event, "subject_id", line_no)
        action = _required_text(event, "action", line_no)
        caption = _required_text(event, "caption_ru", line_no)
        annotator = _required_text(event, "annotator", line_no)
        if not ID_PATTERN.fullmatch(subject_id):
            raise ValueError(f"line {line_no}: invalid subject_id")
        object_id = event.get("object_id")
        if object_id is not None and (not isinstance(object_id, str) or not ID_PATTERN.fullmatch(object_id)):
            raise ValueError(f"line {line_no}: invalid object_id")

        before = event.get("state_before")
        after = event.get("state_after")
        if (before is None) != (after is None):
            raise ValueError(f"line {line_no}: state_before and state_after must be supplied together")
        for key, value in (("state_before", before), ("state_after", after)):
            if value is not None and (not isinstance(value, str) or not value.strip()):
                raise ValueError(f"line {line_no}: {key} must be a non-empty string when supplied")

        evidence_ids = event.get("evidence_frame_ids")
        if not isinstance(evidence_ids, list) or not evidence_ids or not all(isinstance(x, str) for x in evidence_ids):
            raise ValueError(f"line {line_no}: evidence_frame_ids must be a non-empty string list")
        if len(set(evidence_ids)) != len(evidence_ids):
            raise ValueError(f"line {line_no}: duplicate evidence frame ids")
        evidence = []
        for frame_id in evidence_ids:
            frame = frame_by_id.get(frame_id)
            if frame is None or frame not in clip_frames:
                raise ValueError(f"line {line_no}: evidence frame {frame_id} does not belong to this clip")
            frame_time = float(frame["timestamp_seconds"])
            if frame_time < float(start) - evidence_tolerance_seconds or frame_time > float(end) + evidence_tolerance_seconds:
                raise ValueError(f"line {line_no}: evidence frame {frame_id} is outside event interval")
            evidence.append(frame)

        review_status = event.get("review_status", "draft")
        if review_status not in REVIEW_STATES:
            raise ValueError(f"line {line_no}: review_status must be draft or reviewed")
        frame_usages = {frame.get("usage") for frame in clip_frames}
        if len(frame_usages) != 1 or next(iter(frame_usages)) not in USAGES:
            raise ValueError(f"line {line_no}: inconsistent or invalid source usage")
        usage = next(iter(frame_usages))
        if usage == "train":
            if review_status != "reviewed":
                raise ValueError(f"line {line_no}: training events must be reviewed")
            if any(frame.get("license_verified") is not True for frame in clip_frames):
                raise ValueError(f"line {line_no}: training event source lacks verified license metadata")

        normalized = {
            "format": "ella_temporal_event",
            "version": 1,
            "event_id": event_id,
            "clip_id": clip_id,
            "video_source_file": clip_file,
            "video_sha256": video_hash,
            "start_seconds": round(float(start), 3),
            "end_seconds": round(float(end), 3),
            "subject_id": subject_id,
            "action": action,
            "object_id": object_id,
            "relation": event.get("relation"),
            "state_before": before.strip() if isinstance(before, str) else None,
            "state_after": after.strip() if isinstance(after, str) else None,
            "caption_ru": caption,
            "annotator": annotator,
            "review_status": review_status,
            "usage": usage,
            "evidence_frame_ids": evidence_ids,
            "source_url": clip_frames[0].get("source_url"),
            "author": clip_frames[0].get("author"),
            "license": clip_frames[0].get("license"),
            "license_url": clip_frames[0].get("license_url"),
            "license_verified": clip_frames[0].get("license_verified") is True,
        }
        if usage == "train":
            training.append(normalized)
        else:
            study_only.append(normalized)

    return training, study_only


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--frame-manifest", type=Path, required=True)
    parser.add_argument("--annotations", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--evidence-tolerance-seconds", type=float, default=1.0)
    args = parser.parse_args(argv)
    if not args.frame_manifest.is_file():
        parser.error(f"frame manifest not found: {args.frame_manifest}")
    if not args.annotations.is_file():
        parser.error(f"annotations not found: {args.annotations}")
    try:
        training, study_only = validate_event_annotations(
            args.frame_manifest, args.annotations,
            evidence_tolerance_seconds=args.evidence_tolerance_seconds,
        )
    except (OSError, ValueError) as exc:
        parser.error(str(exc))

    args.output_dir.mkdir(parents=True, exist_ok=True)
    (args.output_dir / "video_events_train.jsonl").write_text(
        "".join(json.dumps(item, ensure_ascii=False) + "\n" for item in training),
        encoding="utf-8",
    )
    (args.output_dir / "video_events_study_only.jsonl").write_text(
        "".join(json.dumps(item, ensure_ascii=False) + "\n" for item in study_only),
        encoding="utf-8",
    )
    report = {
        "format": "ella_temporal_event_report",
        "version": 1,
        "training_events": len(training),
        "study_only_events": len(study_only),
        "note": "Events are validated annotations, not automatically recognized video actions.",
    }
    (args.output_dir / "video_event_report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    print(json.dumps(report, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
