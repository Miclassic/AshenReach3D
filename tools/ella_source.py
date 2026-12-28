#!/usr/bin/env python3
"""Pack and materialize the complete UTF-8 source tree in ELLA_ENGINE.ella.

The bundle is the single editable text source. Binary assets stay as normal files.
Run:
  python3 tools/ella_source.py pack
  python3 tools/ella_source.py extract
  python3 tools/ella_source.py check
  python3 tools/ella_source.py verify
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path, PurePosixPath
import subprocess
import sys
from typing import Mapping

BUNDLE_NAME = "ELLA_ENGINE.ella"
MAGIC = "ELLA-SOURCE-BUNDLE/1\n"
END_MARKER = "@@@END\n"


class BundleError(ValueError):
    """Raised when a source bundle is malformed or unsafe."""


def normalize_text(value: str) -> str:
    """Use one stable newline convention in the master source."""
    return value.replace("\r\n", "\n").replace("\r", "\n")


def validate_path(value: str) -> str:
    if not isinstance(value, str) or not value or "\x00" in value:
        raise BundleError("empty or invalid file path")
    if "\\" in value:
        raise BundleError("backslashes are not allowed in bundle paths")
    path = PurePosixPath(value)
    if path.is_absolute() or path.as_posix() != value or any(part in ("", ".", "..") for part in path.parts):
        raise BundleError("bundle path must be a safe relative path: " + value)
    if value == ".git" or value.startswith(".git/"):
        raise BundleError("Git metadata paths are not allowed in the bundle")
    if value == BUNDLE_NAME:
        raise BundleError("the bundle cannot contain itself")
    return value


def _escape_line(line: str) -> str:
    if line.startswith("\\") or line.startswith("@@@"):
        return "\\" + line
    return line


def serialize_bundle(files: Mapping[str, str]) -> str:
    """Serialize path->UTF-8 text deterministically and without delimiter collisions."""
    normalized = {}
    for raw_path, raw_content in files.items():
        path = validate_path(raw_path)
        if path in normalized:
            raise BundleError("duplicate bundle path: " + path)
        if not isinstance(raw_content, str):
            raise BundleError("non-text content for " + path)
        normalized[path] = normalize_text(raw_content)

    chunks = [MAGIC]
    for path in sorted(normalized):
        content = normalized[path]
        metadata = json.dumps(
            {"path": path, "final_newline": content.endswith("\n")},
            ensure_ascii=False,
            separators=(",", ":"),
        )
        chunks.append("@@@FILE " + metadata + "\n")
        for line in content.splitlines(keepends=True):
            chunks.append(_escape_line(line))
        if not content.endswith("\n"):
            # Keep the end marker on its own physical line; the parser removes
            # this separator when final_newline is false.
            chunks.append("\n")
        chunks.append(END_MARKER)
    return "".join(chunks)


def parse_bundle(source: str) -> dict[str, str]:
    if not source.startswith(MAGIC):
        raise BundleError("unknown bundle header or version")
    lines = source.splitlines(keepends=True)
    if not lines or lines[0] != MAGIC:
        raise BundleError("invalid bundle header")

    files: dict[str, str] = {}
    index = 1
    while index < len(lines):
        header = lines[index]
        index += 1
        if not header.startswith("@@@FILE ") or not header.endswith("\n"):
            raise BundleError("expected a file header at bundle line " + str(index))
        try:
            metadata = json.loads(header[len("@@@FILE "):])
            path = validate_path(metadata["path"])
            final_newline = metadata["final_newline"]
            if not isinstance(final_newline, bool):
                raise TypeError("final_newline must be boolean")
        except (ValueError, KeyError, TypeError) as exc:
            raise BundleError("invalid file header: " + str(exc)) from exc
        if path in files:
            raise BundleError("duplicate bundle path: " + path)

        body: list[str] = []
        while index < len(lines) and lines[index] != END_MARKER:
            line = lines[index]
            if line.startswith("\\\\") or line.startswith("\\@@@"):
                line = line[1:]
            body.append(line)
            index += 1
        if index >= len(lines):
            raise BundleError("missing end marker for " + path)
        index += 1

        content = "".join(body)
        if not final_newline:
            if not content.endswith("\n"):
                raise BundleError("missing separator for non-newline file " + path)
            content = content[:-1]
        elif content and not content.endswith("\n"):
            raise BundleError("invalid final newline metadata for " + path)
        files[path] = content

    return files


def _is_text_file(path: Path) -> bool:
    try:
        data = path.read_bytes()
        if b"\x00" in data:
            return False
        data.decode("utf-8")
        return True
    except (OSError, UnicodeDecodeError):
        return False


def tracked_text_paths(root: Path) -> list[str]:
    """Return tracked and non-ignored untracked UTF-8 files, excluding this bundle."""
    result = subprocess.run(
        ["git", "ls-files", "-co", "--exclude-standard", "-z"],
        cwd=root,
        check=True,
        stdout=subprocess.PIPE,
    )
    paths = []
    for raw in result.stdout.split(b"\0"):
        if not raw:
            continue
        path = raw.decode("utf-8")
        if path == BUNDLE_NAME:
            continue
        validate_path(path)
        candidate = root / path
        if candidate.is_file() and _is_text_file(candidate):
            paths.append(path)
    return sorted(set(paths))


def read_source_files(root: Path, paths: list[str]) -> dict[str, str]:
    result = {}
    for relative in paths:
        data = (root / relative).read_bytes()
        try:
            result[relative] = normalize_text(data.decode("utf-8"))
        except UnicodeDecodeError as exc:
            raise BundleError("file is no longer UTF-8 text: " + relative) from exc
    return result


def _bundle_path(root: Path) -> Path:
    return root / BUNDLE_NAME


def command_pack(root: Path) -> None:
    paths = tracked_text_paths(root)
    files = read_source_files(root, paths)
    content = serialize_bundle(files)
    target = _bundle_path(root)
    temporary = target.with_name(target.name + ".tmp")
    temporary.write_text(content, encoding="utf-8", newline="\n")
    temporary.replace(target)
    print("Packed", len(files), "text files into", BUNDLE_NAME)


def _safe_target(root: Path, relative: str) -> Path:
    validate_path(relative)
    root_resolved = root.resolve()
    target = root / PurePosixPath(relative)
    current = root
    for part in PurePosixPath(relative).parts[:-1]:
        current = current / part
        if current.is_symlink():
            raise BundleError("refusing to write through symlink: " + relative)
    if not target.resolve(strict=False).is_relative_to(root_resolved):
        raise BundleError("bundle path escapes repository root: " + relative)
    if target.is_symlink():
        raise BundleError("refusing to replace symlink: " + relative)
    return target


def command_extract(root: Path, prune: bool = False) -> None:
    bundle = _bundle_path(root)
    files = parse_bundle(bundle.read_text(encoding="utf-8"))
    for relative, content in files.items():
        target = _safe_target(root, relative)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(content, encoding="utf-8", newline="\n")

    removed = 0
    if prune:
        # Only prune UTF-8 text files already known to Git; binary resources are
        # deliberately outside the bundle and are never touched.
        for relative in tracked_text_paths(root):
            if relative not in files:
                target = _safe_target(root, relative)
                if target.is_file():
                    target.unlink()
                    removed += 1
    print("Extracted", len(files), "text files from", BUNDLE_NAME,
          "· removed", removed, "stale text files")


def command_check(root: Path) -> None:
    bundle = _bundle_path(root)
    files = parse_bundle(bundle.read_text(encoding="utf-8"))
    expected_paths = tracked_text_paths(root)
    bundled_paths = sorted(files)
    if bundled_paths != expected_paths:
        missing = sorted(set(expected_paths) - set(bundled_paths))
        extra = sorted(set(bundled_paths) - set(expected_paths))
        raise BundleError(
            "bundle file inventory differs from repository; missing="
            + repr(missing[:20]) + " extra=" + repr(extra[:20])
            + ". Run python3 tools/ella_source.py pack."
        )

    actual = read_source_files(root, expected_paths)
    mismatches = [path for path in expected_paths if actual[path] != files[path]]
    if mismatches:
        raise BundleError(
            "master source is out of sync with generated files: "
            + ", ".join(mismatches[:20])
            + ". Edit ELLA_ENGINE.ella, then run extract; or pack agent changes."
        )
    print("Source bundle is synchronized:", len(files), "text files")


def command_verify(root: Path) -> None:
    original = _bundle_path(root).read_text(encoding="utf-8")
    files = parse_bundle(original)
    rebuilt = serialize_bundle(files)
    if rebuilt != original:
        raise BundleError("bundle is valid but not canonical; run pack")
    print("Bundle parser/serializer round-trip passed:", len(files), "files")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("pack", "extract", "check", "verify"))
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--prune", action="store_true",
                        help="remove tracked UTF-8 files omitted from the bundle")
    args = parser.parse_args()
    root = args.root.resolve()
    try:
        if args.command == "pack":
            command_pack(root)
        elif args.command == "extract":
            command_extract(root, prune=args.prune)
        elif args.command == "check":
            command_check(root)
        else:
            command_verify(root)
    except (BundleError, OSError, subprocess.CalledProcessError) as exc:
        print("ELLA SOURCE ERROR:", exc, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
