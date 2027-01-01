#!/usr/bin/env python3
"""Qwen3-VL semantic part proposal generator."""
import argparse
import json
import re
import tempfile
from pathlib import Path, PurePosixPath

MODEL_ID = "Qwen/Qwen3-VL-4B-Instruct"
HASH_RE = re.compile(r"^[0-9a-f]{64}$")
ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}$")

def safe_path(value, where):
    if not isinstance(value, str) or "\\" in value:
        raise ValueError(f"{where}: unsafe path")
    path = PurePosixPath(value)
    if path.is_absolute() or not path.parts:
        raise ValueError(f"{where}: unsafe path")
    if any(x in {"", ".", ".."} for x in path.parts):
        raise ValueError(f"{where}: unsafe path")
    return Path(*path.parts)
