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
            view = row.get("view_index")
            if not isinstance(view, int) or isinstance(view, bool) or view in rgb_by_view:
                raise ValueError("invalid RGB view index")
            rel = safe_path(row.get("file"), str(manifest_path))
            full = (folder / rel).resolve()
            if not full.is_relative_to(folder) or not full.is_file():
                raise ValueError("RGB view is missing or outside asset folder")
            rgb_by_view[view] = full
        masks_by_part = {}
        for row in masks:
            part_id, view = row.get("part_id"), row.get("view_index")
            if part_id not in ids or not isinstance(view, int) or isinstance(view, bool):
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
