#!/usr/bin/env python3
"""Validate reviewed semantic labels and relations for mesh parts extracted from GLB.

This tool does not infer part names or functions. It validates human-authored labels,
their mask evidence, source provenance and training-license gate.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
from pathlib import Path, PurePosixPath

ID_PATTERN = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}$")
SHA256_PATTERN = re.compile(r"^[0-9a-f]{64}$")
USAGES = {"train", "study_only"}
REVIEW_STATES = {"draft", "reviewed"}
SCOPES = {"all_parts", "selected_parts"}
TRAIN_LICENSES = {"CC0", "CC0-1.0", "CC-BY-4.0", "PUBLIC-DOMAIN"}
RELATIONS = {
    "attached_to", "supports", "covers", "inside", "above", "below",
    "left_of", "right_of", "front_of", "behind", "hinged_to",
    "rotates_around", "connects_to", "contains", "part_of", "adjacent_to",
}


def read_jsonl(path: Path) -> list[dict]:
    rows = []
    for line_no, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not raw.strip() or raw.lstrip().startswith("#"):
            continue
        try:
            item = json.loads(raw)
        except json.JSONDecodeError as exc:
            raise ValueError(f"{path}:{line_no}: invalid JSON: {exc.msg}") from exc
        if not isinstance(item, dict):
            raise ValueError(f"{path}:{line_no}: each record must be a JSON object")
        rows.append(item)
    return rows


def required_text(item: dict, key: str, where: str, limit: int = 1000) -> str:
    value = item.get(key)
    if not isinstance(value, str) or not value.strip() or len(value.strip()) > limit:
        raise ValueError(f"{where}: {key} must be a non-empty string (max {limit} chars)")
    return value.strip()


def safe_relative(value: str, where: str) -> PurePosixPath:
    if "\\" in value:
        raise ValueError(f"{where}: paths must use forward slashes")
    path = PurePosixPath(value)
    if path.is_absolute() or not path.parts or any(part in {"", ".", ".."} for part in path.parts):
        raise ValueError(f"{where}: path must be a safe relative path")
    return path


def contained_file(root: Path, relative: str, where: str) -> Path:
    path = safe_relative(relative, where)
    resolved_root = root.resolve()
    resolved = (root / Path(*path.parts)).resolve()
    try:
        resolved.relative_to(resolved_root)
    except ValueError as exc:
        raise ValueError(f"{where}: path escapes asset directory") from exc
    if not resolved.is_file():
        raise ValueError(f"{where}: evidence file does not exist: {relative}")
    return resolved


def index_geometry(geometry_root: Path) -> dict[str, tuple[Path, dict]]:
    root = geometry_root.resolve()
    if not root.is_dir():
        raise ValueError(f"geometry root does not exist: {root}")
    result = {}
    for manifest_path in sorted(root.rglob("parts_geometry.json")):
        asset_dir = manifest_path.parent
        asset_id = asset_dir.relative_to(root).as_posix()
        if not asset_id or asset_id == ".":
            asset_id = "root"
        if asset_id in result:
            raise ValueError(f"duplicate geometry asset_id: {asset_id}")
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        if not isinstance(manifest, dict):
            raise ValueError(f"{manifest_path}: manifest must be a JSON object")
        if manifest.get("format") != "ella_part_geometry_dataset" or manifest.get("version") != 1:
            raise ValueError(f"{manifest_path}: unsupported part geometry manifest")
        source_hash = manifest.get("source_sha256")
        if not isinstance(source_hash, str) or not SHA256_PATTERN.fullmatch(source_hash):
            raise ValueError(f"{manifest_path}: missing or invalid source_sha256")
        parts = manifest.get("parts")
        masks = manifest.get("visible_part_masks")
        if not isinstance(parts, list) or not parts or not isinstance(masks, list):
            raise ValueError(f"{manifest_path}: parts and visible_part_masks must be arrays")
        part_ids = [part.get("part_id") for part in parts if isinstance(part, dict)]
        if (len(part_ids) != len(parts) or any(not isinstance(value, str) or not ID_PATTERN.fullmatch(value) for value in part_ids)
                or len(set(part_ids)) != len(part_ids)):
            raise ValueError(f"{manifest_path}: invalid or duplicate part_id")
        masks_by_part: dict[str, dict[int, str]] = {}
        for mask in masks:
            if not isinstance(mask, dict):
                raise ValueError(f"{manifest_path}: invalid mask record")
            part_id = mask.get("part_id")
            view_index = mask.get("view_index")
            file_value = mask.get("file")
            if part_id not in part_ids or not isinstance(view_index, int) or isinstance(view_index, bool):
                raise ValueError(f"{manifest_path}: mask references an unknown part or invalid view")
            if not isinstance(file_value, str):
                raise ValueError(f"{manifest_path}: mask file must be text")
            safe_relative(file_value, str(manifest_path))
            if view_index in masks_by_part.setdefault(part_id, {}):
                raise ValueError(f"{manifest_path}: duplicate mask for {part_id} view {view_index}")
            masks_by_part[part_id][view_index] = file_value
        result[asset_id] = (asset_dir, {
            "manifest": manifest,
            "parts_by_id": {part["part_id"]: part for part in parts},
            "masks_by_part": masks_by_part,
        })
    if not result:
        raise ValueError(f"no parts_geometry.json files found under {root}")
    return result


def validate_part_annotations(geometry_root: Path, annotations_path: Path):
    geometry = index_geometry(geometry_root)
    seen_assets = set()
    training, review_queue, study_only = [], [], []

    for line_no, annotation in enumerate(read_jsonl(annotations_path), 1):
        where = f"annotation line {line_no}"
        asset_id = required_text(annotation, "asset_id", where, 512)
        safe_relative(asset_id, where)
        if asset_id in seen_assets:
            raise ValueError(f"{where}: duplicate asset_id {asset_id}")
        seen_assets.add(asset_id)
        if asset_id not in geometry:
            raise ValueError(f"{where}: no geometry manifest for asset_id {asset_id}")
        asset_dir, info = geometry[asset_id]
        manifest = info["manifest"]
        source_hash = required_text(annotation, "source_sha256", where, 64)
        if not SHA256_PATTERN.fullmatch(source_hash) or source_hash != manifest["source_sha256"]:
            raise ValueError(f"{where}: source_sha256 does not match geometry manifest")

        usage = annotation.get("usage")
        review_status = annotation.get("review_status")
        scope = annotation.get("annotation_scope")
        if not isinstance(usage, str) or usage not in USAGES:
            raise ValueError(f"{where}: usage must be one of {sorted(USAGES)}")
        if not isinstance(review_status, str) or review_status not in REVIEW_STATES:
            raise ValueError(f"{where}: review_status must be draft or reviewed")
        if not isinstance(scope, str) or scope not in SCOPES:
            raise ValueError(f"{where}: annotation_scope must be all_parts or selected_parts")
        reviewer = required_text(annotation, "reviewer", where, 160)
        license_name = required_text(annotation, "license", where, 80)
        license_verified = annotation.get("license_verified")
        if not isinstance(license_verified, bool):
            raise ValueError(f"{where}: license_verified must be boolean")
        license_url = annotation.get("license_url")
        if license_url is not None and (
            not isinstance(license_url, str) or not license_url.startswith("https://")
        ):
            raise ValueError(f"{where}: license_url must be HTTPS or null")
        source_url = annotation.get("source_url")
        attribution = annotation.get("attribution")
        if source_url is not None and (not isinstance(source_url, str) or not source_url.startswith("https://")):
            raise ValueError(f"{where}: source_url must be HTTPS or null")
        if attribution is not None and (not isinstance(attribution, str) or not attribution.strip()):
            raise ValueError(f"{where}: attribution must be non-empty text or null")

        raw_parts = annotation.get("parts")
        if not isinstance(raw_parts, list) or not raw_parts:
            raise ValueError(f"{where}: parts must be a non-empty array")
        normalized_parts = []
        annotated_ids = set()
        for part_index, part in enumerate(raw_parts, 1):
            part_where = f"{where}, part {part_index}"
            if not isinstance(part, dict):
                raise ValueError(f"{part_where}: part must be an object")
            part_id = required_text(part, "part_id", part_where, 128)
            if part_id not in info["parts_by_id"]:
                raise ValueError(f"{part_where}: unknown part_id {part_id}")
            if part_id in annotated_ids:
                raise ValueError(f"{part_where}: duplicate part_id {part_id}")
            annotated_ids.add(part_id)
            semantic_label = required_text(part, "semantic_label", part_where, 120)
            label_ru = required_text(part, "label_ru", part_where, 160)
            role = required_text(part, "functional_role", part_where, 300)
            description = required_text(part, "description_ru", part_where, 1200)
            evidence = part.get("evidence_mask_files")
            if not isinstance(evidence, list) or not evidence:
                raise ValueError(f"{part_where}: evidence_mask_files must be a non-empty array")
            allowed_masks = set(info["masks_by_part"].get(part_id, {}).values())
            normalized_evidence = []
            for evidence_path in evidence:
                if not isinstance(evidence_path, str) or evidence_path not in allowed_masks:
                    raise ValueError(f"{part_where}: evidence mask is not assigned to {part_id}")
                contained_file(asset_dir, evidence_path, part_where)
                if evidence_path not in normalized_evidence:
                    normalized_evidence.append(evidence_path)
            normalized_parts.append({
                "part_id": part_id,
                "semantic_label": semantic_label,
                "label_ru": label_ru,
                "functional_role": role,
                "description_ru": description,
                "evidence_mask_files": normalized_evidence,
                "geometry": info["parts_by_id"][part_id],
            })

        all_part_ids = set(info["parts_by_id"])
        if not annotated_ids.issubset(all_part_ids):
            raise ValueError(f"{where}: annotation contains unknown parts")
        if scope == "all_parts" and annotated_ids != all_part_ids:
            raise ValueError(f"{where}: all_parts annotation must label every source mesh")
        if usage == "train" and scope != "all_parts":
            raise ValueError(f"{where}: training annotation must use annotation_scope=all_parts")

        relations = []
        raw_relations = annotation.get("relations", [])
        if not isinstance(raw_relations, list):
            raise ValueError(f"{where}: relations must be an array")
        for relation_index, relation in enumerate(raw_relations, 1):
            rel_where = f"{where}, relation {relation_index}"
            if not isinstance(relation, dict):
                raise ValueError(f"{rel_where}: relation must be an object")
            subject = required_text(relation, "subject_part_id", rel_where, 128)
            predicate = required_text(relation, "predicate", rel_where, 64)
            object_id = required_text(relation, "object_part_id", rel_where, 128)
            if subject == object_id:
                raise ValueError(f"{rel_where}: relation endpoints must be different")
            if subject not in annotated_ids or object_id not in annotated_ids:
                raise ValueError(f"{rel_where}: both endpoints must be annotated parts")
            if predicate not in RELATIONS:
                raise ValueError(f"{rel_where}: unsupported predicate {predicate}")
            views = relation.get("evidence_view_indices")
            if not isinstance(views, list) or not views:
                raise ValueError(f"{rel_where}: evidence_view_indices must be a non-empty array")
            valid_views = set(info["masks_by_part"].get(subject, {})) & set(info["masks_by_part"].get(object_id, {}))
            if any(not isinstance(view, int) or isinstance(view, bool) or view not in valid_views for view in views):
                raise ValueError(f"{rel_where}: relation evidence view must show masks for both parts")
            relations.append({
                "subject_part_id": subject,
                "predicate": predicate,
                "object_part_id": object_id,
                "evidence_view_indices": sorted(set(views)),
            })

        normalized = {
            "format": "ella_semantic_part_annotation",
            "version": 1,
            "asset_id": asset_id,
            "source_file": manifest.get("source_file"),
            "source_sha256": source_hash,
            "usage": usage,
            "license": license_name,
            "license_verified": license_verified,
            "license_url": license_url,
            "source_url": source_url,
            "attribution": attribution,
            "review_status": review_status,
            "reviewer": reviewer,
            "annotation_scope": scope,
            "parts": normalized_parts,
            "relations": relations,
        }
        if usage == "study_only":
            study_only.append(normalized)
        elif review_status == "draft":
            review_queue.append(normalized)
        else:
            if license_name not in TRAIN_LICENSES or not license_verified or not license_url or not source_url:
                raise ValueError(f"{where}: training requires a verified CC0/CC-BY-4.0/public-domain license plus HTTPS license_url and source_url")
            if license_name == "CC-BY-4.0" and not attribution:
                raise ValueError(f"{where}: CC-BY-4.0 training records require attribution")
            training.append(normalized)

    return training, review_queue, study_only


def write_jsonl(path: Path, rows: list[dict]):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows), encoding="utf-8")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--geometry-root", type=Path, required=True)
    parser.add_argument("--annotations", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        training, review_queue, study_only = validate_part_annotations(args.geometry_root, args.annotations)
    except (OSError, json.JSONDecodeError, ValueError) as exc:
        parser.error(str(exc))
    write_jsonl(args.output_dir / "part_annotations_train.jsonl", training)
    write_jsonl(args.output_dir / "part_annotations_review.jsonl", review_queue)
    write_jsonl(args.output_dir / "part_annotations_study_only.jsonl", study_only)
    report = {
        "format": "ella_semantic_part_annotation_report",
        "version": 1,
        "training_assets": len(training),
        "review_queue_assets": len(review_queue),
        "study_only_assets": len(study_only),
        "training_parts": sum(len(row["parts"]) for row in training),
        "training_relations": sum(len(row["relations"]) for row in training),
        "note": "Only human-reviewed, complete annotations with verified permitted licenses enter the training split.",
    }
    args.output_dir.mkdir(parents=True, exist_ok=True)
    (args.output_dir / "part_annotation_report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    print(json.dumps(report, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
