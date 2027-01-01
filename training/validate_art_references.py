#!/usr/bin/env python3
"""Validate and split Ella's visual-reference manifest without downloading assets."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
from urllib.parse import urlparse

TRAINING_LICENSES = {"CC0", "CC0-1.0", "CC-BY-4.0", "PUBLIC-DOMAIN"}
USAGES = {"train", "study_only"}
CATEGORIES = {
    "architecture", "environment", "prop", "furniture", "material",
    "lighting", "composition", "character", "surface_detail",
}
IMAGE_SUFFIXES = {".png", ".jpg", ".jpeg", ".webp"}


def _https(value: str) -> bool:
    parsed = urlparse(value)
    return parsed.scheme == "https" and bool(parsed.netloc)


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def validate_manifest(manifest: Path, root: Path):
    seen = set()
    training = []
    study_only = []
    errors = []

    for line_no, raw in enumerate(manifest.read_text(encoding="utf-8").splitlines(), 1):
        if not raw.strip() or raw.lstrip().startswith("#"):
            continue
        try:
            item = json.loads(raw)
        except json.JSONDecodeError as exc:
            errors.append(f"line {line_no}: invalid JSON: {exc.msg}")
            continue
        if not isinstance(item, dict):
            errors.append(f"line {line_no}: each record must be a JSON object")
            continue

        asset_id = str(item.get("id", "")).strip()
        if not asset_id:
            errors.append(f"line {line_no}: missing id")
            continue
        if asset_id in seen:
            errors.append(f"line {line_no}: duplicate id {asset_id}")
            continue
        seen.add(asset_id)

        required = ("file", "source_url", "author", "license", "usage", "category", "caption_ru", "tags")
        missing = [key for key in required if key not in item or item[key] in ("", None, [])]
        if missing:
            errors.append(f"line {line_no}: missing fields: {', '.join(missing)}")
            continue

        usage = str(item["usage"]).strip()
        category = str(item["category"]).strip()
        license_name = str(item["license"]).strip().upper()
        if usage not in USAGES:
            errors.append(f"line {line_no}: usage must be one of {sorted(USAGES)}")
            continue
        if category not in CATEGORIES:
            errors.append(f"line {line_no}: unsupported category {category}")
            continue
        if not _https(str(item["source_url"])):
            errors.append(f"line {line_no}: source_url must use HTTPS")
            continue

        file_value = Path(str(item["file"]))
        if file_value.is_absolute() or ".." in file_value.parts:
            errors.append(f"line {line_no}: file must be a relative path inside the asset root")
            continue
        asset_path = (root / file_value).resolve()
        try:
            asset_path.relative_to(root.resolve())
        except ValueError:
            errors.append(f"line {line_no}: file resolves outside the asset root")
            continue
        if asset_path.suffix.lower() not in IMAGE_SUFFIXES:
            errors.append(f"line {line_no}: unsupported image extension {asset_path.suffix}")
            continue
        if not asset_path.is_file():
            errors.append(f"line {line_no}: image file not found: {file_value}")
            continue

        actual_hash = _sha256(asset_path)
        expected_hash = str(item.get("sha256", "")).strip().lower()
        if expected_hash and expected_hash != actual_hash:
            errors.append(f"line {line_no}: sha256 mismatch for {file_value}")
            continue

        normalized = dict(item)
        normalized["id"] = asset_id
        normalized["sha256"] = actual_hash
        normalized["license"] = license_name
        if usage == "train":
            if license_name not in TRAINING_LICENSES:
                errors.append(f"line {line_no}: license {license_name} is not approved for training")
                continue
            if item.get("license_verified") is not True:
                errors.append(f"line {line_no}: training records require license_verified=true")
                continue
            if not _https(str(item.get("license_url", ""))):
                errors.append(f"line {line_no}: training records require an HTTPS license_url")
                continue
            training.append(normalized)
        else:
            study_only.append(normalized)

    if errors:
        raise ValueError("\n".join(errors))
    return training, study_only


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, required=True, help="JSONL visual-reference manifest")
    parser.add_argument("--root", type=Path, required=True, help="Root folder containing local image files")
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args(argv)
    if not args.manifest.is_file():
        parser.error(f"manifest not found: {args.manifest}")
    if not args.root.is_dir():
        parser.error(f"asset root not found: {args.root}")

    try:
        training, study_only = validate_manifest(args.manifest, args.root)
    except ValueError as exc:
        parser.error(str(exc))

    args.output_dir.mkdir(parents=True, exist_ok=True)
    (args.output_dir / "training_references.jsonl").write_text(
        "".join(json.dumps(item, ensure_ascii=False) + "\n" for item in training), encoding="utf-8"
    )
    (args.output_dir / "study_only_references.jsonl").write_text(
        "".join(json.dumps(item, ensure_ascii=False) + "\n" for item in study_only), encoding="utf-8"
    )
    report = {
        "format": "ella_art_reference_report",
        "version": 1,
        "training_count": len(training),
        "study_only_count": len(study_only),
        "training_licenses": sorted(TRAINING_LICENSES),
        "note": "Manifest validation is not a legal review or a visual-quality assessment.",
    }
    (args.output_dir / "art_reference_report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    print(json.dumps(report, ensure_ascii=False))


if __name__ == "__main__":
    main()
