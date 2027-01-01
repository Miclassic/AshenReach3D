#!/usr/bin/env python3
"""Generate original Ella-style dataset candidates with a local Diffusers pipeline."""
from __future__ import annotations

import argparse
import hashlib
import json
import re
from pathlib import Path

PROMPTS = [
    ("prop", "brass_compass", "A precision maritime compass with a heavy aged brass case, dark walnut lid, tiny engraved mechanical details and a readable circular silhouette, isolated three-quarter product view."),
    ("prop", "mechanical_lantern", "A portable mechanical lantern with a thick brass frame, cloudy glass panes, dark leather handle and a warm candle-like glow, isolated three-quarter product view."),
    ("prop", "pressure_gauge", "An antique industrial pressure gauge with a cream dial, oxidized copper housing, exposed screws and a compact readable silhouette, isolated product view."),
    ("prop", "folding_telescope", "A folding brass telescope with dark wood grip rings, worn joints and a distinctive telescopic silhouette, arranged diagonally on a dark workbench."),
    ("prop", "clockwork_key", "A large ornate winding key made from dark steel and aged brass, asymmetrical handle, visible functional teeth and restrained engraved decoration."),
    ("prop", "field_radio", "An original rugged field radio with dark wood side panels, brass knobs, muted green enamel and a clear functional front layout, three-quarter view."),
    ("prop", "ceramic_vessel", "A hand-thrown ceramic storage vessel with a deep muted teal glaze, warm ochre rim, subtle chips and a strong sculptural silhouette."),
    ("prop", "mechanical_lock", "A complex but believable mechanical door lock with aged brass plates, dark iron levers and visible functional parts, isolated three-quarter view."),
    ("furniture", "writing_desk", "A compact old-world writing desk with expressive curved legs, dark walnut, aged brass pulls and a few large readable construction details, three-quarter view."),
    ("furniture", "workshop_stool", "A sturdy workshop stool with a broad worn wooden seat, forged iron braces and slightly exaggerated functional proportions, isolated product view."),
    ("furniture", "reading_lamp", "A sculptural desk lamp with a heavy cast base, muted green enamel stem, warm brass joints and a warm pool of light, dark studio background."),
    ("furniture", "storage_cabinet", "A narrow industrial storage cabinet combining weathered dark wood, riveted iron corners and aged brass labels, strong readable silhouette."),
    ("furniture", "dining_chair", "An original high-backed dining chair with a carved dark wood frame, muted upholstery, expressive proportions and visible joinery, three-quarter view."),
    ("furniture", "side_table", "A small side table with a thick walnut top, asymmetrical forged metal supports and worn brass corner details, isolated three-quarter view."),
    ("furniture", "tool_chest", "A compact craftsman's tool chest with layered drawers, dark wood, aged brass handles and restrained edge wear, front three-quarter view."),
    ("furniture", "wall_shelf", "A wall-mounted shelf with an asymmetrical iron bracket, dark timber boards and a few carefully arranged objects, painterly interior prop study."),
    ("architecture", "narrow_house_front", "An original narrow townhouse facade with steep roofline, irregular masonry, tall windows and restrained industrial-victorian ornament, eye-level architectural concept."),
    ("architecture", "workshop_entry", "A small workshop entrance with a heavy timber door, riveted iron frame, warm window light and weathered stone surround, atmospheric street view."),
    ("architecture", "canal_bridge", "A compact stone canal bridge with iron railings, worn masonry, subtle asymmetry and a muted industrial waterfront atmosphere, wide environment concept."),
    ("architecture", "factory_roofline", "A distinctive old industrial roofline with chimneys, copper vents, slate roofs and layered silhouettes under a cloudy sky, architectural concept painting."),
    ("architecture", "interior_stairwell", "A narrow old-world stairwell with dark timber rails, worn plaster, a tall window and a strong diagonal composition, atmospheric interior concept."),
    ("architecture", "market_hall", "A small covered market hall with timber trusses, iron columns, warm hanging lamps and a readable repeating structure, painterly environment concept."),
    ("architecture", "stone_gate", "A weathered stone gatehouse with a heavy iron gate, sculpted buttresses and warm light beyond the opening, original architectural concept."),
    ("architecture", "canal_workshop", "A waterside workshop building on a narrow canal, timber loading doors, aged brick, copper pipes and moody reflected light, original environment concept."),
    ("material", "aged_brass_study", "A close material study of aged brass with directional hand-painted highlights, fine scratches concentrated on raised edges and warm-cool reflected light, no object."),
    ("material", "weathered_walnut", "A close material study of dark walnut wood with visible grain, rubbed corners, subtle oil sheen and broad painterly color variation, no object."),
    ("material", "worn_stone", "A close material study of damp old stone with chipped edges, mineral stains, moss in crevices and broad readable surface planes, no object."),
    ("material", "green_enamel", "A close material study of muted deep-green enamel over metal, small chips at exposed edges, controlled gloss and warm reflected highlights, no object."),
    ("environment", "rainy_canal", "A narrow industrial canal after rain, dark water reflections, old brick buildings, warm windows against cool blue-green shadows and layered atmospheric depth."),
    ("environment", "workshop_interior", "A compact craftsman's workshop with a heavy workbench, hanging tools, warm task lighting, dark timber and cool ambient shadows, readable uncluttered composition."),
    ("environment", "foggy_courtyard", "An enclosed old stone courtyard with irregular facades, a few warm lamps, wet paving and restrained fog, strong architectural silhouettes."),
    ("environment", "harbor_dawn", "A small industrial harbor at dawn with timber boats, brass-toned lamps, weathered warehouses and muted teal-grey water, painterly atmospheric scene."),
    ("environment", "foundry_corner", "A quiet corner of an old foundry with a large furnace door, iron tools, worn stone floor and warm light fading into cool shadow, clear visual hierarchy."),
    ("environment", "apothecary_room", "An original apothecary room with dark shelves, ceramic jars, brass instruments, warm window light and a carefully controlled muted palette."),
    ("environment", "storm_waterfront", "A stormy waterfront with heavy clouds, choppy dark water, weathered timber piers and a few warm lights, cinematic but readable environment concept."),
    ("environment", "old_library", "A small old library with tall dark-wood shelves, a narrow gallery, brass reading lamps and atmospheric shafts of dusty light, painterly interior concept."),
    ("prop", "diving_helmet", "An original antique diving helmet with aged brass, thick glass ports, dark leather seals and visible functional fasteners, isolated three-quarter view."),
    ("prop", "hand_cranked_pump", "A compact hand-cranked water pump with cast iron body, aged brass fittings and a dark wooden handle, believable mechanical construction."),
    ("furniture", "industrial_bedside", "A narrow bedside cabinet with dark timber, a single brass pull, slightly exaggerated feet and a worn painted side panel, three-quarter view."),
    ("architecture", "iron_greenhouse", "A small glass greenhouse with a delicate aged-iron frame, weathered stone base and warm interior glow, original architectural concept."),
]

