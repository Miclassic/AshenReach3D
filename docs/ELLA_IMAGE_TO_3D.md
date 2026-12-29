# ELLA Image-to-3D — Product and Technical Pipeline

## Current implementation status (2026-12-29)

Implemented now:
- One image can be attached to Ella chat through Android Storage Access Framework; the image is decoded and downsampled to a bounded working bitmap.
- The image is sent through the configured image-capable provider path only when the user sends the chat request.
- Four-view visual-analysis and image-to-model prompts can split a wide four-column turnaround sheet or a 2×2 sheet into four ordered crops and send the crops as separate image inputs to the configured vision model. Explicit phrases such as «лист с несколькими видами» activate this path during analysis too; unrelated panoramic images are not split solely because they are wide. The original overview is retained for visual-review context.
- Standalone image analysis uses a compact vision-only system prompt and omits unrelated chat history. Groq image requests omit constrained JSON response formatting (the prompt still requests JSON and the dispatcher validates the returned JSON), avoiding the Qwen vision `failed_generation` mode seen in the field. A specific OpenRouter upstream 429 rate-limit response is retried once after a short delay.
- Image-to-model prompts receive instructions to interpret the four crops as views of one object and create one editable assembly from procedural mesh components. This still relies on the selected vision language model's output; it is not a dedicated reconstruction model.
- The Studio has vertex/edge/face picking and drag editing, plus GLB 2.0 import/export for the supported subset described in `docs/ELLA_3D_EDITOR_FOUNDATION.md`.

Not implemented yet:
- Persistent original-image/source-asset preservation and provenance metadata in a project.
- Background segmentation/removal, alpha-mask editing, semantic panel detection for arbitrary layouts, four-view alignment, orientation/landmark matching or manual mask repair.
- A dedicated single-image or multi-view 3D reconstruction provider that returns part-aware geometry.
- A verified end-to-end four-view reconstruction result. The current crop-and-send step is input preparation only; it does not reconstruct or align geometry. The workflow remains image-guided procedural generation by a vision LLM; do not describe it as automatic multi-view mesh reconstruction.
- A separate Asset Preview approval stage before scene insertion.

The crop-and-send preparation for both visual analysis and image-to-model requests is implemented, but the complete four-view reconstruction contract and acceptance criteria below remain roadmap requirements, not completed functionality.

## User experience

Пользователь отправляет изображение в чат ELLA и пишет, например:

«Проанализируй входную дверь. Удали фон и всё лишнее. Создай редактируемую 3D-модель, покажи её в сером материале, чтобы я мог вращать её на 360°, приближать и редактировать детали. Затем добавь в текущую сцену».

ELLA должна показать ход работы и дать пользователю проверить результат до помещения в проект.

## Pipeline

### 1. Import and source preservation
- Импорт одного изображения через Android Storage Access Framework.
- Проверка типа, размера, ориентации и повреждения файла.
- Ограниченное декодирование и создание рабочей копии изображения.
- Сохранение неизменённого оригинала в source assets проекта и создание thumbnail остаются незавершёнными.
- Никакой отправки в облако без явного согласия/понятного режима облачной генерации.

### 2. Image understanding
- Определить главный объект и пользовательское намерение.
- Найти посторонние объекты и фон.
- Определить категорию: дверь, клавиатура, мебель, техника и т.п.
- Выявить видимые части и признаки масштаба.
- Указать, какие стороны и детали не видны.

### 3. Segmentation and cleanup
- Создать маску целевого объекта.
- Удалить фон, посторонние предметы и ореолы по краям.
- Сохранить вырезанный 2D reference с alpha.
- Дать пользователю ручную кисть восстановления/удаления, если сегментация ошиблась.

### 4. Reconstruction strategy
Использовать стратегию по типу объекта, а не один универсальный генератор.

**Parametric reconstruction:** для объектов с предсказуемой конструкцией. Например, дверь собирается из дверного полотна, коробки, наличников, панелей, стеклянных вставок, ручки, замка и петель. Детали — отдельные сущности или mesh parts с редактируемыми параметрами.

**Single-image generative reconstruction:** облачный provider создаёт кандидата mesh/texture для объектов со сложной формой. Результат проходит проверку и очистку перед импортом.

**Multi-view reconstruction from one turnaround sheet:** пользователь загружает одно изображение с четырьмя видами: front, back, left, right. Текущая реализация подготовки запроса умеет делить широкую четырёхколоночную полосу на четыре crop, а квадратный/портретный лист — на сетку 2×2, и передавать панели модели отдельными image inputs в порядке чтения. Это не семантическая сегментация: автоматическое определение произвольных границ, выравнивание ракурсов, определение зеркальности/landmarks и нормализация pivot ещё не реализованы. Полноценный reconstruction provider с документированной поддержкой multi-view input ещё требуется. Результат — одна polygon mesh с общей системой координат, а не четыре плоскости. Невидимые области являются генеративной оценкой и маркируются как inferred.

Одна фотография не содержит информации о скрытой стороне. Задняя часть двери, глубина профиля и размеры могут быть оценены или сгенерированы, но не должны выдаваться за достоверно восстановленные данные.

