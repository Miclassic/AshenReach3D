# ASHEN ENGINE

**ASHEN ENGINE** — собственный мобильный 3D-движок и творческая студия для создания редактируемых игровых миров, игр и кинематографических сцен на Android. **Asha** — AI-оператор проекта и автономный помощник по исследованию, проектированию и созданию контента.

> Этот README разделяет то, что уже присутствует в исходном коде, и целевые функции. Запланированные возможности не считаются реализованными до появления кода, проверок и работающего прототипа на устройстве.

## Что уже есть в коде

- Android-приложение и сенсорный интерфейс редактора.
- Native C++/Vulkan runtime и базовый рендеринг сцены.
- 3D-сцена с базовыми типами геометрии: cube, sphere, cylinder и plane.
- Выделение объектов, изменение трансформаций, камера, переименование, удаление, undo/redo и сохранение сцены.
- Интеграция Asha с Groq; ключ API хранится через Android EncryptedSharedPreferences.
- Ограниченный набор команд для управления приложениями и экраном Android с подтверждением пользователя.
- Ограниченный AI-планировщик операций над сценой. Он пока работает только с реально поддерживаемыми командами редактора.
- **Первый слой Mesh Data Model** в `MeshData.kt`: типизированные позиции/индексы/нормали/UV, submeshes, PBR material slots, отдельные scene components, ссылки parent/child, проверка диапазонов и циклов и JSON-сериализация схемы.
- GitHub Actions для Android-сборки и ограниченного агента исправления исходного кода.

Это ранний фундамент, а не готовый профессиональный моделлер или кинематографический движок. Новый Mesh Data Model пока является CPU-side контрактом данных: существующий Vulkan renderer ещё не загружает эти произвольные меши и продолжает рисовать текущие базовые типы геометрии.

## Цель продукта

Создать mobile-first редактор, в котором пользователь вручную работает пальцами на телефоне, а Asha понимает задачу, исследует референсы, самостоятельно проектирует составные 3D-объекты, создаёт их детали и собирает полноценную редактируемую сцену.

Основные направления:

1. **3D Modeling Studio** — произвольные полигональные меши, моделирование деталей, скульптинг, топология, bevel/subdivision, UV и текстуры.
2. **Asha Visual Research & Reconstruction** — интеллектуальный поиск изображений и технических референсов, анализ нескольких ракурсов, сопоставление источников и реконструкция объектов.
3. **Asha Autonomous Modeling** — самостоятельное проектирование объектов из отдельных компонентов, генерация геометрии, материалов, сборка иерархии, контроль качества и исправление ошибок.
4. **Graphics & Materials** — PBR, освещение, тени, отражения, постобработка и адаптивные профили качества.
5. **Animation & Physics** — скелетная анимация, деформация, физика, коллизии и разрушаемые объекты.
6. **Cinematic Studio** — камеры, camera paths, timeline, keyframes, sequencer, VFX, аудио и экспорт видео.
7. **Game Studio** — игровой runtime, ввод, логика, UI, события и шаблоны проектов.
8. **Mobile-first UX** — полноценное сенсорное редактирование, удобная иерархия, инспектор, viewport, жесты, gizmo и точные числовые настройки.

## Целевой процесс Asha: от запроса к редактируемой модели

1. Понять запрос и сформировать уточнённые поисковые запросы на нужных языках.
2. Найти подходящие изображения в открытых источниках, каталогах, на сайтах производителей и в доступных библиотеках; учитывать лицензии и происхождение материалов.
3. Выбрать полезные ракурсы и детали, сопоставить изображения, оценить пропорции, конструкцию, материалы и степень неопределённости.
4. Построить план модели и дерево компонентов. Например, стул — это ножки, сиденье, спинка, перекладины, крепления и декор, а не один цельный примитив.
5. Создать настоящие редактируемые меши каждой детали, назначить материалы и текстуры, собрать иерархию в сцене.
6. Сравнить результат с референсами, проверить геометрию, нормали, пересечения, пропорции и визуальное качество; исправить найденные ошибки.
7. Сохранить исходные референсы, источники, параметры генерации и предположения о невидимых частях модели.

