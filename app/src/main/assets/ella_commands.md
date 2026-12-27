# Команды, которые понимает Элла (Ella Engine)

Живой справочник. Редактируется вместе с кодом; в приложении открывается кнопкой «?» в шапке Studio.
Источник истины по операциям сцены — обработчик `applyAgentActions` в `EngineStudioActivity.kt`
и системный промпт в `MainActivity.kt`.

## Операции над сценой (scene_actions)

- `procedural_mesh` — создание процедурной сетки. Поля: `shape`, `name`, `x/y/z`,
  `rotation_x/rotation_y/rotation_z`, `scale`, `material`, `assembly_id`.
  Формы: `rounded_box`, `beveled_box`, `box` (width/height/depth/bevel/segments);
  `ellipsoid` (radius_x/radius_y/radius_z, segments, rings); `torus` (major_radius/minor_radius,
  segments, tube_segments); `lathe` (profile=[[radius,y],...], segments); `sweep` и `smooth_sweep`
  (path=[[x,y,z],...], radius, segments; smooth_sweep также curve_segments);
  `extrude` (выпуклый profile=[[x,y],...], depth).
  Лимиты меша: 65536 вершин, 32768 индексов. Детали одного предмета — один `assembly_id`.
- `set_mesh` — передача индексированной геометрии существующему объекту:
  `target`, `positions` (плоский xyz), `indices`, необязательные `normals`, `uvs`.
- `set_material` — `target` (ID/имя/assembly_id) и `material`.
  Материалы: wood, wall, fabric, metal, brass, ivory, green, red, blue, white, black,
  yellow, purple, orange, pink, brown, gray, silver, gold, teal, cream, glow.
- `add_object` — один примитив: `mesh_type` = cube | sphere | cylinder | plane, `x/y/z`, `scale`, `name`.
- `transform_object` — `target` и любые из `x/y/z`, `rotation_x/y/z`, `scale`.
- `select_object` — `target`.
- `rename_object` — `target`, `name`.
- `delete_object` — `target` (только по явной просьбе пользователя).
- `set_camera` — `yaw`, `pitch` (-1.35..1.35), `zoom` (0.15..8).
- `set_water` — вода как свойство среды: `enabled` (bool), `level` (-5..5 м, по умолчанию -0.35),
  `sea` (0..1: штиль → шторм, по умолчанию 0.33), `tsunami` (0..12 м — высота движущегося гребня,
  0 выключено), перед гребнем вода отступает. Воду нельзя выделить или удалить как объект.

Примеры фраз: «добавь воду и шторм 80%», «цунами 8 метров», «убери воду»,
«создай металлический плот на белых подушках», «поставь вышку рядом».

## Android-действия (actions)

- `open_app` (app_name), `input_text` (text), `back`, `home`, `click_text` (label), `scroll`.
- `run_code_agent` (task) — только по явной просьбе изменить исходный код.
- `run_autonomous_agent` (goal, max_tasks 1..4) — только по явной просьбе автономной разработки.

## Кнопки Studio (не команды Эллы, но то же управление)

- «≈» / «≋» — вода вкл/выкл; **долгое нажатие** — настройки: волны (штиль→шторм),
  цунами (0..12 м), уровень воды (-2..+2 м).
- «▦» — изометрическая ортокамера. В вылазке камера ослаблена: палец по viewport — орбита
  (вниз/вверх/влево/вправо), пинч и «+/−» — зум, следование за игроком плавное.
- «▶» / «■» — вылазка: приливный цикл, плот на воздушных подушках, физическое тело игрока,
  звук от физических контактов (удары волн, шаги по металлу, лязг крюка, скрип шнура).
- «⤒» — крюк-кошка: бросок шнура на вышку (физика шнура Verlet), подтягивание к якорю;
  повторное нажатие сбрасывает шнур. Видна во время вылазки.
- «◎» / «◉» — режим камеры; джойстик в вылазке двигает игрока, вне вылазки — камеру.
- «?» — этот справочник; «LOG» — журнал диагностики; «✓» — сохранить сцену; «↶/↷» — отмена/повтор.

## Правила Эллы

Сцена сохраняется: новые объекты добавляются к существующим; удаление только адресное
по явной просьбе. Предметно-специфичных команд нет — любой предмет собирается из
универсальных `procedural_mesh`-компонентов. Отчёт разделяет: план, применённые операции,
структурную проверку геометрии и визуальную проверку.
