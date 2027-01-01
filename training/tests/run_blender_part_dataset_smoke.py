#!/usr/bin/env python3
"""Headless Blender integration smoke test for per-mesh visible-part masks."""
from __future__ import annotations

import json
import shutil
import struct
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
WORKER = ROOT / "training" / "blender_part_dataset_worker.py"


def write_two_part_glb(path: Path) -> None:
    positions = struct.pack("<9f", -0.35, -0.35, 0.0, 0.35, -0.35, 0.0, 0.0, 0.35, 0.0)
    indices = struct.pack("<3H", 0, 1, 2)
    binary = positions + indices
    document = {
        "asset": {"version": "2.0", "generator": "Ella part dataset smoke"},
        "scene": 0, "scenes": [{"nodes": [0, 1]}],
        "nodes": [{"name": "left_panel", "mesh": 0, "translation": [-0.45, 0, 0]},
                  {"name": "right_panel", "mesh": 0, "translation": [0.45, 0, 0]}],
        "meshes": [{"primitives": [{"attributes": {"POSITION": 0}, "indices": 1, "mode": 4}]}],
        "buffers": [{"byteLength": len(binary)}],
        "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": len(positions), "target": 34962},
            {"buffer": 0, "byteOffset": len(positions), "byteLength": len(indices), "target": 34963}],
        "accessors": [
            {"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3",
             "min": [-0.35, -0.35, 0], "max": [0.35, 0.35, 0]},
            {"bufferView": 1, "componentType": 5123, "count": 3, "type": "SCALAR"}],
    }
    encoded = json.dumps(document, separators=(",", ":")).encode()
    encoded += b" " * ((4 - len(encoded) % 4) % 4)
    binary += b"\0" * ((4 - len(binary) % 4) % 4)
    total = 12 + 8 + len(encoded) + 8 + len(binary)
    path.write_bytes(struct.pack("<4sII", b"glTF", 2, total) +
                     struct.pack("<II", len(encoded), 0x4E4F534A) + encoded +
                     struct.pack("<II", len(binary), 0x004E4942) + binary)


def main():
    blender = shutil.which("blender")
    if not blender:
        raise SystemExit("Blender executable is required")
    with tempfile.TemporaryDirectory(prefix="ella-part-smoke-") as directory:
        root = Path(directory)
        source, output = root / "two_parts.glb", root / "out"
        write_two_part_glb(source)
        subprocess.run([
            blender, "--background", "--factory-startup", "--python", str(WORKER),
            "--", "--input", str(source), "--output", str(output),
            "--views", "4", "--resolution", "128",
        ], check=True, timeout=900)
        manifest_path = output / "parts_geometry.json"
        if not manifest_path.is_file():
            raise AssertionError("parts_geometry.json missing")
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        if manifest["part_count"] != 2 or len(manifest["visible_part_masks"]) != 8:
            raise AssertionError("Expected two mesh parts and eight masks")
        import hashlib
        if manifest["source_sha256"] != hashlib.sha256(source.read_bytes()).hexdigest():
            raise AssertionError("Source GLB SHA-256 was not recorded correctly")
        if {p["source_object_name"] for p in manifest["parts"]} != {"left_panel", "right_panel"}:
            raise AssertionError("Imported mesh object names were not preserved")
        for record in manifest["visible_part_masks"]:
            path = output / record["file"]
            if not path.is_file() or path.stat().st_size <= 32:
                raise AssertionError(f"Missing part mask: {path}")
            if record["file"].endswith(".png") is False:
                raise AssertionError("Mask output must be PNG")
        for part in manifest["parts"]:
            if part["triangle_count"] != 1 or len(part["world_transform_matrix"]) != 4:
                raise AssertionError("Part geometry or transform metadata is incomplete")
            if part["semantic_label"] is not None:
                raise AssertionError("Semantic labels must remain unreviewed")
        print("Blender part dataset smoke test passed: 2 parts, 8 masks, geometry metadata.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
