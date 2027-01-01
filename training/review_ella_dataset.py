#!/usr/bin/env python3
"""Prepare and enforce human artistic QA for Ella Painter dataset candidates."""
from __future__ import annotations

import argparse
import hashlib
import json
import shutil
from pathlib import Path
from typing import Any

from PIL import Image, ImageDraw, ImageFont

SCORE_FIELDS = (
    "silhouette_readability",
    "material_readability",
    "palette_cohesion",
    "painterly_surface",
    "originality",
)
IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".webp"}

def load_jsonl(path: Path) -> list[dict[str, Any]]:
    if not path.is_file():
        raise ValueError(f"Missing file: {path}")
    rows = []
    for line_no, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip():
            continue
        try:
            row = json.loads(line)
        except json.JSONDecodeError as exc:
            raise ValueError(f"{path}:{line_no}: invalid JSON: {exc}") from exc
        if not isinstance(row, dict):
            raise ValueError(f"{path}:{line_no}: each row must be a JSON object")
        rows.append(row)
    return rows

def candidate_files(root: Path) -> list[Path]:
    images = root / "images"
    if not images.is_dir():
        raise ValueError(f"Missing candidate images directory: {images}")
    return sorted(p for p in images.iterdir() if p.is_file() and p.suffix.lower() in IMAGE_EXTENSIONS)

