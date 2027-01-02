#!/usr/bin/env python3
"""Rank Ella candidates for technical review triage; this is not an artistic approval model."""
from __future__ import annotations

import argparse
import json
from pathlib import Path
from typing import Any

from PIL import Image, ImageDraw, ImageFilter, ImageFont, ImageStat

IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".webp"}


def candidate_files(root: Path) -> list[Path]:
    images = root / "images"
    if not images.is_dir():
        raise ValueError(f"Missing candidate images directory: {images}")
    return sorted(p for p in images.iterdir() if p.is_file() and p.suffix.lower() in IMAGE_EXTENSIONS)


def measure_image(path: Path) -> dict[str, Any]:
    with Image.open(path) as source:
        image = source.convert("RGB")
        width, height = image.size
        gray = image.convert("L")
        gray_stats = ImageStat.Stat(gray)
        edges = gray.filter(ImageFilter.FIND_EDGES)
        edge_mean = ImageStat.Stat(edges).mean[0]
        edge_variance = ImageStat.Stat(edges).var[0]
        histogram = gray.histogram()
        total = max(1, width * height)
        clipped = (sum(histogram[:3]) + sum(histogram[-3:])) / total
        entropy = 0.0
        for count in histogram:
            if count:
                probability = count / total
                entropy -= probability * __import__("math").log2(probability)
        rgb_stats = ImageStat.Stat(image)
        color_spread = sum(rgb_stats.stddev) / 3
        # These are technical signals only: resolution, tonal information,
        # edge/detail energy, and excessive clipping. They cannot judge style.
        resolution_score = min(1.0, min(width, height) / 512)
        sharpness_score = min(1.0, gray_stats.var[0] / 1800)
        edge_score = min(1.0, edge_variance / 1200)
        entropy_score = min(1.0, entropy / 7.0)
        clipping_score = max(0.0, 1.0 - clipped * 8)
        color_score = min(1.0, color_spread / 55)
        score = 100 * (
            0.20 * resolution_score + 0.20 * sharpness_score +
            0.15 * edge_score + 0.20 * entropy_score +
            0.15 * clipping_score + 0.10 * color_score
        )
        flags = []
        if min(width, height) < 384:
            flags.append("low_resolution")
        if gray_stats.var[0] < 180:
            flags.append("possibly_blurry_or_flat")
        if entropy < 3.2:
            flags.append("low_tonal_information")
        if clipped > 0.18:
            flags.append("heavy_highlight_or_shadow_clipping")
        if color_spread < 12:
            flags.append("very_low_color_variation")
        return {
            "file_name": path.name, "width": width, "height": height,
            "technical_score": round(score, 1), "entropy": round(entropy, 3),
            "gray_variance": round(gray_stats.var[0], 1),
            "edge_variance": round(edge_variance, 1),
            "clipped_fraction": round(clipped, 4),
            "color_spread": round(color_spread, 2), "flags": flags,
        }


def rank_candidates(root: Path) -> dict[str, Any]:
    images = candidate_files(root)
    if not images:
        raise ValueError("No candidate images found.")
    rows = [measure_image(path) for path in images]
    rows.sort(key=lambda row: (-row["technical_score"], row["file_name"]))
    for index, row in enumerate(rows, 1):
        row["technical_rank"] = index
        row["triage"] = "inspect_first" if index <= max(1, (len(rows) + 1) // 2) else "inspect_later"
    columns, cell_w, cell_h, label_h = 4, 256, 256, 42
    sheet = Image.new("RGB", (columns * cell_w, ((len(rows) + columns - 1) // columns) * (cell_h + label_h)), (27, 29, 33))
    draw = ImageDraw.Draw(sheet)
    font = ImageFont.load_default()
    for index, row in enumerate(rows):
        with Image.open(root / "images" / row["file_name"]) as source:
            thumb = source.convert("RGB")
            thumb.thumbnail((cell_w - 12, cell_h - 12))
        x = (index % columns) * cell_w
        y = (index // columns) * (cell_h + label_h)
        sheet.paste(thumb, (x + (cell_w - thumb.width) // 2, y + (cell_h - thumb.height) // 2))
        draw.text((x + 8, y + cell_h + 4), f'{row["technical_rank"]:02d}  {row["technical_score"]:.1f}  {row["file_name"][:22]}', fill=(235, 235, 235), font=font)
    sheet.save(root / "technical_triage_contact_sheet.jpg", quality=90)

    result = {
        "status": "technical_triage_only",
        "candidate_count": len(rows),
        "ranking_method": "resolution, tonal entropy, grayscale variance, edge variance, clipping, color spread",
        "warning": "This score does not assess painterly style, originality, composition, material believability, copyright, or training rights. It never approves or rejects an image.",
        "ranked_candidates": rows,
    }
    (root / "technical_triage.json").write_text(
        json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    return result


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--candidates", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(rank_candidates(args.candidates), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
