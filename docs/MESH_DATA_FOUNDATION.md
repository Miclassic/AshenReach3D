# Indexed Mesh Data Foundation

## Delivered in this increment

The native renderer now obtains the built-in cube, UV sphere, cylinder, and plane through a reusable indexed mesh resource instead of rebuilding triangle soup for every object on every frame.

`mesh_data.hpp` defines:

- A stable mesh resource ID.
- A vertex stream containing position, normal, UV coordinates, and material-slot ID.
- A 32-bit index buffer with shared-vertex lookup.
- Contiguous submesh ranges grouped by material slot.
- Structural validation for finite attributes, normalized normals, valid indices, and complete non-overlapping submesh coverage.

The renderer consumes the index and submesh buffers when producing its current Vulkan vertex stream. Primitive resources are built once and reused. This is an internal data-model milestone; the current Vulkan pipeline still uses its existing position/color shader and does not yet sample the stored normals, UVs, or PBR material properties.

## Validation

A host-side CMake/CTest target checks mesh construction, vertex reuse, submesh grouping, and rejection of out-of-range indices:

```sh
cmake -S app/src/main/cpp -B build/mesh-tests
cmake --build build/mesh-tests
ctest --test-dir build/mesh-tests --output-on-failure
```

The Android build remains the integration gate for the JNI/Vulkan application.

## Not implemented yet

- User-authored arbitrary mesh upload through JNI.
- Persistent mesh asset serialization and stable per-component IDs in project files.
- Vertex/edge/face editing, extrusion, bevel, subdivision, sculpting.
- Tangents, multi-UV sets, texture resources, PBR material definitions and GPU-side mesh buffers.
- Component hierarchy, per-part selection, and independent material editing.

These are follow-on milestones, not capabilities implied by this data structure.
