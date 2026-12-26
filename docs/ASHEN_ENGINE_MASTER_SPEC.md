# ASHEN ENGINE — Master Technical Specification

**Статус:** архитектурная спецификация, Draft 1.0  
**Платформа:** Android, средний класс и флагманы  
**Языки:** русский и английский с первого релиза  
**AI:** ASHI, гибридная архитектура — локальные операции и облачная генерация  
**Режимы:** Game Studio и Cinematic Studio

> Это целевая архитектура, а не заявление о реализованных функциях. Все требования должны подтверждаться прототипами и измерениями на реальных устройствах.

## 1. Видение

ASHEN ENGINE — собственный мобильный 3D/game engine и творческая студия. Он должен позволять одному автору создавать редактируемые 3D-объекты, игровые сцены, игры и кинематографические ролики на общей технологической основе.

Принципы:
1. Собственное ядро: не встраивать Unity, Unreal, Godot или другой готовый игровой движок. Рендерер, scene runtime, редактор, сериализация, timeline/sequencer и game runtime — собственные подсистемы ASHEN.
2. Платформенные API допустимы: Android NDK, Vulkan, MediaCodec, системные аудио- и файловые API. Собственный движок не означает написание GPU-драйвера или ОС.
3. Один проект — два результата: одна сцена и один набор ресурсов работают в интерактивной игре и в постановочной cinematic-последовательности.
4. ASHI управляет реальными редактируемыми сущностями через стабильные команды движка, а не подменяет 3D-проект картинкой.
5. Mobile-first UX: сенсорный интерфейс, компактные панели, контекстные действия и постепенное раскрытие профессиональных функций.
6. RU/EN с первого дня: пользовательские строки локализованы, идентификаторы и сериализация не зависят от языка.
7. Адаптивная производительность: 30/60/90/120 FPS — режимы-цели, а не гарантия для любого устройства или сцены. Тепловая стабильность важнее краткого пикового FPS.
8. Независимый runtime: экспортированные игры не требуют облака или доступности ASHI для запуска.

## 2. Жанровый фокус

Первоначальная специализация:
- Idle / Tycoon;
- Simulator;
- Management.

Эти жанры повторно используют предметы, помещения, оборудование, персонажей, UI, экономику, прогрессию, производство, таймеры, задания и события. Это позволяет создавать жанровые инструменты, не пытаясь сразу поддержать все типы игр. Архитектура не должна запрещать расширение в другие жанры.

## 3. Два производственных режима

### Game Studio
Создание игровых сцен и уровней; объекты, компоненты, иерархия и инспектор; игровой runtime и preview; ввод, камеры, коллизии и физика; визуальные события и игровая логика; UI для игр; шаблоны Idle, Tycoon, Simulator и Management; сборка Android-проекта.

### Cinematic Studio
Полноценная режиссёрская среда на том же движке:
- несколько камер, переключение ракурсов, camera rigs и camera paths;
- orbit, dolly, rail, crane, look-at и ручное управление камерой;
- фокусное расстояние, глубина резкости, экспозиция и motion blur — по возможностям устройства и профиля рендеринга;
- timeline, keyframes, кривые интерполяции и маркеры событий;
- дорожки объектов, трансформаций, света, камер, персонажей, VFX и аудио;
- sequencer для монтажа шотов и сцен;
- синхронизация звука и событий;
- realtime preview и offline/frame-by-frame rendering;
- экспорт 9:16, 16:9, 1:1 и пользовательского кадра.

Cinematic Studio не создаёт отдельную видеоверсию сцены. Она управляет теми же объектами, материалами, светом, анимациями и ресурсами, что и игра.

### Переход cinematic → gameplay
Сцена и ресурсы общие. Cinematic timeline запускается как последовательность событий; по маркеру управление может перейти к gameplay controller. Нужны блокировка/передача управления, сохранение состояния объектов, переход камеры, deterministic event markers и воспроизводимость.

## 4. Архитектура верхнего уровня

- Android Host (Kotlin): жизненный цикл, разрешения, окна, ввод ОС, MediaCodec, SAF, локализация Android-слоя.
- Native Engine (C++): engine core, Vulkan renderer, сцены, ресурсы, animation, VFX, audio bridge, physics integration и runtime.
- Editor UI: viewport, hierarchy, inspector, asset browser, timeline/sequencer и чат ASHI.
- ASHI Bridge: типизированный API команд, планирование, валидация, подтверждение рискованных операций и undo transaction.
- Cloud Generation: опциональная генерация сложных 3D-ресурсов и текстур; не участвует в обязательном игровом runtime.
- Project & Build System: собственный формат проекта, импорт/экспорт ресурсов и Android packaging.

