#!/usr/bin/env python3
"""Append a small, resumable batch of new Ella candidates without touching existing reviews."""
from __future__ import annotations

import argparse
import hashlib
import json
import re
from pathlib import Path
from typing import Any

PROMPTS = [
    ("prop", "submersible_depth_meter", "An original compact submersible depth meter with a thick brass bezel, cloudy glass, dark enamel body and legible mechanical construction, isolated three-quarter view."),
    ("prop", "ship_bulkhead_valve", "A heavy ship bulkhead valve with a forged iron wheel, aged brass spindle, weathered bolts and believable functional joints, isolated three-quarter view."),
    ("furniture", "canal_lockers", "A pair of narrow workshop lockers made from dark painted metal and weathered timber, numbered brass-free blank plates, expressive proportions and visible hinges, three-quarter view."),
    ("furniture", "captains_chart_table", "A compact nautical chart table with a dark walnut top, sturdy curved supports, aged brass fittings and restrained wear, painterly three-quarter view."),
    ("architecture", "floodgate_control_house", "A small floodgate control house beside an industrial canal, sturdy masonry base, timber upper level, iron mechanisms and coherent load-bearing structure, wide architectural concept."),
    ("architecture", "covered_loading_dock", "A covered canal loading dock with timber beams, iron brackets, worn brick piers and a clear readable roof structure, atmospheric architectural concept."),
    ("material", "oxidized_copper_sheet", "A close material study of aged oxidized copper sheet with subtle green patina, directional hand-painted highlights, scratches on raised areas and broad readable metal planes, no object."),
    ("material", "wet_cobblestone", "A close material study of wet dark cobblestone with varied stone blocks, softened worn edges, restrained moss and broad painterly reflections, no buildings or objects."),
    ("environment", "canal_lock_chamber", "An industrial canal lock chamber with massive stone walls, timber gates, iron chains and dark water, coherent engineering and layered atmospheric depth."),
    ("environment", "floating_workshop_barge", "A small floating workshop barge moored in a narrow industrial canal, weathered timber hull, practical deck machinery, warm lanterns and cool mist, readable environment concept."),
]

def load_json(path: Path) -> dict[str, Any]:
    if not path.is_file():
        raise ValueError(f"Missing file: {path}")
    value = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(value, dict):
        raise ValueError(f"Expected a JSON object in {path}")
    return value

def load_jsonl(path: Path) -> list[dict[str, Any]]:
    if not path.is_file():
        raise ValueError(f"Missing file: {path}")
    rows = []
    for line_no, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip():
            continue
        row = json.loads(line)
        if not isinstance(row, dict):
            raise ValueError(f"{path}:{line_no}: expected a JSON object")
        rows.append(row)
    return rows

def slug(value: str) -> str:
    return re.sub(r"[^a-z0-9]+", "_", value.lower()).strip("_")

def validate_existing(root: Path) -> tuple[dict[str, Any], list[Path], list[dict[str, Any]]]:
    images_dir = root / "images"
    if not images_dir.is_dir():
        raise ValueError(f"Missing candidate images directory: {images_dir}")
    images = sorted(p for p in images_dir.iterdir() if p.is_file() and p.suffix.lower() == ".png")
    manifest = load_json(root / "generation_manifest.json")
    rights = load_jsonl(root / "rights_manifest.jsonl")
    names = {p.name for p in images}
    rights_names = [row.get("file_name") for row in rights]
    if len(images) != manifest.get("candidate_count") or len(rights) != len(images):
        raise ValueError("Image, rights-manifest and generation-manifest counts differ; refusing to append.")
    if len(set(rights_names)) != len(rights_names) or set(rights_names) != names:
        raise ValueError("Rights manifest does not match the existing candidate files.")
    if any(not p.with_suffix(".txt").is_file() for p in images):
        raise ValueError("An existing candidate is missing its caption; refusing to append.")
    if not isinstance(manifest.get("model"), str) or not manifest["model"].strip():
        raise ValueError("Generation manifest has no model identity.")
    return manifest, images, rights

