#!/usr/bin/env python3
"""Qwen3-VL semantic part proposal generator."""
import argparse
import json
import re
import tempfile
from pathlib import Path, PurePosixPath

MODEL_ID = "Qwen/Qwen3-VL-4B-Instruct"
HASH_RE = re.compile(r"^[0-9a-f]{64}$")
ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}$")

def safe_path(value, where):
    if not isinstance(value, str) or "\\" in value:
        raise ValueError(f"{where}: unsafe path")
    path = PurePosixPath(value)
    if path.is_absolute() or not path.parts:
        raise ValueError(f"{where}: unsafe path")
    if any(x in {"", ".", ".."} for x in path.parts):
        raise ValueError(f"{where}: unsafe path")
    return Path(*path.parts)

def index_assets(root):
    root = root.resolve()
    if not root.is_dir():
        raise ValueError("geometry root does not exist")
    assets = []
    for manifest_path in sorted(root.rglob("parts_geometry.json")):
        folder = manifest_path.parent.resolve()
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        if manifest.get("format") != "ella_part_geometry_dataset" or manifest.get("version") != 1:
            raise ValueError(f"{manifest_path}: unsupported manifest")
        digest = manifest.get("source_sha256")
        parts = manifest.get("parts")
        rgb = manifest.get("rgb_views")
        masks = manifest.get("visible_part_masks")
        if not isinstance(digest, str) or not HASH_RE.fullmatch(digest):
            raise ValueError("invalid source SHA-256")
        if not isinstance(parts, list) or not parts or not isinstance(rgb, list) or not rgb or not isinstance(masks, list):
            raise ValueError("RGB views and visible masks are required; regenerate with updated Blender worker")
        ids = [p.get("part_id") for p in parts if isinstance(p, dict)]
        if len(ids) != len(parts) or len(set(ids)) != len(ids) or any(not isinstance(x, str) or not ID_RE.fullmatch(x) for x in ids):
            raise ValueError("invalid or duplicate part IDs")
        rgb_by_view = {}
        for row in rgb:
            if not isinstance(row, dict):
                raise ValueError("RGB view record must be an object")
            view = row.get("view_index")
            if not isinstance(view, int) or isinstance(view, bool) or view < 0 or view in rgb_by_view:
                raise ValueError("invalid RGB view index")
            rel = safe_path(row.get("file"), str(manifest_path))
            full = (folder / rel).resolve()
            if not full.is_relative_to(folder) or not full.is_file():
                raise ValueError("RGB view is missing or outside asset folder")
            rgb_by_view[view] = full
        masks_by_part = {}
        for row in masks:
            if not isinstance(row, dict):
                raise ValueError("visible part mask record must be an object")
            part_id, view = row.get("part_id"), row.get("view_index")
            if part_id not in ids or not isinstance(view, int) or isinstance(view, bool) or view < 0:
                raise ValueError("invalid mask reference")
            rel = safe_path(row.get("file"), str(manifest_path))
            full = (folder / rel).resolve()
            if not full.is_relative_to(folder) or not full.is_file():
                raise ValueError("mask is missing or outside asset folder")
            if view in masks_by_part.setdefault(part_id, {}):
                raise ValueError("duplicate mask")
            masks_by_part[part_id][view] = rel.as_posix()
        assets.append({"asset_id": folder.relative_to(root).as_posix(), "folder": folder,
                       "manifest": manifest, "parts": parts, "rgb": rgb_by_view, "masks": masks_by_part})
    if not assets:
        raise ValueError("no parts_geometry.json files found")
    return assets

