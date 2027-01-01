#!/usr/bin/env python3
"""Generate unreviewed temporal-event annotation proposals from extracted video frames.

The model proposes candidates only. This tool never marks events reviewed or training-ready.
"""
from __future__ import annotations

import argparse
import json
import math
import re
from pathlib import Path

MODEL_ID = "Qwen/Qwen3-VL-4B-Instruct"
MAX_SAFE_FRAMES = 8
ID_PATTERN = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}$")


def read_jsonl(path: Path) -> list[dict]:
    rows = []
    for line_no, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not raw.strip() or raw.lstrip().startswith("#"):
            continue
        try:
            row = json.loads(raw)
        except json.JSONDecodeError as exc:
            raise ValueError(f"{path}:{line_no}: invalid JSON: {exc.msg}") from exc
        if not isinstance(row, dict):
            raise ValueError(f"{path}:{line_no}: each row must be an object")
        rows.append(row)
    return rows


def extract_json_payload(text: str):
    """Parse a JSON array/object even when the model wraps it in markdown."""
    if not isinstance(text, str):
        raise ValueError("model output must be text")
    cleaned = re.sub(r"```(?:json)?", "", text, flags=re.IGNORECASE).replace("```", "").strip()
    decoder = json.JSONDecoder()
    for index, char in enumerate(cleaned):
        if char not in "[{":
            continue
        try:
            value, _ = decoder.raw_decode(cleaned[index:])
        except json.JSONDecodeError:
            continue
        if isinstance(value, dict):
            value = value.get("events", [])
        if isinstance(value, list):
            return value
    raise ValueError("model output does not contain a JSON event array")


def choose_frames(frames: list[dict], limit: int) -> list[dict]:
    if limit < 2 or limit > MAX_SAFE_FRAMES:
        raise ValueError(f"max_frames_per_clip must be between 2 and {MAX_SAFE_FRAMES}")
    ordered = sorted(frames, key=lambda row: float(row["timestamp_seconds"]))
    if len(ordered) <= limit:
        return ordered
    indices = [round(i * (len(ordered) - 1) / (limit - 1)) for i in range(limit)]
    return [ordered[index] for index in indices]


def normalize_candidates(raw_events, clip_id, clip_frames, annotator):
    if not ID_PATTERN.fullmatch(clip_id):
        raise ValueError(f"clip {clip_id}: clip ID is not compatible with the event schema")
    allowed = {str(frame["id"]): frame for frame in clip_frames}
    if not allowed:
        return []
    source = clip_frames[0]
    video_hash = str(source.get("video_sha256", "")).lower()
    hashes = {str(frame.get("video_sha256", "")).lower() for frame in clip_frames}
    if len(hashes) != 1 or not re.fullmatch(r"[0-9a-f]{64}", video_hash):
        raise ValueError(f"clip {clip_id}: invalid or inconsistent video_sha256 in frame manifest")
    durations = {float(frame["video_duration_seconds"]) for frame in clip_frames
                 if frame.get("video_duration_seconds") is not None}
    if len(durations) > 1 or any(not math.isfinite(value) or value <= 0 for value in durations):
        raise ValueError(f"clip {clip_id}: inconsistent source video duration metadata")
    duration_limit = next(iter(durations)) if durations else math.inf
    usage_values = {frame.get("usage") for frame in clip_frames}
    if len(usage_values) != 1 or next(iter(usage_values)) not in {"train", "study_only"}:
        raise ValueError(f"clip {clip_id}: inconsistent source usage")
    usage = next(iter(usage_values))
    candidates = []
    for index, event in enumerate(raw_events, 1):
        if not isinstance(event, dict):
            continue
        try:
            start = float(event["start_seconds"])
            end = float(event["end_seconds"])
            subject = str(event["subject_id"]).strip()
            action = str(event["action"]).strip()
            caption = str(event["caption_ru"]).strip()
            evidence = event["evidence_frame_ids"]
        except (KeyError, TypeError, ValueError):
            continue
        if (not math.isfinite(start) or not math.isfinite(end) or start < 0
                or end < start or end > duration_limit or not ID_PATTERN.fullmatch(subject)
                or not ID_PATTERN.fullmatch(action) or not caption):
            continue
        if not isinstance(evidence, list):
            continue
        evidence = list(dict.fromkeys(
            str(item) for item in evidence if str(item) in allowed
            and float(allowed[str(item)]["timestamp_seconds"]) >= start - 1.0
            and float(allowed[str(item)]["timestamp_seconds"]) <= end + 1.0
        ))
        if not evidence:
            continue
        object_id = event.get("object_id")
        if object_id is not None and (not isinstance(object_id, str) or not ID_PATTERN.fullmatch(object_id)):
            object_id = None
        before = event.get("state_before")
        after = event.get("state_after")
        if (before is None) != (after is None):
            before = after = None
        record = {
            "event_id": f"{clip_id}_proposal_{index:04d}",
            "clip_id": clip_id,
            "video_sha256": video_hash,
            "start_seconds": start,
            "end_seconds": end,
            "subject_id": subject,
            "action": action,
            "object_id": object_id,
            "relation": event.get("relation") if isinstance(event.get("relation"), str) else None,
            "state_before": before.strip() if isinstance(before, str) else None,
            "state_after": after.strip() if isinstance(after, str) else None,
            "caption_ru": caption,
            "annotator": annotator,
            "review_status": "draft",
            "evidence_frame_ids": evidence,
            "usage": usage,
        }
        candidates.append(record)
    return candidates


