# **ASHEN ENGINE — окончательная техническая архитектура**



Архитектурное решение v1.0

Android-first

Собственная технология



Мы фиксируем два принципиальных решения:

- **Устройства:** и современные флагманы, и средний класс Android.
- **ASHI:** гибридная система — локальное управление проектом и облачная генерация сложного контента.

Я предлагаю строить ASHEN ENGINE как самостоятельный мобильный игровой движок, а не как редактор, работающий поверх чужого движка.

Но сразу зафиксируем важную инженерную границу: мы создаём собственный движок, рендерер, редактор, систему ресурсов, runtime и игровые инструменты. При этом используем стандартные интерфейсы Android, Vulkan, C++ и компиляторы. Это не компромисс в самостоятельности — это правильный способ создать собственную технологию, не переписывая операционную систему.

**Главная цель:** пользователь должен иметь возможность создать качественную 3D-игру определённых жанров за несколько дней, управляя сложными операциями через ASHI, но сохраняя полный ручной контроль над результатом.

# **1. Философия движка**

Я предлагаю три архитектурных принципа.

# **1. AI-native**

ASHI изначально встроена в архитектуру. Каждый инструмент редактора доступен через контролируемый интерфейс команд.

# **2. Mobile-first**

Движок проектируется под ограничения мобильных GPU, оперативной памяти, температуры и энергопотребления.

# **3. Genre-focused**

Вместо универсального движка со всеми возможными функциями сначала создаём высококачественную платформу для Idle, Tycoon и Simulator.

При этом нельзя смешивать два понятия:

- **ASHEN ENGINE** — технология, которая исполняет игры.
- **ASHEN STUDIO** — редактор, в котором создаются игры.

ASHI работает внутри Studio, а готовые игры используют независимый Engine Runtime.

Это позволит создавать игры без необходимости включать в них весь редактор и AI.

# **2. Полная архитектура**

# **ASHEN STUDIO**

Мобильная среда разработки

**ASHI AI**

Команды, генерация, понимание проекта

**EDITOR**

Viewport, Inspector, Timeline, Assets

**ASHEN ENGINE CORE**

Сцены · ECS · Ресурсы · События · Сериализация

**RENDERER**

Vulkan, материалы, свет

**WORLD SYSTEM**

Объекты, геометрия, камеры

**SIMULATION**

Физика, анимация, частицы

**GAME SYSTEMS**

Экономика, логика, UI

### **ASHEN RUNTIME**

Самостоятельное исполнение готовых игр на Android

Это логическая архитектура. Реальные модули будут разделены ещё глубже.

## **2.1. Engine Core — ядро**

Пишем на C++20, с возможностью перейти на более новые стандарты после проверки совместимости компиляторов Android NDK.

Основные компоненты:

| Модуль        | Назначение                      |
| ------------- | ------------------------------- |
| Application   | Жизненный цикл приложения       |
| Memory        | Аллокаторы, пулы памяти         |
| ECS           | Entity Component System         |
| Scene         | Сцены и иерархии                |
| Events        | Система событий                 |
| Jobs          | Многопоточное выполнение        |
| Resources     | Загрузка и управление ресурсами |
| Serialization | Сохранение проектов             |
| Profiler      | Измерение производительности    |
| Platform      | Android-специфичная логика      |

ECS станет основой игровых объектов.

Например, клавиша клавиатуры не будет одним огромным объектом с тысячами параметров. Она будет сущностью с компонентами:

- Transform;
- MeshRenderer;
- Material;
- Collider;
- Animation;
- Interaction.

Это позволит ASHI изменять отдельные свойства, не перестраивая всю сцену.

## **2.2. Renderer — собственная графическая система**

Критически важный модуль

Здесь я предлагаю не начинать с попытки реализовать весь современный кинематографический рендеринг.

Будем создавать собственный гибридный рендерер:

- Forward+ как основной путь для мобильной графики.
- PBR-материалы.
- Metallic/Roughness workflow.
- HDR.
- Tone Mapping.
- Bloom.
- SSAO с адаптивным качеством.
- Shadow Mapping.
- GPU Instancing.
- Skeletal Animation.
- Particle Rendering.
- Screen Space Reflections — позднее, если оправдано.
- Запечённое освещение для статических сцен.

Почему Forward+?

Для наших первых жанров обычно важны небольшие или средние пространства, большое количество повторяющихся объектов, красивые материалы и эффекты. Forward+ позволит контролировать количество источников света и стоимость рендеринга.

Позднее можно добавить отдельный deferred rendering path для устройств, где он действительно выгоден.

## **2.3. Geometry System — геометрия и модели**

Здесь будем создавать:

- Mesh Management.
- Procedural Mesh Generation.
- Mesh Editing.
- Vertex/Index Buffers.
- Normal/Tangent Generation.
- Mesh Simplification.
- LOD Generation.
- Instanced Geometry.
- Model Import/Export.

Особенно важна процедурная геометрия.

Например, команда ASHI «создай клавиатуру на 87 клавиш» должна запускать собственный генератор, который строит корпус, раскладку, кейкапы и переключатели из параметров.

Не нужно генерировать 87 независимых моделей вручную.

## **2.4. Materials System**

Создадим собственный материал-граф.