def make_contact_sheet(root: Path, images: list[Path]) -> Path:
    columns, cell_w, cell_h, label_h = 4, 256, 256, 34
    rows = (len(images) + columns - 1) // columns
    sheet = Image.new("RGB", (columns * cell_w, rows * (cell_h + label_h)), (27, 29, 33))
    draw = ImageDraw.Draw(sheet)
    font = ImageFont.load_default()
    for index, path in enumerate(images):
        with Image.open(path) as source:
            thumb = source.convert("RGB")
            thumb.thumbnail((cell_w - 12, cell_h - 12))
        x = (index % columns) * cell_w
        y = (index // columns) * (cell_h + label_h)
        sheet.paste(thumb, (x + (cell_w - thumb.width) // 2, y + (cell_h - thumb.height) // 2))
        draw.text((x + 8, y + cell_h + 5), f"{index + 1:02d}  {path.stem[:28]}", fill=(235, 235, 235), font=font)
    path = root / "contact_sheet.jpg"
    sheet.save(path, quality=90)
    return path

def prepare(root: Path) -> dict[str, Any]:
    images = candidate_files(root)
    if not images:
        raise ValueError("No candidate images found.")
    sheet = make_contact_sheet(root, images)
    review_path = root / "quality_review.jsonl"
    if review_path.exists():
        raise ValueError(f"Refusing to overwrite existing human review: {review_path}")
    rows = [{
        "file_name": path.name,
        **{field: None for field in SCORE_FIELDS},
        "approved": False,
        "reviewer_note": ""
    } for path in images]
    review_path.write_text(
        "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows),
        encoding="utf-8"
    )
    result = {
        "status": "awaiting_human_review",
        "candidate_count": len(images),
        "contact_sheet": sheet.name,
        "review_file": review_path.name,
        "score_fields": list(SCORE_FIELDS),
        "approval_rule": "approved=true, every score 1..5, mean >= 4.0, no score below 3"
    }
    (root / "review_preparation.json").write_text(
        json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    return result

def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()

def dhash(path: Path) -> int:
    with Image.open(path) as image:
        pixels = list(image.convert("L").resize((9, 8)).getdata())
    value = 0
    for y in range(8):
        for x in range(8):
            value = (value << 1) | int(pixels[y * 9 + x] > pixels[y * 9 + x + 1])
    return value

def validate_reviews(root: Path, min_approved: int) -> tuple[list[Path], dict[str, Any]]:
    images = candidate_files(root)
    by_name = {path.name: path for path in images}
    review_rows = load_jsonl(root / "quality_review.jsonl")
    review_map = {}
    for row in review_rows:
        name = row.get("file_name")
        if not isinstance(name, str) or name in review_map:
            raise ValueError("Quality review has a missing or duplicate file_name.")
        review_map[name] = row
    if set(review_map) != set(by_name):
        raise ValueError("Quality review must contain exactly one entry for every candidate image.")

    rights_rows = load_jsonl(root / "rights_manifest.jsonl")
    rights_map = {}
    for row in rights_rows:
        name = row.get("file_name")
        if not isinstance(name, str) or name in rights_map:
            raise ValueError("Rights manifest has a missing or duplicate file_name.")
        rights_map[name] = row
    if set(rights_map) != set(by_name):
        raise ValueError("Rights manifest must contain exactly one entry for every candidate image.")

    approved: list[Path] = []
    rejected = []
    review_summary = []
    for name, row in review_map.items():
        scores = []
        for field in SCORE_FIELDS:
            value = row.get(field)
            if not isinstance(value, int) or isinstance(value, bool) or not 1 <= value <= 5:
                raise ValueError(f"{name}: {field} must be an integer from 1 to 5.")
            scores.append(value)
        mean_score = sum(scores) / len(scores)
        if row.get("approved") is True:
            if mean_score < 4.0 or min(scores) < 3:
                raise ValueError(f"{name}: approved image does not meet the minimum artistic score.")
            rights = rights_map[name]
            if rights.get("rights_verified") is not True:
                raise ValueError(f"{name}: rights_verified must be true after manual license review.")
            if not str(rights.get("license", "")).strip() or rights.get("license") == "pending_manual_review":
                raise ValueError(f"{name}: replace pending_manual_review with the reviewed license/terms label.")
            if rights.get("rights_basis") != "license_allows_ml_training":
                raise ValueError(f"{name}: generated output requires rights_basis=license_allows_ml_training.")
            if not str(rights.get("source", "")).strip():
                raise ValueError(f"{name}: generated image must retain its model/source provenance.")
            if not str(rights.get("attribution", "")).strip():
                raise ValueError(f"{name}: generated image must retain model/source attribution.")
            approved.append(by_name[name])
        else:
            rejected.append(name)
        review_summary.append({"file_name": name, "mean_score": round(mean_score, 2), "approved": row.get("approved") is True})

    if len(approved) < min_approved:
        raise ValueError(f"Only {len(approved)} approved images; need at least {min_approved}.")

    hashes: dict[str, str] = {}
    duplicate_pairs = []
    for path in approved:
        digest = sha256(path)
        if digest in hashes:
            duplicate_pairs.append((hashes[digest], path.name))
        else:
            hashes[digest] = path.name
    if duplicate_pairs:
        raise ValueError("Exact duplicate images detected: " + "; ".join(f"{a} = {b}" for a, b in duplicate_pairs))

    near_duplicates = []
    fingerprints = [(path.name, dhash(path)) for path in approved]
    for i, (name_a, hash_a) in enumerate(fingerprints):
        for name_b, hash_b in fingerprints[i + 1:]:
            distance = (hash_a ^ hash_b).bit_count()
            if distance <= 4:
                near_duplicates.append({"a": name_a, "b": name_b, "dhash_distance": distance})

    details = {
        "candidate_count": len(images),
        "approved_count": len(approved),
        "rejected_count": len(rejected),
        "approved": [path.name for path in approved],
        "rejected": rejected,
        "reviews": review_summary,
        "near_duplicate_warnings": near_duplicates,
        "human_artistic_gate": True,
        "rights_manual_review_required": True,
        "threshold": {"mean_score_min": 4.0, "individual_score_min": 3, "score_max": 5}
    }
    return approved, details

def finalize(root: Path, dataset: Path, min_approved: int) -> dict[str, Any]:
    approved, details = validate_reviews(root, min_approved)
    if dataset.exists() and any(dataset.iterdir()):
        raise ValueError(f"Refusing to overwrite non-empty final dataset: {dataset}")
    for path in approved:
        if not path.with_suffix(".txt").is_file():
            raise ValueError(f"Missing caption for approved image: {path.name}")
    rights_rows = {row["file_name"]: row for row in load_jsonl(root / "rights_manifest.jsonl")}
    images_out = dataset / "images"
    images_out.mkdir(parents=True, exist_ok=True)
    for path in approved:
        shutil.copy2(path, images_out / path.name)
        caption = path.with_suffix(".txt")
        shutil.copy2(caption, images_out / caption.name)
    (dataset / "rights_manifest.jsonl").write_text(
        "".join(json.dumps(rights_rows[path.name], ensure_ascii=False) + "\n" for path in approved),
        encoding="utf-8"
    )
    report = {
        "status": "approved_for_training",
        "art_direction_profile": "ella.painterly@0.2.0",
        "source_candidates": str(root),
        **details,
        "rights_manual_review_required": False,
        "rights_review_completed": True,
        "approved_sha256": {path.name: sha256(path) for path in approved}
    }
    (dataset / "quality_report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    return report

def verify_finalized(dataset: Path, min_images: int) -> dict[str, Any]:
    report_path = dataset / "quality_report.json"
    if not report_path.is_file():
        raise ValueError("Missing quality_report.json. Dataset has not passed the artistic review gate.")
    report = json.loads(report_path.read_text(encoding="utf-8"))
    if report.get("status") != "approved_for_training":
        raise ValueError("Dataset quality report is not approved_for_training.")
    images = candidate_files(dataset)
    if len(images) < min_images or len(images) != report.get("approved_count"):
        raise ValueError("Final dataset image count does not match the approved quality report.")
    expected = report.get("approved_sha256", {})
    for path in images:
        if expected.get(path.name) != sha256(path):
            raise ValueError(f"Image changed after quality approval: {path.name}")
    return {"status": "verified", "image_count": len(images), "quality_report": str(report_path)}

def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--prepare", action="store_true", help="Create contact sheet and human-review template.")
    mode.add_argument("--finalize", action="store_true", help="Copy only approved, rights-cleared candidates to training dataset.")
    mode.add_argument("--verify-finalized", action="store_true", help="Verify a previously approved training dataset.")
    parser.add_argument("--candidates", type=Path, help="Candidate dataset directory.")
    parser.add_argument("--dataset", type=Path, help="Final training dataset directory.")
    parser.add_argument("--min-approved", type=int, default=20)
    args = parser.parse_args()
    if args.prepare:
        if args.candidates is None:
            parser.error("--prepare requires --candidates")
        result = prepare(args.candidates)
    elif args.finalize:
        if args.candidates is None or args.dataset is None:
            parser.error("--finalize requires --candidates and --dataset")
        result = finalize(args.candidates, args.dataset, args.min_approved)
    else:
        if args.dataset is None:
            parser.error("--verify-finalized requires --dataset")
        result = verify_finalized(args.dataset, args.min_approved)
    print(json.dumps(result, ensure_ascii=False, indent=2))

if __name__ == "__main__":
    main()
