#!/usr/bin/env python3
"""Convert validated core Vulkan SPIR-V binaries into a C++ header."""
import pathlib, struct, sys
if len(sys.argv) == 4:
    vertex_path, fragment_path, output_path = map(pathlib.Path, sys.argv[1:4])
elif len(sys.argv) == 8:
    # Legacy CI still compiles the old water/particle shaders; they are intentionally
    # ignored here and are no longer part of the runtime renderer.
    vertex_path, fragment_path, *unused, output_path = map(pathlib.Path, sys.argv[1:8])
else:
    raise SystemExit("usage: embed_shaders.py vertex.spv fragment.spv [legacy shader inputs...] output.h")
def words(path):
    data = path.read_bytes()
    if len(data) % 4: raise SystemExit(f"{path}: invalid SPIR-V size")
    values = struct.unpack("<" + "I" * (len(data)//4), data)
    if not values or values[0] != 0x07230203: raise SystemExit(f"{path}: invalid SPIR-V magic")
    return values
def emit(name, values):
    rows = ["    " + ", ".join(f"0x{v:08x}u" for v in values[i:i+6]) + "," for i in range(0,len(values),6)]
    return f"inline constexpr uint32_t {name}[] = {{\n" + "\n".join(rows) + "\n};"
vertex, fragment = words(vertex_path), words(fragment_path)
output_path.write_text("#pragma once\n#include <cstdint>\nnamespace ella::shaders {\n"+emit("kVertex",vertex)+"\n"+emit("kFragment",fragment)+"\n}\n",encoding="utf-8")
