#!/usr/bin/env python3
"""Use Qwen3-VL to propose artistic scores for Ella candidates.

The model can preselect candidates for an explicitly requested automated art pass.
It cannot verify licenses or rights. Scores are uncalibrated model judgments.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
from pathlib import Path
from statistics import mean
from typing import Any

from PIL import Image

MODEL_ID = "Qwen/Qwen3-VL-4B-Instruct"
SCORE_FIELDS = (
    "silhouette_readability",
    "material_readability",
    "palette_cohesion",
    "painterly_surface",
    "originality",
)
PROMPT = """Ты — строгий художественный редактор датасета для оригинального 3D-движка Ella.
Цель: stylized painterly realism, ручная живописная поверхность, выразительный силуэт,
убедительные состаренные материалы (металл, дерево, камень, стекло), сложная согласованная
палитра с возможными бирюзовыми, медными, латунными и приглушёнными тёплыми оттенками,
атмосферный свет, конструктивно правдоподобный дизайн. Это самостоятельный художественный
язык, не копирование конкретной игры или художника.

Оцени именно загруженное изображение, не выдумывай деталей. Предметная фотография,
глянцевый CGI/пластик, generic AI-art, шаблонная композиция, артефакты и нечитаемая
конструкция снижают баллы. Для материалов оцени видимую убедительность, а не название.
Для painterly_surface 5 означает отчётливую цельную живописную обработку, а не просто
шум/текстуру. Originality оценивай строго: типовой объект сам по себе не оригинален.

