#!/usr/bin/env python3
"""Download a reviewed, license-filtered Objaverse GLB subset with provenance."""
from __future__ import annotations
import argparse, hashlib, json, re, sys, urllib.request
from pathlib import Path
from urllib.parse import urlparse
ALLOWED_LICENSES = {"CC0", "CC-BY-4.0"}
SAFE_ID = re.compile(r"^[A-Za-z0-9._-]{1,128}$")
def load_manifest(path: Path):
    seen = set()
    with path.open(encoding="utf-8") as stream:
        for line_no, line in enumerate(stream, 1):
            if not line.strip() or line.lstrip().startswith("#"): continue
            try: item = json.loads(line)
            except json.JSONDecodeError as exc: raise ValueError(f"{path}:{line_no}: invalid JSON: {exc}") from exc
            uid, url = str(item.get("uid", "")).strip(), str(item.get("glb_url", "")).strip()
            lic = str(item.get("license", "")).strip().upper()
            if not SAFE_ID.fullmatch(uid): raise ValueError(f"{path}:{line_no}: invalid uid")
            if uid in seen: raise ValueError(f"{path}:{line_no}: duplicate uid {uid}")
            seen.add(uid)
            parsed = urlparse(url)
            if parsed.scheme != "https" or not parsed.hostname: raise ValueError(f"{path}:{line_no}: glb_url must be HTTPS")
            if lic not in ALLOWED_LICENSES: continue
            missing = [k for k in ("source_url", "author", "category") if not str(item.get(k, "")).strip()]
            if missing: raise ValueError(f"{path}:{line_no}: missing attribution fields: {', '.join(missing)}")
            yield {**item, "uid": uid, "glb_url": url, "license": lic}
def download_one(item, output: Path, max_bytes: int):
    target = output / "assets" / f"{item['uid']}.glb"
    target.parent.mkdir(parents=True, exist_ok=True)
    partial = target.with_suffix(".glb.part")
    digest, total = hashlib.sha256(), 0
    req = urllib.request.Request(item["glb_url"], headers={"User-Agent": "EllaEngine-DatasetBuilder/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=60) as response, partial.open("wb") as stream:
            while True:
                chunk = response.read(1024 * 1024)
                if not chunk: break
                total += len(chunk)
                if total > max_bytes: raise ValueError(f"asset exceeds {max_bytes} byte limit")
                digest.update(chunk); stream.write(chunk)
        with partial.open("rb") as stream:
            if stream.read(4) != b"glTF": raise ValueError("download is not a binary GLB")
        partial.replace(target)
        return target, total, digest.hexdigest()
    except Exception:
        partial.unlink(missing_ok=True)
        raise
def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--manifest", type=Path, required=True); p.add_argument("--output", type=Path, required=True)
    p.add_argument("--limit", type=int, default=100); p.add_argument("--max-mb", type=int, default=250)
    a = p.parse_args(argv)
    if a.limit < 1 or a.max_mb < 1: p.error("--limit and --max-mb must be positive")
    a.output.mkdir(parents=True, exist_ok=True)
    accepted = list(load_manifest(a.manifest))[:a.limit]
    ledger, errors = [], []
    for i, item in enumerate(accepted, 1):
        try:
            path, size, checksum = download_one(item, a.output, a.max_mb * 1024 * 1024)
            ledger.append({"uid":item["uid"],"file":str(path.relative_to(a.output)),"license":item["license"],
              "author":item["author"],"source_url":item["source_url"],"glb_url":item["glb_url"],
              "category":item["category"],"sha256":checksum,"bytes":size,"dataset":"Objaverse",
              "dataset_license_notice":"Review Objaverse dataset-level ODC-By attribution obligations separately."})
            print(f"[{i}/{len(accepted)}] OK {item['uid']}")
        except Exception as exc:
            errors.append(f"{item['uid']}: {exc}"); print(f"ERROR {errors[-1]}", file=sys.stderr)
    ledger_path = a.output / "license_ledger.jsonl"
    ledger_path.write_text("".join(json.dumps(x, ensure_ascii=False)+"\n" for x in ledger), encoding="utf-8")
    print(f"Downloaded {len(ledger)}/{len(accepted)}; ledger: {ledger_path}")
    if errors: print("\n".join(errors), file=sys.stderr); return 1
    return 0
if __name__ == "__main__": raise SystemExit(main())