def model_family(model_id):
    normalized = model_id.lower()
    if "qwen3-vl" in normalized:
        return "qwen3"
    if "qwen2.5-vl" in normalized or "qwen2_5_vl" in normalized:
        return "qwen2.5"
    raise ValueError(f"Unsupported Qwen vision model family: {model_id}")


def load_qwen(model_id=MODEL_ID, load_in_4bit=True):
    try:
        import torch
        from transformers import AutoProcessor, BitsAndBytesConfig, Qwen2_5_VLForConditionalGeneration, Qwen3VLForConditionalGeneration
        from qwen_vl_utils import process_vision_info
    except ImportError as exc:
        raise RuntimeError("Install recent transformers, accelerate, bitsandbytes and qwen-vl-utils first") from exc
    family = model_family(model_id)
    model_class = Qwen3VLForConditionalGeneration if family == "qwen3" else Qwen2_5_VLForConditionalGeneration
    quantization = None
    if load_in_4bit:
        quantization = BitsAndBytesConfig(load_in_4bit=True, bnb_4bit_quant_type="nf4",
            bnb_4bit_compute_dtype=torch.float16, bnb_4bit_use_double_quant=True)
    model = model_class.from_pretrained(model_id, device_map="auto", dtype=torch.float16,
        quantization_config=quantization, low_cpu_mem_usage=True)
    pixel_multiple = 32 if family == "qwen3" else 28
    processor = AutoProcessor.from_pretrained(model_id, min_pixels=224 * pixel_multiple * pixel_multiple,
        max_pixels=448 * pixel_multiple * pixel_multiple)
    model.eval()
    return model, processor