Одна фотография не раскрывает невидимые стороны и точные размеры. Asha должна сопоставлять несколько изображений, явно отмечать предположения и не выдавать догадки за точную реконструкцию.

## План разработки и критерии готовности

| Этап | Содержание | Статус |
|---|---|---|
| 0. Android/Vulkan foundation | Приложение, native runtime, базовая сцена и сенсорный редактор | **Частично реализовано** |
| 1. Scene & Mesh Data Model | Схема меша, массивы вершин/индексов/нормалей/UV, submeshes, PBR slots, компонентная иерархия, валидация и JSON-схема | **Начальная CPU-side модель реализована; интеграция с renderer и сохранением сцены впереди** |
| 2. Procedural Modeling Core | Генерация rounded/bevelled box, lathe, sweep, convex extrusion, triangle subdivision, нормали, UV и геометрическая диагностика | **Начальный procedural core реализован; полноценные topology-aware bevel/Loop subdivision и sculpting впереди** |
| 3. Asha Command & Transaction Layer | Полный типизированный API редактора, планирование, транзакции, undo и проверка возможностей | **Частично реализовано** |
| 4. Visual Research | Поиск референсов, извлечение изображений, анализ ракурсов, источники и лицензии | Запланировано |
| 5. Image-to-3D Reconstruction | Реконструкция по одному и нескольким изображениям, очистка меша и импорт в сцену | Запланировано |
| 6. Autonomous Component Modeling | Проектирование составных объектов, независимые детали, сборка и самокоррекция Asha | Запланировано |
| 7. Materials & Cinematic Rendering | PBR, UV/текстуры, свет, тени, отражения, постобработка и LOD | Запланировано |
| 8. Animation, Physics & Destruction | Скелеты, деформация, физика, коллизии и разрушение | Запланировано |
| 9. Cinematic Studio | Timeline, keyframes, камеры, sequencer, VFX, звук и видеоэкспорт | Запланировано |
| 10. Game Studio & Export | Игровая логика, шаблоны, runtime и экспорт Android-проектов | Запланировано |
| 11. Mobile Optimization & QA | Профили качества, LOD, управление памятью, thermal tests и проверка устройств | Запланировано |

Этап считается готовым не по описанию или ответу модели, а когда код реализован, сборка проходит, функция проверена на устройстве и результат можно повторить.

## User's visual direction and room reconstruction goal

### Multi-photo real-world location capture

A major long-term goal is to let the user send Asha one or, preferably, several photographs of a real location they own or are authorized to capture (for example, their apartment). Asha should reconstruct the **whole environment**, not just one isolated object:

- Understand the room layout and visible architecture: walls, floor, ceiling, doors, windows, openings and major fixed elements.
- Recognize and classify furniture, appliances, decor and other visible objects; distinguish separate objects and, where useful, their editable component parts.
- Infer spatial arrangement: object positions, orientation, approximate dimensions, distances, contact with floors/walls, overlaps and occlusion relationships.
- Combine overlapping views into one coherent room/space, preserving the photographed arrangement as closely as the evidence allows.
- Rebuild the environment as editable 3D geometry and scene entities, using **ASHEN's own rendering, materials and graphics**, rather than simply placing photographs on flat planes.
- Keep source photos and reconstruction metadata linked to the scene; identify uncertain or hidden geometry and allow the user to correct objects, dimensions and placement.

The capture flow should guide the user to photograph the whole space from multiple positions with overlapping views, including corners and important objects. A known measurement or depth/AR data, when available, should help establish scale. A few photos cannot reveal every hidden surface or guarantee survey-grade measurements: Asha must expose confidence/estimates and request additional views where needed rather than silently inventing exact geometry. Room-scale reconstruction is a distinct, later milestone beyond the first single-object Image-to-3D vertical slice.

### Graphics north star — Dishonored 1 / Dishonored 2

The user's strongest visual target for ASHEN ENGINE is the distinctive art direction and overall visual feel of **Dishonored** and **Dishonored 2**. The aspiration is to get as close as technically and artistically practical to that kind of stylized, painterly, atmospheric 3D presentation: expressive silhouettes and proportions, deliberately designed architecture and props, rich but controlled colors, hand-crafted surface character, dramatic directional lighting, strong shadow shapes, atmospheric depth and cinematic composition.

