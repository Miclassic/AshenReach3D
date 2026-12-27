#!/usr/bin/env python3
"""Safely migrate inactive branch names without closing open pull requests."""

import json
import os
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.parse import quote
from urllib.request import Request, urlopen

API = "https://api.github.com"
TOKEN = os.environ.get("GITHUB_TOKEN", "")
REPOSITORY = os.environ.get("GITHUB_REPOSITORY", "")
MIGRATION_BRANCH = "ella/branch-migration"
PREFIX = "".join(chr(code) for code in (97, 115, 104, 101, 110))
ASSISTANT_PREFIX = "".join(chr(code) for code in (97, 115, 104, 97))
ALT_ASSISTANT_PREFIX = "".join(chr(code) for code in (97, 115, 104, 105))
LEGACY_TOKENS = (PREFIX, ASSISTANT_PREFIX, ALT_ASSISTANT_PREFIX)


def api(method, path, body=None):
    data = None if body is None else json.dumps(body).encode("utf-8")
    request = Request(
        API + path,
        data=data,
        method=method,
        headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {TOKEN}",
            "X-GitHub-Api-Version": "2022-11-28",
            "Content-Type": "application/json",
        },
    )
    try:
        with urlopen(request, timeout=30) as response:
            payload = response.read()
            return json.loads(payload.decode("utf-8")) if payload else None
    except HTTPError as error:
        detail = error.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"GitHub API {error.code}: {detail}") from error
    except URLError as error:
        raise RuntimeError(f"GitHub API connection error: {error}") from error


def all_pages(api_call, path):
    page = 1
    while True:
        separator = "&" if "?" in path else "?"
        rows = api_call("GET", f"{path}{separator}per_page=100&page={page}")
        if not rows:
            return
        yield from rows
        if len(rows) < 100:
            return
        page += 1


def is_legacy(name):
    lowered = name.lower()
    return any(token in lowered for token in LEGACY_TOKENS)


def normalized_name(old_name):
    if old_name == PREFIX + "-engine-foundation":
        return "ella/engine-foundation"
    if old_name == PREFIX + "-progress":
        return "ella/progress"
    normalized = old_name
    for token in LEGACY_TOKENS:
        normalized = normalized.replace(token, "ella")
    return normalized


def target_name(old_name, commit_sha, existing):
    candidate = normalized_name(old_name)
    if candidate not in existing:
        return candidate

    suffix = candidate[len("ella/"):] if candidate.startswith("ella/") else candidate.replace("/", "-")
    candidate = "ella-legacy/" + suffix
    if candidate in existing:
        candidate += "-" + commit_sha[:8]

    index = 2
    unique = candidate
    while unique in existing:
        unique = f"{candidate}-{index}"
        index += 1
    return unique


def migrate(api_call, repository):
    branches = list(all_pages(api_call, f"/repos/{repository}/branches"))
    pull_requests = list(all_pages(api_call, f"/repos/{repository}/pulls?state=open"))
    open_heads = {item["head"]["ref"] for item in pull_requests}
    existing = {item["name"] for item in branches}
    renamed = []
    skipped = []
    failures = []

    for branch in branches:
        old_name = branch["name"]
        if not is_legacy(old_name):
            continue
        if old_name in open_heads:
            skipped.append(old_name)
            print(f"KEEP: {old_name} is the head of an open pull request.")
            continue

        commit_sha = branch["commit"]["sha"]
        new_name = target_name(old_name, commit_sha, existing)
        path = f"/repos/{repository}/branches/{quote(old_name, safe='')}/rename"
        completed = False

        for attempt in range(5):
            try:
                api_call("POST", path, {"new_name": new_name})
                existing.remove(old_name)
                existing.add(new_name)
                renamed.append((old_name, new_name))
                print(f"RENAMED: {old_name} -> {new_name}")
                completed = True
                time.sleep(1.0)
                break
            except Exception as error:
                message = str(error).lower()
                if "already exists" not in message and "already exist" not in message:
                    failures.append((old_name, str(error)))
                    print(f"FAILED: {old_name}: {error}")
                    break

                existing.add(new_name)
                latest = list(all_pages(api_call, f"/repos/{repository}/branches"))
                existing.update(item["name"] for item in latest)
                fallback = target_name(old_name, commit_sha, existing)
                if fallback == new_name:
                    suffix = normalized_name(old_name).replace("/", "-")
                    fallback = f"ella-legacy/{suffix}-{commit_sha[:8]}-{attempt + 1}"
                    while fallback in existing:
                        fallback += "-next"
                new_name = fallback

        if not completed and not any(item[0] == old_name for item in failures):
            failures.append((old_name, "Branch name collision persisted after five attempts."))

    remaining = [name for name in existing if is_legacy(name)]
    return {
        "renamed": renamed,
        "skipped_open_pr_heads": skipped,
        "failures": failures,
        "remaining": sorted(remaining),
    }


def main():
    if not TOKEN or not REPOSITORY:
        print("Missing GitHub Actions token or repository context.")
        return 2

    result = migrate(api, REPOSITORY)
    print(
        f"Renamed: {len(result['renamed'])}; "
        f"preserved open PR heads: {len(result['skipped_open_pr_heads'])}; "
        f"failures: {len(result['failures'])}."
    )
    if result["remaining"]:
        print("Remaining refs are active PR heads or failed renames: " + ", ".join(result["remaining"]))
    if result["failures"]:
        for name, error in result["failures"]:
            print(f"ERROR {name}: {error}")
        return 1

    if os.environ.get("GITHUB_REF_NAME") == "main":
        ref = quote("heads/" + MIGRATION_BRANCH, safe="")
        try:
            api("DELETE", f"/repos/{REPOSITORY}/git/refs/{ref}")
            print("Temporary migration branch removed.")
        except Exception as error:
            print(f"Temporary branch cleanup was not confirmed: {error}")
    else:
        print("Migration branch retained until its pull request is merged.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
