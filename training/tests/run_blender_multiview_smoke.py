#!/usr/bin/env python3
"""Headless Blender integration smoke test for RGB, mask, depth and normal passes."""
from __future__ import annotations

import json
import shutil
import struct
import subprocess
import tempfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
WORKER = ROOT / "training" / "blender_multiview_worker.py"


def write_triangle_glb(path: Path) -> None:
    positions = struct.pack(
        "<9f",
        -0.7, -0.6, 0.0,
         0.7, -0.6, 0.0,
         0.0,  0.7, 0.0,
    )
    indices = struct.pack("<3H", 0, 1, 2)
    binary = positions + indices
    document = {
        "asset": {"version": "2.0", "generator": "Ella Blender smoke test"},
        "scene": 0,
        "scenes": [{"nodes": [0]}],
        "nodes": [{"mesh": 0}],
        "meshes": [{
            "primitives": [{
                "attributes": {"POSITION": 0},
                "indices": 1,
                "mode": 4
            }]
        }],
        "buffers": [{"byteLength": len(binary)}],
        "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": len(positions), "target": 34962},
            {"buffer": 0, "byteOffset": len(positions), "byteLength": len(indices), "target": 34963}
        ],
        "accessors": [
            {
                "bufferView": 0, "componentType": 5126, "count": 3,
                "type": "VEC3", "min": [-0.7, -0.6, 0.0], "max": [0.7, 0.7, 0.0]
            },
            {"bufferView": 1, "componentType": 5123, "count": 3, "type": "SCALAR"}
        ]
    }
    encoded = json.dumps(document, separators=(",", ":")).encode("utf-8")
    encoded += b" " * ((4 - len(encoded) % 4) % 4)
    binary += b"\x00" * ((4 - len(binary) % 4) % 4)
    total = 12 + 8 + len(encoded) + 8 + len(binary)
    glb = (
        struct.pack("<4sII", b"glTF", 2, total)
        + struct.pack("<II", len(encoded), 0x4E4F534A) + encoded
        + struct.pack("<II", len(binary), 0x004E4942) + binary
    )
    path.write_bytes(glb)


def png_dimensions(path: Path) -> tuple[int, int]:
    data = path.read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n" or data[12:16] != b"IHDR":
        raise AssertionError(f"Not a valid PNG: {path}")
    return struct.unpack(">II", data[16:24])


def main() -> int:
    blender = shutil.which("blender")
    if not blender:
        raise SystemExit("Blender executable is required for this integration smoke test")
    with tempfile.TemporaryDirectory(prefix="ella-blender-smoke-") as directory:
        root = Path(directory)
        source = root / "triangle.glb"
        output = root / "rendered"
        write_triangle_glb(source)
        command = [
            blender, "--background", "--factory-startup", "--python-use-system-env", "--python", str(WORKER),
            "--", "--input", str(source), "--output", str(output),
            "--views", "4", "--resolution", "128"
        ]
        subprocess.run(command, check=True, timeout=600)
        metadata_path = output / "multiview.json"
        if not metadata_path.is_file():
            raise AssertionError("Worker did not write multiview.json")
        metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
        if len(metadata.get("views", [])) != 4:
            raise AssertionError("Expected exactly four rendered views")
        for view in metadata["views"]:
            for key in ("rgb", "mask", "depth", "normal"):
                path = output / view[key]
                if not path.is_file() or path.stat().st_size <= 32:
                    raise AssertionError(f"Missing or empty {key} output: {path}")
                if png_dimensions(path) != (128, 128):
                    raise AssertionError(f"Unexpected image dimensions: {path}")
        print("Blender multi-view smoke test passed: 4 RGB + mask + depth + normal sets.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
