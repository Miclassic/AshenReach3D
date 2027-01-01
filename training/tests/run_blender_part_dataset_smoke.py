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



def write_disconnected_mesh_glb(path: Path) -> None:
    positions = struct.pack(
        "<18f",
        -0.8, -0.3, 0.0, -0.4, -0.3, 0.0, -0.6, 0.3, 0.0,
         0.4, -0.3, 0.0,  0.8, -0.3, 0.0,  0.6, 0.3, 0.0,
    )
    indices = struct.pack("<6H", 0, 1, 2, 3, 4, 5)
    binary = positions + indices
    document = {
        "asset": {"version": "2.0", "generator": "Ella disconnected component smoke"},
        "scene": 0,
        "scenes": [{"nodes": [0]}],
        "nodes": [{"name": "joined_panels", "mesh": 0}],
        "meshes": [{"primitives": [{"attributes": {"POSITION": 0}, "indices": 1, "mode": 4}]}],
        "buffers": [{"byteLength": len(binary)}],
        "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": len(positions), "target": 34962},
            {"buffer": 0, "byteOffset": len(positions), "byteLength": len(indices), "target": 34963},
        ],
        "accessors": [
            {"bufferView": 0, "componentType": 5126, "count": 6, "type": "VEC3",
             "min": [-0.8, -0.3, 0.0], "max": [0.8, 0.3, 0.0]},
            {"bufferView": 1, "componentType": 5123, "count": 6, "type": "SCALAR"},
        ],
    }
    encoded = json.dumps(document, separators=(",", ":")).encode()
    encoded += b" " * ((4 - len(encoded) % 4) % 4)
    binary += b"\0" * ((4 - len(binary) % 4) % 4)
    total = 12 + 8 + len(encoded) + 8 + len(binary)
    path.write_bytes(
        struct.pack("<4sII", b"glTF", 2, total)
        + struct.pack("<II", len(encoded), 0x4E4F534A) + encoded
        + struct.pack("<II", len(binary), 0x004E4942) + binary
    )


def run_worker(blender: str, source: Path, output: Path) -> None:
    subprocess.run([
        blender, "--background", "--factory-startup", "--python", str(WORKER),
        "--", "--input", str(source), "--output", str(output),
        "--views", "4", "--resolution", "128",
    ], check=True, timeout=900)


def main():
    blender = shutil.which("blender")
    if not blender:
        raise SystemExit("Blender executable is required")
    with tempfile.TemporaryDirectory(prefix="ella-part-smoke-") as directory:
        root = Path(directory)
        source, output = root / "two_parts.glb", root / "out"
        write_two_part_glb(source)
        run_worker(blender, source, output)
        manifest_path = output / "parts_geometry.json"
        if not manifest_path.is_file():
            raise AssertionError("parts_geometry.json missing")
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        if manifest["part_count"] != 2 or len(manifest["visible_part_masks"]) != 8:
            raise AssertionError("Expected two mesh parts and eight masks")
        if len(manifest.get("rgb_views", [])) != 4:
            raise AssertionError("Expected four aligned RGB reference views")
        for record in manifest["rgb_views"]:
            path = output / record["file"]
            if not path.is_file() or path.stat().st_size <= 32:
                raise AssertionError(f"Missing RGB reference view: {path}")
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
        print("Blender part dataset smoke test passed: 2 separate mesh objects, 8 masks.")

        # A single glTF mesh containing two disconnected triangles must also
        # produce two independently addressable dataset parts.
        disconnected_source = root / "disconnected_components.glb"
        disconnected_output = root / "disconnected_out"
        write_disconnected_mesh_glb(disconnected_source)
        run_worker(blender, disconnected_source, disconnected_output)
        disconnected = json.loads(
            (disconnected_output / "parts_geometry.json").read_text(encoding="utf-8")
        )
        if disconnected["part_count"] != 2 or len(disconnected["visible_part_masks"]) != 8:
            raise AssertionError("One mesh with two disconnected islands must produce two parts and eight masks")
        if len(disconnected.get("rgb_views", [])) != 4:
            raise AssertionError("Disconnected component dataset must retain aligned RGB views")
        if {part["source_object_name"] for part in disconnected["parts"]} != {"joined_panels"}:
            raise AssertionError("Disconnected components must retain their source object identity")
        if {part["segmentation_method"] for part in disconnected["parts"]} != {"connected_face_component"}:
            raise AssertionError("Disconnected components must be explicitly identified in metadata")
        if {part["component_index"] for part in disconnected["parts"]} != {0, 1}:
            raise AssertionError("Component indices are missing or unstable")
        if any(part["triangle_count"] != 1 or part["component_count"] != 2
               for part in disconnected["parts"]):
            raise AssertionError("Each disconnected triangle should become one component")
        for record in disconnected["visible_part_masks"]:
            if not (disconnected_output / record["file"]).is_file():
                raise AssertionError("A disconnected-component mask is missing")
        print("Blender connected-component smoke test passed: one source mesh -> two parts.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