This is a **visual direction target**, not a request to copy game assets, textures, characters, levels or proprietary source material. ASHEN should develop its own original assets, shaders, materials and rendering pipeline that evoke the qualities the user loves while remaining recognizably its own style. The renderer must be built and profiled for Android; visual ambition must be balanced with scalable quality settings, LOD, memory, thermals and frame pacing. This is a long-term art/renderer goal, not a capability currently present in the engine.

## Технические принципы

- Собственное C++ ядро и Vulkan renderer; Android host и touch-first редактор на Kotlin.
- Не встраивать Unity, Unreal или Godot как основу движка.
- Единая сцена и ресурсы для игрового и кинематографического режимов.
- High-poly исходники для детализации; оптимизированные mid/low-poly LOD и карты деталей для мобильного runtime.
- Отдельные меши и стабильные идентификаторы компонентов, чтобы каждую часть можно было выбирать, редактировать, заменять, перекрашивать и анимировать.
- Asha использует те же реальные операции редактора, что доступны пользователю; capability checks не позволяют ей выдумывать функции.
- Облачная генерация может помогать создавать сложный контент, но ручное редактирование и запуск готового проекта не должны зависеть от доступности AI-сервиса.
- Производительность и визуальное качество проверяются на реальных Android-устройствах, а не обещаются заранее.

## Документы

- [Master technical specification](docs/ASHEN_ENGINE_MASTER_SPEC.md)
- [Implementation roadmap](docs/ASHEN_ENGINE_ROADMAP.md)
- [Image-to-3D pipeline](docs/ASHI_IMAGE_TO_3D.md)
- [Asha autonomous modeling and visual research plan](docs/ASHA_AUTONOMOUS_MODELING_PLAN.md)
- [Original project vision](docs/ASHEN_ENGINE_PLAN.md)

## Сборка и настройка

- Android APK собирается через GitHub Actions workflow **Build Ashen AI APK**.
- Для AI-функций требуется Groq API key, который вводится в настройках приложения и хранится в зашифрованных Android preferences.
- Не добавляйте API-ключи, GitHub tokens или другие секреты в исходный код, README, issue или логи.


## Custom mesh upload milestone

The editor can now accept indexed triangle geometry for an existing scene object through the Asha `set_mesh` scene action. The Kotlin editor validates and persists vertex positions and triangle indices, then uploads them through JNI into the native scene. The current Vulkan viewport consumes those triangles alongside the existing primitive meshes and applies the object's normal transform and selection tint.

Current bounds: up to 65,536 vertices and 32,768 indices per uploaded object. The first upload path intentionally carries positions and indices only. Normals, UVs, submesh material slots, PBR materials, exact triangle picking, and GPU-side mesh buffers are not connected yet; the current renderer expands triangles into its CPU-generated vertex-color buffer each frame. This is a functional geometry path, not yet the final high-performance mesh pipeline.



## Custom mesh normals milestone

Custom indexed meshes now carry optional per-vertex normals through the editor save format and JNI upload. If normals are omitted, the native layer derives flat face normals from triangle positions; supplied normals are checked for finite values, matching vertex count, and non-zero length. The current viewport uses the averaged triangle normal for a simple directional diffuse term on custom-mesh vertex colors. Built-in primitive appearance is unchanged.

This is basic normal-aware shading, not a PBR material system. UVs, texture sampling, tangent space/normal maps, per-submesh material assignment, and smooth per-pixel lighting remain future work.


## Custom mesh UV transport milestone

The editor's custom-mesh path now accepts optional per-vertex UV pairs. UV arrays are validated against the vertex count, checked for finite values, persisted with scene saves and undo/redo snapshots, and passed through JNI into the native scene's per-corner mesh data. Older scenes and Asha actions without UVs remain supported.

This milestone transports and preserves UV coordinates; it does **not** yet sample textures or change viewport shading. The Vulkan vertex format and shaders remain vertex-color based. Texture resources, sampler binding, material evaluation, and visible UV-driven rendering are still future work.

