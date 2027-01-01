#!/usr/bin/env python3
"""Validate Ella Painter training images, captions, and manually verified usage rights."""
from __future__ import annotations
import argparse, json
from pathlib import Path
from typing import Any
from PIL import Image, UnidentifiedImageError

IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".webp"}
REQUIRED_RIGHTS_FIELDS = {"file_name", "source", "license", "rights_basis", "rights_verified"}

def load_rights_manifest(path: Path) -> dict[str, dict[str, Any]]:
    if not path.is_file():
        raise ValueError(f"Missing rights manifest: {path}")
    rows: dict[str, dict[str, Any]] = {}
    for line_number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip():
            continue
        try:
            row = json.loads(line)
        except json.JSONDecodeError as exc:
            raise ValueError(f"{path}:{line_number}: invalid JSON: {exc}") from exc
        missing = REQUIRED_RIGHTS_FIELDS - row.keys()
        if missing:
            raise ValueError(f"{path}:{line_number}: missing fields: {', '.join(sorted(missing))}")
        name = str(row["file_name"])
        if Path(name).name != name or Path(name).suffix.lower() not in IMAGE_EXTENSIONS:
            raise ValueError(f"{path}:{line_number}: file_name must be a plain image filename: {name}")
        if name in rows:
            raise ValueError(f"{path}:{line_number}: duplicate rights entry for {name}")
        if row["rights_verified"] is not True:
            raise ValueError(f"{path}:{line_number}: rights_verified must be true after manual review")
        if not str(row["source"]).strip() or not str(row["license"]).strip():
            raise ValueError(f"{path}:{line_number}: source and license must be non-empty")
        if row["rights_basis"] not in {"created_by_user", "license_allows_ml_training"}:
            raise ValueError(f"{path}:{line_number}: unsupported rights_basis")
        if row["rights_basis"] == "created_by_user" and row["license"] != "user_owned":
            raise ValueError(f"{path}:{line_number}: created_by_user entries must use license=user_owned")
        if row["rights_basis"] == "license_allows_ml_training" and not row.get("attribution"):
            raise ValueError(f"{path}:{line_number}: licensed entries require attribution or an explicit public-domain note")
        rows[name] = row
    if not rows:
        raise ValueError(f"Rights manifest is empty: {path}")
    return rows

def validate_dataset(dataset: Path, min_images: int = 20) -> list[dict[str, str]]:
    images_dir = dataset / "images"
    if not images_dir.is_dir():
        raise ValueError(f"Missing directory: {images_dir}")
    rights = load_rights_manifest(dataset / "rights_manifest.jsonl")
    records: list[dict[str, str]] = []
    errors: list[str] = []
    image_paths = sorted(p for p in images_dir.iterdir() if p.is_file() and p.suffix.lower() in IMAGE_EXTENSIONS)
    image_names = {p.name for p in image_paths}
    missing_rights = sorted(image_names - rights.keys())
    orphan_rights = sorted(rights.keys() - image_names)
    if missing_rights:
        errors.append("missing rights entries: " + ", ".join(missing_rights))
    if orphan_rights:
        errors.append("rights entries without image files: " + ", ".join(orphan_rights))
    for path in image_paths:
        caption_path = path.with_suffix(".txt")
        if not caption_path.is_file():
            errors.append(f"{path.name}: missing caption {caption_path.name}")
            continue
        caption = caption_path.read_text(encoding="utf-8").strip()
        if len(caption) < 12:
            errors.append(f"{path.name}: caption too short (minimum 12 characters)")
            continue
        try:
            with Image.open(path) as image:
                image.verify()
            with Image.open(path) as image:
                width, height = image.size
                if min(width, height) < 256:
                    errors.append(f"{path.name}: resolution {width}x{height} is below 256 px")
                    continue
        except (UnidentifiedImageError, OSError) as exc:
            errors.append(f"{path.name}: invalid image ({exc})")
            continue
        if path.name in rights:
            records.append({"file_name": f"images/{path.name}", "text": "ella_painterly_style, " + caption})
    if errors:
        raise ValueError("Dataset validation failed:\n- " + "\n- ".join(errors))
    if len(records) < min_images:
        raise ValueError(f"Only {len(records)} valid images; need at least {min_images}.")
    return records

def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset", type=Path, required=True, help="EllaAI/dataset directory")
    parser.add_argument("--min-images", type=int, default=20)
    args = parser.parse_args()
    records = validate_dataset(args.dataset, args.min_images)
    (args.dataset / "metadata.jsonl").write_text(
        "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in records), encoding="utf-8")
    report = {"status": "validated", "image_count": len(records),
              "rights_manifest": "rights_manifest.jsonl", "metadata": "metadata.jsonl",
              "minimum_images": args.min_images, "manual_rights_review_required": True}
    (args.dataset / "validation_report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))

if __name__ == "__main__":
    main()
