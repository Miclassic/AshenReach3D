# ELLA ENGINE — Implementation Roadmap

**Правило:** каждый этап заканчивается запускаемым артефактом, автоматическими тестами и проверкой на реальном Android-устройстве. Не переходить к следующему этапу, если предыдущий не воспроизводим.

## Stage 0 — Repository and build foundation
- Сохранить существующую реализацию ELLA как исходный актив; не переписывать и не удалять её без отдельного плана миграции.
- Выделить engine/editor/ella/docs модули постепенно, не ломая текущую Android-сборку.
- Настроить CMake + Android NDK, C++20, Kotlin host, CI matrix.
- Зафиксировать версии инструментов и список лицензий зависимостей.
- Добавить форматирование, static analysis, unit-test target и сборку debug APK.

**Выход:** чистый репозиторий с воспроизводимой Android + native сборкой.

## Stage 1 — Native bootstrap and Vulkan
- Android Activity/Surface lifecycle → JNI → native engine lifecycle.
- Vulkan capability discovery, instance/device/swapchain, synchronization.
- Очистка экрана, triangle, затем indexed mesh.
- Обработка pause/resume, смены ориентации и потери Surface.
- Логирование GPU, Vulkan features, разрешения и частоты экрана.

**Gate:** приложение запускается на одном среднем устройстве и одном флагмане; корректно переживает сворачивание/возврат; нет постоянного busy loop при отсутствии кадра.

## Stage 2 — Frame pacing and renderer baseline
- Профили 30/60/90/120 FPS с фактическим frame pacing.
- CPU/GPU timing, memory counters и диагностический overlay.
- Минимальный render graph и resource lifetime.
- Первый material/shader path.
- Thermal monitoring и quality fallback.

**Gate:** длительный тест 20 минут, frame-time графики и зафиксированный power/thermal baseline. 120 FPS заявлять только для реально проверенной конфигурации.

## Stage 3 — Editable scene and viewport
- ECS, transforms, entity IDs и scene serialization.
- Примитивы, mesh resource, material slots и базовое PBR.
- Orbit/pan/zoom, focus selection, gizmos.
- Hierarchy, inspector, asset browser.
- Undo/redo transactions, autosave и recovery.

**Gate:** пользователь вручную создаёт сцену, редактирует объект, сохраняет проект, закрывает приложение и открывает проект без потери данных.

## Stage 4 — Geometry and ELLA Image-to-3D vertical slice
- Photo Picker/SAF import.
- Segmentation/mask + background removal.
- Выбрать одну первую категорию (рекомендуемый выбор — дверь как параметрический объект с полотном, рамой, панелями, ручкой и замком).
- Grey/clay mesh preview и orbit/zoom.
- Editable sub-parts, materials, scale/pivot.
- Scene import и provenance/uncertainty report.
- Подключить облачную реконструкцию как необязательный provider; локальные параметрические инструменты должны работать без сети.

**Gate:** минимум 10 разнообразных тестовых изображений выбранной категории; ручная оценка геометрии, сегментации и пригодности к редактированию. Не заявлять точное восстановление невидимых сторон из одного фото.

## Stage 5 — Animation and Cinematic Studio
- Keyframe curves, timeline timebase, tracks and markers.
- Camera rigs, paths, cuts and blends.
- Animation clips, lights, VFX and audio tracks.
- Deterministic timeline evaluation.
- Realtime preview и offline frame renderer.
- Video encoding/export через Android MediaCodec, presets 9:16/16:9/1:1.

**Gate:** короткая 10–20-секундная сцена с двумя камерами, анимацией, светом, эффектом и звуком; экспортируемый ролик воспроизводится и соответствует preview.


### Stage 5A — Ella Audio Studio (cinematic-quality audio)

Audio is a first-class production subsystem, not a low-priority effect layer. The target is convincing cinematic sound, not merely technically valid generated audio.

- **Russian voice acting:** natural, expressive speech with correct Russian pronunciation, stress, intonation, breathing, pauses, emotional range and believable delivery. Character voices must remain consistent across shots and projects; support dialogue timing and phoneme/viseme alignment for lip sync.
- **Sound effects and Foley:** high-fidelity, detailed sounds for materials, footsteps, clothing, mechanisms, impacts, weather, water, fire, crowds, creatures and destruction. Preserve realistic transients, spatial depth and material identity; no intentionally retro 8-bit/16-bit or crude synthesized sound as the quality baseline.
- **Cinematic music:** original score generation/arrangement, stems and adaptive transitions; align musical tension, silence and accents with the edit and dramatic events.
- **Sound direction and mixing:** scene-aware spotting, layered ambience/Foley/dialogue/music, 3D positioning, distance, occlusion, reverberation, dynamics, loudness management and final mastering. Keep editable tracks and deterministic timeline synchronization.
- **Model strategy:** benchmark strong pretrained speech, audio-effects and music models separately. Fine-tune/adapt only where it measurably improves Russian naturalness, voice consistency, sound realism or stylistic control. Build curated, provenance-tracked datasets with explicit commercial-use license checks; voice identity data requires documented consent. Keep checkpoints and datasets in cloud storage rather than on the Android device.
- **Human quality evaluation:** maintain reference scenes and listening tests for Russian dialogue, emotional delivery, Foley realism, ambience, music and full mixes. Compare blind samples and record defects; automated checks supplement, but never replace, listening tests.