## UV checker viewport preview milestone

- The native viewport vertex format now carries UV pairs and a per-vertex UV-enabled flag into the Vulkan shaders.
- UV interpolation survives near/far clipping, so the preview remains spatially consistent at clipped triangle edges.
- Custom meshes that provide UV coordinates display a simple shader-generated checker pattern driven by those coordinates; meshes without UVs retain their existing vertex-color appearance.
- This is a diagnostic UV preview only. It does not load image files, sample texture images, implement material slots, or provide PBR texture maps. Image texture resources and material binding remain future work.


## Imported image texture preview milestone

The Studio now has a touch-first image picker for the selected custom mesh. Images are downscaled to a maximum of 128×128 RGBA pixels, stored with the local scene and undo/redo snapshots, and transferred to the native scene through JNI. For custom meshes with UVs, the current CPU viewport builder samples the image at each emitted mesh corner and sends those sampled colors through the existing vertex-color buffer. UV-less meshes and objects without an assigned image retain their previous appearance.

This was the initial CPU-side preview milestone. It is superseded by the Vulkan GPU texture milestone below: the editor still imports images at up to 128×128 RGBA, but the native renderer now uploads the pixels to a Vulkan image and samples them in the fragment shader.


## Vulkan GPU texture sampling milestone

- Each textured custom-mesh object is uploaded to its own `VK_FORMAT_R8G8B8A8_UNORM` image through a host-visible staging buffer and `vkCmdCopyBufferToImage`.
- Explicit image barriers transition the image from undefined to transfer destination and then shader-read-only layout.
- A Vulkan sampler and combined-image-sampler descriptor set are created per object; the viewport binds the matching descriptor set for each object draw batch.
- The fragment shader samples the image using interpolated UV coordinates. CPU-side per-vertex image sampling has been removed.
- A 1×1 white fallback image is bound for objects without an assigned texture, keeping the descriptor valid for every draw.
- Texture resources are cached by scene object and source image identity, and released when the assigned image or scene object changes.

Current limits: imported images remain capped at 128×128; one base-color image per object; one mip level; no mipmap generation, anisotropic filtering, PBR material evaluation, normal/roughness/metallic maps, or Asha texture-assignment action. The renderer path is implemented in source and Android CI validates compilation and SPIR-V; on-device visual and Vulkan validation-layer testing is still required.


## Procedural modeling core milestone

The editor scene executor now accepts the `procedural_mesh` action and creates a real indexed custom mesh object that can be selected, transformed, saved, undone and uploaded through the existing JNI/Vulkan custom-mesh path.

Implemented generators:
- Rounded/bevelled box surface with configurable dimensions, bevel radius and face tessellation.
- Lathe/revolution from a radius-height profile, for turned furniture legs, feet and knobs.
- Tube sweep along a 3D polyline, for curved rails and supports.
- Symmetric extrusion of a convex 2D profile.
- One-pass triangle subdivision with shared edge-midpoint caching.
- Generated normals, face/cylindrical UV coordinates, structural validation and geometric diagnostics (degenerate triangles, boundary/non-manifold edges, surface area and bounds).

This is a real first procedural geometry layer, not a complete professional modelling suite. Current constraints: extrusion accepts convex profiles only; subdivision is a triangle split rather than full Loop/Catmull-Clark smoothing; bevel is provided by rounded-box generation, not a general edge-selection bevel operator; UV generation is basic and does not perform seam-aware packing; no sculpting, arbitrary vertex/edge/face editing, mesh booleans, automatic retopology or high-poly-to-LOD baking yet. PBR material evaluation is also not implemented in the Vulkan shader. CI compilation and device-side visual verification are separate gates.

## ASHEN Domain Intelligence, Knowledge Base & Training Roadmap

ASHEN is intended to develop its own domain-specialized intelligence for 3D creation, scene understanding, asset construction, and the practical use of the engine. The goal is comparable in spirit to a domain assistant inside a specialized platform: Asha should understand the concepts, data, workflows, and constraints of ASHEN deeply, rather than behave like a generic chatbot that only describes 3D work.