def propose_for_clip(model, processor, clip_id, frames, root: Path, max_frames: int, model_id: str):
    from qwen_vl_utils import process_vision_info
    selected = choose_frames(frames, max_frames)
    content = []
    evidence_lines = []
    for frame in selected:
        relative = Path(str(frame["file"]))
        if relative.is_absolute() or ".." in relative.parts:
            raise ValueError(f"unsafe frame path: {relative}")
        image_path = (root / relative).resolve()
        root_resolved = root.resolve()
        if root_resolved not in image_path.parents or not image_path.is_file():
            raise ValueError(f"frame image missing or outside root: {relative}")
        frame_id = str(frame["id"])
        timestamp = float(frame["timestamp_seconds"])
        content.append({"type": "image", "image": image_path.as_uri()})
        content.append({"type": "text", "text": f"FRAME_ID={frame_id}; TIMESTAMP_SECONDS={timestamp:.3f}"})
        evidence_lines.append(f"{frame_id} at {timestamp:.3f}s")
    prompt = (
        "Analyze this ordered set of frames from one video clip. Propose only clearly visible "
        "physical events and object-state changes. Do not invent hidden causes, identities, or actions. "
        "If the frames do not support a clear event, return an empty array. Return JSON only: "
        '[{"start_seconds":0.0,"end_seconds":1.0,"subject_id":"person_01",'
        '"action":"opens","object_id":"door_01","relation":"interacts_with",'
        '"state_before":"closed","state_after":"open","caption_ru":"Человек открывает дверь",'
        '"evidence_frame_ids":["frame_id_1","frame_id_2"]}]. '
        "Use only these exact evidence frame IDs and timestamps: " + "; ".join(evidence_lines) +
        ". Times must lie within the clip. IDs should be stable within this clip. "
        "Use null for unknown object_id, relation, or state pair."
    )
    messages = [{"role": "user", "content": content + [{"type": "text", "text": prompt}]}]
    # Use Qwen's documented media preprocessing path for local frame URIs.
    text_prompt = processor.apply_chat_template(
        messages, tokenize=False, add_generation_prompt=True,
    )
    image_inputs, video_inputs = process_vision_info(messages, image_patch_size=16 if model_family(MODEL_ID) == "qwen3" else 14)
    inputs = processor(
        text=[text_prompt], images=image_inputs, videos=video_inputs,
        padding=True, return_tensors="pt", do_resize=False,
    ).to(model.device)
    generated = model.generate(**inputs, max_new_tokens=768, do_sample=False)
    generated = generated[0][inputs["input_ids"].shape[-1]:]
    response = processor.decode(generated, skip_special_tokens=True)
    raw_events = extract_json_payload(response)
    annotator = f"model:{model_id}"
    return normalize_candidates(raw_events, clip_id, selected, annotator), response


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--frame-manifest", type=Path, required=True)
    parser.add_argument("--frames-root", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--max-frames-per-clip", type=int, default=4)
    parser.add_argument("--max-clips", type=int, default=0, help="0 processes all clips")
    parser.add_argument("--model-id", default=MODEL_ID)
    parser.add_argument("--no-4bit", action="store_true")
    args = parser.parse_args(argv)
    rows = read_jsonl(args.frame_manifest)
    grouped = {}
    for row in rows:
        file_value = Path(str(row.get("file", "")))
        if file_value.is_absolute() or ".." in file_value.parts or len(file_value.parts) < 2:
            parser.error(f"unsafe frame path in manifest: {file_value}")
        grouped.setdefault(file_value.parts[0], []).append(row)
    clips = sorted(grouped)
    if args.max_clips:
        clips = clips[:args.max_clips]
    if not clips:
        parser.error("no clips found in frame manifest")
    model, processor = load_qwen(args.model_id, load_in_4bit=not args.no_4bit)
    all_candidates = []
    report_clips = []
    for clip_id in clips:
        candidates, response = propose_for_clip(
            model, processor, clip_id, grouped[clip_id], args.frames_root,
            args.max_frames_per_clip, args.model_id,
        )
        all_candidates.extend(candidates)
        report_clips.append({
            "clip_id": clip_id, "proposals": len(candidates),
            "model_response": response,
        })
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(
        "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in all_candidates),
        encoding="utf-8",
    )
    report_path = args.output.with_name(args.output.stem + "_report.json")
    report_path.write_text(json.dumps({
        "format": "ella_video_event_proposal_report", "version": 1,
        "model_id": args.model_id, "clips_processed": len(clips),
        "proposals": len(all_candidates),
        "note": "All proposals are draft-only and require human review. They are not training-ready.",
        "clips": report_clips,
    }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"clips_processed": len(clips), "proposals": len(all_candidates),
                      "output": str(args.output), "report": str(report_path)}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
