# Сбор лицензированного GLB-поднабора Objaverse

Инструмент собирает небольшой проверяемый набор исходной геометрии для будущих multi-view рендеров Ella AI. Он не обучает 3D-модель и не превращает автоматически GLB в стилистику Dishonored.

Загрузчик принимает только явно проверенные записи с лицензией CC0 или CC-BY 4.0. NC, SA, неизвестные и отсутствующие лицензии пропускаются. Для CC-BY обязательны автор и исходная страница. Фильтр лицензий отдельных моделей не отменяет условий всего датасета Objaverse (включая ODC-By/атрибуцию): изучите их отдельно и сохраняйте происхождение каждого файла.

## Манифест JSONL

Одна запись на строку:

    {"uid":"asset_001","glb_url":"https://host.example/asset.glb","license":"CC0","source_url":"https://source.example/model/asset_001","author":"Author name","category":"furniture"}

Подготовьте его из официальных метаданных после ручной проверки лицензии и ссылок. Не угадывайте лицензию и не используйте игровые ассеты Dishonored.

## Запуск

    python training/collect_objaverse_subset.py --manifest objaverse_manifest.jsonl --output ella_objaverse --limit 100 --max-mb 250
    python -m unittest discover -s training/tests -v

Результат: assets/<uid>.glb и license_ledger.jsonl с автором, лицензией, исходными URL, категорией и SHA-256. Начните с 50–100 проверенных объектов, не скачивайте весь Objaverse. Скрипт проверяет HTTPS, размер, уникальность ID и GLB magic header, но не гарантирует качество меша и юридическую корректность предоставленных метаданных.