[Substance Designer10.1.0の新機能 – Born Digital サポート](https://images.openai.com/static-rsc-4/RlVUFwRuSg8KVb_dgSqYUBjXmlrrgR4NaFzsuT1k0i2TQ34-i4OMBKW3LzsCoqN2VYouvBTK-cjXrqZPEMvGN24ZqVdy9FmaD9zbVXv58cDHUj7MYseK1AzO0QkGpSWLxG9yU50NbMqu5t2TpJ0Q_hMuz9gPOYhX9aT6458Q6Aw?purpose=inline)

[support.borndigital.co.jp](https://support.borndigital.co.jp/hc/ja/articles/900000543863-Substance-Designer10-1-0%E3%81%AE%E6%96%B0%E6%A9%9F%E8%83%BD?utm_source=chatgpt.com)

Пользователь сможет управлять:

- Base Color;
- Metallic;
- Roughness;
- Normal;
- Emission;
- Opacity;
- Clearcoat;
- Texture Mapping.

Позднее добавим Node Editor, чтобы пользователь мог создавать собственные материалы без написания шейдеров.

ASHI сможет создавать материал по описанию, например: «матовый чёрный алюминий с мелкими царапинами».

## **2.5. Particle System**

Для искр, огня, дыма, пыли, магических эффектов и визуальных реакций.

В архитектуре сразу предусмотрим:

- GPU Particles.
- CPU Particles для небольших систем и сложного поведения.
- Particle Emitters.
- Curves.
- Forces.
- Collision.
- Trails.
- Sprite Sheets.
- Procedural Particle Effects.

Главное — система частиц должна быть параметрической и доступной ASHI.

## **2.6. Simulation System**

Для первых игр нам потребуются:

- Collision Detection.
- Rigid Bodies.
- Triggers.
- Constraints.
- Simple Character Controllers.
- Animation State Machines.
- Skeletal Animation.
- Timeline Animation.

Физику не нужно сразу превращать в полноценный аналог физики AAA-движков. Начнём с тех взаимодействий, которые действительно нужны для наших жанров.

# **3. Специализация: ASHEN GENRE SYSTEM**

Это будет одно из главных конкурентных преимуществ.

Вместо того чтобы каждый раз создавать игровую механику с нуля, движок будет предоставлять готовые системы.

[Deadline Works - Official Game Website by Rivetforge](https://images.openai.com/static-rsc-4/21qv4X83eUMxKm1AMe01J4ErmaFdcGoG6QRq2PTRaREvQ84Fc1gvX0xEVISdPqxDquWwsMAcS339Nmi5TUYSsQ9R7nZPqOKHc4O2FSbkewQf2GXLmKC672L6tEO5tYJ8RX7DMdHy1w-5hAK5xl2N2gukptPw0uRVBkCV46SHJXM?purpose=inline)

**IDLE FRAMEWORK**

Производство, таймеры, доход, улучшения, прогресс, офлайн-награды.

[Save 85% on Shop Tycoon: Prepare your wallet on Steam](https://images.openai.com/static-rsc-4/gchKT3pHhSEGTofARemfF6NThzQJqzWnBhWdBBAPi4RkLsFIe3RBnbYLbAxmEwQmUVMofS99X7mbwyaRjqq7rfKno1cFQkE-XXVVdKdjwjb9Hd6rZfSI8aeyZsAy4e62J7tbHH0MoJovR8evA9o_niykI2X7EqKDvEmuxU-Soh0?purpose=inline)

**TYCOON FRAMEWORK**

Магазины, помещения, персонал, товары, экономика, цепочки производства.

[Gearhead Karting Simulator - Mechanic & Racing for Nintendo Switch - Nintendo Official Site](https://images.openai.com/static-rsc-4/rOkXXL2FAFx088zRA0nOF6Vfa-Ql_JzziaBk38Od7soqXfKHDG_UpNJDkFHg9LQ3tH0FlUOmMSlqSfAxObhDsGJjVXdZUmu0GUzv1PIyhueAROfdJknYnefv0FGZ_AQFNLt-xSnOVZWbkcd1hivA0D4rsh8i-6KpGMN4V-lTTmI?purpose=inline)

**SIMULATOR FRAMEWORK**

Интерактивные объекты, оборудование, инструменты, действия, состояния предметов.

Важное решение: эти Framework будут не отдельными движками, а наборами систем и компонентов, использующих одно ядро.

Например, система производства сможет использоваться в фабрике, ресторане, мастерской или ферме.

Так мы будем создавать универсальные игровые механики внутри ограниченной специализации.

# **4. ASHI — архитектура искусственного интеллекта**

Это второй фундаментальный компонент.

Я предлагаю сделать ASHI не одним AI-модулем, а несколькими независимыми подсистемами.

**ASHI ORCHESTRATOR**

Понимает запрос и планирует выполнение

**LOCAL AGENT**

Редактирование и управление

**3D GENERATOR**

Модели и геометрия

**SCENE AGENT**

Сцены и композиция

**GAME AGENT**

Игровые системы

**ENGINE COMMAND API**

Проверяемые команды движка

### **Локальная ASHI**

Без облака должны работать:

- Создание примитивов.
- Перемещение и вращение.
- Масштабирование.
- Изменение цветов.
- Назначение материалов из локальной библиотеки.
- Дублирование объектов.
- Создание простых анимаций.
- Управление сценой.
- Изменение игровых параметров.
- Undo/Redo.

Для понимания команд может использоваться локальная модель, но для первой версии это необязательно: простой парсер команд и структурированные запросы уже позволят работать.

### **Облачная ASHI**

Более сложные задачи:

- Генерация детализированной геометрии.
- Создание текстур.
- Генерация вариантов моделей.
- Создание сложных материалов.
- Генерация анимаций.
- Построение игровых механик по описанию.
- Оптимизация существующей сцены.

Результаты облачной генерации должны приходить в стандартизированном виде: ресурсы, параметры, описание изменений и совместимые данные проекта.

**Обязательное правило:** облачная модель никогда не должна иметь прямого доступа к произвольному выполнению кода на устройстве. Все изменения проходят через Engine Command API, валидацию и транзакции проекта.

### **Как ASHI будет создавать игру**

Пользователь говорит:

«Создай idle-игру про мастерскую механических клавиатур».

ASHI формирует план:

1. Создать основную сцену мастерской.
2. Создать стартовое оборудование.
3. Добавить систему производства.
4. Создать модель клавиатуры.
5. Добавить систему улучшений.
6. Настроить экономику.
7. Создать интерфейс.
8. Добавить анимации.
9. Запустить тестовую игру.
10. Проверить ошибки.

Пользователь видит процесс и может остановить или изменить любое действие.

# **5. Мобильный редактор ASHEN STUDIO**

Здесь нельзя просто копировать Blender с маленькими кнопками.

Мы должны проектировать интерфейс специально под сенсорное управление.

[Sculpting 3D Modelling App UI Design by Muntasir Billah 🖌 on Dribbble](https://images.openai.com/static-rsc-4/KjdTU1HVZLXeBNpkQ0B-c_jg-SPSMbrRr1o_OM0dt5ZvsOA_IRJHdi8fEqZdfSo1tayaTrMPsvOov1TlDa8ee74cxX0LZztyl7jCEQ_86g5XoFL94ha5Wi3ed4gGYVasD-Adu7mohmg7QOVlx9cniqqcPtCXshOH8X8QFtitcJQ?purpose=inline)

[Valence 3D - Unleash your creativity in 3D anywhere & anytime.](https://images.openai.com/static-rsc-4/EAlJZ1Ir9YblVlnrH97M8sabJjx4KZXuPtUOxH55-gS59Iyr8JtFDBj6RpajD8nRXIDMI2R30kMtI3Lcfmf2rOld_BKvbqbpv-hzsJ3eTFcvC9FGt2yqtJYCl3zdOLWo7SeHBPOz7lWFp5vdpQjrU6Ic7wXRuNwoLQ0cPomWzyo?purpose=inline)

[3D Modeling Creation - Model3D Studio - Motiff AI](https://images.openai.com/static-rsc-4/h-GJWNYYARo87FaTpjKtK9O4CD0GcRI2x9gkBPpzf3QfC9EcXF94dGaeCKVWVlmD73GEiar4g8LuMBeth6yM7PWbI0_7G4_AhVSyNjzd_jGTXh568V7iLF2-Wuh5mYZdp0zJgVUGDysDRMoHOMIxLCI6UyPDkLVbitDBXJL8Od4?purpose=inline)

16

Предлагаю пять рабочих пространств:

| Пространство | Назначение                      |
| ------------ | ------------------------------- |
| Scene        | Создание и редактирование сцены |
| Model        | Геометрия и моделирование       |
| Material     | Материалы и текстуры            |
| Animation    | Timeline и анимация             |
| Game         | Игровая логика и тестирование   |

В каждом пространстве ASHI будет доступна через одну постоянную кнопку.

Также обязательно нужны:

- История действий.
- Сохранение версий.
- Быстрое переключение между сценами.
- Плавающие панели.
- Контекстное меню объекта.
- Многоуровневый Undo/Redo.
- Режим тестирования без выхода из редактора.

Для мобильной версии я бы сделал viewport главным элементом интерфейса. Остальные панели появляются по необходимости.

# **6. Формат проектов и совместимость**

Создадим собственный формат:

**MyFirstGame.ashen**

```plaintext
MyFirstGame.ashen/
├── project.ashen
├── scenes/
├── models/
├── materials/
├── textures/
├── animations/
├── particles/
├── scripts/
├── audio/
├── ui/
├── configs/
└── builds/
```

Формат должен поддерживать:

- Версионирование.
- Сжатие ресурсов.
- Ссылки между объектами.
- Инкрементальное сохранение.
- Проверку целостности.
- Миграцию старых проектов.
- Резервные копии.

Я бы не делал проект одним большим бинарным файлом. Структурированное хранилище значительно проще для отладки и для работы ASHI.

# **7. Графическая производительность: два класса устройств**

Это будет не просто переключение качества. Нам нужна система адаптивного рендеринга.

**ASHEN ADAPTIVE QUALITY**

**Mid-range**

# **60**

FPS — базовая цель

Умеренное разрешение, ограниченные эффекты, экономия энергии.

**Flagship**

# **120**

FPS — целевая опция

Высокое разрешение, расширенные эффекты и более сложные сцены.

Это целевые режимы проектирования, не обещанные результаты измерений.

Будем измерять:

- CPU frame time.
- GPU frame time.
- Memory bandwidth.
- Draw calls.
- Количество объектов.
- Время загрузки ресурсов.
- Температуру.
- Потребление энергии.
- Частоту пропущенных кадров.

Для этого предусмотрим собственный Profiler и систему адаптации качества.

Важно: 120 FPS не должны быть постоянной целью для любого сценария. В редакторе статичная сцена не должна постоянно перерисовываться без необходимости. В игре частота будет определяться режимом и возможностями устройства.

# **8. Полный план реализации**

Я предлагаю идти по контрольным точкам, а не по календарю, обещая невозможные сроки.

1. **Фаза 0 — Архитектурный фундамент**

   Сначала
   - Структура репозитория.
   - C++20 и Android NDK.
   - Сборочная система CMake.
   - Android Native Activity / JNI bridge.
   - Окно и поверхность Vulkan.
   - CI для сборки APK.
   - Система логирования.

   Результат: приложение запускается на Android и создаёт графическую поверхность.
2. **Фаза 1 — Vulkan Renderer**
   - Swapchain.
   - Command Buffers.
   - Descriptor Sets.
   - Vertex/Index Buffers.
   - Depth Buffer.
   - Камера.
   - PBR.
   - Освещение.
   - Тени.
   - Постобработка.

   Результат: полноценная интерактивная 3D-сцена.
3. **Фаза 2 — Scene & Geometry**
   - ECS.
   - Scene Graph.
   - Меши.
   - Материалы.
   - Объекты.
   - Иерархия.
   - Сохранение и загрузка.

   Результат: редактируемая сцена с несколькими независимыми объектами.
4. **Фаза 3 — ASHEN STUDIO**
   - 3D viewport.
   - Выбор объектов.
   - Transform gizmos.
   - Inspector.
   - Hierarchy.
   - Asset Browser.
   - Undo/Redo.

   Результат: рабочий мобильный редактор.
5. **Фаза 4 — ASHI Integration**
   - Command API.
   - Планировщик действий.
   - Локальные команды.
   - История изменений.
   - Облачная генерация ресурсов.
   - Валидация результатов.

   Результат: ASHI действительно управляет сценой.
6. **Фаза 5 — Advanced 3D**
   - Частицы.
   - Анимация.
   - Скелеты.
   - Импорт моделей.
   - Текстуры.
   - Материалы.
   - Процедурная геометрия.

   Результат: клавиатура из нашего примера с детализированными компонентами, анимацией и эффектами.
7. **Фаза 6 — Game Frameworks**
   - Idle.
   - Tycoon.
   - Simulator.
   - Экономика.
   - Производство.
   - Прогрессия.
   - Игровой интерфейс.

   Результат: первая полноценная игра.
8. **Фаза 7 — Runtime & Export**
   - Независимая сборка игры.
   - Упаковка ресурсов.
   - Оптимизация.
   - Проверка производительности.
   - Экспорт APK.
   - Подписание сборки.

   Результат: созданную игру можно установить отдельно от ASHEN STUDIO.

## **9. Предлагаемая структура GitHub**

Я бы начал с одного монорепозитория, чтобы не усложнять разработку и CI.

```plaintext
ASHEN-ENGINE/
│
├── engine/
│   ├── core/
│   ├── platform/
│   ├── renderer/
│   ├── scene/
│   ├── geometry/
│   ├── materials/
│   ├── animation/
│   ├── particles/
│   ├── physics/
│   ├── audio/
│   ├── resources/
│   └── runtime/
│
├── studio/
│   ├── android/
│   ├── viewport/
│   ├── hierarchy/
│   ├── inspector/
│   ├── assets/
│   └── timeline/
│
├── ashi/
│   ├── orchestrator/
│   ├── command_api/
│   ├── local_agent/
│   ├── cloud_agent/
│   └── generation/
│
├── frameworks/
│   ├── idle/
│   ├── tycoon/
│   └── simulator/
│
├── assets/
├── examples/
├── tests/
├── tools/
├── third_party/
├── docs/
├── CMakeLists.txt
└── README.md
```

У каждой подсистемы должны быть чёткие интерфейсы и тесты. Нельзя допустить, чтобы AI, редактор и рендерер напрямую зависели от внутренних деталей друг друга.

# **10. Критерии готовности первой версии**

Чтобы не получилось, что мы создали красивую оболочку, но не настоящий движок, установим проверяемые критерии.

| Проверка       | Условие                                                |
| -------------- | ------------------------------------------------------ |
| 3D Renderer    | Стабильная отрисовка на целевых устройствах            |
| Camera         | Свободное вращение и масштабирование                   |
| Object Editing | Отдельное редактирование компонентов                   |
| Materials      | PBR и редактирование свойств                           |
| Particles      | Работающие GPU-эффекты                                 |
| Animation      | Управляемая анимация объектов                          |
| ASHI           | Изменяет реальную сцену через API                      |
| Save/Load      | Проект восстанавливается после перезапуска             |
| Runtime        | Игра запускается отдельно от редактора                 |
| Performance    | Профилированные режимы для среднего класса и флагманов |

Для производительности предлагаю первоначальные цели: 60 FPS на согласованном среднем устройстве и 120 FPS на согласованном флагмане в тестовой сцене с фиксированной нагрузкой. После первых измерений будем корректировать количество объектов, эффектов и качество рендеринга.

# **11. Самое важное: что мы делаем первым**

Я не рекомендую сразу создавать все перечисленные модули. Правильнее получить минимальный работающий вертикальный срез.

# **Milestone 001**

Первый технический результат

[ASUS Republic of Gamers Announces Cutting-Edge Peripherals at CES 2023 For Those Who Dare: Maxed Out Virtual Event | ASUS Pressroom - Official Global News & Updates](https://images.openai.com/static-rsc-4/EJw7zsKfjYWL2t2coWJIZFQ3QjU8fsh0290dacWsIXSl0uvmfwMnnWpBmZesTY0kSyaeyMmwOQY0L80zma8PJErTj_2LwkI4r8I2WVFUABxwgCoo3wW--M3zJsgMhQIZd3firpUurk20lFGRLhaaidBXMjRaAmaT7vqTHWY3SPk?purpose=inline)

[press.asus.com](https://press.asus.com/news/press-releases/3348/?utm_source=chatgpt.com)

**ASHEN KEYBOARD LAB**

Первая демонстрационная сцена нашего собственного движка.

- Запуск Vulkan на Android.
- Отрисовка 3D-объекта.
- Управление камерой.
- Создание ECS-сущностей.
- Генерация клавиатуры из компонентов.
- Выбор отдельной клавиши.
- Изменение её цвета.
- Добавление эффекта искр.
- Сохранение сцены.
- Первая команда ASHI.

Если это работает на двух классах устройств, мы уже имеем настоящий собственный фундамент, а не просто дизайн-концепт.

# **12. Технические решения, которые нужно зафиксировать окончательно**

Я предлагаю принять следующие решения:

| Область                 | Решение                       |
| ----------------------- | ----------------------------- |
| Язык ядра               | C++20                         |
| Графический API         | Vulkan                        |
| Платформа первой версии | Android                       |
| Рендеринг               | Собственный Forward+ Renderer |
| Архитектура             | ECS + Scene Graph             |
| AI                      | Гибридная ASHI                |
| Редактор                | Собственный ASHEN STUDIO      |
| Runtime                 | Независимый ASHEN Runtime     |
| Жанры                   | Idle, Tycoon, Simulator       |
| Частота                 | Adaptive 30/60/90/120         |
| Проекты                 | Собственный формат `.ashen`   |
| Сборка                  | CMake + Android NDK           |

Есть ещё два принципиальных момента, которые я бы не стал откладывать:

1. **Безопасность генерации.** Любой AI-сгенерированный скрипт или ресурс проходит проверку, а проект имеет возможность отката.
2. **Лицензионная независимость.** Ведём Software Bill of Materials, проверяем лицензии всех библиотек, шрифтов, текстур, моделей и обучающих ресурсов. Собственный код не освобождает от лицензий сторонних материалов.

Для актуальных технических решений по Android будем опираться на официальную документацию [Android Vulkan](https://developer.android.com/games/develop/vulkan/native-engine-support?utm_source=chatgpt.com) и [Android Dynamic Performance Framework](https://developer.android.com/games/optimize/adpf?utm_source=chatgpt.com).

## **Мой окончательный вывод**

Я считаю, что архитектура должна строиться вокруг одной главной идеи:

**ASHEN ENGINE — движок, в котором человек описывает желаемую игру, а ASHI превращает описание в настоящую редактируемую игровую систему.**

Графика, производительность, удобство и AI здесь не отдельные дополнения. Они должны проектироваться совместно.

Но я хочу предостеречь от одной ошибки: не нужно пытаться сразу сделать «Blender + Unreal + AI». Сначала мы должны доказать, что можем создать собственный рендерер, редактируемую 3D-сцену и управлять ею через ASHI. Это будет наш первый настоящий технологический прорыв.

**Следующий практический шаг — подготовить техническое задание и спецификацию Milestone 001, затем создать чистый репозиторий ASHEN ENGINE и начать с Vulkan Core.** К существующему проекту AshenReach3D ничего подключать или переносить без отдельного решения не будем.Теперь фиксируем архитектуру как базовую спецификацию проекта. Я немного уточню предыдущий план: нам нужна не просто коллекция модулей, а система, в которой графика, редактор, генерация контента и игровые шаблоны изначально рассчитаны на совместную работу.

# **ASHEN ENGINE — Technical Architecture v1.0**

# **ASHEN**

**Independent Mobile Game Creation Platform**

# **120**

FPS — целевой режим для совместимых флагманов

# **60**

FPS — целевой режим среднего класса

Производительность — проектные цели для определённых тестовых сцен и устройств, а не гарантии для любого телефона.

## **1. Окончательно утверждаем технологический фундамент**

| Область              | Выбранная технология                                  |
| -------------------- | ----------------------------------------------------- |
| Ядро движка          | C++20                                                 |
| Android-интеграция   | Kotlin + JNI                                          |
| Графика              | Vulkan                                                |
| Сборка               | CMake + Android NDK                                   |
| Шейдеры              | GLSL → SPIR-V                                         |
| Архитектура объектов | ECS + Scene Graph                                     |
| Интерфейс            | Jetpack Compose + собственные редакторские компоненты |
| AI                   | ASHI Hybrid                                           |
| Формат проекта       | ASHEN Project                                         |
| Игровая среда        | Собственный Runtime                                   |

Vulkan — правильный фундамент для этой задачи: Android официально рассматривает его как основной низкоуровневый графический API для современных игр и собственных движков. При этом поддержку устройств и возможностей Vulkan нужно проверять во время запуска, а не предполагать, что все Android GPU одинаковы.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://developer.android.com\&sz=32)

Android Developers+1



CMake и NDK позволят собирать наше C++-ядро в составе Android-приложения.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://developer.android.com\&sz=32)

Android Developers+1



**Что мы не используем:** Unity, Unreal, Godot и другие готовые игровые движки. Не используем их runtime, редакторы или системы рендеринга.

Стандартные системные API и графические интерфейсы использовать будем. Они не являются чужими игровыми движками.

# **2. Главная архитектура: шесть самостоятельных подсистем**

### **ASHEN STUDIO**

Редактор проектов и игр

**ASHI**

Интеллект и команды

**CREATION TOOLS**

Моделирование и анимация

**ENGINE CORE**

Сцены и объекты

**RENDERER**

Графика и освещение

**SIMULATION**

Физика и анимация

**GENRE SYSTEM**

Игровые механики

### **ASHEN RUNTIME**

Самостоятельное исполнение готовых игр

У каждой подсистемы будут собственные интерфейсы, тесты и ответственность.

### **A. ENGINE CORE**

Собственное ядро:

- Memory Manager.
- Entity Component System.
- Scene Graph.
- Transform System.
- Event Bus.
- Job System.
- Resource Manager.
- Serialization.
- Project Versioning.
- Profiler.

Особенно важна Job System: загрузка моделей, обработка ресурсов, вычисления и подготовка данных сцены не должны блокировать главный поток.

### **B. RENDERER**

Собственный графический конвейер:

1. Vulkan Device и Swapchain.
2. Render Graph.
3. Resource Binding.
4. Geometry Submission.
5. Forward+ Lighting.
6. Shadow Rendering.
7. PBR Materials.
8. Post Processing.
9. Particle Rendering.
10. Frame Presentation.

Я предлагаю сделать Render Graph центральным механизмом управления графическими проходами. Он будет определять зависимости ресурсов, порядок выполнения и необходимые синхронизации.

Для мобильных GPU особенно важно минимизировать обращения к внешней памяти, лишние проходы и ненужное сохранение промежуточных кадров. Это подтверждают рекомендации Vulkan по tile-based rendering.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://docs.vulkan.org\&sz=32)

docs.vulkan.org+1



### **C. CREATION TOOLS**

Это будет наш собственный аналог основных инструментов 3D-редактора:

- Object Editor.
- Mesh Editor.
- Procedural Modeling.
- Sculpting.
- Material Editor.
- Texture Tools.
- UV Editor.
- Animation Timeline.
- Particle Editor.
- Scene Composer.

Не всё появится в первом релизе. Но архитектура должна позволять добавлять эти инструменты, не переписывая ядро.

### **D. SIMULATION**

Собственные системы:

- Collision.
- Rigid Body.
- Triggers.
- Constraints.
- Animation State Machine.
- Particle Physics.
- Object Interaction.

Физику начнём с ограниченного набора задач, необходимых для наших игровых жанров. Не будем пытаться сразу реализовать универсальную физическую систему для любого типа игр.

### **E. GENRE SYSTEM**

Общая библиотека механик:

- Экономика.
- Производство.
- Улучшения.
- Персонал.
- Таймеры.
- Офлайн-прогресс.
- Инвентарь.
- Магазины.
- Управление объектами.
- Системы достижений.

### **F. ASHI**

Встроенная AI-подсистема, подробно описанная ниже.

# **3. Собственная графика: что именно будем реализовывать**

[Keychron’s Lemokey L5 HE 8K gaming keyboard launches with Hall effect magnetic switches and CNC-machined aluminum build - Notebookcheck News](https://images.openai.com/static-rsc-4/_9Z2x8bhziH8h4-UV_fCKhWgStWcdDn2jHHzGP5jG8vrrp6U3zZNc2gCo6kxaYOlye0QzRrU14VT3pVHbIGyJY4gj9bhuIw249cjsZ1m0ENrucT-GAy-6c1n4_9-TIxBMS0wjS9Q0srw4ZYy7dTSnmF7oaZToY6g7u3dskRC1Zw?purpose=inline)

[Deadline Works - Official Game Website by Rivetforge](https://images.openai.com/static-rsc-4/21qv4X83eUMxKm1AMe01J4ErmaFdcGoG6QRq2PTRaREvQ84Fc1gvX0xEVISdPqxDquWwsMAcS339Nmi5TUYSsQ9R7nZPqOKHc4O2FSbkewQf2GXLmKC672L6tEO5tYJ8RX7DMdHy1w-5hAK5xl2N2gukptPw0uRVBkCV46SHJXM?purpose=inline)

[Car Mechanic Junkyard- Tycoon  APK Download for Android - Latest Version](https://images.openai.com/static-rsc-4/iq5Bsj7ZxsR_TZL0GRUOwRTkjB7KV2IymXIETL7keyvPYhzNNiaUXdjrb8tz6_Bo312pCMPCfDVrzNTm3-wlSTdto6NCFlyAu26D7jPQuLAcrLdKI9c5ApRT-EwqB1_M2fslYgIXImCOgIfYuIKOWZWqvz9Dc4JVk5ConveAppI?purpose=inline)

[Networks are Everywhere: Understanding Systems Thinking | by David Shapiro | Medium](https://images.openai.com/static-rsc-4/qdqNZ4a84xkPacomjTtZV3WCsVNQcHucAib13-ojh00BEIithPcZwLRYWRyjyZK11AslKtmsNNyLNiX6AwnbnMqb9WkOK3_ZKrYzV8Vxf6ZydIdjtyshUs6IJTA76uT905YnfIlzBDUOtP8SaPIINtEaOF6DdhguJSpuhoxxS-s?purpose=inline)

15

Наша графика должна быть не просто красивой, а оптимизированной для мобильных устройств.

## **Rendering Pipeline**

Предлагаю такую последовательность:

| Проход           | Назначение                           |
| ---------------- | ------------------------------------ |
| Depth Prepass    | Глубина и раннее отсечение           |
| Shadow Pass      | Карты теней                          |
| Main Pass        | Основная геометрия и материалы       |
| Lighting         | Источники света                      |
| Transparent Pass | Прозрачные объекты                   |
| Particles        | Эффекты частиц                       |
| Post Process     | Bloom, tone mapping и другие эффекты |
| UI Pass          | Интерфейс                            |

Это начальная схема. Реальный граф проходов будет зависеть от сцены и GPU.

## **Система материалов**

Создадим собственный PBR-стандарт:

- Base Color.
- Metallic.
- Roughness.
- Normal.
- Emission.
- Ambient Occlusion.
- Opacity.
- Clearcoat.

Каждый материал будет редактируемым, сохраняемым и доступным для ASHI.

## **Производительность**

Предусмотрим:

- GPU Instancing.
- LOD.
- Frustum Culling.
- Occlusion Culling.
- Texture Streaming.
- Mesh Compression.
- Shader Variants.
- Dynamic Resolution.
- Adaptive Quality.
- Render-on-Demand в редакторе.

Для управления частотой кадров интегрируем Android Frame Pacing. Он помогает синхронизировать рендеринг с экраном, избегать рывков и эффективнее управлять временем представления кадров.&#x20;

[image](https://www.google.com/s2/favicons?domain=https://developer.android.com\&sz=32)

Android Developers+1



Важно: редактор и игра должны иметь разные режимы энергопотребления. Когда сцена не меняется, редактор не должен непрерывно выполнять тяжёлый рендеринг.

# **4. ASHI: как именно будет устроено взаимодействие**

[3DNIX - SaaS AI 3D Builder (Dark Mode) by Zaim Maulana for Elux Space on Dribbble](https://images.openai.com/static-rsc-4/KXl4-QlvTFX6Xisw506kiPWZXWPvA2v47WUNM5j-YF5sSqNaIz15-m5rRHY9WYHQ7nYti_20IQu0EztG64kpIvgcZEFAzXU9u3W6zhvm6MUDpodvHzCju85361TCQeFvioRrgS77NB76VhH2V7EXr9dlzAuu0YdKka86k5wHbaA?purpose=inline)

[dribbble.com](https://dribbble.com/shots/24121081-3DNIX-SaaS-AI-3D-Builder-Dark-Mode?utm_source=chatgpt.com)

Я предлагаю построить ASHI вокруг трёх уровней.

**Первый — Intent Parser.**

Понимает запрос пользователя и превращает его в структурированное задание.

**Второй — Project Planner.**

Анализирует существующий проект, находит нужные объекты, определяет зависимости и формирует последовательность действий.

**Третий — Engine Command API.**

Выполняет только разрешённые операции через внутренние инструменты движка.

Например, ASHI получает запрос:

«Добавь на клавиатуру RGB-подсветку, создай эффект искр при нажатии и сделай клавиши слегка пружинящими».

Она формирует последовательность:

```plaintext
1. InspectScene
2. FindObject("Keyboard")
3. FindChildren("Keys")
4. CreateMaterial("RGB_Material")
5. AssignMaterial("Keys")
6. CreateParticleSystem("KeySparks")
7. CreateAnimation("KeyPress")
8. BindInteraction("KeyPress", "KeySparks")
9. ValidateScene
10. CommitTransaction
```

Это не произвольный скрипт, а набор проверяемых команд.

### **Локальная и облачная работа**

| Операция                   | Где выполняется |
| -------------------------- | --------------- |
| Выделение объектов         | Локально        |
| Изменение цвета            | Локально        |
| Перемещение и вращение     | Локально        |
| Создание примитивов        | Локально        |
| Простая анимация           | Локально        |
| Процедурная клавиатура     | Локально        |
| Сложная модель по описанию | Облако          |
| Детализированная текстура  | Облако          |
| Сложная генерация анимации | Облако          |
| Анализ большого проекта    | Гибридно        |

Важное уточнение: облачная генерация не должна быть обязательной для работы движка. Если интернет пропал, пользователь продолжает редактировать проект.

## **Система транзакций**

Любое изменение проекта будет иметь:

- описание операции;
- исходные значения;
- новые значения;
- проверку результата;
- возможность отмены;
- запись в историю.

Так ASHI не сможет незаметно испортить проект.

# **5. Как будем создавать 3D-модели**
Это отдельная большая технология.

Я предлагаю три способа генерации.

[AI 图片生成器 | Z-Image Turbo](https://images.openai.com/static-rsc-4/kr5u3XQyASxRj1CRSfXXQohym4jUDz9iIyOPZbOzaJkN0y59SLol687XnV9bTKZxXFX7o75E0av5-QcxDHkG0f-NWzt6tPPqWxT_gSrNuOyPntZxuDRgstprAuo8sxRLcJx3Pg_R6R63x0w0SoIHkSpx0RkuEp7haLicUVMnr5c?purpose=inline)

**Procedural Generation**

Создание моделей из параметров и конструктивных элементов. Лучший вариант для клавиатур, оборудования, мебели, помещений и повторяющихся объектов.

[3D sculpting: How to sculpt with style | Creative Bloq](https://images.openai.com/static-rsc-4/UsR-S7i_GV_x4k_slHUYNHpMmKUsYusmtpUTU8riY-vC-cDlW8MxiqiM0CuQshds8HAOi52C8lTQyIK2Zr12VZHX0ijISLa0-egeMuPe1G6rieMEDDqnD6vfrf_WEZvAAzokDLpqU3zWSqY0qcdRGLuDTlOmYZRJML6xXX30pfA?purpose=inline)

**AI Model Generation**

Облачная генерация сложных моделей, которые трудно построить процедурно.

[Haré retopología de tu modelo 3d y mapeo uv](https://images.openai.com/static-rsc-4/l3XzqrLM8_FWWkgneZmqhWx95M6xNPcAjk1GPavudiZQPI_CqunOpOsVc7Na3X9W-E05m7BugU5XzLbKjKFPDrjf7vA5ijfYmJgvsEUJwffR_jkDfWnlsqhUDUVJmSbrrwOllfiuPsjnuvD5jmYpZ-GhLN0Q4iAO4Ht7qSepXS4?purpose=inline)

**Mesh Processing**

Проверка геометрии, оптимизация сетки, нормали, UV, LOD и подготовка к игровому использованию.

Именно третий этап критически важен. Просто получить красивую модель недостаточно. Она должна быть пригодна для игры: иметь корректную геометрию, материалы, разумное количество полигонов и подходящие текстуры.

Для первой версии я бы сделал упор на процедурную генерацию. Она предсказуема, быстрее проверяется и идеально подходит для нашего демонстрационного проекта с клавиатурой.

# **6. ASHEN Genre Frameworks**

Я предлагаю зафиксировать первые три направления:

[DevBlog #49 | Foundry Fridays: Construction Industry | Paradox Interactive Forums](https://images.openai.com/static-rsc-4/0IKTqOYjH-bVVfG8W_ZEadCaLRaAXX3ztmZDt0eSnkph-Zaefq-eyIgNgKiAZqkCeeOZNZ8eW6bLmBec0lpsN87WRTw5R0TplK12NfHw06rkPvyFETCD6muy95StkTHtI0ygHkci_NdN1fTAsDwsXX-fMbnIHq9aMJSpSY0hLvI?purpose=inline)

**ASHEN IDLE**

Производственные циклы, улучшения, доход, прогресс и офлайн-механика.

[記事で絞り込み | PC版 Tiny Shop: make it cozy まとめページ](https://images.openai.com/static-rsc-4/LzyR-dsiLvwrN-RD1VOLE4wiJ529PjxJpMz3iTpN58N4y7fnlPkm-HTdNNe3UREUZePWmL3d7BJhQdvmA1BgoZvk1CvlW8hJ5yZez3I5lC1iESBxTz66L_gG01hscLHAtyxxfx13dM37x7xFL2QXzbRXJCF2sgB2umBTVscGcYI?purpose=inline)

**ASHEN TYCOON**

Магазины, персонал, помещения, товары и экономика.

[3D Model Lathe Machine Workbench Workshop Industrial Garage Tools - TurboSquid 1810033](https://images.openai.com/static-rsc-4/N4oMV2bOTLxNYX4Xw0A_aDZQiBG-mwZwx4cPUBofVBJ7-RLMZjIxrD47Qk_2Gp9xZpYgS4BjDibBjKTEtcqw_xqHLv_Ujvh86pTcvI5VDTar9Rh4ky9x1HEle4Dc5QTUk5XpWtLz_JqFX62ipEr8sV52oQZ4CtiCRrH1zfXoils?purpose=inline)

**ASHEN SIMULATOR**

Предметы, интерактивные механизмы, оборудование, действия и физические взаимодействия.

Каждый Framework будет состоять из готовых компонентов, редакторских инструментов и шаблонов.

Например, ASHI сможет создать игру про автомастерскую, используя готовые системы производства, оборудования, заказов, экономики и улучшений.

При этом пользователь сможет вручную изменять любую систему.

# **7. Формат проекта и Runtime**

Проект должен быть переносимым, версионируемым и независимым от ASHI.

Предлагаю такую структуру:

```plaintext
MyGame.ashen/
│
├── project.json
├── settings/
├── scenes/
├── entities/
├── meshes/
├── materials/
├── textures/
├── animations/
├── particles/
├── audio/
├── ui/
├── gameplay/
├── scripts/
├── assets/
└── builds/
```

Сами игровые проекты не должны зависеть от облачного AI.

Когда пользователь собирает игру, ASHEN Build System:

1. Проверяет проект.
2. Находит необходимые ресурсы.
3. Удаляет неиспользуемые данные.
4. Оптимизирует текстуры и геометрию.
5. Формирует пакет игры.
6. Включает минимальный Runtime.
7. Собирает Android APK или AAB.

Редактор и Runtime будут разными сборочными целями.

# **8. Репозиторий и исходная структура**

Для GitHub я предлагаю монорепозиторий:

```plaintext
ASHEN-ENGINE/
│
├── engine/
│   ├── core/
│   ├── platform/android/
│   ├── renderer/vulkan/
│   ├── scene/
│   ├── ecs/
│   ├── geometry/
│   ├── materials/
│   ├── animation/
│   ├── particles/
│   ├── physics/
│   ├── audio/
│   ├── resources/
│   └── runtime/
│
├── studio/
│   ├── android/
│   ├── viewport/
│   ├── hierarchy/
│   ├── inspector/
│   ├── model_editor/
│   ├── material_editor/
│   └── timeline/
│
├── ashi/
│   ├── orchestrator/
│   ├── intent/
│   ├── planner/
│   ├── command_api/
│   ├── local/
│   └── cloud/
│
├── frameworks/
│   ├── idle/
│   ├── tycoon/
│   └── simulator/
│
├── tools/
│   ├── asset_pipeline/
│   ├── shader_compiler/
│   ├── project_builder/
│   └── profiler/
│
├── tests/
├── examples/
├── docs/
├── third_party/
├── CMakeLists.txt
└── README.md
```

Все внешние компоненты будут проходить лицензионную проверку. Если цель — не платить роялти за движок, архитектура это обеспечит. Если цель — вообще не включать сторонние библиотеки, это тоже возможно, но увеличит сроки и стоимость разработки. Я бы разрешил только тщательно проверенные вспомогательные зависимости и не использовал чужой игровой движок.

# **9. План реализации по контрольным точкам**

Я разделил работу на 10 этапов. Каждый следующий начинается только после проверки предыдущего.

| Этап                    | Результат                                  |
| ----------------------- | ------------------------------------------ |
| 0. Foundation           | Репозиторий, NDK, CMake, APK               |
| 1. Vulkan Core          | Очистка экрана, треугольник, Swapchain     |
| 2. 3D Renderer          | Камера, меши, освещение, PBR               |
| 3. Scene System         | ECS, объекты, иерархия, сохранение         |
| 4. Mobile Editor        | Viewport, Inspector, выбор и трансформации |
| 5. Material & Particles | Материалы, искры, эффекты                  |
| 6. ASHI Core            | Команды, транзакции, локальный агент       |
| 7. Model Studio         | Процедурная геометрия и редактирование     |
| 8. Game Framework       | Idle/Tycoon/Simulator                      |
| 9. Build & Runtime      | Независимая сборка готовой игры            |

## **Особое внимание — первый вертикальный срез**

Не будем ждать, пока будут готовы все подсистемы.

Наш первый настоящий результат должен выглядеть так:

# **MILESTONE 001 — KEYBOARD LAB**

[Lemokey L5 HE 8K RGB Keyboard | KeebArchive](https://images.openai.com/static-rsc-4/hwJyF387_vg1bOSpN_WjWooKK_BSDSIGhwAy9SDmX1LoVAyAnpkaDGODfeQwiwsbL7Hj2pqPIk75KPMNuPfMKkyn2NZViH2b9lpanLQoauU2ac-1mXYENN0UmEVhq5YLug-awwYkmxUkdXWTqWOc5RxtvOOBkj62Oj1AmzKt6JA?purpose=inline)

[keebarchive.com](https://www.keebarchive.com/product/lemokey-keyboard-10070106931500?utm_source=chatgpt.com)

**Что пользователь сможет сделать:**

- Создать клавиатуру командой ASHI.
- Вращать её на 360°.
- Приближать и отдалять.
- Выделять отдельные клавиши.
- Менять цвет и материалы.
- Создавать эффект искр.
- Настраивать анимацию нажатия.
- Сохранять проект.
- Открывать его после перезапуска.
- Запускать сцену в отдельном Runtime.

Это будет первая демонстрация того, что ASHEN — действительно собственный движок, а ASHI управляет реальными 3D-данными.

# **10. План проверки качества и производительности**

Здесь нельзя полагаться на ощущения.

Создадим собственную Benchmark Scene, которая будет одинаковой на всех тестовых устройствах.

В ней будут:

- Повторяющиеся 3D-объекты.
- Несколько источников света.
- Тени.
- Материалы.
- Частицы.
- Анимация.
- Постобработка.
- Прозрачные объекты.

Будем измерять:

| Показатель | Что проверяем                 |
| ---------- | ----------------------------- |
| FPS        | Частоту кадров                |
| Frame Time | Время каждого кадра           |
| CPU Time   | Нагрузку процессора           |
| GPU Time   | Нагрузку видеопроцессора      |
| RAM        | Потребление памяти            |
| Thermal    | Нагрев                        |
| Energy     | Относительный расход энергии  |
| Stability  | Длительность работы без сбоев |

Цель 120 FPS означает бюджет примерно 8,33 мс на кадр. Для 60 FPS — 16,67 мс.

Именно поэтому нам нужен профайлер с самого начала, а не после завершения рендерера.

# **11. Что необходимо закрепить в документации**

Я бы создал четыре основных технических документа:

1. `ARCHITECTURE.md` — архитектура движка и границы модулей.
2. `RENDERING_SPEC.md` — графический конвейер, материалы, освещение, Vulkan.
3. `ASHI_API_SPEC.md` — команды, транзакции, права и протокол AI.
4. `ROADMAP.md` — этапы, тесты и критерии завершения.

Дополнительно нужен `LICENSE_POLICY.md` и реестр зависимостей.

Это позволит не потерять архитектурную целостность по мере развития проекта.

# **12. Что я предлагаю сделать первым в реальной разработке**

Первый шаг — Vulkan Foundation

Не надо сейчас писать всю архитектуру в виде пустых классов. Сначала нужно получить работающий результат на Android.

Я бы реализовал следующую последовательность:

1. Создать новый независимый репозиторий `ASHEN-ENGINE`.
2. Настроить Android Studio, NDK, CMake и C++.
3. Создать Android-приложение с нативным C++-модулем.
4. Инициализировать Vulkan Instance, Physical Device и Logical Device.
5. Создать Surface и Swapchain.
6. Вывести первый кадр на экран.
7. Добавить очистку экрана и проверку жизненного цикла Android.
8. Собрать APK и проверить на реальном устройстве.

Официальная документация для этого этапа: [Android — Native and proprietary engines](https://developer.android.com/games/develop/vulkan/native-engine-support?authuser=303\&utm_source=chatgpt.com). Для сборочной системы: [Android NDK + CMake](https://developer.android.com/ndk/guides/cmake.html?authuser=2\&utm_source=chatgpt.com).

После этого переходим к треугольнику, камере и первой 3D-модели.

**Я бы не начинал с ECS, AI или генерации моделей, пока Vulkan Foundation не работает.** Иначе мы будем строить сложную систему на ещё не проверенном основании.

## **Итоговая стратегия**

Мы создаём не копию существующего игрового движка, а собственную мобильную платформу со специализацией на создании красивых, производительных симуляторов, Idle и Tycoon-игр.

Наше ключевое преимущество должно быть в сочетании трёх вещей:

- качественная мобильная 3D-графика;
- редактор, который удобно использовать пальцами;
- ASHI, которая умеет создавать и изменять настоящий игровой проект.

Именно последнее может радикально сократить время разработки.

**Мой следующий шаг — подготовить полноценное техническое задание Milestone 001 с конкретными C++-классами, интерфейсами Vulkan, CMake-конфигурацией, структурой файлов и проверками сборки.** После утверждения этого документа можно начинать создавать исходный код нового движка.
###############
Вот теперь у ASHEN ENGINE появляется ещё одно очень сильное направление. И я считаю, что его обязательно нужно заложить в архитектуру **до начала разработки**, а не добавлять потом.

Ты хочешь не просто игровой движок, а ещё и собственную мобильную киностудию, в которой можно быть одновременно 3D-художником, геймдизайнером и режиссёром.

Причём самое интересное — созданная сцена должна выглядеть **точно как настоящая игра на нашем движке**, а не как отдельная упрощённая анимация.

Представь: ты создаёшь хоррор, но пока не разрабатываешь саму игру. Сначала делаешь кинематографическую сцену:

- Заброшенная больница.
- Камера медленно движется по тёмному коридору.
- Лампочки мигают.
- Вдалеке появляется силуэт.
- Камера плавно приближается.
- Слышны шаги и скрип двери.
- Внезапно существо оказывается прямо перед камерой.
- Резкий переход в темноту.

Ты можешь выставлять ракурсы, управлять движением камеры, временем, освещением, персонажами, звуком и частицами. Затем экспортировать готовый ролик в YouTube Shorts, TikTok или обычное видео.

И если зрители захотят сыграть в эту игру, ты сможешь продолжить тот же проект и превратить сцену в полноценную игру.

**Это будет не просто редактор кат-сцен. Это будет единая среда производства интерактивного и кинематографического 3D-контента.**

# **ASHEN ENGINE — новое направление**

# **ASHEN ENGINE**

GAME ENGINE · CINEMATIC STUDIO · AI CREATION

[黄色仓库::高清资源 | 官方入口](https://images.openai.com/static-rsc-4/wZ_nPfS7D4ysrc3RAnwtm4WT0j4lg8bEi4N2KtcrR6m75wjCBu90g2VWvNrA-nEb87QQfOV6LfDLJ1QmblIeTKTsgw4xwsngolBDv2htbwKl4Xsyjh1CRdMpRcEWPmNsginBMcvc7m6paYlwNE0z94aA08yVmpBVhT2aGFPRqZE?purpose=inline)

[Lords of the Fallen devs want to "improve the death cycle" of soulslike games](https://images.openai.com/static-rsc-4/T--Yva8obciNjFU1Vs_9LDlJoSjGPPQGkbsrlikEUX_z_NdGKAFadv5vrppKrQxOdqOWWaM2Aws8XvHsBjN5JSqwmYtb2WFvUhYOXkdMgvi4pbgdR6dOC3ZOvVKklawxWnjMkujV7Lw7A-KObrAGgaWVhwSCIp0GpJ2OKEV2zMs?purpose=inline)

[The Callisto Protocol 4k Gameplay Wallpaper, HD Games 4K Wallpapers, Images and Background - Wallpapers Den](https://images.openai.com/static-rsc-4/tnby-LRd-1kfCNJqaOpKGfDpCgihtR1jmhOdn2_gIy0CnrARk7EFb6vFFUIzkUZ8E-UxG4Coq4oJvwZ_tiL8txdsZuBvoMOA6F0XPHmaevVGa0yhVs8lg05NUjSZfCfzYLP_LjaI1lIvEX3N5rSEyLQfqt5ETzz5L5L_hgoOKGU?purpose=inline)

[《絕命異次元 重製版》揭露實機遊玩影片 重回絕命絕望的孤寂宇宙空間《Dead Space》 - 巴哈姆特](https://images.openai.com/static-rsc-4/SCaJsF6X50dMDMmUJ8seL3hF5Yp_T7CRf_jjJBC-EvgD1q_e1A1igeAP9pvAWiWcUeM15PFFGkHwr0yNchde6xinCJI4G7Q-nC5Eo4RnirTQE60WQzNLxv2gl03xEZqDNbawxAAlvZ65pXyGSXNJvNpKlUdp36FMCevQXQjkjyk?purpose=inline)

18

Теперь у движка будет два равноправных способа создавать контент:

## **GAME STUDIO**

Создание полноценных игр: idle, tycoon, simulator, management и в дальнейшем другие жанры.

## **CINEMATIC STUDIO**

Создание кат-сцен, трейлеров, хоррор-роликов, короткометражек, рекламных роликов и игровых историй.

Оба режима используют одни и те же объекты, материалы, освещение, анимации, частицы и рендерер.

Это принципиально: не придётся отдельно создавать красивую кат-сцену, а потом пытаться воспроизвести её в игре.

## **1. CINEMATIC STUDIO — полноценный режиссёрский инструмент**

[Cinemotion UE5 — Cinetexture](https://images.openai.com/static-rsc-4/Yal9h-AD_IQhtfloRYJnou_LByJ62_G9UetmI8Xq9p4l4tnze7UZhL5uloV3FabTf8MczVfZ-nMRG09633NnINf71jOOqPbiILuLNj7Q5uxdfZHCOd0wdxW82Apwex4wGWMVAezrzM2FGdi4jOIyGu6u3TJUezS9uSlNjy4f938?purpose=inline)

[cinetexture.com](https://www.cinetexture.com/support/unreal?utm_source=chatgpt.com)

Я хочу, чтобы здесь были инструменты, которые обычно встречаются в профессиональных программах для 3D-анимации и создания игровых кат-сцен.

| Инструмент          | Возможности                           |
| ------------------- | ------------------------------------- |
| Camera Studio       | Несколько камер, ракурсы, фокус, зум  |
| Timeline            | Временная шкала и монтаж              |
| Camera Paths        | Траектории движения камеры            |
| Keyframes           | Анимация любых параметров             |
| Character Animation | Движения персонажей                   |
| Lighting Studio     | Свет, тени, туман, атмосфера          |
| VFX Studio          | Искры, дым, огонь, пыль, вспышки      |
| Audio Studio        | Музыка, звуки, пространственное аудио |
| Scene Sequencer     | Последовательность сцен и переходы    |

### **Как будет выглядеть работа**

[Horror story - AI Video Generator | LlamaGen](https://images.openai.com/static-rsc-4/Fp6OIQnFTx1Esg9bh--zXS40ygmht4DPhLPkC3nNCGL_7hd1C3bjAYFHamtTe6BveokoAGx0bDlQPhXCJzmv413O_Dcu51aHSpKc1QW2xP14-RVige-SjeW8aUXSrhoMw3T1L89LhbAHasLHoZIQDlkyP8tM8vfayW0hwoozkwM?purpose=inline)

[llamagen.ai](https://llamagen.ai/storyteller/horror-story?utm_source=chatgpt.com)

Допустим, ты создал больницу. Теперь хочешь поставить камеру.

Ты выбираешь Camera 01 и устанавливаешь:

- Начальную позицию.
- Конечную позицию.
- Направление взгляда.
- Скорость движения.
- Фокусное расстояние.
- Глубину резкости.
- Плавность начала и окончания движения.

Затем добавляешь Camera 02 для следующего ракурса.

На временной шкале будут отдельные дорожки для камер, объектов, персонажей, света, эффектов и звука. Их можно будет перемещать, растягивать, копировать и синхронизировать.

**И главное — ASHI сможет делать всё это за тебя.**

Например:

> ASHI, сделай сцену продолжительностью 25 секунд. Начни с медленного движения камеры по коридору. На 8-й секунде включи мигающий свет. На 14-й секунде покажи силуэт в конце коридора. На 20-й секунде резко приблизь камеру к существу и добавь скример.

ASHI создаёт последовательность действий, а не просто проигрывает заранее подготовленное видео.

Ты можешь открыть каждый элемент и вручную изменить его.

## **2. Самое важное: кат-сцены и игра должны использовать один мир**

[The Hideout - Unreal Engine 5 :: Behance](https://images.openai.com/static-rsc-4/0pAL82_ZzROHnSLL1wtQNdyNIknvdgjYCXDxWeFmNGsIz4JhMQN4RTvXqsW97PSCsMtZdf02HT_AGCVKlbTNRpkI-37pQXOnwPvCvTx64knKz6aAyIuZo11zSd7mKNYSV_J_C3milvwVvUcmDNojD67LT3sffRiKeRcAHeFIjFA?purpose=inline)

[behance.net](https://www.behance.net/gallery/146887891/The-Hideout-Unreal-Engine-5?utm_source=chatgpt.com)

Это будет одним из главных архитектурных принципов.

Предположим, мы создали хоррор-сцену:

- больница;
- монстр;
- двери;
- освещение;
- частицы;
- звуки;
- камеры.

Позже ты решаешь превратить её в игру.

Мы не пересоздаём сцену. Мы добавляем:

- управление персонажем;
- коллизии;
- взаимодействия;
- поведение монстра;
- систему заданий;
- игровые события;
- интерфейс.

Тот же монстр, та же больница, те же материалы и эффекты.

При этом движок будет различать два типа управления временем:

1. **Cinematic Timeline** — постановочная последовательность, управляемая режиссёром.
2. **Gameplay Runtime** — интерактивная логика, управляемая игроком.

Переход между ними будет происходить через события. Например, кат-сцена закончилась — управление передано игроку.

Это позволит создавать не только отдельные ролики, но и полноценные игры с кинематографической подачей.

## **3. Экспорт видео — отдельная важная подсистема**

[规则怪谈：梦核密室逃脱 | Deku Deals](https://images.openai.com/static-rsc-4/sgwnJhvIRs8URatnMAtFvEnSY4YmNTxo8ieB3_vJPYmoGbSLcaRZqfoOs9a9EvpRj56gjQysHwBLLOYlsLzjzrH1HThRCH91YwbtoDtXU5rGcnkcjOqCsWUY4yQh-ZA_5tcE5VxCQxSem0sWvtzZ4u3er3DFhNRb_WeXclubTWs?purpose=inline)

[ArenaNet](https://images.openai.com/static-rsc-4/hToVOn2gvLFQd0TuQQ1gKgU7fp7bJ7KgOOBhD6OiUdBXkqW0QONn1uLooZ40_fhgy61JUwNxsVNKJoGBQwRVmK8xoY7Dk9RiT5QYnzU5Uh3xHjuYAbcWVhXpWNWBNVsI--Yg73a_REBUvdsiqL8OLdoRnYksEmgWPCiQVGYtQbQ?purpose=inline)

[Neo Berlin 2087 na nowym zwiastunie. Twórcy prezentują fragmenty z rozgrywki](https://images.openai.com/static-rsc-4/TEqoQLrX8qEx_dM4qMd085thsKtcLWN_CK4h5BXs_hE8zWAB8xf8EbkT6PhjaCLLx6HfOlEPHLGFLVOtqJCmhJCLjVw5aR9z-s5IAoTGG_v7C6glbxzd7OP8ncUmMRuilYhN41N8mvx16GefOO5PrW8w72lo5Iq_4OynXmtujBQ?purpose=inline)

[Visage é o jogo que quer trazer o terror que Silent Hills e P.T. prometeram | Voxel](https://images.openai.com/static-rsc-4/16TKmoOmgL8ZfImDVkeBhEa3I1Fs0JXG0nudfx65OZkmGpHi8Vv4rKmJ2Aif04JqcL7bad-imFOaN8FJ_Ds8sL7NbHHBmrwy_X2GjXNcw1epejTjueLdxTuRflazBMzb4kQqtCcWKEO9SSzaK8GMtKJGAT1AxinJhojiEZMej-M?purpose=inline)

[™Guild Wars 3](https://images.openai.com/static-rsc-4/bRPZRciN77qb6zjPQgg5_wUu9ApYmk7R24mXaERf8s9f20DJNl0tFXzJ59L66V0sDvOV6S93aQNivxD0TV7lAY_1vWYDGrNeMiAbPjTsQVeuC592Y64PtCwvWmkR4HZBB7fVnxl--0pJRm6EqU9z5f4MjI0BzrefQAo2j8-y9aI?purpose=inline)

['Directive 8020' is 'The Thing' in space, but is developer Supermassive Games biting off more than it can chew? | Space](https://images.openai.com/static-rsc-4/V647ReiN86fZcplpBzYBi8dwsimbdpObngNUXh0hDUGqUbrTfLn9VidgRHetjQ8ZSYOt8UI6_lqG6tQj-A4D5jN_JSntyugF5_eW4sRxOBlCwW5wuTNX-eYhFMY2Pp1gVKbwCRKdCAs6u0zLSs3Jw5nGBReiTHDbAh1XNh4-V58?purpose=inline)

[No Rest for the Wicked is a medieval action RPG from the Ori team](https://images.openai.com/static-rsc-4/c2kX7XC1-CwC1OiWREUM3rKZZJMScXkHOgi1Mz-NsfLXinqC4H4GUjISXpmIPV-moaaNzE-Okq1CFKNi8vvOY8uC3R_vHvCXnmht_P7Sew4CUpazAML8J2a7BxM6YNLUg6GM4KtPAK30cdGwA8kekVN2k2giW8G8-9pxHJ1iyzw?purpose=inline)

[The Dark Pictures Anthology: Man Of Medan para Nintendo Switch - Site Oficial da Nintendo para Brasil](https://images.openai.com/static-rsc-4/TyRfplXTsqvmfIEXqp9U_U1kg25d8vGmmrYPX601MvtKqKJ6It2U0OHa6qT7D0BDdgrl9NYKNb_u0pmgCkZhBGAJgaj9zIha6xcl6VNpaIhhhEEjNgKVwpi7-9E2hHSbzBPcVMBFkcVKQkZzIym3FkDkm6eSyDgYIb4c2rhuQb0?purpose=inline)

[Legend of Zelda Meets the Witcher in Stunning 2026 RPG](https://images.openai.com/static-rsc-4/MD-Tq5m7zxnf6DmGMG6DVdhodllmoxfYdB1A9jAQYwtb_mefkmRGVwWZ_EMqZqLiHMbmoY24b2XerV8OnSPKO-wRJb3hfYgjZjX2o7mrTfwkdUls3iPkPhJHPSOL6FmWJxf0ygI2EPgN7GXdYHgtKifdceP-LI5yPMbRKCzc-Tk?purpose=inline)

[Stellar Blade im Test: Endlich könnt ihr diese famosen Bosskämpfe auch am PC erleben und eine Welt erkunden, die euch nicht loslassen wird! | Eurogamer.de](https://images.openai.com/static-rsc-4/DtfMYLLLGtjwizrveYe79GJKwv5YaMz6D-f3bi2vBteBZBan08N1PjTrjBn2QSMk2BWFWabnVUYTS9Lkn_7GVXTIezRwTU974e_hp16fWdiJJbU1Uug9GYstgmzqAKIyI8OWjb7Dq4a3qudC1jBDwjeN0e2LGIc_qUEheT2E434?purpose=inline)

[Steam Community :: SHE WAS 98](https://images.openai.com/static-rsc-4/roWR2UPyRrFxJp_ZVA87ebESqorOjWAqkM4YACHwoImpYJLxVV20SkEX_UfZFJRuBRqhHqgnQXN_BAJ93A_aNPBnOfVgZ3VfT3ZoLqvlbctE7pap8RK5umQ-uK8v4RkWYs5IpTwp9-B5_qsPg3By0O6577lnwwJZfyMraYg9-BM?purpose=inline)

[Il trailer di lancio di Directive 8020 punta tutto sull'atmosfera - Multiplayer.it](https://images.openai.com/static-rsc-4/plaRL9i8ihXgQpAUfmRRCHfrbJFsMK-IKjvJo18EwfAGT1ei6pcglK5PsNTmdJgR-HpUrdVhnum7FLNs98bMDE6md49pjOAyb8eekHC4itNUHFaIvSoZH3dmhMj_KMTJgDnjXxGd0k6VMwLdbeScZyghaGMrMzgyy7LfCawjdhI?purpose=inline)

[Gothic 1 Remake teszt – A király visszatért?](https://images.openai.com/static-rsc-4/s7bdPacsu3XquCzyRJeVVO_jaH_BffnMtF1aRTxe_8kn0Bqk7M3DwLjS7GEG3hgNxevzWNZf7bTkQVLODXZprkqKKhtpdXcmpLhJuY3-qgXCfoF1X1B9bk3JIvb4x2a_Wfb7pTBizHrlwY-bChoLTc3yKDjEiBx9ol86JEV9Z2A?purpose=inline)

Я хочу, чтобы готовый проект можно было экспортировать непосредственно в видео.

Предусмотрим:

| Формат | Назначение                  |
| ------ | --------------------------- |
| 9:16   | Shorts, Reels, TikTok       |
| 16:9   | YouTube, трейлеры           |
| 1:1    | Квадратные публикации       |
| Custom | Пользовательское разрешение |

Пользователь выбирает:

- разрешение;
- частоту кадров;
- качество;
- диапазон временной шкалы;
- аудиодорожки;
- формат видео.

Здесь есть важная техническая особенность.

Игровой режим должен стремиться к 60–120 FPS в зависимости от устройства и сложности сцены. Но кинематографический экспорт не обязан рендериться в реальном времени.

Например, можно сделать ролик в 4K, 60 FPS, даже если смартфону приходится рассчитывать каждый кадр дольше 16,67 мс. Это будет режим последовательного рендеринга кадров с последующей сборкой видео.

Для кодирования используем Android MediaCodec, а для более качественного экспорта предусмотрим собственный конвейер рендеринга и сборки кадров.

Таким образом, производительность редактора и качество итогового ролика не будут жёстко привязаны друг к другу.

## **4. Русский и английский — с самого основания**

Это тоже нужно заложить в первую версию архитектуры.

## **ASHEN LANGUAGE SYSTEM**

**Язык интерфейса**

RU / EN

**Русский**

Создать объект

Добавить анимацию

Изменить освещение

**English**

Create object

Add animation

Change lighting

**ASHI понимает оба языка**

Можно писать команды на русском, английском или смешивать их. Например: «Создай dark horror room и добавь volumetric fog».

Но я предлагаю сделать это глубже, чем обычный перевод интерфейса.

У ASHI будет единый внутренний язык команд, независимый от языка пользователя.

Например:

- «Добавь туман».
- «Add fog».
- «Make the atmosphere foggy».

Все три команды преобразуются в одну и ту же внутреннюю операцию с параметрами.

Это важно по трём причинам:

1. Не придётся разрабатывать две разные AI-системы.
2. Русские и английские команды будут управлять одними и теми же функциями.
3. Можно будет добавлять другие языки без переписывания ядра.

В исходном коде и формате проекта все идентификаторы будут стабильными, а отображаемые названия — локализованными. Смена языка не будет ломать проекты.

## **5. Обновлённая архитектура ASHEN ENGINE**

Теперь я бы утвердил следующую структуру верхнего уровня:

**ASHEN ENGINE CORE**

Scene · ECS · Memory · Resources · Project System

**GRAPHICS ENGINE**

Vulkan · PBR · Shadows · Post-processing · Particles

**ANIMATION ENGINE**

Keyframes · Skeletal Animation · IK · Motion

**GAME SYSTEM**

Physics · Gameplay · Input · UI · Audio

**CINEMATIC SYSTEM**

Camera · Sequencer · Timeline · Video Export

**ASHI INTELLIGENCE**

RU / EN · Scene Generation · Modeling · Animation · Game Design · Direction

**ASHEN EDITOR + ANDROID RUNTIME**

Mobile Creation Studio · Game Player · Project Export

Важное изменение: CINEMATIC SYSTEM становится не дополнением к редактору, а полноценной частью ядра движка. Камеры, временная шкала, события и анимации должны быть доступны и игровому режиму, и режиссёрскому.

## **6. Обновлённый план разработки**

Я бы изменил последовательность, чтобы как можно раньше проверить обе главные возможности: красивую графику и кинематографическое управление.

| Этап                | Результат                                                     |
| ------------------- | ------------------------------------------------------------- |
| 1. Core + Vulkan    | Собственный 3D-рендерер                                       |
| 2. Scene Editor     | Объекты, камера, материалы, свет                              |
| 3. Animation Core   | Анимация объектов и персонажей                                |
| 4. Cinematic Studio | Камеры, Timeline, Sequencer                                   |
| 5. ASHI Integration | Создание и изменение сцен командами                           |
| 6. VFX + Audio      | Частицы, эффекты, звук                                        |
| 7. Game Templates   | Idle, Tycoon, Simulator                                       |
| 8. Video Export     | Shorts, YouTube, трейлеры                                     |
| 9. Optimization     | Производительность, энергопотребление, тестирование устройств |

Я бы уже на этапе 4 сделал первую короткую хоррор-кат-сцену. Не ждал бы, пока появятся все игровые системы.

Так мы проверим, способен ли наш движок создавать действительно привлекательный контент.

## **7. Что считаю окончательной философией проекта**

[Questara dark rpg - Minecraft server](https://images.openai.com/static-rsc-4/icEafvrigQ5EzU6kKv2XI5cv78VZ330O4XI6OT6UDwtIwoA4cbdYbX11OSuYld_goLbdCfPnqCiKqKbEbGSod1aeT1Uokr_SrO7gwMiVVKMyHTdzZooMofLWfD4CDL-szYfbS3N8VyUhjIBOKsFwNy-JkRqbq1Z4F8-wBrTDrSY?purpose=inline)

[topg.org](https://topg.org/minecraft-servers/server-679796?utm_source=chatgpt.com)

ASHEN ENGINE должен дать человеку три возможности:

**Создать** — игру, объект, мир или кинематографическую сцену с помощью ASHI.

**Постановить** — самостоятельно управлять камерой, освещением, анимацией, звуком и визуальными эффектами.

**Выпустить** — полноценную Android-игру или готовый видеоролик, не покидая нашу студию.

И всё это на одной технологической основе.

Я также фиксирую два ранее принятых решения: поддержка как среднего класса Android, так и флагманов с адаптивным качеством; гибридная ASHI с локальным управлением проектом и облачной генерацией сложного контента.

**Мой совет: не менять эту концепцию дальше в сторону универсального редактора всего на свете.** Сильная идентичность ASHEN — это мобильное создание красивых 3D-игр и кинематографических миров при помощи AI, с полноценным ручным контролем.

Следующим шагом я бы подготовил единый технический документ `ASHEN_ENGINE_MASTER_SPEC.md`: зафиксировал архитектуру, модули, форматы данных, интерфейсы между подсистемами, требования к производительности и последовательность разработки. Это станет нашей технической конституцией, по которой будем строить движок, не меняя фундамент на каждом новом этапе.