STYLE = (
    "Original painterly stylized realism for a fictional atmospheric industrial-fantasy world; "
    "hand-painted concept-art finish, expressive but functional silhouette, large readable color planes, "
    "muted teal, slate, warm ochre and restrained rust palette, warm practical light against cool shadows, "
    "localized wear on exposed edges, material-specific surface response, subtle brushwork integrated into forms, "
    "controlled detail density, coherent composition, believable construction, premium game environment art. "
    "Not a photograph, not glossy plastic, not generic cartoon, no text, no letters, no watermark, no logo."
)

def slug(value: str) -> str:
    return re.sub(r"[^a-z0-9]+", "_", value.lower()).strip("_")

def build_style(profile: dict) -> str:
    if profile.get("profile_id") != "ella.painterly" or profile.get("version") != "0.2.0":
        raise ValueError("Expected docs/profiles/ella.painterly.v0.2.0.json")
    core = profile.get("core", {})
    palette_name = core.get("palette", "muted_warm_cold")
    palettes = {
        "muted_warm_cold": "muted teal, slate, warm ochre and restrained rust palette, warm practical light against cool shadows",
        "earth_muted": "muted earth, umber, moss, slate and restrained warm highlights",
        "custom": "a restrained coherent custom palette with warm-cool contrast"
    }
    if palette_name not in palettes:
        raise ValueError(f"Unsupported palette in Ella art profile: {palette_name}")
    wear = float(core.get("wear_intensity", 0.35))
    if not 0.0 <= wear <= 1.0:
        raise ValueError("Ella profile wear_intensity must be between 0 and 1")
    wear_phrase = "very restrained localized wear" if wear < 0.25 else (
        "localized wear on exposed edges" if wear < 0.65 else "pronounced but purposeful wear on exposed edges"
    )
    edge = core.get("edge_policy", "chamfer_soft")
    edge_phrase = {
        "hard": "crisp controlled edges",
        "chamfer_soft": "softly chamfered readable edges",
        "chamfer_broad": "broad sculptural chamfers"
    }.get(edge)
    if edge_phrase is None:
        raise ValueError(f"Unsupported edge_policy in Ella art profile: {edge}")
    return (
        "Original painterly stylized realism for a fictional atmospheric industrial-fantasy world; "
        "hand-painted concept-art finish, expressive but functional silhouette, large readable color planes, "
        f"{palettes[palette_name]}, {wear_phrase}, {edge_phrase}, "
        "material-specific surface response, subtle brushwork integrated into forms, controlled detail density, "
        "coherent composition, believable construction, premium game environment art. "
        "Not a photograph, not glossy plastic, not generic cartoon, no text, no letters, no watermark, no logo."
    )

