#!/usr/bin/env python3
"""Create human-reviewable visual descriptions of a single image for Ella assets.

This is vision-language inference only. It does not segment pixels, create meshes,
generate textures, verify licenses, or produce training-ready annotations.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import re
from pathlib import Path

MODEL_ID = "Qwen/Qwen3-VL-4B-Instruct"
CATEGORIES = {"architecture", "environment", "prop", "furniture", "material",
              "lighting", "composition", "character", "surface_detail", "unknown"}
DETAIL_LEVELS = {"low", "medium", "high", "unknown"}
ID_PATTERN = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}$")


def extract_json_payload(text: str):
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
            value = value.get("asset", value.get("assets", [value]))
        if isinstance(value, list):
            return value
    raise ValueError("model output does not contain a JSON asset array")


def _text(value, limit=500):
    return value.strip()[:limit] if isinstance(value, str) and value.strip() else None


def normalize_proposals(raw_assets, reference_id, image_sha256, model_id):
    if not ID_PATTERN.fullmatch(reference_id):
        raise ValueError("reference_id is not a safe identifier")
    if not re.fullmatch(r"[0-9a-f]{64}", image_sha256):
        raise ValueError("image_sha256 must be a lowercase SHA-256 digest")
    result = []
    for index, raw in enumerate(raw_assets[:20], 1):
        if not isinstance(raw, dict):
            continue
        name = _text(raw.get("name"), 120)
        caption = _text(raw.get("caption_ru"), 1200)
        if not name or not caption:
            continue
        category = raw.get("category")
        if category not in CATEGORIES:
            category = "unknown"
        shape = _text(raw.get("overall_shape"), 500)
        silhouette = _text(raw.get("silhouette"), 500)
        proportions = _text(raw.get("proportions"), 500)
        materials = []
        for material in raw.get("materials", [])[:12] if isinstance(raw.get("materials"), list) else []:
            if not isinstance(material, dict):
                continue
            item = {key: _text(material.get(key), 240) for key in
                    ("name", "color", "surface", "visual_evidence")}
            if any(item.values()):
                materials.append(item)
        parts = []
        for part_index, part in enumerate(raw.get("parts", [])[:32], 1) if isinstance(raw.get("parts"), list) else []:
            if not isinstance(part, dict):
                continue
            item = {
                "part_id": _text(part.get("part_id"), 80) or f"part_{part_index:02d}",
                "name": _text(part.get("name"), 120),
                "shape": _text(part.get("shape"), 300),
                "material": _text(part.get("material"), 160),
                "position_relation": _text(part.get("position_relation"), 240),
                "functional_role": _text(part.get("functional_role"), 240),
                "visual_evidence": _text(part.get("visual_evidence"), 300),
            }
            if item["name"] or item["shape"] or item["visual_evidence"]:
                parts.append(item)
        relations = []
        for relation in raw.get("spatial_relations", [])[:32] if isinstance(raw.get("spatial_relations"), list) else []:
            if not isinstance(relation, dict):
                continue
            item = {key: _text(relation.get(key), 160) for key in
                    ("subject_part", "relation", "object_part")}
            if all(item.values()):
                relations.append(item)
        detail = raw.get("detail_level")
        if detail not in DETAIL_LEVELS:
            detail = "unknown"
        result.append({
            "proposal_id": f"{reference_id}_asset_{index:03d}",
            "reference_id": reference_id,
            "image_sha256": image_sha256,
            "model_id": model_id,
            "review_status": "draft",
            "category": category,
            "name": name,
            "caption_ru": caption,
            "overall_shape": shape,
            "silhouette": silhouette,
            "proportions": proportions,
            "materials": materials,
            "parts": parts,
            "spatial_relations": relations,
            "detail_level": detail,
            "style_observations": _text(raw.get("style_observations"), 700),
            "uncertainties": _text(raw.get("uncertainties"), 700),
            "note": "Model proposal only; verify against the source image before use.",
        })
    return result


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
        raise RuntimeError("Install recent transformers, accelerate, bitsandbytes, qwen-vl-utils and pillow first") from exc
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
        max_pixels=672 * pixel_multiple * pixel_multiple)
    model.eval()
    return model, processor


def propose_image(model, processor, image_path: Path, reference_id: str, model_id: str):
    try:
        from PIL import Image
        from qwen_vl_utils import process_vision_info
    except ImportError as exc:
        raise RuntimeError("Install pillow first") from exc
    image_path = image_path.resolve()
    if not image_path.is_file() or image_path.suffix.lower() not in {".png", ".jpg", ".jpeg", ".webp"}:
        raise ValueError("image must be an existing PNG, JPG or WEBP file")
    digest = hashlib.sha256(image_path.read_bytes()).hexdigest()
    with Image.open(image_path) as image:
        image.verify()
    content = [{"type": "image", "image": image_path.as_uri()}]
    prompt = (
        "Inspect this single reference image for a 3D asset artist. Describe only visible evidence. "
        "Do not guess hidden geometry, exact dimensions, internal construction, or unseen materials. "
        "Separate the main object into visually distinguishable functional parts where possible. "
        "Describe each part's shape, material appearance, position relative to other parts, and likely "
        "function only when visually supported. Distinguish observed facts from uncertainty. "
        "Do not claim pixel-accurate segmentation or exact geometry. Return JSON only as an array with "
        "one object using keys: name, category (architecture/environment/prop/furniture/material/"
        "lighting/composition/character/surface_detail/unknown), caption_ru, overall_shape, silhouette, "
        "proportions, materials (array of name/color/surface/visual_evidence), parts (array of "
        "part_id/name/shape/material/position_relation/functional_role/visual_evidence), "
        "spatial_relations (array of subject_part/relation/object_part), detail_level "
        "(low/medium/high/unknown), style_observations, uncertainties. If no clear asset is visible, "
        "return []. Keep the response concise and in Russian except IDs."
    )
    messages = [{"role": "user", "content": content + [{"type": "text", "text": prompt}]}]
    # Follow Qwen's documented multimodal path: render the template, decode media,
    # then pass image tensors to the processor explicitly.
    text_prompt = processor.apply_chat_template(
        messages, tokenize=False, add_generation_prompt=True
    )
    image_inputs, video_inputs = process_vision_info(messages, image_patch_size=16 if model_family(model_id) == "qwen3" else 14)
    inputs = processor(
        text=[text_prompt], images=image_inputs, videos=video_inputs,
        padding=True, return_tensors="pt", do_resize=False,
    ).to(model.device)
    generated = model.generate(**inputs, max_new_tokens=1100, do_sample=False)
    generated = generated[0][inputs["input_ids"].shape[-1]:]
    response = processor.decode(generated, skip_special_tokens=True)
    raw = extract_json_payload(response)
    proposals = normalize_proposals(raw, reference_id, digest, model_id)
    return proposals, response, digest


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--image", type=Path, required=True)
    parser.add_argument("--reference-id", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--model-id", default=MODEL_ID)
    parser.add_argument("--no-4bit", action="store_true")
    args = parser.parse_args(argv)
    if not ID_PATTERN.fullmatch(args.reference_id):
        parser.error("reference-id must contain only letters, digits, dot, underscore, colon or hyphen")
    model, processor = load_qwen(args.model_id, load_in_4bit=not args.no_4bit)
    proposals, response, digest = propose_image(model, processor, args.image, args.reference_id, args.model_id)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in proposals),
                           encoding="utf-8")
    report = {"format": "ella_image_asset_proposal_report", "version": 1,
        "reference_id": args.reference_id, "image_sha256": digest, "model_id": args.model_id,
        "proposals": len(proposals), "review_status": "draft",
        "note": "Inference only. No segmentation, mesh generation, license verification or automatic training.",
        "model_response": response}
    report_path = args.output.with_name(args.output.stem + "_report.json")
    report_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"proposals": len(proposals), "output": str(args.output),
                      "report": str(report_path)}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