### Предлагаемая структура репозитория

~~~text
engine/
  core/             lifecycle, logging, events, jobs, memory
  platform/android/ Android abstraction and native bridge
  renderer/
    rhi/            internal rendering abstraction
    vulkan/         Vulkan backend
    render_graph/
    materials/
    lighting/
    postprocess/
  scene/            scene graph, ECS, transforms
  assets/           asset database, importers, cache
  geometry/         meshes, procedural geometry, mesh ops
  animation/        keyframes, skeletons, animation graphs
  vfx/              particle systems and effect graphs
  audio/
  physics/          engine-facing physics API and selected backend
  gameplay/         input, events, components, templates
  cinematic/        cameras, timeline, sequencer, shots
  serialization/    project and scene formats
  runtime/          standalone game runtime
editor/
  shell-android/
  viewport/
  hierarchy/
  inspector/
  asset-browser/
  timeline/
  cinematic/
ashi/
  command-schema/
  planner/
  project-context/
  image-to-3d/
  model-generation/
  validation/
templates/
  idle/
  tycoon/
  simulator/
  management/
samples/
tests/
docs/
~~~

Это логическое разделение; физическая структура уточняется после первого native build.

## 5. Технологический фундамент

### Языки и сборка
- C++20 для ядра и renderer;
- Kotlin для Android host и системной интеграции;
- CMake + Android Gradle Plugin;
- Android NDK и Vulkan;
- shader pipeline с проверяемой компиляцией и кэшированием вариантов;
- JNI на чётко определённой границе Kotlin/C++.

### Собственный графический стек
ASHEN реализует собственный renderer поверх Vulkan:
- device/swapchain management;
- resource lifetime и memory allocator;
- command submission и synchronization;
- render graph;
- PBR material model и image-based lighting;
- directional, spot и point lights;
- shadow maps, включая cascades для directional light;
- tone mapping, color grading и post-processing;
- instancing, batching, frustum culling и occlusion culling;
- LOD и streaming;
- particle rendering и профили качества.

Не обещать parity с настольным Unreal/Blender на всех телефонах. Графический уровень достигается поэтапно и измеряется на устройствах.

### Сцены и сущности
Использовать ECS для runtime-сущностей и editor metadata для выделения/группировки. Базовые компоненты: Transform, MeshRenderer, MaterialBinding, Camera, Light, ParticleEmitter, AudioSource, Collider, RigidBody, AnimationPlayer, Script/GameplayBehavior и CinematicTrackBinding.

Иерархия нужна редактору, но не должна быть единственным механизмом обновления runtime.

### Собственные форматы
- проект: собственный пакет ASHEN Project (manifest + каталог ресурсов);
- сцена: версионируемый сериализованный формат;
- материалы, анимации, timeline и игровые шаблоны — отдельные типизированные assets;
- ресурсы адресуются стабильными UUID, не отображаемыми именами;
- обязательны schema version, миграции, резервные копии и атомарное сохранение.

Поддержать импорт/экспорт открытых форматов, например glTF/GLB, как interoperability layer. Это не делает сторонний движок частью ASHEN.

## 6. Редактор и мобильный UX

Редактор должен работать в портретной и альбомной ориентации; основной профессиональный viewport — альбомный.

Панели:
- Viewport: orbit, pan, dolly/zoom, focus selected;
- Hierarchy: дерево сцены и поиск;
- Inspector: трансформации, компоненты и параметры;
- Asset Browser: модели, материалы, текстуры, анимации и аудио;
- Timeline/Sequencer: ключи, дорожки и шоты;
- ASHI Chat: диалог и история изменений;
- Context toolbar: операции над выделенным объектом.

Сенсорные жесты должны иметь настраиваемые альтернативы и не конфликтовать с выбором/трансформацией. Для точных операций нужны числовые поля, snapping, gizmo и undo/redo.

## 7. ASHI — гибридный интеллект и оператор проекта

ASHI — управляемый слой над функциями движка.

### Canonical command schema
Пользователь пишет на русском или английском; AI переводит запрос в независимую от языка структуру операции. Пример:

~~~json
{
  "operation": "scene.create_primitive",
  "target": {"scene_id": "uuid"},
  "parameters": {"primitive": "box", "name": "DoorFrame"},
  "constraints": {"units": "meters"},
  "requires_confirmation": false
}
~~~

Команды типизированы, валидируются, ограничены доступными операциями, журналируются и обратимы через transaction/undo. Имена команд и полей — стабильные технические идентификаторы.

### Локальные обязанности
Чтение структуры проекта и контекста выделения; поиск объектов; изменение трансформаций и параметров; создание примитивов и параметрических объектов; применение локальных material presets; команды timeline/camera; простые процедурные операции; валидация, история и undo.

### Облачные обязанности
Генерация сложной геометрии из текста/изображений; генерация и улучшение текстур; интерпретация сложных референсов; подготовка вариантов модели. Сбой сети не блокирует ручное редактирование, открытие проекта или локальные операции.

### Безопасность действий
Крупные и разрушающие изменения требуют плана/подтверждения; удаление ресурсов и массовые изменения — явного подтверждения; изменения применяются транзакционно; пользователь может отменить действие; импортируемые данные считаются недоверенными; секреты не хранятся в репозитории и не попадают в логи.

## 8. ASHI Image-to-3D

Пользователь отправляет изображение в чат и просит выделить объект, восстановить его как 3D-модель и поместить в сцену.

Pipeline:
1. Image intake через Android Photo Picker/SAF, проверка размера, формата и ориентации.
2. Vision analysis: определить целевой объект, границы, тип, видимые детали и посторонние элементы.
3. Segmentation: маска объекта, удаление фона и очистка краёв; исходное изображение хранится отдельно.
4. Reconstruction strategy:
   - параметрическое моделирование для категорий (дверь, окно, мебель, клавиатура);
   - single-image reconstruction/generative 3D для сложных объектов через облако;
   - multi-view reconstruction, если пользователь предоставил несколько ракурсов.
5. Geometry processing: mesh cleanup, normals, topology checks, оценка масштаба и pivot.
6. Material generation: базовый материал, текстуры и отдельные material slots.
7. Scene import: создание редактируемого asset и entity в активной сцене.
8. Review: вращение на 360°, zoom, выбор частей, изменение материалов/цветов и ручное исправление геометрии.
9. Provenance: хранить исходный референс, параметры генерации и пометки о предположительной геометрии.

По одной фотографии нельзя достоверно восстановить невидимые стороны и точные размеры. ASHI должна сообщать о неопределённости, предлагать дополнительные ракурсы/измерения и не заявлять точность там, где её нет.

Первая поддерживаемая категория для вертикального прототипа: дверь или клавиатура. Выбрать одну категорию и довести pipeline до проверяемого результата до расширения на произвольные объекты.

## 9. Cinematic System

### Timeline data model
Секвенция имеет timebase и длительность; дорожки типизированы (camera, transform, animation, light, VFX, audio, event); ключи хранят время, значение и interpolation/easing; клипы ссылаются на reusable animation assets; маркеры запускают gameplay/editor events; deterministic evaluation позволяет воспроизводить кадр по заданному времени.

### Camera system
Perspective и orthographic камеры; orbit/fly/rail/dolly/crane rigs; path spline с look-at target; focal length/FOV, focus distance и aperture; camera cut и blend. Editor camera не изменяет runtime camera без явной команды.

### Render-to-video
Realtime preview отдельно от offline export; рендер кадров в заданном разрешении и frame rate; фиксированное cinematic time evaluation; аудио-микс и синхронизация; кодирование через Android MediaCodec там, где поддерживается; экспорт 9:16, 16:9, 1:1 и custom; возобновление экспорта после сбоя и лимиты временного диска.

## 10. Производительность и батарея

Целевые профили:
- Battery: 30 FPS;
- Balanced: 60 FPS;
- Smooth: 90 FPS;
- Ultra: 120 FPS.

120 FPS означает бюджет примерно 8,33 мс на кадр и достижим только на поддерживаемом устройстве при ограниченной сложности сцены. Нельзя обещать 120 FPS на любом телефоне.

Обязательны GPU instancing, batching, frustum/occlusion culling, LOD, mipmaps, texture compression по возможностям GPU, dynamic resolution, quality scaling, shader/pipeline cache, resource streaming, контроль overdraw/bandwidth и thermal-aware adaptation.