Верни только один JSON object со схемой:
{
 "silhouette_readability": 1..5,
 "material_readability": 1..5,
 "palette_cohesion": 1..5,
 "painterly_surface": 1..5,
 "originality": 1..5,
 "style_match": "yes"|"no"|"uncertain",
 "decision": "accept"|"reject"|"manual_review",
 "issues": ["короткие причины на русском"],
 "rationale_ru": "до 500 символов на русском"
}
Не завышай баллы. При сомнении выбирай manual_review. Accept допустим только если
изображение явно соответствует описанному направлению, все оценки не ниже 3 и среднее
не ниже 4. Не оценивай лицензию, авторские права или разрешение на обучение."""


def parse_json_object(text: str) -> dict[str, Any]:
    if not isinstance(text, str):
        raise ValueError("model response must be text")
    cleaned = re.sub(r"```(?:json)?", "", text, flags=re.IGNORECASE).strip()
    decoder = json.JSONDecoder()
    for index, char in enumerate(cleaned):
        if char == "{":
            try:
                value, _ = decoder.raw_decode(cleaned[index:])
            except json.JSONDecodeError:
                continue
            if isinstance(value, dict):
                return value
    raise ValueError("model response contains no JSON object")


def normalize_review(raw: dict[str, Any], file_name: str) -> dict[str, Any]:
    scores = {}
    for field in SCORE_FIELDS:
        value = raw.get(field)
        if isinstance(value, bool) or not isinstance(value, int) or not 1 <= value <= 5:
            raise ValueError(f"{file_name}: invalid score for {field}")
        scores[field] = value
    style = raw.get("style_match")
    if style not in {"yes", "no", "uncertain"}:
        style = "uncertain"
    decision = raw.get("decision")
    if decision not in {"accept", "reject", "manual_review"}:
        decision = "manual_review"
    issues = raw.get("issues")
    if not isinstance(issues, list):
        issues = []
    issues = [str(item)[:180] for item in issues[:8]]
    rationale = raw.get("rationale_ru")
    if not isinstance(rationale, str):
        rationale = ""
    rationale = rationale.strip()[:500]
    average = mean(scores.values())
    # Enforce the threshold in code even if the model violates its own instructions.
    if style != "yes" or average < 4.0 or min(scores.values()) < 3:
        decision = "reject" if style == "no" or average < 3.0 else "manual_review"
    return {
        "file_name": file_name,
        **scores,
        "mean_score": round(average, 2),
        "style_match": style,
        "ai_decision": decision,
        "issues": issues,
        "rationale_ru": rationale,
        "review_status": "model_proposal_unverified",
    }


def load_json_objects(path: Path) -> list[dict[str, Any]]:
    """Read JSONL or adjacent JSON objects without dropping existing reviews."""
    raw = path.read_text(encoding="utf-8")
    decoder = json.JSONDecoder()
    rows: list[dict[str, Any]] = []
    pos = 0
    while pos < len(raw):
        while pos < len(raw) and raw[pos].isspace():
            pos += 1
        if pos >= len(raw):
            break
        try:
            value, end = decoder.raw_decode(raw, pos)
        except json.JSONDecodeError as exc:
            raise ValueError(f"{path}: invalid JSON near character {exc.pos}: {exc}") from exc
        if not isinstance(value, dict):
            raise ValueError(f"{path}: each review row must be a JSON object")
        rows.append(value)
        pos = end
    names = [row.get("file_name") for row in rows]
    if any(not isinstance(name, str) or not name for name in names):
        raise ValueError(f"{path}: a review row has a missing/invalid file_name")
    if len(names) != len(set(names)):
        raise ValueError(f"{path}: duplicate file_name values; refusing to rewrite")
    return rows

def apply_proposals(candidates: Path, proposals: list[dict[str, Any]], auto_approve: bool) -> dict[str, int]:
    review_path = candidates / "quality_review.jsonl"
    if not review_path.is_file():
        raise ValueError(f"Missing human review file: {review_path}")
    rows = load_json_objects(review_path)
    by_name = {row["file_name"]: row for row in rows}
    if len(by_name) != len(rows):
        raise ValueError("Duplicate file_name in quality_review.jsonl")
    applied = 0
    preserved = 0
    accepted = 0
    for proposal in proposals:
        name = proposal["file_name"]
        if name not in by_name:
            raise ValueError(f"Proposal references unknown candidate: {name}")
        row = by_name[name]
        # Never overwrite a score already entered by the user.
        if all(isinstance(row.get(key), int) and not isinstance(row.get(key), bool) for key in SCORE_FIELDS):
            preserved += 1
            continue
        for key in SCORE_FIELDS:
            row[key] = proposal[key]
        row["ai_review"] = {
            "model_id": MODEL_ID,
            "decision": proposal["ai_decision"],
            "style_match": proposal["style_match"],
            "mean_score": proposal["mean_score"],
            "rationale_ru": proposal["rationale_ru"],
            "issues": proposal["issues"],
            "status": "unverified_model_proposal",
        }
        row["reviewer_note"] = "Предварительная оценка Qwen3-VL; не является экспертной или юридической проверкой."
        if auto_approve and proposal["ai_decision"] == "accept":
            row["approved"] = True
            accepted += 1
        else:
            row["approved"] = False
        applied += 1
    temporary = review_path.with_name(review_path.name + ".tmp")
    temporary.write_text(
        "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows),
        encoding="utf-8",
    )
    temporary.replace(review_path)
    return {"applied": applied, "preserved_existing_reviews": preserved, "ai_accepted": accepted}


def load_model():
    try:
        import torch
        from transformers import AutoProcessor, BitsAndBytesConfig, Qwen3VLForConditionalGeneration
        from qwen_vl_utils import process_vision_info
    except ImportError as exc:
        raise RuntimeError(
            "Install transformers>=4.57, accelerate, bitsandbytes, qwen-vl-utils and pillow."
        ) from exc
    if not torch.cuda.is_available():
        raise RuntimeError("Qwen3-VL artistic review requires a CUDA GPU runtime.")
    quant = BitsAndBytesConfig(
        load_in_4bit=True,
        bnb_4bit_quant_type="nf4",
        bnb_4bit_compute_dtype=torch.float16,
        bnb_4bit_use_double_quant=True,
    )
    model = Qwen3VLForConditionalGeneration.from_pretrained(
        MODEL_ID, device_map="auto", dtype=torch.float16,
        quantization_config=quant, low_cpu_mem_usage=True,
    )
    processor = AutoProcessor.from_pretrained(
        MODEL_ID, min_pixels=224 * 16 * 16, max_pixels=512 * 16 * 16,
    )
    model.eval()
    return model, processor, process_vision_info


def infer_one(model, processor, process_vision_info, path: Path) -> tuple[dict[str, Any], str]:
    messages = [{"role": "user", "content": [
        {"type": "image", "image": path.resolve().as_uri()},
        {"type": "text", "text": PROMPT},
    ]}]
    prompt = processor.apply_chat_template(messages, tokenize=False, add_generation_prompt=True)
    image_inputs, video_inputs = process_vision_info(messages, image_patch_size=16)
    inputs = processor(
        text=[prompt], images=image_inputs, videos=video_inputs,
        padding=True, return_tensors="pt", do_resize=False,
    ).to(model.device)
    generated = model.generate(**inputs, max_new_tokens=420, do_sample=False)
    generated = generated[0][inputs["input_ids"].shape[-1]:]
    response = processor.decode(generated, skip_special_tokens=True)
    return parse_json_object(response), response


def load_existing_proposals(output: Path, images: list[Path]) -> dict[str, dict[str, Any]]:
    """Resume only proposals whose source image hash and model identity still match."""
    if not output.is_file():
        return {}
    allowed = {path.name: path for path in images}
    resumed = {}
    for line_no, line in enumerate(output.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip():
            continue
        try:
            row = json.loads(line)
        except json.JSONDecodeError as exc:
            raise ValueError(f"Resume file line {line_no} is invalid JSON") from exc
        name = row.get("file_name") if isinstance(row, dict) else None
        if name not in allowed or name in resumed:
            raise ValueError(f"Resume file line {line_no} has an unknown or duplicate candidate")
        if row.get("model_id") != MODEL_ID:
            raise ValueError(f"Resume file line {line_no} uses a different model; start a new output file")
        digest = hashlib.sha256(allowed[name].read_bytes()).hexdigest()
        if row.get("image_sha256") != digest:
            raise ValueError(f"Resume file line {line_no}: image changed since its AI review")
        normalized = normalize_review({**row, "decision": row.get("ai_decision")}, name)
        normalized["model_id"] = MODEL_ID
        normalized["image_sha256"] = digest
        resumed[name] = normalized
    return resumed


def write_proposals(output: Path, images: list[Path], proposals_by_name: dict[str, dict[str, Any]]) -> None:
    output.parent.mkdir(parents=True, exist_ok=True)
    ordered = [proposals_by_name[path.name] for path in images if path.name in proposals_by_name]
    temporary = output.with_name(output.name + ".tmp")
    temporary.write_text(
        "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in ordered),
        encoding="utf-8",
    )
    temporary.replace(output)


def run(candidates: Path, output: Path, auto_approve: bool, apply: bool) -> dict[str, Any]:
    images_dir = candidates / "images"
    if not images_dir.is_dir():
        raise ValueError(f"Missing images directory: {images_dir}")
    images = sorted(p for p in images_dir.iterdir() if p.is_file() and p.suffix.lower() in {".png", ".jpg", ".jpeg", ".webp"})
    if not images:
        raise ValueError("No candidate images found.")
    proposals_by_name = load_existing_proposals(output, images)
    resumed_count = len(proposals_by_name)
    pending = [path for path in images if path.name not in proposals_by_name]
    errors = []
    if pending:
        model, processor, process_vision_info = load_model()
        for index, path in enumerate(pending, 1):
            try:
                raw, response = infer_one(model, processor, process_vision_info, path)
                row = normalize_review(raw, path.name)
                row["model_id"] = MODEL_ID
                row["image_sha256"] = hashlib.sha256(path.read_bytes()).hexdigest()
                proposals_by_name[path.name] = row
                print(f"[{index}/{len(pending)}] {path.name}: {row['ai_decision']} ({row['mean_score']})")
            except Exception as exc:
                errors.append({"file_name": path.name, "error": str(exc)[:500]})
                print(f"[{index}/{len(pending)}] {path.name}: manual_review — {exc}")
            # Atomic checkpoint after every candidate; reruns skip completed files.
            write_proposals(output, images, proposals_by_name)
    proposals = [proposals_by_name[path.name] for path in images if path.name in proposals_by_name]
    applied = apply_proposals(candidates, proposals, auto_approve) if apply else None
    report = {
        "format": "ella_ai_art_review_report",
        "version": 1,
        "model_id": MODEL_ID,
        "candidate_count": len(images),
        "evaluated_count": len(proposals),
        "resumed_count": resumed_count,
        "pending_count": len(images) - len(proposals),
        "error_count": len(errors),
        "accepted_count": sum(row["ai_decision"] == "accept" for row in proposals),
        "manual_review_count": sum(row["ai_decision"] == "manual_review" for row in proposals),
        "rejected_count": sum(row["ai_decision"] == "reject" for row in proposals),
        "auto_approval_enabled": auto_approve,
        "applied_to_quality_review": applied,
        "errors": errors,
        "warning": "Qwen3-VL artistic scores and decisions are uncalibrated model proposals, not expert validation. Rights and model-license checks remain separate mandatory gates.",
    }
    output.with_name(output.stem + "_report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8",
    )
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--candidates", type=Path, required=True)
    parser.add_argument("--output", type=Path, default=None)
    parser.add_argument("--apply-to-review", action="store_true")
    parser.add_argument("--auto-approve", action="store_true",
                        help="Set approved=true only for model decisions 'accept'. Requires --apply-to-review.")
    args = parser.parse_args()
    if args.auto_approve and not args.apply_to_review:
        parser.error("--auto-approve requires --apply-to-review")
    output = args.output or (args.candidates / "ai_art_review.jsonl")
    report = run(args.candidates, output, args.auto_approve, args.apply_to_review)
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
