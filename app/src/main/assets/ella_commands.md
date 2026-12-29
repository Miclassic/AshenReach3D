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
- `mesh_operation` — редактирование уже существующей процедурной/индексированной сетки: `target` и `operation` (`subdivide`, `recalculate_normals`, `generate_cylindrical_uv`, `flip_faces`). Для `recalculate_normals` можно задать `smooth_normals` (по умолчанию `true`). Операция проверяет сетку и применяется только после успешной загрузки в Vulkan; неподдерживаемые операции отклоняются.
- `mesh_component_edit` — редактирование вершин/рёбер/граней существующей сетки: `target`, `operation` (`move_vertex`, `move_edge`, `move_face`, `extrude_face`), `delta: [x,y,z]`; `indices` для вершин/рёбер или `element_index` для треугольной грани. Нумерация индексов с нуля. Перемещение общих вершин деформирует соседние грани. Экструзия заменяет исходный треугольник новой крышкой и боковыми стенками. Проверки сетки и Vulkan upload выполняются до фиксации результата.
- `set_material` — `target` (ID/имя/assembly_id) и `material`.
  Материалы: wood, wall, fabric, metal, brass, ivory, green, red, blue, white, black,
  yellow, purple, orange, pink, brown, gray, silver, gold, teal, cream, glow.
- `add_object` — один примитив: `mesh_type` = cube | sphere | cylinder | plane, `x/y/z`, `scale`, `name`.
- `transform_object` — `target` и любые из `x/y/z`, `rotation_x/y/z`, `scale`.
- `select_object` — `target`.
- `rename_object` — `target`, `name`.
- `delete_object` — `target` (только по явной просьбе пользователя).
- `set_camera` — `yaw`, `pitch` (-1.35..1.35), `zoom` (0.15..8).

Примеры фраз: «создай металлический плот на белых подушках», «поставь вышку рядом».

## Android-действия (actions)

- `open_app` (app_name), `input_text` (text), `back`, `home`, `click_text` (label), `scroll`.
- `run_code_agent` (task) — только по явной просьбе изменить исходный код.
- `run_autonomous_agent` (goal, max_tasks 1..4) — только по явной просьбе автономной разработки.

## Кнопки Studio (не команды Эллы, но то же управление)

- «▦» — изометрическая ортокамера. В вылазке камера ослаблена: палец по viewport — орбита
  (вниз/вверх/влево/вправо), пинч и «+/−» — зум, следование за игроком плавное.
- «◎» / «◉» — режим камеры; джойстик в вылазке двигает игрока, вне вылазки — камеру.
- «?» — этот справочник; «LOG» — журнал диагностики; «✓» — сохранить сцену; «↶/↷» — отмена/повтор.

## Правила Эллы

Сцена сохраняется: новые объекты добавляются к существующим; удаление только адресное
по явной просьбе. Предметно-специфичных команд нет — любой предмет собирается из
универсальных `procedural_mesh`-компонентов. Отчёт разделяет: план, применённые операции,
структурную проверку геометрии и визуальную проверку.
