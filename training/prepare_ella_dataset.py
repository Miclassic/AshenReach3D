#!/usr/bin/env python3
"""Validate a folder of licensed style images and write HF imagefolder metadata.jsonl."""
from __future__ import annotations
import argparse, json
from pathlib import Path
from PIL import Image, UnidentifiedImageError

EXTS = {".png", ".jpg", ".jpeg", ".webp"}

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--dataset", type=Path, required=True, help="Folder containing images/ and sidecar .txt captions")
    parser.add_argument("--min-images", type=int, default=20)
    args = parser.parse_args()
    images_dir = args.dataset / "images"
    if not images_dir.is_dir():
        raise SystemExit(f"Missing directory: {images_dir}")
    records, errors = [], []
    for path in sorted(images_dir.iterdir()):
        if path.suffix.lower() not in EXTS:
            continue
        caption_path = path.with_suffix(".txt")
        if not caption_path.is_file():
            errors.append(f"{path.name}: missing {caption_path.name}")
            continue
        caption = caption_path.read_text(encoding="utf-8").strip()
        if len(caption) < 12:
            errors.append(f"{path.name}: caption too short")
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
        records.append({"file_name": f"images/{path.name}", "text": "ella_painterly_style, " + caption})
    if errors:
        print("Dataset issues:")
        for error in errors:
            print(" -", error)
    if len(records) < args.min_images:
        raise SystemExit(f"Only {len(records)} valid images; need at least {args.min_images}.")
    output = args.dataset / "metadata.jsonl"
    output.write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in records), encoding="utf-8")
    print(f"OK: {len(records)} images; metadata written to {output}")
    print("Review captions and image rights before training.")

if __name__ == "__main__":
    main()
