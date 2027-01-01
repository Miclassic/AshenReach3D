#!/usr/bin/env python3
"""Run the optional Blender multi-view renderer over a curated GLB folder."""
from __future__ import annotations

import argparse
import json
import shutil
import subprocess
from pathlib import Path


def build_command(blender: str, script: Path, source: Path, output: Path, views: int, resolution: int):
    return [
        blender, "--background", "--factory-startup", "--python", str(script),
        "--", "--input", str(source), "--output", str(output),
        "--views", str(views), "--resolution", str(resolution),
    ]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True, help="Folder containing reviewed .glb files")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--blender", default=shutil.which("blender") or "blender")
    parser.add_argument("--views", type=int, default=8)
    parser.add_argument("--resolution", type=int, default=512)
    parser.add_argument("--limit", type=int, default=100)
    args = parser.parse_args(argv)
    if args.views < 4 or args.views > 32:
        parser.error("--views must be between 4 and 32")
    if args.resolution < 128 or args.resolution > 1024:
        parser.error("--resolution must be between 128 and 1024")
    if args.limit < 1:
        parser.error("--limit must be positive")
    if not args.input.is_dir():
        parser.error(f"input directory does not exist: {args.input}")
    blender_path = shutil.which(args.blender) if Path(args.blender).name == args.blender else args.blender
    if not blender_path or not Path(blender_path).exists():
        parser.error("Blender executable not found. Install Blender or pass --blender /path/to/blender.")
    script = Path(__file__).with_name("blender_multiview_worker.py").resolve()
    files = sorted(args.input.glob("*.glb"))[:args.limit]
    if not files:
        parser.error("no .glb files found in input directory")
    args.output.mkdir(parents=True, exist_ok=True)
    failures = []
    for index, source in enumerate(files, 1):
        target = args.output / source.stem
        command = build_command(str(blender_path), script, source.resolve(), target.resolve(), args.views, args.resolution)
        print(f"[{index}/{len(files)}] Rendering {source.name}", flush=True)
        result = subprocess.run(command, check=False)
        if result.returncode:
            failures.append({"file": source.name, "returncode": result.returncode})
    report = {
        "format": "ella_multiview_dataset", "version": 1,
        "views_per_asset": args.views, "resolution": args.resolution,
        "processed": len(files) - len(failures), "failed": failures,
        "outputs": "per-asset folders with RGB, silhouette, depth, camera-space normal PNG and multiview.json"
    }
    (args.output / "multiview_report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