### 5. Geometry processing
- нормализация осей, масштаба и pivot;
- удаление вырожденных граней и дубликатов;
- пересчёт normals/tangents;
- проверка mesh bounds и topology;
- разбиение на редактируемые sub-mesh/material slots;
- генерация простых LOD при необходимости;
- collision proxy отдельно от render mesh.

### 6. Materials
Первичный результат — нейтральный серый clay material, чтобы оценивать форму без отвлечения текстурами. Затем ELLA может создать material slots и предложить материалы/цвета для отдельных частей.

### 7. Interactive review
В Asset Preview должны быть:
- orbit 360°, pan, zoom и focus;
- переключение clay/material preview;
- wireframe/solid режимы;
- список частей и выделение;
- трансформации, переименование и удаление частей;
- базовые mesh edit operations;
- материал/цвет для каждого слота;
- масштаб и pivot;
- undo/redo.

### 8. Commit to scene
После подтверждения создаётся редактируемый ELLA asset и entity в активной сцене. Исходное изображение, маска, параметры генерации и сведения о неопределённости остаются связанными с asset как provenance metadata.

## Первая версия: Multi-View Asset Builder

Первая вертикальная реализация — единый объект по turnaround-листу с четырьмя видами. Разделение на редактируемые части допустимо, только если провайдер возвращает part-aware mesh output:
- дверное полотно;
- дверная коробка;
- наличники;
- панели/вставки;
- ручка;
- замок;
- петли;
- глазок;
- декоративные элементы.

Параметры:
- ширина/высота/толщина (с пометкой estimated, если не заданы);
- число и форма панелей;
- толщина рамы и наличников;
- положение ручки и замка;
- материалы и цвета частей.

Если изображение снято под углом, система должна оценить перспективу и предупредить о погрешности. Для точных размеров пользователь может задать одно известное измерение, например высоту двери, чтобы масштабировать остальные элементы.

## Acceptance criteria

1. Пользователь импортирует фото без выхода из чата ELLA.
2. Объект отделяется от фона, а ошибку маски можно исправить вручную.
3. Результат — настоящая геометрия, а не плоский billboard.
4. Модель открывается в viewport, вращается, масштабируется и позволяет выбрать отдельные части.
5. Части можно перекрашивать независимо.
6. Модель можно сохранить как asset и добавить в сцену.
7. Неизвестные/сгенерированные детали помечены как предположительные.
8. Проект открывается повторно без потери mesh/material references.

## Security and privacy
- Импортированные изображения считаются недоверенными.
- Ограничивать разрешение, размер и тип файла.
- Облачная отправка — только в явно выбранном режиме; показывать, какие данные отправляются.
- Не выполнять embedded scripts или произвольный код из модели.
- Проверять mesh/texture payloads и лимиты памяти.


## Later extension: multi-photo room and location reconstruction

The first production vertical slice remains a single-object Door Builder. After that foundation is reliable, extend the pipeline to reconstruct a complete user-provided location (for example, an apartment) from one or multiple photographs.

### Environment understanding
- Accept a set of photographs captured from different positions; preserve originals and associate each image with its camera/view metadata when available.
- Guide capture for coverage: overlapping views, room corners, wall-to-floor and wall-to-ceiling boundaries, doors/windows, and important objects from more than one angle.
- Detect room structure: floor plane, ceiling, walls, corners, openings, doors and windows.
- Recognize and semantically label visible objects (furniture, appliances, lights, decor, etc.); create separate identities for objects that should remain independently selectable/editable.
- Estimate object dimensions, position, orientation, support/contact, relative distances and occlusion. Fuse observations across views to avoid creating duplicate objects and to keep a coherent spatial layout.
- Reconstruct the room and its contents as real editable meshes/entities in the ELLA scene, using ELLA materials and rendering. Do not fake the result with a collection of flat photo planes.
- Use known dimensions and device depth/AR information if available to establish scale; otherwise label scale and dimensions as estimates.

### Accuracy, review and privacy
- Preserve a link from each reconstructed entity to the source views that support it.
- Record confidence and uncertainty for object identity, dimensions, placement and unseen surfaces. A single view cannot reveal hidden geometry; even multiple photographs may leave occluded regions unknown.
- Provide a review stage where the user can correct classification, geometry, scale and transforms before the environment is committed to the project.
- Cloud processing must be explicit and transparent; show which photos will be sent and do not upload them without the user's clear choice.

### Acceptance criteria
1. A multi-photo set covering a room produces one coherent room-scale scene, not disconnected per-image reconstructions.
2. Walls, floor, ceiling, openings and major visible objects are identified and represented separately.
3. Object identities, relative arrangement and orientations are preserved as closely as the photo coverage allows; duplicates and major spatial contradictions are detected.
4. Reconstructed objects are actual editable geometry/entities with selectable transforms, not billboards.
5. Estimated dimensions and uncertain/hidden surfaces are explicitly marked; additional views can be requested when needed.
6. The user can correct the scene, save it, close the app and reopen it without losing geometry or source references.
7. Test results are compared with measured reference rooms and report spatial/layout error instead of claiming perfect accuracy.

This environment-scale feature is a later milestone after the single-object pipeline, scene mesh/material support and reliable image ingestion. It is not implemented by the current app yet.