def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True, help="Candidate dataset directory")
    parser.add_argument("--profile", type=Path, required=True, help="Ella art-direction profile JSON")
    parser.add_argument("--count", type=int, default=40)
    parser.add_argument("--model", default="stable-diffusion-v1-5/stable-diffusion-v1-5")
    parser.add_argument("--seed", type=int, default=730142)
    parser.add_argument("--steps", type=int, default=30)
    parser.add_argument("--guidance", type=float, default=7.0)
    args = parser.parse_args()
    if not 1 <= args.count <= len(PROMPTS):
        raise SystemExit(f"--count must be between 1 and {len(PROMPTS)}")
    if args.steps < 15 or args.steps > 60:
        raise SystemExit("--steps must be between 15 and 60")

    try:
        import torch
        from diffusers import StableDiffusionPipeline
    except ImportError as exc:
        raise SystemExit("Install torch and diffusers before running generation.") from exc
    if not torch.cuda.is_available():
        raise SystemExit("A CUDA GPU is required. Run this notebook on a Colab GPU runtime.")

    profile_bytes = args.profile.read_bytes()
    profile = json.loads(profile_bytes.decode("utf-8"))
    style = build_style(profile)

    output = args.output
    images_dir = output / "images"
    images_dir.mkdir(parents=True, exist_ok=True)
    rights_path = output / "rights_manifest.jsonl"
    if rights_path.exists() or any(images_dir.iterdir()):
        raise SystemExit(f"Refusing to overwrite a non-empty candidate dataset: {output}")

    pipe = StableDiffusionPipeline.from_pretrained(args.model, torch_dtype=torch.float16)
    pipe.enable_attention_slicing()
    pipe.enable_vae_slicing()
    pipe = pipe.to("cuda")

    rights_rows = []
    for index, (category, name, description) in enumerate(PROMPTS[:args.count], 1):
        filename = f"{index:03d}_{category}_{slug(name)}.png"
        prompt = f"{description} {style}"
        image_seed = args.seed + index * 997
        generator = torch.Generator(device="cuda").manual_seed(image_seed)
        image = pipe(
            prompt, height=512, width=512, num_inference_steps=args.steps,
            guidance_scale=args.guidance, generator=generator
        ).images[0]
        image.save(images_dir / filename, format="PNG")
        (images_dir / f"{Path(filename).stem}.txt").write_text(
            f"{description} Category: {category}. Original Ella painterly stylized realism, "
            "muted warm-cool palette, readable silhouette, material-specific wear and atmospheric light.",
            encoding="utf-8"
        )
        rights_rows.append({
            "file_name": filename,
            "source": f"Generated by {args.model}; seed={image_seed}",
            "license": "pending_manual_review",
            "rights_basis": "license_allows_ml_training",
            "rights_verified": False,
            "attribution": f"Model output from {args.model}; review the model license and applicable output terms before training."
        })
        print(f"[{index}/{args.count}] {filename}")

    rights_path.write_text(
        "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rights_rows),
        encoding="utf-8"
    )
    metadata = {
        "generator": "Ella original candidate generator",
        "model": args.model,
        "model_card_url": f"https://huggingface.co/{args.model}",
        "seed": args.seed,
        "steps": args.steps,
        "guidance": args.guidance,
        "resolution": 512,
        "candidate_count": args.count,
        "art_direction_profile": f"{profile['profile_id']}@{profile['version']}",
        "art_direction_profile_sha256": hashlib.sha256(profile_bytes).hexdigest(),
        "rights_status": "manual_review_required",
        "training_status": "not_approved"
    }
    (output / "generation_manifest.json").write_text(
        json.dumps(metadata, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    print(json.dumps(metadata, ensure_ascii=False, indent=2))

if __name__ == "__main__":
    main()
