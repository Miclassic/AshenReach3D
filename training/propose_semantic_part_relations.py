#!/usr/bin/env python3
"""Propose draft semantic relations between visible 3D asset parts with Qwen3-VL."""
from __future__ import annotations

import argparse
import itertools
import json
import math
import re
import tempfile
from pathlib import Path

from propose_semantic_part_annotations import index_assets, load_qwen, parse_json

MODEL_ID = "Qwen/Qwen3-VL-4B-Instruct"
RELATIONS = {
    "attached_to", "supports", "covers", "inside", "above", "below",
    "left_of", "right_of", "front_of", "behind", "hinged_to",
    "rotates_around", "connects_to", "contains", "part_of", "adjacent_to",
}


def read_annotations(path: Path) -> list[dict]:
    rows = []
    for line_no, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not raw.strip():
            continue
        try:
            row = json.loads(raw)
        except json.JSONDecodeError as exc:
            raise ValueError(f"{path}:{line_no}: invalid JSON") from exc
        if not isinstance(row, dict) or row.get("format") != "ella_semantic_part_annotation_proposal":
            raise ValueError(f"{path}:{line_no}: unsupported semantic proposal record")
        if row.get("review_status") != "draft" or row.get("usage") != "study_only" or row.get("license_verified") is not False:
            raise ValueError(f"{path}:{line_no}: only unverified draft/study_only records are accepted")
        rows.append(row)
    if not rows:
        raise ValueError("no semantic proposal records found")
    return rows


def pair_gap(part_a: dict, part_b: dict) -> float:
    a_min, a_max = part_a.get("world_bounds_min"), part_a.get("world_bounds_max")
    b_min, b_max = part_b.get("world_bounds_min"), part_b.get("world_bounds_max")
    values = (a_min, a_max, b_min, b_max)
    if any(not isinstance(v, list) or len(v) != 3 for v in values):
        return math.inf
    if any(isinstance(x, bool) or not isinstance(x, (int, float)) or not math.isfinite(x)
           for row in values for x in row):
        return math.inf
    gaps = [max(0.0, b_min[i] - a_max[i], a_min[i] - b_max[i]) for i in range(3)]
    return math.sqrt(sum(x * x for x in gaps))


def candidate_pairs(asset: dict, annotated_ids: set[str], limit: int = 128) -> list[tuple[dict, dict]]:
    if limit < 1:
        raise ValueError("max_pairs must be positive")
    parts = [part for part in asset["parts"] if part["part_id"] in annotated_ids]
    ranked = []
    for left, right in itertools.combinations(parts, 2):
        same_source = left.get("source_object_name") == right.get("source_object_name")
        distance = pair_gap(left, right)
        ranked.append((0 if same_source and left.get("source_object_name") else 1, distance, left["part_id"], right["part_id"], left, right))
    ranked.sort(key=lambda row: row[:4])
    return [(row[4], row[5]) for row in ranked[:limit]]