Успех оценивается не только пиковым FPS, но и длительным thermal soak test (20–30 минут на целевых устройствах), frame pacing, памятью, температурой и энергопотреблением.

## 11. Совместимость устройств

Поддержка среднего класса и флагманов:
- средний класс: облегчённый render profile, ограничение динамических источников света/частиц, меньшие текстуры и LOD;
- флагманы: повышенные разрешения, более качественные тени, дополнительные эффекты и более сложные сцены.

На первом этапе определить минимальные требования по Vulkan feature set, памяти и GPU capabilities. При запуске движок строит capability profile и выбирает безопасные настройки.

## 12. Локализация RU/EN

- Русский — язык по умолчанию для первого UX; английский доступен в настройках.
- Все строки интерфейса хранятся в ресурсах локализации, без хардкода.
- Имена операций, компонентов, полей, assets и serialized keys — стабильные технические идентификаторы.
- ASHI принимает русский, английский и смешанные запросы.
- Оба языка преобразуются в один canonical command schema.
- Ответы ASHI по умолчанию используют выбранный язык интерфейса, если пользователь не попросил иначе.
- Локализуются ошибки, подсказки, onboarding и документация внутри редактора.
- Тесты проверяют, что смена языка не меняет идентичность ресурсов и не ломает проект.

## 13. Экспорт и лицензирование

ASHEN не встраивает сторонний игровой движок. Все зависимости фиксируются в SBOM/реестре лицензий. Перед добавлением каждой библиотеки проверяются лицензия, attribution, патенты/ограничения и возможность коммерческого распространения.

Игровой runtime и экспортированные игры не требуют платной лицензии ASHEN на каждую копию, если будущая коммерческая модель явно не изменится. Права на AI-сгенерированные ресурсы, сторонние модели и пользовательские референсы проверяются отдельно: движок не может автоматически гарантировать авторские права на входные материалы.

## 14. Тестирование

Обязательны:
- unit tests для математики, сериализации, ECS, timeline и команд;
- renderer validation scenes;
- Android instrumentation tests для lifecycle, разрешений и файлов;
- asset import regression tests;
- project save/load и migration tests;
- AI command validation на RU/EN;
- image-to-3D evaluation set с ручной оценкой;
- cinematic determinism tests;
- thermal/performance tests на реальных устройствах обоих классов;
- crash recovery и autosave tests.

Критерии готовности нельзя определять только скриншотами: каждая подсистема должна иметь воспроизводимый тест и измеримый результат.

## 15. Вертикальные прототипы

### A — Engine Foundation
Android host запускает native C++ engine; Vulkan instance/device/swapchain; очистка экрана, треугольник, затем mesh; frame pacing и lifecycle; лог GPU capabilities.

### B — Editable 3D Object
Viewport, orbit/pan/zoom, примитивы, отдельные сущности, transform gizmo, базовый PBR материал, save/load сцены.

### C — Image-to-3D
Импорт фотографии; сегментация и очистка фона; одна первая категория (дверь или клавиатура); параметрическая реконструкция; серый clay preview; вращение/zoom; редактирование отдельных частей; импорт в сцену; маркировка предположительной геометрии.

### D — Cinematic Slice
Одна сцена, две камеры, timeline с keyframes, camera path, свет, простой particle effect, аудио-маркер и экспорт короткого видео.

### E — ASHI Control
Чат RU/EN; контекст активной сцены и выделенного объекта; canonical command schema; команды создания/изменения примитивов, материалов, камер и timeline; undo/redo и журнал.

### F — First Genre Template
Маленький idle/tycoon prototype: помещение, оборудование, интерактивный объект, экономика, улучшения и прогресс; сборка автономного Android runtime.

## 16. Не входит в первый релиз

Полный аналог Blender sculpting/UV suite; фотореалистичный path tracing на телефоне; все жанры; мультиплеер и сетевой редактор; marketplace; полностью локальная генерация произвольных 3D-моделей; обещание стабильных 120 FPS для всех сцен и устройств.

## 17. Главный критерий успеха

Пользователь открывает пустой проект, просит ASHI создать объект или сцену, получает редактируемый 3D-результат, вручную меняет его, ставит камеру и анимацию, экспортирует короткий cinematic и превращает ту же сцену в интерактивный игровой прототип.

ASHEN успешен не количеством функций, а надёжностью, скоростью и понятностью этой полной цепочки для человека без опыта профессионального 3D-производства.
