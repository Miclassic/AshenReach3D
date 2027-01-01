#!/usr/bin/env python3
"""Run the Blender part-mask and geometry metadata worker over reviewed GLB files."""
from __future__ import annotations

import argparse
import json
import shutil
import subprocess
from pathlib import Path


def build_command(blender: str, script: Path, source: Path, output: Path, views: int, resolution: int, max_parts: int):
    return [
        blender, "--background", "--factory-startup", "--python", str(script),
        "--", "--input", str(source), "--output", str(output),
        "--views", str(views), "--resolution", str(resolution), "--max-parts", str(max_parts),
    ]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--blender", default=shutil.which("blender") or "blender")
    parser.add_argument("--views", type=int, default=8)
    parser.add_argument("--resolution", type=int, default=256)
    parser.add_argument("--limit", type=int, default=20)
    parser.add_argument("--max-parts", type=int, default=128)
    args = parser.parse_args(argv)
    if not args.input.is_dir():
        parser.error(f"input directory does not exist: {args.input}")
    if not 4 <= args.views <= 32:
        parser.error("--views must be between 4 and 32")
    if not 128 <= args.resolution <= 1024:
        parser.error("--resolution must be between 128 and 1024")
    if args.limit < 1 or not 1 <= args.max_parts <= 512:
        parser.error("--limit and --max-parts must be positive and within supported bounds")
    blender_path = shutil.which(args.blender) if Path(args.blender).name == args.blender else args.blender
    if not blender_path or not Path(blender_path).exists():
        parser.error("Blender executable not found")
    script = Path(__file__).with_name("blender_part_dataset_worker.py").resolve()
    files = sorted(args.input.glob("*.glb"))[:args.limit]
    if not files:
        parser.error("no .glb files found in input directory")
    args.output.mkdir(parents=True, exist_ok=True)
    failures = []
    for index, source in enumerate(files, 1):
        target = args.output / source.stem
        command = build_command(str(blender_path), script, source.resolve(), target.resolve(),
                                args.views, args.resolution, args.max_parts)
        print(f"[{index}/{len(files)}] Extracting parts from {source.name}", flush=True)
        result = subprocess.run(command, check=False, timeout=900)
        if result.returncode:
            failures.append({"file": source.name, "returncode": result.returncode})
    report = {
        "format": "ella_part_dataset_report", "version": 1,
        "processed": len(files) - len(failures), "failed": failures,
        "outputs": "per-asset parts_geometry.json and visible per-part masks",
        "note": "Mesh-object separation is inherited from source GLB; semantic labeling is not automatic.",
    }
    (args.output / "part_dataset_report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