**Quality gate:** do not call the audio system production-ready based on a successful API call or CI. Require listening approval on representative Russian dialogue and cinematic scenes, consistent character voices, clean artifact-free effects, balanced mixes, correct sync, and export/re-import verification. Reject robotic delivery, unintelligible/stress-mangled Russian, noisy or repetitive effects, clipped/distorted mixes and placeholder retro-quality audio. A lower-quality fallback must not silently replace the selected high-quality model.


## Stage 6 — ELLA command integration RU/EN
- Canonical typed command schema.
- Project context (scene, selection, assets, timeline).
- Локальные команды: create/select/transform/material/camera/timeline.
- Облачные задачи: сложная геометрия, текстуры, image-to-3D.
- Command validation, preview plan, confirmation policy, undo/redo.
- RU/EN test corpus, включая смешанные команды.

**Gate:** один набор тестовых намерений на русском и английском приводит к эквивалентным canonical commands; ошибки не повреждают проект.

## Stage 7 — First genre template and game runtime
- Idle/Tycoon/Simulator template.
- Gameplay event system, input, interactions, progression, economy.
- UI authoring and reusable components.
- Build standalone Android runtime without editor/ELLA dependency.
- Export/import project package.

**Gate:** маленькая законченная idle/tycoon игра запускается автономно на среднем Android устройстве.

## Stage 8 — Production hardening
- Оптимизация CPU/GPU/memory/battery.
- Thermal soak matrix на среднем классе и флагманах.
- Crash recovery, migration, asset validation.
- License/SBOM audit.
- Документация, sample projects и release packaging.

## Что делать первым
Начать со Stage 0 и Stage 1. Не пытаться сразу строить весь Blender/Unreal feature set. Первый настоящий milestone — Android-приложение с собственным C++ Vulkan runtime, которое стабильно запускается на двух классах устройств. Затем — редактируемый 3D-объект. Только после этого подключать генерацию и расширенные редакторские подсистемы.


## Procedural modeling core (implemented first layer)

The Studio scene executor now exposes `procedural_mesh` for rounded/bevelled boxes, profile-based lathes, polyline sweeps and convex-profile extrusion. It can optionally split each triangle once, computes normals/UVs, validates limits, and reports topology diagnostics through `MeshQualityAnalyzer`. The resulting indexed mesh is created as a normal scene object and uses the same save/undo/JNI/Vulkan upload path as custom meshes.

Remaining work is intentionally explicit: general edge bevel, Loop/Catmull-Clark smoothing, arbitrary polygon extrusion, editable topology operators, sculpting, seam-aware UV unwrap/packing, PBR shader/material binding, component hierarchy integration, and Ella's inspect-repair loop. The current procedural layer must not be described as completion of those capabilities.


## User-requested long-term milestone — full location / apartment reconstruction

After the initial single-object Image-to-3D vertical slice, add a room-scale multi-view reconstruction track:
- Accept one or multiple user-supplied photographs of a real location, with explicit user control over upload and cloud processing.
- Build a capture/coverage workflow that encourages overlapping views from multiple positions and records camera metadata when available.
- Detect room boundaries and architectural structure (floor, ceiling, walls, doors, windows and openings).
- Recognize and semantically classify furniture, appliances, decor and other objects; preserve separate object identities and editable parts.
- Estimate room scale, object dimensions, transforms, orientation, spatial relationships, occlusion and floor/wall contact. Use a known measurement or device depth/AR input when available to improve scale.
- Fuse all views into one coherent spatial reconstruction; create real editable meshes/entities, not photo billboards, and reproduce the photographed layout as closely as the input evidence permits.
- Retain photo-to-object provenance, confidence/uncertainty, estimated dimensions and hidden-surface assumptions; allow manual correction before committing the reconstructed space to the project.

**Acceptance gate:** a repeatable test set of multi-view rooms with annotated object identities and approximate layout; compare room structure, object placement and dimensions against ground truth; report errors and confidence; confirm the result remains editable and reopens correctly on Android. Never promise exact hidden geometry or survey-grade dimensions from insufficient photos. This is a later environment-scale milestone, not part of the first Door Builder slice.

## User-requested graphics direction — Dishonored / Dishonored 2

Treat the art direction of Dishonored 1 and Dishonored 2 as the user's primary visual north star. Develop an original ELLA look aiming for painterly stylized realism, expressive silhouettes and proportions, carefully art-directed architecture/props, rich controlled palettes, hand-crafted surface treatment, dramatic lighting and shadows, atmospheric depth and cinematic framing. Do not copy proprietary game assets, textures, characters, levels or source code; build original content and rendering technology that captures the qualities of the reference. Validate the look through a dedicated art-direction scene and compare screenshots on target Android devices while tracking GPU time, memory, thermals and frame pacing. This is a target, not a currently implemented renderer feature.
