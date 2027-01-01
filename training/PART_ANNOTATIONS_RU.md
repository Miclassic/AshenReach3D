# Ella — semantic part annotations v0.1

## Назначение

Этот этап связывает mesh-части, уже выделенные в `parts_geometry.json`, с проверенными человеком названиями, функциями и отношениями. Скрипт ничего не распознаёт самостоятельно и не считает предположения модели проверенными фактами.

## Формат одной записи JSONL

Одна запись описывает один ассет:

- `asset_id` — путь к папке ассета относительно `--geometry-root` (например, `chair_001`).
- `source_sha256` — SHA-256 исходного GLB из `parts_geometry.json`.
- `usage` — `train` или `study_only`.
- `license`, `license_verified`, `license_url`, `source_url`, `attribution` — сведения о разрешении и происхождении материала. Для CC-BY-4.0 атрибуция обязательна.
- `review_status` — `draft` или `reviewed`; имя проверяющего обязательно.
- `annotation_scope` — `all_parts` или `selected_parts`.
- `parts` — part_id, semantic_label, label_ru, functional_role, description_ru и список evidence_mask_files.
- `relations` — subject_part_id, predicate, object_part_id и evidence_view_indices.

Отношения поддерживают: `attached_to`, `supports`, `covers`, `inside`, `above`, `below`, `left_of`, `right_of`, `front_of`, `behind`, `hinged_to`, `rotates_around`, `connects_to`, `contains`, `part_of`, `adjacent_to`.

## Запуск

```bash
python training/prepare_part_annotations.py \
  --geometry-root /content/drive/MyDrive/EllaAI/multiview_v01/parts_v01 \
  --annotations /content/drive/MyDrive/EllaAI/part_annotations.jsonl \
  --output-dir /content/drive/MyDrive/EllaAI/part_annotations_validated
```

Создаются три отдельных файла:

- `part_annotations_train.jsonl` — только полностью размеченные, проверенные человеком ассеты с разрешённой лицензией.
- `part_annotations_review.jsonl` — черновики, которые ещё нельзя использовать для обучения.
- `part_annotations_study_only.jsonl` — материалы, разрешённые только для изучения, включая защищённые авторским правом материалы.

Для train обязательны `review_status=reviewed`, `annotation_scope=all_parts`, метки для каждого mesh, реальные маски-доказательства, `license_verified=true`, HTTPS-ссылки на лицензию и источник, атрибуция для CC-BY-4.0 и одна из лицензий CC0, CC0-1.0, CC-BY-4.0 или PUBLIC-DOMAIN. Атрибуционные требования CC-BY сохраняются; валидатор не устанавливает юридическую действительность лицензии.

Черновик никогда не попадает в train. `study_only` никогда не попадает в train. Несовпадение SHA-256, неизвестный part_id, маска другой части, отсутствующий файл, некорректная связь или traversal пути приводят к ошибке.

## Связи и доказательства

Каждая часть должна ссылаться на существующий файл маски, который в геометрическом manifest принадлежит именно этому part_id. Для отношения обе части должны иметь маски одного и того же view_index. Это проверяет наличие общего ракурса для проверки человеком, но не доказывает семантическую правильность отношения.

## Ограничения

- Автоматическая семантическая сегментация пока отсутствует.
- Метки и функции вводит и подтверждает человек.
- Отношения проверяются структурно, а не физически или визуально.
- Валидатор не обучает Qwen или 3D-модель.
- Исходный GLB не изменяется.