def choose_pair_views(asset: dict, part_a_id: str, part_b_id: str, limit: int = 4) -> list[dict]:
    if not 1 <= limit <= 8:
        raise ValueError("max_views must be between 1 and 8")
    common = sorted(set(asset["masks"].get(part_a_id, {}))
                    & set(asset["masks"].get(part_b_id, {}))
                    & set(asset["rgb"]))
    if len(common) > limit:
        indexes = [round(i * (len(common) - 1) / (limit - 1)) for i in range(limit)] if limit > 1 else [len(common) // 2]
        common = [common[i] for i in indexes]
    return [{
        "view": view,
        "rgb": asset["rgb"][view],
        "mask_a": asset["folder"] / asset["masks"][part_a_id][view],
        "mask_b": asset["folder"] / asset["masks"][part_b_id][view],
    } for view in common]


def make_pair_evidence(row: dict, output_path: Path) -> Path:
    try:
        from PIL import Image
    except ImportError as exc:
        raise RuntimeError("Pillow is required") from exc
    with Image.open(row["rgb"]) as source, Image.open(row["mask_a"]) as a_source, Image.open(row["mask_b"]) as b_source:
        rgb = source.convert("RGB")
        mask_a, mask_b = a_source.convert("L"), b_source.convert("L")
        if rgb.size != mask_a.size or rgb.size != mask_b.size:
            raise ValueError("RGB and pair mask dimensions do not match")
        a_on = mask_a.point(lambda p: 255 if p >= 128 else 0)
        b_on = mask_b.point(lambda p: 255 if p >= 128 else 0)
        cyan = Image.blend(rgb, Image.new("RGB", rgb.size, (0, 220, 255)), 0.48)
        magenta = Image.blend(rgb, Image.new("RGB", rgb.size, (255, 0, 190)), 0.48)
        result = Image.composite(cyan, rgb, a_on)
        result = Image.composite(magenta, result, b_on)
        # Where both masks overlap, use white so the two identities are not conflated.
        from PIL import ImageChops
        both = ImageChops.multiply(a_on, b_on)
        result = Image.composite(Image.new("RGB", rgb.size, (255, 255, 255)), result, both)
        result.thumbnail((768, 768))
        output_path.parent.mkdir(parents=True, exist_ok=True)
        result.save(output_path, format="PNG", optimize=True)
    return output_path



def _evidence_slug(value: str) -> str:
    cleaned = re.sub(r"[^A-Za-z0-9_.-]+", "_", str(value)).strip("._-")
    return (cleaned[:64] or "item")


def save_review_contact_sheet(evidence: list[dict], output_dir: Path,
                              asset_id: str, part_a_id: str, part_b_id: str) -> Path:
    """Persist source RGB and cyan/magenta pair overlays for human review."""
    try:
        from PIL import Image, ImageDraw
    except ImportError as exc:
        raise RuntimeError("Pillow is required for visual review evidence") from exc
    if not evidence:
        raise ValueError("cannot create a review sheet without shared evidence views")
    pair_key = "__".join(sorted((part_a_id, part_b_id)))
    folder = output_dir / _evidence_slug(asset_id)
    folder.mkdir(parents=True, exist_ok=True)
    output_path = folder / f"{_evidence_slug(pair_key)}.jpg"
    thumb_size = (460, 330)
    header_height, row_height = 54, 370
    sheet = Image.new("RGB", (960, header_height + row_height * len(evidence)), "white")
    draw = ImageDraw.Draw(sheet)
    draw.text((16, 16), f"Asset: {asset_id} | Part A: {part_a_id} (cyan) | Part B: {part_b_id} (magenta)",
              fill=(20, 20, 20))
    with tempfile.TemporaryDirectory(prefix="ella-review-sheet-") as temp_dir:
        for index, row in enumerate(evidence):
            overlay_path = make_pair_evidence(row, Path(temp_dir) / f"overlay_{row['view']:02d}.png")
            y = header_height + index * row_height
            draw.text((16, y + 4), f"View {row['view']} — source RGB (left), highlighted evidence (right)",
                      fill=(20, 20, 20))
            with Image.open(row["rgb"]) as source, Image.open(overlay_path) as overlay:
                source_thumb = source.convert("RGB")
                overlay_thumb = overlay.convert("RGB")
                source_thumb.thumbnail(thumb_size)
                overlay_thumb.thumbnail(thumb_size)
                left_x = 16 + (thumb_size[0] - source_thumb.width) // 2
                right_x = 484 + (thumb_size[0] - overlay_thumb.width) // 2
                image_y = y + 30
                sheet.paste(source_thumb, (left_x, image_y))
                sheet.paste(overlay_thumb, (right_x, image_y))
    sheet.save(output_path, format="JPEG", quality=88, optimize=True)
    return output_path


def normalize_relation(raw: dict, part_a: dict, part_b: dict, evidence: list[dict]) -> dict | None:
    if not isinstance(raw, dict):
        return None
    relation = raw.get("relation")
    if relation is None:
        return None
    if not isinstance(relation, dict):
        return None
    subject = relation.get("subject_part_id")
    object_id = relation.get("object_part_id")
    predicate = relation.get("predicate")
    ids = {part_a["part_id"], part_b["part_id"]}
    if (not isinstance(subject, str) or not isinstance(object_id, str)
            or not isinstance(predicate, str) or subject not in ids or object_id not in ids
            or subject == object_id or predicate not in RELATIONS):
        return None
    confidence = relation.get("confidence")
    if isinstance(confidence, bool) or not isinstance(confidence, (int, float)) or not 0 <= confidence <= 1:
        confidence = None
    uncertainty = relation.get("uncertainty_ru")
    if not isinstance(uncertainty, str):
        uncertainty = None
    return {
        "subject_part_id": subject,
        "predicate": predicate,
        "object_part_id": object_id,
        "evidence_view_indices": [row["view"] for row in evidence],
        "model_confidence_unverified": confidence,
        "uncertainty_ru": uncertainty.strip()[:700] if uncertainty and uncertainty.strip() else None,
    }


def infer_relation(model, processor, asset: dict, part_a: dict, part_b: dict,
                   label_a: dict, label_b: dict, evidence: list[dict]) -> tuple[dict | None, str]:
    from qwen_vl_utils import process_vision_info
    with tempfile.TemporaryDirectory(prefix="ella-relation-evidence-") as directory:
        images = [make_pair_evidence(row, Path(directory) / f"pair_{row['view']:02d}.png") for row in evidence]
        content = []
        for index, path in enumerate(images):
            content.extend([
                {"type": "image", "image": path.as_uri()},
                {"type": "text", "text": f"View {evidence[index]['view']}: cyan = part A; magenta = part B; white = overlapping visible masks."},
            ])
        metadata = {
            "part_a": {"part_id": part_a["part_id"], "label_ru": label_a.get("label_ru"),
                       "functional_role": label_a.get("functional_role"),
                       "bounds_min": part_a.get("world_bounds_min"), "bounds_max": part_a.get("world_bounds_max")},
            "part_b": {"part_id": part_b["part_id"], "label_ru": label_b.get("label_ru"),
                       "functional_role": label_b.get("functional_role"),
                       "bounds_min": part_b.get("world_bounds_min"), "bounds_max": part_b.get("world_bounds_max")},
        }
        prompt = (
            "Determine whether a clear spatial or functional relation is supported between the two highlighted "
            "3D components. Use all views and metadata. Cyan is part A, magenta is part B. "
            "Return JSON only: {\"relation\": null} if no reliable relation is visible, otherwise "
            "{\"relation\":{\"subject_part_id\":\"one exact supplied part_id\","
            "\"predicate\":\"one allowed predicate\",\"object_part_id\":\"the other exact part_id\","
            "\"uncertainty_ru\":\"Russian explanation or empty\",\"confidence\":0.0}}. "
            "Allowed predicates: " + ", ".join(sorted(RELATIONS)) + ". "
            "Do not infer hidden fasteners, hinges, internal mechanisms, physical contact or function from appearance alone. "
            "Use attached_to/supports/hinged_to/rotates_around only when evidence supports them. "
            "If evidence is ambiguous, return relation null. Metadata: " + json.dumps(metadata, ensure_ascii=False)
        )
        content.append({"type": "text", "text": prompt})
        messages = [{"role": "user", "content": content}]
        prompt_text = processor.apply_chat_template(messages, tokenize=False, add_generation_prompt=True)
        image_inputs, video_inputs = process_vision_info(messages, image_patch_size=16)
        inputs = processor(text=[prompt_text], images=image_inputs, videos=video_inputs,
                           padding=True, return_tensors="pt", do_resize=False).to(model.device)
        output = model.generate(**inputs, max_new_tokens=260, do_sample=False)
        output = output[0][inputs["input_ids"].shape[-1]:]
        response = processor.decode(output, skip_special_tokens=True)
        raw = parse_json(response)
        return normalize_relation(raw, part_a, part_b, evidence), response


def write_checkpoint(output_path: Path, source_records: list[dict], relations_by_asset: dict[str, list[dict]],
                     report_rows: list[dict], model_id: str) -> None:
    records = []
    for source in source_records:
        row = dict(source)
        row["relations"] = relations_by_asset.get(row["asset_id"], [])
        row["relation_model_id"] = model_id
        row["limitations"] = list(dict.fromkeys(list(row.get("limitations", [])) + [
            "Relations are unreviewed Qwen3-VL proposals; evidence is visible-only.",
            "Confidence is uncalibrated; relations require human review."
        ]))
        records.append(row)
    output_path.parent.mkdir(parents=True, exist_ok=True)
    report_path = output_path.with_name(output_path.stem + "_report.json")
    tmp = output_path.with_name(output_path.name + ".tmp")
    report_tmp = report_path.with_name(report_path.name + ".tmp")
    tmp.write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in records), encoding="utf-8")
    tmp.replace(output_path)
    report_tmp.write_text(json.dumps({
        "format": "ella_semantic_relation_proposal_report", "version": 1,
        "model_id": model_id, "assets": len(records), "relations": sum(len(x) for x in relations_by_asset.values()),
        "review_status": "draft", "usage": "study_only", "pairs": report_rows,
        "note": "Inference only. Human review and license verification are mandatory."
    }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    report_tmp.replace(report_path)



def load_resume_state(output_path: Path, source_records: list[dict], assets: dict, model_id: str):
    report_path = output_path.with_name(output_path.stem + "_report.json")
    if not output_path.exists() and not report_path.exists():
        return {row["asset_id"]: [] for row in source_records}, [], set()
    if not output_path.is_file() or not report_path.is_file():
        raise ValueError("resume requires both relation JSONL and its report")
    sources = {row["asset_id"]: row for row in source_records}
    relations_by_asset = {asset_id: [] for asset_id in sources}
    for line_no, raw in enumerate(output_path.read_text(encoding="utf-8").splitlines(), 1):
        if not raw.strip():
            continue
        row = json.loads(raw)
        asset_id = row.get("asset_id") if isinstance(row, dict) else None
        if asset_id not in sources or row.get("source_sha256") != sources[asset_id].get("source_sha256"):
            raise ValueError(f"resume line {line_no}: unknown asset or changed source hash")
        if row.get("relation_model_id") != model_id:
            raise ValueError(f"resume line {line_no}: model_id differs")
        if row.get("review_status") != "draft" or row.get("usage") != "study_only" or row.get("license_verified") is not False:
            raise ValueError(f"resume line {line_no}: unsafe proposal state")
        part_ids = {part.get("part_id") for part in row.get("parts", []) if isinstance(part, dict)}
        relations = row.get("relations")
        if not isinstance(relations, list):
            raise ValueError(f"resume line {line_no}: relations must be an array")
        asset = assets[asset_id]
        for relation in relations:
            if not isinstance(relation, dict):
                raise ValueError(f"resume line {line_no}: invalid relation record")
            subject, object_id, predicate = (relation.get("subject_part_id"),
                relation.get("object_part_id"), relation.get("predicate"))
            views = relation.get("evidence_view_indices")
            if (not isinstance(subject, str) or not isinstance(object_id, str) or subject == object_id
                    or subject not in part_ids or object_id not in part_ids
                    or not isinstance(predicate, str) or predicate not in RELATIONS
                    or not isinstance(views, list) or not views):
                raise ValueError(f"resume line {line_no}: invalid relation endpoints or predicate")
            valid_views = set(asset["masks"].get(subject, {})) & set(asset["masks"].get(object_id, {})) & set(asset["rgb"])
            if any(not isinstance(view, int) or isinstance(view, bool) or view not in valid_views for view in views):
                raise ValueError(f"resume line {line_no}: invalid relation evidence view")
            relations_by_asset[asset_id].append(relation)
    report = json.loads(report_path.read_text(encoding="utf-8"))
    if not isinstance(report, dict) or report.get("format") != "ella_semantic_relation_proposal_report" or report.get("model_id") != model_id:
        raise ValueError("resume report is incompatible with this model or format")
    report_rows = report.get("pairs")
    if not isinstance(report_rows, list):
        raise ValueError("resume report pairs must be an array")
    completed = set()
    for item in report_rows:
        if not isinstance(item, dict):
            continue
        if item.get("status") in {"draft", "no_relation_or_invalid", "no_shared_evidence"}:
            a, b = item.get("part_a"), item.get("part_b")
            asset_id = item.get("asset_id")
            if isinstance(a, str) and isinstance(b, str) and isinstance(asset_id, str):
                completed.add((asset_id, *sorted((a, b))))
    return relations_by_asset, report_rows, completed


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--geometry-root", type=Path, required=True)
    parser.add_argument("--annotations", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--evidence-dir", type=Path, help="directory for persistent human-review contact sheets")
    parser.add_argument("--model-id", default=MODEL_ID)
    parser.add_argument("--max-views", type=int, default=4)
    parser.add_argument("--max-pairs", type=int, default=128)
    parser.add_argument("--limit-assets", type=int, default=20)
    parser.add_argument("--resume", action="store_true", help="resume from validated relation checkpoints")
    args = parser.parse_args(argv)
    if not 1 <= args.max_views <= 8 or args.max_pairs < 1 or args.limit_assets < 1:
        parser.error("max-views must be 1..8; other limits must be positive")
    assets = {asset["asset_id"]: asset for asset in index_assets(args.geometry_root)[:args.limit_assets]}
    records = read_annotations(args.annotations)
    if any(row.get("asset_id") not in assets for row in records):
        raise ValueError("annotation references an asset missing from geometry root")
    if len({row.get("asset_id") for row in records}) != len(records):
        raise ValueError("duplicate asset_id in semantic annotations")
    for row in records:
        if row.get("source_sha256") != assets[row["asset_id"]]["manifest"]["source_sha256"]:
            raise ValueError(f"{row['asset_id']}: source GLB hash changed")
    if args.resume:
        relations_by_asset, report, completed_pairs = load_resume_state(args.output, records, assets, args.model_id)
    else:
        relations_by_asset = {row["asset_id"]: [] for row in records}
        report, completed_pairs = [], set()
    evidence_root = args.evidence_dir or args.output.with_name(args.output.stem + "_evidence")
    model, processor = load_qwen(args.model_id)
    for record in records:
        asset = assets[record["asset_id"]]
        labels = {part.get("part_id"): part for part in record.get("parts", []) if isinstance(part, dict)}
        if not labels:
            report.append({"asset_id": record["asset_id"], "status": "no_semantic_parts"})
            write_checkpoint(args.output, records, relations_by_asset, report, args.model_id)
            continue
        pairs = candidate_pairs(asset, set(labels), args.max_pairs)
        for part_a, part_b in pairs:
            pair_key = (record["asset_id"], *sorted((part_a["part_id"], part_b["part_id"])))
            if pair_key in completed_pairs:
                continue
            evidence = choose_pair_views(asset, part_a["part_id"], part_b["part_id"], args.max_views)
            if not evidence:
                report.append({"asset_id": record["asset_id"], "part_a": part_a["part_id"],
                               "part_b": part_b["part_id"], "status": "no_shared_evidence"})
                write_checkpoint(args.output, records, relations_by_asset, report, args.model_id)
                completed_pairs.add(pair_key)
                continue
            evidence_file = save_review_contact_sheet(evidence, evidence_root, record["asset_id"],
                                                       part_a["part_id"], part_b["part_id"])
            try:
                relation, response = infer_relation(model, processor, asset, part_a, part_b,
                    labels[part_a["part_id"]], labels[part_b["part_id"]], evidence)
            except Exception as exc:
                report.append({"asset_id": record["asset_id"], "part_a": part_a["part_id"],
                               "part_b": part_b["part_id"], "status": "error", "error": str(exc)[:400], "evidence_file": str(evidence_file),
                               "evidence_view_indices": [row["view"] for row in evidence]})
                write_checkpoint(args.output, records, relations_by_asset, report, args.model_id)
                continue
            if relation is None:
                report.append({"asset_id": record["asset_id"], "part_a": part_a["part_id"],
                               "part_b": part_b["part_id"], "status": "no_relation_or_invalid",
                               "response": response[:700], "evidence_file": str(evidence_file),
                               "evidence_view_indices": [row["view"] for row in evidence]})
            else:
                relations_by_asset[record["asset_id"]].append(relation)
                report.append({"asset_id": record["asset_id"], "part_a": part_a["part_id"],
                               "part_b": part_b["part_id"], "status": "draft",
                               "predicate": relation["predicate"],
                               "subject_part_id": relation["subject_part_id"],
                               "object_part_id": relation["object_part_id"], "evidence_file": str(evidence_file),
                               "evidence_view_indices": [row["view"] for row in evidence]})
            write_checkpoint(args.output, records, relations_by_asset, report, args.model_id)
            if report[-1]["status"] != "error":
                completed_pairs.add(pair_key)
    write_checkpoint(args.output, records, relations_by_asset, report, args.model_id)
    report_path = args.output.with_name(args.output.stem + "_report.json")
    print(json.dumps({"assets": len(records),
                      "relations": sum(len(x) for x in relations_by_asset.values()),
                      "report": str(report_path)}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