def append_candidates(root: Path, profile_path: Path, count: int, seed: int, steps: int) -> dict[str, Any]:
    if not 1 <= count <= len(PROMPTS):
        raise ValueError(f"--count must be between 1 and {len(PROMPTS)}")
    if not 15 <= steps <= 60:
        raise ValueError("--steps must be between 15 and 60")
    manifest, existing_images, rights_rows = validate_existing(root)
    if manifest.get("extension_batches"):
        raise ValueError("An extension batch is already recorded. Refusing to append a duplicate batch.")
    if len(existing_images) != 40:
        raise ValueError(f"Expected the original 40-candidate batch, found {len(existing_images)}.")
    profile_bytes = profile_path.read_bytes()
    profile = json.loads(profile_bytes.decode("utf-8"))
    if profile.get("profile_id") != "ella.painterly" or profile.get("version") != "0.2.0":
        raise ValueError("Unexpected Ella art-direction profile.")
    model_id = manifest["model"]
    try:
        import torch
        from diffusers import StableDiffusionPipeline
    except ImportError as exc:
        raise SystemExit("Install the notebook's pinned torch/diffusers dependencies first.") from exc
    if not torch.cuda.is_available():
        raise SystemExit("CUDA GPU is required for image generation.")

    palette = profile.get("core", {}).get("palette", "muted_warm_cold")
    palette_text = {
        "muted_warm_cold": "muted teal, slate, warm ochre and restrained rust, warm practical light against cool shadows",
        "earth_muted": "muted earth, umber, moss, slate and restrained warm highlights",
        "custom": "restrained coherent custom palette with warm-cool contrast",
    }.get(palette)
    if not palette_text:
        raise ValueError(f"Unsupported palette: {palette}")
    wear = float(profile.get("core", {}).get("wear_intensity", 0.35))
    if not 0 <= wear <= 1:
        raise ValueError("Invalid wear_intensity in art profile.")
    wear_text = "restrained localized wear" if wear < 0.25 else ("localized wear on exposed edges" if wear < 0.65 else "purposeful pronounced wear on exposed edges")
    edge = {"hard": "crisp controlled edges", "chamfer_soft": "softly chamfered readable edges", "chamfer_broad": "broad sculptural chamfers"}.get(profile.get("core", {}).get("edge_policy", "chamfer_soft"))
    if not edge:
        raise ValueError("Unsupported edge policy in art profile.")
    style = (
        "Original painterly stylized realism for a fictional atmospheric industrial-fantasy world; "
        f"hand-painted concept-art finish, expressive functional silhouette, large readable color planes, {palette_text}, "
        f"{wear_text}, {edge}, material-specific surface response, integrated subtle brushwork, controlled detail density, "
        "coherent composition, believable construction, premium game environment art. "
        "Not a photograph, not glossy plastic, not generic cartoon, no text, no watermark, no logo."
    )

    pipe = StableDiffusionPipeline.from_pretrained(model_id, torch_dtype=torch.float16)
    pipe.enable_attention_slicing()
    pipe.enable_vae_slicing()
    pipe = pipe.to("cuda")
    images_dir = root / "images"
    new_rights = []
    start_index = len(existing_images) + 1
    for offset, (category, name, description) in enumerate(PROMPTS[:count]):
        index = start_index + offset
        filename = f"{index:03d}_{category}_{slug(name)}.png"
        target = images_dir / filename
        if target.exists() or target.with_suffix(".txt").exists():
            raise ValueError(f"Refusing to overwrite existing candidate: {filename}")
        image_seed = seed + offset * 997
        generator = torch.Generator(device="cuda").manual_seed(image_seed)
        image = pipe(
            f"{description} {style}", height=512, width=512,
            num_inference_steps=steps, guidance_scale=7.0, generator=generator
        ).images[0]
        image.save(target, format="PNG")
        target.with_suffix(".txt").write_text(
            f"{description} Category: {category}. Original Ella painterly stylized realism, "
            "muted warm-cool palette, readable silhouette, material-specific wear and atmospheric light.",
            encoding="utf-8"
        )
        previous = rights_rows[0] if rights_rows else {}
        inherited = bool(
            previous.get("rights_verified") is True
            and previous.get("license")
            and previous.get("rights_basis") == "license_allows_ml_training"
            and previous.get("source", "").startswith(f"Generated by {model_id};")
        )
        new_rights.append({
            "file_name": filename,
            "source": f"Generated by {model_id}; seed={image_seed}",
            "license": previous.get("license", "pending_manual_review") if inherited else "pending_manual_review",
            "rights_basis": "license_allows_ml_training",
            "rights_verified": inherited,
            "attribution": previous.get("attribution", "") if inherited else (
                f"Model output from {model_id}; review model terms before training."
            )
        })
        print(f"[{offset + 1}/{count}] {filename}", flush=True)

    all_rights = rights_rows + new_rights
    rights_path = root / "rights_manifest.jsonl"
    temp_rights = rights_path.with_name(rights_path.name + ".tmp")
    temp_rights.write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in all_rights), encoding="utf-8")
    temp_rights.replace(rights_path)
    old_count = manifest["candidate_count"]
    manifest["candidate_count"] = old_count + count
    manifest["extension_batches"] = [{
        "first_index": start_index, "count": count, "seed": seed,
        "steps": steps, "model": model_id,
        "profile_sha256": hashlib.sha256(profile_bytes).hexdigest(),
        "rights_inherited_from_same_model_terms": bool(new_rights and new_rights[0]["rights_verified"]),
    }]
    temp_manifest = root / "generation_manifest.json.tmp"
    temp_manifest.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    temp_manifest.replace(root / "generation_manifest.json")
    return {
        "status": "appended",
        "previous_count": old_count,
        "added_count": count,
        "total_count": old_count + count,
        "new_files": [row["file_name"] for row in new_rights],
        "rights_verified_for_new_files": all(row["rights_verified"] for row in new_rights),
        "warning": "Existing images, captions, review rows and AI proposals were not rewritten. If model terms were not already verified, review rights for the new outputs before training."
    }

def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--candidates", type=Path, required=True)
    parser.add_argument("--profile", type=Path, required=True)
    parser.add_argument("--count", type=int, default=10)
    parser.add_argument("--seed", type=int, default=981407)
    parser.add_argument("--steps", type=int, default=30)
    args = parser.parse_args()
    print(json.dumps(append_candidates(args.candidates, args.profile, args.count, args.seed, args.steps), ensure_ascii=False, indent=2))

if __name__ == "__main__":
    main()
