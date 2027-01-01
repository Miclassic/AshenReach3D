#!/usr/bin/env python3
"""Estimate mobile-facing GLB budgets without modifying source assets."""
from __future__ import annotations
import argparse, base64, json, struct
from pathlib import Path
from urllib.parse import unquote_to_bytes

GLB_MAGIC = b"glTF"
JSON_CHUNK = 0x4E4F534A
BIN_CHUNK = 0x004E4942

def read_glb_document(path: Path):
    size = path.stat().st_size
    with path.open("rb") as stream:
        header = stream.read(12)
        if len(header) != 12:
            raise ValueError("truncated GLB header")
        magic, version, declared = struct.unpack("<4sII", header)
        if magic != GLB_MAGIC or version != 2 or declared != size:
            raise ValueError("invalid GLB v2 header or declared file size")
        document, binary, consumed = None, b"", 0
        while consumed < size - 12:
            chunk_header = stream.read(8)
            if len(chunk_header) != 8:
                raise ValueError("truncated GLB chunk header")
            length, kind = struct.unpack("<II", chunk_header)
            payload = stream.read(length)
            if len(payload) != length:
                raise ValueError("truncated GLB chunk payload")
            consumed += 8 + length
            if kind == JSON_CHUNK and document is None:
                document = json.loads(payload.decode("utf-8").rstrip(" \t\r\n\0"))
            elif kind == BIN_CHUNK and not binary:
                binary = payload
        if consumed != size - 12:
            raise ValueError("GLB chunk lengths do not match file size")
    if not isinstance(document, dict) or document.get("asset", {}).get("version") != "2.0":
        raise ValueError("missing glTF 2.0 JSON document")
    return document, binary

def _png_size(data: bytes):
    if len(data) >= 24 and data[:8] == b"\x89PNG\r\n\x1a\n" and data[12:16] == b"IHDR":
        return struct.unpack(">II", data[16:24])
    return None

def _jpeg_size(data: bytes):
    if len(data) < 4 or data[:2] != b"\xff\xd8":
        return None
    index = 2
    while index + 4 <= len(data):
        if data[index] != 0xFF:
            index += 1
            continue
        while index < len(data) and data[index] == 0xFF:
            index += 1
        if index >= len(data):
            break
        marker = data[index]
        index += 1
        if marker in (0xD8, 0xD9) or 0xD0 <= marker <= 0xD7:
            continue
        if index + 2 > len(data):
            break
        segment_length = int.from_bytes(data[index:index + 2], "big")
        if segment_length < 2 or index + segment_length > len(data):
            break
        if marker in (0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF):
            if segment_length >= 7:
                height = int.from_bytes(data[index + 3:index + 5], "big")
                width = int.from_bytes(data[index + 5:index + 7], "big")
                return width, height
            return None
        index += segment_length
    return None

def _image_dimensions(image, buffer_views, binary):
    uri = image.get("uri")
    if isinstance(uri, str):
        if uri.startswith("data:") and "," in uri:
            header, payload = uri.split(",", 1)
            try:
                raw = base64.b64decode(payload) if ";base64" in header else unquote_to_bytes(payload)
            except (ValueError, base64.binascii.Error):
                return None
            return _png_size(raw) or _jpeg_size(raw)
        return None
    view_index = image.get("bufferView")
    if not isinstance(view_index, int) or not 0 <= view_index < len(buffer_views):
        return None
    view = buffer_views[view_index]
    if view.get("buffer", 0) != 0:
        return None
    offset, length = view.get("byteOffset", 0), view.get("byteLength", 0)
    if not isinstance(offset, int) or not isinstance(length, int) or offset < 0 or length < 0:
        return None
    raw = binary[offset:offset + length]
    if len(raw) != length:
        return None
    return _png_size(raw) or _jpeg_size(raw)

