#!/usr/bin/env python3
"""Convert validated Vulkan SPIR-V binaries into a C++ header."""
import pathlib
import struct
import sys

vertex_path, fragment_path, water_vertex_path, water_fragment_path, output_path = map(
    pathlib.Path, sys.argv[1:6]
)

def words(path):
    data = path.read_bytes()
    if len(data) % 4:
        raise SystemExit(f"{path}: SPIR-V size is not a multiple of four")
    values = struct.unpack("<" + "I" * (len(data) // 4), data)
    if not values or values[0] != 0x07230203:
        raise SystemExit(f"{path}: invalid SPIR-V magic")
    return values

def emit(name, values):
    lines = []
    for i in range(0, len(values), 6):
        lines.append("    " + ", ".join(f"0x{v:08x}u" for v in values[i:i+6]) + ",")
    return f"inline constexpr uint32_t {name}[] = {{\n" + "\n".join(lines) + "\n};"

vertex = words(vertex_path)
fragment = words(fragment_path)
water_vertex = words(water_vertex_path)
water_fragment = words(water_fragment_path)
output_path.write_text(
    "#pragma once\n#include <cstdint>\nnamespace ella::shaders {\n"
    + emit("kVertex", vertex) + "\n"
    + emit("kFragment", fragment) + "\n"
    + emit("kWaterVertex", water_vertex) + "\n"
    + emit("kWaterFragment", water_fragment) + "\n"
    + "}\n",
    encoding="utf-8",
)
print(
    f"Embedded validated SPIR-V: vertex={len(vertex)} words, fragment={len(fragment)} words, "
    f"water_vertex={len(water_vertex)} words, water_fragment={len(water_fragment)} words"
)
