# Кредиты ассетов первой игры

## Звуки (CC0, без обязательной атрибуции; указаны добровольно)

Обработаны ffmpeg (моно 22050 Гц, нормализация loudnorm, обрезка, бесшовный кроссфейд лупа)
и лежат в `app/src/main/assets/sounds/`:

- `ocean.wav` — «Ocean Waves», Noted451, https://freesound.org/s/531015/ (CC0). 12-с сегмент, луп 11 с.
- `splash.wav` — «Water Splash in Lake 05», https://freesound.org/s/524524/ (CC0).
- `clang.wav` — «clang_metal_(hit)», Godowan, https://freesound.org/s/240463/ (CC0).
- `creak.wav` — «Mooring Rope», https://freesound.org/s/145721/ (CC0).
- `step.wav` — «Footsteps Metallic Muffled», https://freesound.org/s/50723/ (CC0), один шаг.

Синтезированные пресеты удалены: звук только реальный, записанный.

## Модель человека

- `Soldier.glb` из примеров three.js (https://github.com/mrdoob/three.js, `examples/models/gltf/Soldier.glb`),
  исходно Mixamo/Adobe — royalty-free для использования в проектах.
- Поза середины шага запечена offline (`bake_human.py`): скиннинг применён к матрицам суставов
  в момент цикла ходьбы, вершины сварены кластеризацией 6 мм под лимит движка 32768 индексов
  (итог 5442 вершины / 10706 треугольников), рост нормализован к 1.75 м.
- Текстура уменьшена до 128×128 (лимит движка) → `assets/model/human_128.png`.
- Движок не имеет runtime-скиннинга: жизнь добавляется процедурным покачиванием и наклоном.

## Пресеты геометрии

Плот, вышка и клешня крюка — собственные процедурные пресеты (`GamePresets.kt`), CC0-совместимы
как исходный код проекта.