def analyze_mobile_budget(path: Path):
    document, binary = read_glb_document(path)
    accessors = document.get("accessors", [])
    meshes = document.get("meshes", [])
    primitives = [p for mesh in meshes for p in mesh.get("primitives", [])]
    triangles, vertex_references = 0, 0
    material_indices = set()
    for primitive in primitives:
        position_index = primitive.get("attributes", {}).get("POSITION")
        vertex_count = 0
        if isinstance(position_index, int) and 0 <= position_index < len(accessors):
            vertex_count = max(0, int(accessors[position_index].get("count", 0)))
        vertex_references += vertex_count
        element_count = vertex_count
        index = primitive.get("indices")
        if isinstance(index, int) and 0 <= index < len(accessors):
            element_count = max(0, int(accessors[index].get("count", 0)))
        mode = primitive.get("mode", 4)
        if mode == 4:
            triangles += element_count // 3
        elif mode in (5, 6):
            triangles += max(0, element_count - 2)
        material = primitive.get("material")
        if isinstance(material, int) and material >= 0:
            material_indices.add(material)

    skins = document.get("skins", [])
    joints = {joint for skin in skins for joint in skin.get("joints", []) if isinstance(joint, int)}
    images, buffer_views = document.get("images", []), document.get("bufferViews", [])
    image_sizes, unresolved = [], 0
    for image in images:
        dimensions = _image_dimensions(image, buffer_views, binary)
        if dimensions and dimensions[0] > 0 and dimensions[1] > 0:
            image_sizes.append({"width": dimensions[0], "height": dimensions[1], "pixels": dimensions[0] * dimensions[1]})
        else:
            unresolved += 1
    largest = max(image_sizes, key=lambda item: item["pixels"], default=None)
    material_count = len(document.get("materials", []))
    band = "mobile_standard_candidate" if triangles <= 8000 else ("mobile_complex_candidate" if triangles <= 20000 else "lod_review_recommended")
    warnings = []
    if triangles > 20000:
        warnings.append("Triangle estimate exceeds the preliminary 20k review threshold; inspect silhouette-preserving LOD options.")
    elif triangles > 8000:
        warnings.append("Triangle estimate exceeds the preliminary 8k standard-object target; review complexity and device performance.")
    if material_count > 4:
        warnings.append("More than four materials are declared; consider atlasing or consolidating materials where visually safe.")
    if largest and max(largest["width"], largest["height"]) > 1024:
        warnings.append("At least one embedded image exceeds 1024 px; review texture downscaling and mipmap memory.")
    if len(joints) > 64:
        warnings.append("More than 64 unique joints are referenced; review rig complexity and runtime skinning cost.")
    if unresolved:
        warnings.append(f"{unresolved} image(s) have dimensions that could not be read from embedded PNG/JPEG data.")
    if not primitives:
        warnings.append("No mesh primitives were found; geometry budget is unavailable.")
    return {
        "file": str(path), "file_bytes": path.stat().st_size,
        "mesh_count": len(meshes), "primitive_count": len(primitives),
        "estimated_triangles": triangles, "estimated_vertex_references": vertex_references,
        "material_count": material_count, "primitive_material_count": len(material_indices),
        "image_count": len(images), "embedded_image_dimensions": image_sizes,
        "unresolved_image_count": unresolved, "largest_embedded_image": largest,
        "skin_count": len(skins), "unique_joint_count": len(joints),
        "animation_count": len(document.get("animations", [])),
        "geometry_band": band, "thresholds_are_heuristics": True,
        "warnings": warnings, "source_modified": False,
    }

def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paths", nargs="+", type=Path, help="GLB files or directories")
    parser.add_argument("--json", dest="json_path", type=Path)
    args = parser.parse_args(argv)
    files = []
    for path in args.paths:
        if path.is_dir():
            files.extend(sorted(path.rglob("*.glb")))
        elif path.is_file() and path.suffix.lower() == ".glb":
            files.append(path)
    reports = []
    for path in files:
        try:
            report = analyze_mobile_budget(path)
            print(f"{report['geometry_band']}: {path.name} — ~{report['estimated_triangles']} triangles, {report['material_count']} materials")
        except Exception as exc:
            report = {"file": str(path), "error": str(exc), "source_modified": False}
            print(f"FAIL {path}: {exc}")
        reports.append(report)
    if args.json_path:
        args.json_path.parent.mkdir(parents=True, exist_ok=True)
        args.json_path.write_text(json.dumps(reports, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    if not files:
        print("No .glb files found")
        return 2
    return 1 if any("error" in report for report in reports) else 0

if __name__ == "__main__":
    raise SystemExit(main())
