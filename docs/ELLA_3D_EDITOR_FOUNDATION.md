# Ella Engine — AI-first 3D Editor Foundation

Ella Engine is an AI-first 3D editor and asset creation environment. The baseline workspace is empty: no demo room, character, game level, water, tsunami, gameplay props or pre-populated scene objects.

## Preserve
- Android app shell, chat, provider settings and encrypted credential storage.
- Ella agent orchestration, bounded code agent, diagnostics and memory.
- Native C++/Vulkan renderer and Android surface lifecycle.
- Generic indexed meshes, normals, UVs and texture upload.
- Procedural geometry, scene graph, transforms, selection, hierarchy, assemblies, save/restore and undo/redo.
- Camera orbit, pan, zoom, orthographic views and transform gizmos.
- Generic materials, texture slots, build, shader validation, tests and signing workflow.

## Remove from baseline
- Game scenes, gameplay presets and demo meshes.
- Water surface, tsunami simulation, splash particles and water-only controls.
- Water/particle shaders and SPIR-V payloads.
- Game plans, water demo archives and water-only test fixtures.

## Architecture
1. Document/Scene Graph — hierarchy, transforms, collections, asset references and undoable commands.
2. Geometry Core — indexed meshes, topology validation, procedural generation and future vertex/edge/face editing.
3. Viewport — Vulkan render graph, camera, selection, wireframe/solid/material preview.
4. Asset System — import/export, GLB/glTF, textures, materials, metadata and dependencies.
5. Editor Tools — select, move, rotate, scale, pivot, snapping, measurement and mesh editing.
6. AI Agent — capability-derived tool registry, plan/execute/validate loop and undoable transactions.
7. Reconstruction Service — image segmentation, multi-view alignment, mesh/material generation and validation; heavy inference runs remotely.

## Four-view reconstruction contract
One black-background image may contain front/back/left/right. Detect and crop each view, segment the subject while preserving dark details, align orientation and scale, normalize pivot, then send all four views through a provider that explicitly supports multi-view input. The output must be one editable mesh, not four image planes. Hidden surfaces are inferred and marked uncertain.

## Roadmap
- Foundation: empty workspace, robust scene document, transforms, hierarchy, undo/redo.
- Modeling: vertex/edge/face editing, extrude, inset, bevel, loop cut, merge, bridge, subdivision, sculpt and retopology.
- Materials/rendering: PBR, UV editor, texture painting, lighting, shadows, reflections and HDR.
- AI assets: multi-view reconstruction, part-aware output, retopology, UVs, materials, rigging and visual QA.
- Production: skeletons, animation timeline, camera animation, render queue and validated exports.

Do not claim Blender parity until corresponding capabilities are implemented and tested.