def choose_views(asset, part_id, limit=4):
    if not 1 <= limit <= 8:
        raise ValueError("max_views must be between 1 and 8")
    common = sorted(set(asset["masks"].get(part_id, {})) & set(asset["rgb"]))
    if len(common) > limit:
        indexes = [round(i * (len(common)-1) / (limit-1)) for i in range(limit)] if limit > 1 else [len(common)//2]
        common = [common[i] for i in indexes]
    return [{"view": v, "rgb": asset["rgb"][v], "mask": asset["folder"] / asset["masks"][part_id][v],
             "mask_relative": asset["masks"][part_id][v]} for v in common]

def make_evidence(rgb_path, mask_path, output_path):
    try:
        from PIL import Image
    except ImportError as exc:
        raise RuntimeError("Pillow is required") from exc
    with Image.open(rgb_path) as source, Image.open(mask_path) as mask_source:
        rgb, mask = source.convert("RGB"), mask_source.convert("L")
        if rgb.size != mask.size:
            raise ValueError("RGB and mask dimensions do not match")
        tint = Image.new("RGB", rgb.size, (0, 220, 255))
        highlighted = Image.blend(rgb, tint, 0.42)
        composite = Image.composite(highlighted, rgb, mask.point(lambda p: 255 if p >= 128 else 0))
        composite.thumbnail((768, 768))
        output_path.parent.mkdir(parents=True, exist_ok=True)
        composite.save(output_path, format="PNG", optimize=True)
    return output_path

def parse_json(text):
    if not isinstance(text, str):
        raise ValueError("model output must be text")
    cleaned = re.sub(r"\x60{3}(?:json)?", "", text, flags=re.I).replace("\x60\x60\x60", "").strip()
    decoder = json.JSONDecoder()
    for i, char in enumerate(cleaned):
        if char not in "{[":
            continue
        try:
            value, _ = decoder.raw_decode(cleaned[i:])
        except json.JSONDecodeError:
            continue
        if isinstance(value, list):
            value = value[0] if value and isinstance(value[0], dict) else {}
        if isinstance(value, dict):
            return value
    raise ValueError("no JSON object in model response")

def normalize(raw, part, evidence):
    if not isinstance(raw, dict):
        return None
    def clean(key, limit):
        value = raw.get(key)
        return value.strip()[:limit] if isinstance(value, str) and value.strip() else None
    fields = {"semantic_label": clean("semantic_label", 120), "label_ru": clean("label_ru", 160),
              "functional_role": clean("functional_role", 300), "description_ru": clean("description_ru", 1200)}
    if not all(fields.values()):
        return None
    confidence = raw.get("confidence")
    if isinstance(confidence, bool) or not isinstance(confidence, (int, float)) or not 0 <= confidence <= 1:
        confidence = None
    fields.update({"part_id": part["part_id"],
                   "evidence_mask_files": list(dict.fromkeys(x["mask_relative"] for x in evidence)),
                   "model_confidence_unverified": confidence,
                   "uncertainty_ru": clean("uncertainty_ru", 700)})
    return fields

def build_record(asset, labels, model_id):
    if not labels:
        return None
    return {"format": "ella_semantic_part_annotation_proposal", "version": 1,
            "asset_id": asset["asset_id"], "source_file": asset["manifest"].get("source_file"),
            "source_sha256": asset["manifest"]["source_sha256"],
            "usage": "study_only", "license": "UNVERIFIED", "license_verified": False,
            "license_url": None, "source_url": None, "attribution": None,
            "review_status": "draft", "reviewer": "model-proposal:" + model_id,
            "annotation_scope": "all_parts" if len(labels) == len(asset["parts"]) else "selected_parts",
            "model_id": model_id, "parts": labels, "relations": [],
            "limitations": ["Unreviewed proposals, not ground truth.",
                            "Confidence is uncalibrated model self-assessment.",
                            "Relations are not inferred in this pass.",
                            "License is unverified; usage remains study_only."]}

def load_resume_records(output_path, assets, model_id):
    """Load and validate prior draft records before resuming an interrupted run."""
    if not output_path.is_file():
        return {}
    assets_by_id = {asset["asset_id"]: asset for asset in assets}
    resumed = {}
    for line_no, raw_line in enumerate(output_path.read_text(encoding="utf-8").splitlines(), 1):
        if not raw_line.strip():
            continue
        try:
            record = json.loads(raw_line)
        except json.JSONDecodeError as exc:
            raise ValueError(f"resume file line {line_no}: invalid JSON") from exc
        if not isinstance(record, dict) or record.get("format") != "ella_semantic_part_annotation_proposal" or record.get("version") != 1:
            raise ValueError(f"resume file line {line_no}: unsupported proposal record")
        asset_id = record.get("asset_id")
        if asset_id not in assets_by_id or asset_id in resumed:
            raise ValueError(f"resume file line {line_no}: unknown or duplicate asset_id")
        asset = assets_by_id[asset_id]
        if record.get("source_sha256") != asset["manifest"]["source_sha256"]:
            raise ValueError(f"resume file line {line_no}: source GLB hash changed")
        if record.get("model_id") != model_id:
            raise ValueError(f"resume file line {line_no}: model_id differs; use the original model or start a fresh output")
        if (record.get("review_status") != "draft" or record.get("usage") != "study_only"
                or record.get("license") != "UNVERIFIED" or record.get("license_verified") is not False):
            raise ValueError(f"resume file line {line_no}: unsafe proposal state")
        raw_parts = record.get("parts")
        if not isinstance(raw_parts, list):
            raise ValueError(f"resume file line {line_no}: parts must be an array")
        parts_by_id = {part["part_id"]: part for part in asset["parts"]}
        labels = {}
        for part_row in raw_parts:
            if not isinstance(part_row, dict):
                raise ValueError(f"resume file line {line_no}: part must be an object")
            part_id = part_row.get("part_id")
            part = parts_by_id.get(part_id)
            evidence_paths = part_row.get("evidence_mask_files")
            allowed = set(asset["masks"].get(part_id, {}).values())
            if part is None or part_id in labels or not isinstance(evidence_paths, list) or not evidence_paths:
                raise ValueError(f"resume file line {line_no}: invalid or duplicate part proposal")
            if any(not isinstance(path, str) or path not in allowed for path in evidence_paths):
                raise ValueError(f"resume file line {line_no}: evidence mask does not belong to the part")
            evidence = [{"mask_relative": path} for path in evidence_paths]
            normalized = normalize(part_row, part, evidence)
            if normalized is None:
                raise ValueError(f"resume file line {line_no}: incomplete part proposal")
            labels[part_id] = normalized
        resumed[asset_id] = labels
    return resumed


def write_checkpoint(output_path, assets, labels_by_asset, report_rows, model_id):
    """Atomically persist all completed draft proposals and the progress report."""
    records = []
    for asset in assets:
        labels = list(labels_by_asset.get(asset["asset_id"], {}).values())
        record = build_record(asset, labels, model_id)
        if record:
            records.append(record)
    output_path.parent.mkdir(parents=True, exist_ok=True)
    report_path = output_path.with_name(output_path.stem + "_report.json")
    output_tmp = output_path.with_name(output_path.name + ".tmp")
    report_tmp = report_path.with_name(report_path.name + ".tmp")
    output_tmp.write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in records), encoding="utf-8")
    output_tmp.replace(output_path)
    report_tmp.write_text(json.dumps({
        "format": "ella_semantic_part_proposal_report", "version": 1,
        "model_id": model_id, "records": len(records), "review_status": "draft",
        "usage": "study_only", "parts": report_rows,
        "note": "Inference only. Human review and license verification are mandatory."
    }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    report_tmp.replace(report_path)


def load_qwen(model_id):
    try:
        import torch
        from transformers import AutoProcessor, BitsAndBytesConfig, Qwen3VLForConditionalGeneration
        import qwen_vl_utils
    except ImportError as exc:
        raise RuntimeError("Install transformers, accelerate, bitsandbytes, qwen-vl-utils and pillow") from exc
    if "qwen3-vl" not in model_id.lower():
        raise ValueError("Only Qwen3-VL is supported")
    quant = BitsAndBytesConfig(load_in_4bit=True, bnb_4bit_quant_type="nf4",
        bnb_4bit_compute_dtype=torch.float16, bnb_4bit_use_double_quant=True)
    model = Qwen3VLForConditionalGeneration.from_pretrained(
        model_id, device_map="auto", dtype=torch.float16, quantization_config=quant, low_cpu_mem_usage=True)
    processor = AutoProcessor.from_pretrained(model_id, min_pixels=224*16*16, max_pixels=672*16*16)
    model.eval()
    return model, processor

def infer_part(model, processor, asset, part, evidence):
    from qwen_vl_utils import process_vision_info
    with tempfile.TemporaryDirectory(prefix="ella-part-evidence-") as directory:
        images = [make_evidence(x["rgb"], x["mask"], Path(directory) / f"view_{x['view']:02d}.png") for x in evidence]
        content = []
        for i, path in enumerate(images):
            content.extend([{"type": "image", "image": path.as_uri()},
                            {"type": "text", "text": f"View {evidence[i]['view']}: cyan highlight identifies the target component."}])
        meta = {k: part.get(k) for k in ("source_object_name", "source_mesh_name", "component_index",
            "component_count", "material_names", "world_dimensions", "triangle_count")}
        prompt = ("Identify only the cyan-highlighted mesh component using all views and surrounding context. "
            "The cyan overlay is not its material. Return JSON only with semantic_label (short English ID), "
            "label_ru, functional_role and description_ru (Russian), uncertainty_ru (Russian or null), "
            "confidence (0..1, uncalibrated). If uncertain use semantic_label='unknown' and explain why. "
            "Do not invent hidden geometry, exact dimensions or unsupported function. Metadata: "
            + json.dumps(meta, ensure_ascii=False))
        content.append({"type": "text", "text": prompt})
        messages = [{"role": "user", "content": content}]
        prompt_text = processor.apply_chat_template(messages, tokenize=False, add_generation_prompt=True)
        image_inputs, video_inputs = process_vision_info(messages, image_patch_size=16)
        inputs = processor(text=[prompt_text], images=image_inputs, videos=video_inputs,
            padding=True, return_tensors="pt", do_resize=False).to(model.device)
        output = model.generate(**inputs, max_new_tokens=420, do_sample=False)
        output = output[0][inputs["input_ids"].shape[-1]:]
        response = processor.decode(output, skip_special_tokens=True)
        return normalize(parse_json(response), part, evidence), response

def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--geometry-root", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--model-id", default=MODEL_ID)
    parser.add_argument("--max-views", type=int, default=4)
    parser.add_argument("--max-parts", type=int, default=128)
    parser.add_argument("--limit-assets", type=int, default=20)
    parser.add_argument("--resume", action="store_true", help="resume from validated checkpoint files")
    args = parser.parse_args(argv)
    if not 1 <= args.max_views <= 8 or args.max_parts < 1 or args.limit_assets < 1:
        parser.error("max-views must be 1..8; other limits must be positive")
    assets = index_assets(args.geometry_root)[:args.limit_assets]
    labels_by_asset = load_resume_records(args.output, assets, args.model_id) if args.resume else {}
    report = []
    for asset_id, labels in labels_by_asset.items():
        for label in labels.values():
            report.append({"asset_id": asset_id, "part_id": label["part_id"], "status": "resumed",
                           "label_ru": label["label_ru"], "uncertainty_ru": label["uncertainty_ru"]})
    pending = any(
        part["part_id"] not in labels_by_asset.get(asset["asset_id"], {})
        for asset in assets for part in asset["parts"][:args.max_parts]
    )
    if pending:
        model, processor = load_qwen(args.model_id)
    else:
        model = processor = None
    for asset in assets:
        labels = labels_by_asset.setdefault(asset["asset_id"], {})
        for part in asset["parts"][:args.max_parts]:
            if part["part_id"] in labels:
                continue
            evidence = choose_views(asset, part["part_id"], args.max_views)
            if not evidence:
                report.append({"asset_id": asset["asset_id"], "part_id": part["part_id"], "status": "no_evidence"})
                write_checkpoint(args.output, assets, labels_by_asset, report, args.model_id)
                continue
            try:
                label, response = infer_part(model, processor, asset, part, evidence)
            except Exception as exc:
                report.append({"asset_id": asset["asset_id"], "part_id": part["part_id"],
                               "status": "error", "error": str(exc)[:400]})
                write_checkpoint(args.output, assets, labels_by_asset, report, args.model_id)
                continue
            if label is None:
                report.append({"asset_id": asset["asset_id"], "part_id": part["part_id"],
                               "status": "invalid_output", "response": response[:800]})
                write_checkpoint(args.output, assets, labels_by_asset, report, args.model_id)
                continue
            labels[label["part_id"]] = label
            report.append({"asset_id": asset["asset_id"], "part_id": part["part_id"],
                           "status": "draft", "label_ru": label["label_ru"],
                           "uncertainty_ru": label["uncertainty_ru"]})
            write_checkpoint(args.output, assets, labels_by_asset, report, args.model_id)
    write_checkpoint(args.output, assets, labels_by_asset, report, args.model_id)
    report_path = args.output.with_name(args.output.stem + "_report.json")
    print(json.dumps({"records": sum(bool(x) for x in labels_by_asset.values()),
                      "report": str(report_path)}, ensure_ascii=False))
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
