#!/usr/bin/env python3
"""Structural quality report for binary glTF (GLB) files; no third-party deps."""
from __future__ import annotations
import argparse, json, math, struct
from pathlib import Path

GLB_MAGIC = b"glTF"
JSON_CHUNK = 0x4E4F534A
BIN_CHUNK = 0x004E4942

def inspect_glb(path: Path):
    size = path.stat().st_size
    with path.open("rb") as stream:
        header = stream.read(12)
        if len(header) != 12:
            raise ValueError("truncated GLB header")
        magic, version, declared = struct.unpack("<4sII", header)
        if magic != GLB_MAGIC:
            raise ValueError("invalid GLB magic")
        if version != 2:
            raise ValueError(f"unsupported GLB version {version}; expected 2")
        if declared != size:
            raise ValueError(f"GLB length mismatch: header={declared}, file={size}")
        json_data = None
        chunk_total = 0
        while chunk_total < size - 12:
            chunk_header = stream.read(8)
            if len(chunk_header) != 8:
                raise ValueError("truncated GLB chunk header")
            length, kind = struct.unpack("<II", chunk_header)
            if length % 4:
                raise ValueError("GLB chunk length is not 4-byte aligned")
            payload = stream.read(length)
            if len(payload) != length:
                raise ValueError("truncated GLB chunk payload")
            chunk_total += 8 + length
            if kind == JSON_CHUNK and json_data is None:
                json_data = payload
        if chunk_total != size - 12:
            raise ValueError("GLB chunk lengths do not match file length")
    if json_data is None:
        raise ValueError("GLB has no JSON chunk")
    try:
        doc = json.loads(json_data.decode("utf-8").rstrip(" \t\r\n\0"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise ValueError(f"invalid GLB JSON chunk: {exc}") from exc
    if doc.get("asset", {}).get("version") != "2.0":
        raise ValueError("glTF asset.version must be 2.0")
    meshes = doc.get("meshes", [])
    nodes = doc.get("nodes", [])
    materials = doc.get("materials", [])
    accessors = doc.get("accessors", [])
    primitives = [p for mesh in meshes for p in mesh.get("primitives", [])]
    issues = []
    warnings = []
    if not meshes:
        issues.append("no meshes")
    if not primitives:
        issues.append("no mesh primitives")
    triangle_primitives = 0
    for i, primitive in enumerate(primitives):
        mode = primitive.get("mode", 4)
        if mode == 4:
            triangle_primitives += 1
        else:
            warnings.append(f"primitive {i} uses non-triangle mode {mode}")
        if "attributes" not in primitive or "POSITION" not in primitive["attributes"]:
            issues.append(f"primitive {i} has no POSITION attribute")
        if "indices" in primitive and not (0 <= primitive["indices"] < len(accessors)):
            issues.append(f"primitive {i} has invalid indices accessor")
        material = primitive.get("material")
        if material is not None and not (0 <= material < len(materials)):
            issues.append(f"primitive {i} has invalid material reference")
    for i, accessor in enumerate(accessors):
        count = accessor.get("count")
        if not isinstance(count, int) or count < 0:
            issues.append(f"accessor {i} has invalid count")
        for bound_name in ("min", "max"):
            bounds = accessor.get(bound_name)
            if isinstance(bounds, list) and any(
                not isinstance(v, (int, float)) or not math.isfinite(v) for v in bounds
            ):
                issues.append(f"accessor {i} has non-finite {bound_name}")
    for i, node in enumerate(nodes):
        for child in node.get("children", []):
            if not isinstance(child, int) or child < 0 or child >= len(nodes):
                issues.append(f"node {i} has invalid child reference")
        mesh = node.get("mesh")
        if mesh is not None and (not isinstance(mesh, int) or mesh < 0 or mesh >= len(meshes)):
            issues.append(f"node {i} has invalid mesh reference")
    return {
        "file": str(path), "bytes": size, "glb_version": version,
        "mesh_count": len(meshes), "primitive_count": len(primitives),
        "triangle_primitive_count": triangle_primitives, "node_count": len(nodes),
        "material_count": len(materials), "accessor_count": len(accessors),
        "issues": issues, "warnings": warnings, "structurally_valid": not issues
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
        elif path.is_file():
            files.append(path)
    reports = []
    for path in files:
        try:
            report = inspect_glb(path)
        except Exception as exc:
            report = {"file": str(path), "structurally_valid": False, "issues": [str(exc)], "warnings": []}
        reports.append(report)
        state = "OK" if report["structurally_valid"] else "FAIL"
        print(f"{state} {path}: meshes={report.get('mesh_count','?')} primitives={report.get('primitive_count','?')}")
        for issue in report["issues"]: print(f"  ERROR: {issue}")
        for warning in report["warnings"]: print(f"  WARN: {warning}")
    if args.json_path:
        args.json_path.parent.mkdir(parents=True, exist_ok=True)
        args.json_path.write_text(json.dumps(reports, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    if not files:
        print("No .glb files found")
        return 2
    return 1 if any(not x["structurally_valid"] for x in reports) else 0

if __name__ == "__main__":
    raise SystemExit(main())
