# Ella Engine — AI-first 3D Editor Foundation

Ella Engine is an AI-first 3D editor and asset creation environment. The baseline workspace is empty: no demo room, character, game level, water, tsunami, gameplay props or pre-populated scene objects.

## Preserve
- Android app shell, chat, provider settings and encrypted credential storage.
- Ella agent orchestration, bounded code agent, diagnostics and memory.
- Native C++/Vulkan renderer and Android surface lifecycle.
- Generic indexed meshes, normals, UVs and texture upload.
- Viewport component mode with vertex/edge/face picking and drag-based component movement; AI mesh actions also support face extrusion.
- Procedural geometry, scene graph, transforms, selection, hierarchy, assemblies, save/restore and undo/redo.
- GLB 2.0 binary import/export for indexed meshes, normals, UVs, transforms, material slots and embedded PNG textures (supported subset; see limitations below).
- Camera orbit, pan, zoom, orthographic views and transform gizmos.
- Generic materials, texture slots, build, shader validation, tests and signing workflow.

## Remove from baseline
- Game scenes, gameplay presets and demo meshes.
- Water surface, tsunami simulation, splash particles and water-only controls.
- Water/particle shaders and SPIR-V payloads.
- Game plans, water demo archives and water-only test fixtures.

## Architecture
1. Document/Scene Graph — hierarchy, transforms, collections, asset references and undoable commands.
2. Geometry Core — indexed meshes, topology validation, procedural generation and component editing.
3. Viewport — Vulkan render graph, camera, selection, wireframe/solid/material preview.
4. Asset System — GLB 2.0 import/export, textures, materials and scene assets; broader glTF asset management remains future work.
5. Editor Tools — select, move, rotate, scale, pivot, snapping, measurement and vertex/edge/face component editing.
6. AI Agent — capability-derived tool registry, plan/execute/validate loop and undoable transactions.
7. Reconstruction Service — image segmentation, multi-view alignment, mesh/material generation and validation; heavy inference runs remotely.

## Current implementation snapshot (2026-12-29)

- Manual viewport component mode can pick a vertex, edge or triangle face and drag its vertices. Shared vertices deform all adjacent faces. Face extrusion is available through the AI mesh-component action; there is not yet a dedicated interactive extrusion gizmo.
- Chat accepts one user-selected image through Android Storage Access Framework. The image is decoded/downsampled and passed through the configured image-capable model request when the user sends the message. For explicit image-to-model requests, the prompt asks the vision model to create an editable procedural-mesh assembly from visible evidence.
- This is image-guided procedural modeling, not neural image-to-3D reconstruction. The app does not yet segment/remove the background, crop and align four views, generate masks, or call a dedicated multi-view reconstruction provider.
- GLB import/export handles the app's supported glTF 2.0 subset: one embedded binary buffer, indexed triangle primitives, normals, UVs, node TRS transforms and embedded bufferView PNG textures. Matrix transforms, parent-node hierarchy, external image URIs and arbitrary glTF extensions are not supported. Non-primary material slots are exported with a neutral fallback material; this is not full PBR fidelity.
- The build and automated unit tests cover mesh editing, component picking, GLB export/import round-trip, and source-bundle integrity. Physical-device interaction and end-to-end remote vision-provider modeling have not been verified by CI.

## Four-view reconstruction contract
One black-background image may contain front/back/left/right. Detect and crop each view, segment the subject while preserving dark details, align orientation and scale, normalize pivot, then send all four views through a provider that explicitly supports multi-view input. The output must be one editable mesh, not four image planes. Hidden surfaces are inferred and marked uncertain.

## Roadmap
- Foundation: empty workspace, robust scene document, transforms, hierarchy, undo/redo.
- Modeling: inset, bevel on selected edges, loop cut, merge, bridge, sculpt and retopology; component move and face extrusion are already present.
- Materials/rendering: PBR, UV editor, texture painting, lighting, shadows, reflections and HDR.
- AI assets: multi-view reconstruction, part-aware output, retopology, UVs, materials, rigging and visual QA.
- Production: skeletons, animation timeline, camera animation, render queue and validated exports.

Do not claim Blender parity until corresponding capabilities are implemented and tested.