This is a staged knowledge and model-development program, **not a claim that the current app is already trained on a large private model or can generate every object perfectly**.

### Core principle: learn object families, not a finite list of finished variants

There are effectively unlimited variations of real-world objects. Storing one finished model for every possible state is neither feasible nor desirable. Asha should represent an object as a semantic, parametric, component-based assembly with explicit state and constraints.

For example, a book is not just a static mesh:
- Object family and subtype: hardcover, paperback, notebook, album, manual, and other variants.
- Components: cover boards, spine, page block, individual pages or page groups, optional dust jacket, binding and details.
- State: closed, slightly open, half-open, fully open, pages bent or fanned, held or resting.
- Parameters: dimensions, thickness, page count or visual page density, cover style, materials, wear and orientation.
- Behavior and constraints: pages remain attached to the binding, the cover pivots around the spine, page curvature and collisions remain plausible, and the object rests on or is held by the appropriate support.

The same representation should apply to furniture, doors, windows, tools, electronics, vehicles, architecture, clothing, plants, and other object families. A request such as “create a worn hardcover book, fully open on the desk, with the left pages slightly curled” should become a structured specification that drives geometry, components, materials, pose, and placement—not a generic closed-book placeholder.

### Knowledge architecture

The planned system is a combination of complementary layers:

1. **Domain knowledge library (RAG).** Curated, searchable technical knowledge: terminology, construction methods, dimensions and ranges, assembly order, material properties, modeling workflows, engine API documentation, scene rules, and verified examples. Store source, license, version, confidence, and provenance with each item. Retrieve only relevant passages for a task instead of injecting gigabytes into every model prompt.
2. **Visual and asset corpus.** Properly licensed or user-provided reference images, multi-view examples, CAD/mesh assets, material references, diagrams, and annotated object parts. Index object category, subtype, viewpoint, scale, state, component labels, materials, and source rights. A reference image is evidence, not automatically a complete description of hidden geometry.
3. **Semantic object ontology.** A consistent taxonomy of object families, parts, synonyms in Russian and English, relationships, dimensions, materials, states, actions, and physical constraints. This lets Asha identify a photographed object and reason about what its parts are called.
4. **Parametric and procedural generators.** Reusable construction recipes and parameterized geometry for object families. State changes should alter the relevant components and transforms—for example, opening a book rotates its cover and changes page geometry—rather than merely changing a text label.
5. **Scene and physics knowledge.** Rules for scale, orientation, support/contact, attachment, collision, gravity, articulation, placement, and interaction. Generated objects must be structurally valid and spatially coherent.
6. **Model adaptation and fine-tuning (later stage).** Once a sufficiently clean, licensed, representative dataset and repeatable evaluation suite exist, evaluate fine-tuning or training specialist models for tasks such as object/part recognition, state classification, scene-graph extraction, procedural-model planning, and action generation. Fine-tuning complements retrieval and deterministic tools; it does not replace them or guarantee perfect recall.
7. **Verified feedback and memory.** Save accepted corrections, successful recipes, failure cases, and evaluation results as versioned examples. Separate user-specific project memory from the shared ASHEN domain corpus. Do not silently promote unverified model output into authoritative knowledge.

### Learning and data acquisition pipeline

- Collect material from permissively licensed/open sources, original documentation, user-authorized photographs and assets, and examples created specifically for ASHEN.
- Track licenses, attribution, source URLs, usage restrictions, dataset versions, and removal requests. Do not indiscriminately scrape or redistribute copyrighted model libraries.
- Normalize metadata and terminology; support Russian and English names and synonyms.
- Annotate objects at multiple levels: whole object, parts, materials, dimensions, viewpoint, pose, articulation/state, and spatial relationships.
- Convert useful examples into structured object specifications, scene graphs, procedural recipes, and test cases.
- Deduplicate and validate data; detect contradictory measurements and labels; preserve confidence and provenance.
- Build held-out tests so that evaluation includes unseen object instances, styles, camera angles, and states—not just memorized training examples.
- Use only reviewed corrections and measurable outcomes for future training or knowledge-base updates.

### Runtime workflow for Asha

For each creation request, the intended flow is:

1. Parse the user's request in Russian or English and resolve object names, synonyms, requested state, style, materials, and placement.
2. Identify the object family and retrieve relevant construction knowledge, reference examples, and available procedural recipes.
3. Produce a structured object specification and component/state graph before generating geometry.
4. Check whether the installed engine version actually supports the required geometry, materials, animation, physics, image import, and scene actions. Never invent unavailable capabilities.
5. Generate editable components and assemble them with the requested state and pose.
6. Validate dimensions, topology, normals, component relationships, collisions, support/contact, and scene placement.
7. Compare against references when available, report uncertainty for hidden or ambiguous details, and repair measurable defects.
8. Save the object specification, provenance, generator parameters, and verified result so the process can be reproduced and improved.

If a requested state depends on an unsupported engine feature, Asha must say exactly what is missing and avoid claiming that the state was implemented.

### Training and evaluation milestones

| Stage | Deliverable | Acceptance evidence |
|---|---|---|
| A. Knowledge foundation | Versioned domain corpus, bilingual taxonomy, source/license metadata, retrieval and citations | Relevant, traceable retrieval tests; no unsupported source claims |
| B. Object/state ontology | Object families, component graphs, state machines, parameter schemas and constraints | Tests for object naming, part identification, and requested-state interpretation |
| C. Procedural recipe library | Reusable parametric generators for representative object families | Repeatable editable meshes with validated dimensions and components |
| D. Visual understanding | Image object/part recognition, viewpoint and state classification, multi-view association | Held-out image tests with measured precision/recall and uncertainty reporting |
| E. Scene reasoning | Scale, pose, support, contact, attachment, collision and spatial relation reasoning | Automated scene validation plus repeatable in-app checks |
| F. Feedback and dataset operations | Reviewed corrections, regression examples, dataset versioning and quality gates | Every accepted learning update is traceable and does not regress prior tests |
| G. Specialist model adaptation | Evaluated fine-tuned specialist model(s), if justified by data and cost | Benchmark improvement over the retrieval/tool baseline on held-out tasks |
| H. Continuous quality program | Growing coverage across object families, variants, states and styles | Published coverage metrics, failure categories and reproducible evaluation |

### Practical scope and deployment

The Android device should not be expected to store or run a giant training model. The intended hybrid architecture is:
- **On-device:** scene editing, deterministic geometry operations, local project assets, compact metadata/cache, validation that can run locally, and offline functionality supported by the installed build.
- **Cloud-assisted:** large knowledge retrieval, visual analysis, expensive generation, dataset processing, model training/fine-tuning, and evaluation jobs when configured and available.
- **Portable knowledge:** versioned domain packs and compact indexes that can be downloaded or cached selectively, subject to device storage and memory limits.

The existing Groq-backed agent is a code-development assistant and is not itself a trained ASHEN 3D specialist. Do not describe it as such. Any future model provider, storage backend, or training service must be selected and integrated explicitly, with cost, quota, privacy, licensing, and offline behavior documented.

### Initial benchmark suite

Start with representative families and state contrasts rather than attempting to cover every object immediately:
- Book: closed / partially open / fully open / curled pages.
- Door: closed / open at a specified angle / sliding / hinged, with handle and frame relationships.
- Chair: component-complete assembly, variants of backrest and armrests, stable floor contact.
- Desk: tabletop, legs, supports, drawers, open/closed drawer states.
- Cup or bottle: empty / filled, open / capped, plausible wall thickness and opening.
- Keyboard and mouse: recognizable layouts, separate editable keys/buttons/wheel/body components.
- Room: multi-view object recognition, approximate dimensions, arrangement, occlusion and support relationships.

For each family, test unseen style and dimension combinations, not just a single canonical model. Score semantic correctness, requested-state correctness, component completeness, geometry validity, placement/contact, visual similarity where references exist, editability, repeatability, and honest uncertainty.

**Definition of success:** Asha understands what the user asked for, identifies the correct object and its requested state, builds a plausible editable assembly using capabilities that really exist, validates the result, and can explain any remaining uncertainty. Dataset size alone is not a success metric; verified coverage and measured generation quality are.
