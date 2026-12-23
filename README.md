# Ashen Reach 3D

Мобильный 3D action-RPG starter для Unity. Первая сборка создаёт тестовую арену, персонажа, преследующих врагов, изометрическую камеру и сенсорное управление.

## Сборка APK прямо с телефона

### 1. Подготовить Unity Personal license
Для облачной сборки нужен файл Unity Personal license (.ulf). GameCI использует его для активации Unity в GitHub Actions.

### 2. Добавить GitHub Actions secrets
Откройте Settings → Secrets and variables → Actions → New repository secret и добавьте:
- `UNITY_LICENSE` — полное содержимое файла .ulf
- `UNITY_EMAIL` — email аккаунта Unity
- `UNITY_PASSWORD` — пароль аккаунта Unity

Не отправляйте лицензию, email или пароль в чат и не записывайте их в файлы репозитория.

### 3. Запустить сборку
Откройте Actions → **Build Android APK** → Run workflow. Дождитесь зелёного статуса.

### 4. Скачать APK
Откройте завершённый запуск workflow и скачайте artifact `AshenReach3D-Android`. Внутри будет APK для Android ARM64.

Требования: Unity 2022.3.62f1 и Android Build Support в облачном runner. Workflow использует GameCI и требует действующую Unity license.

## Текущий статус

Это ранний играбельный 3D graybox: сцена, освещение, камера, простые процедурные модели, враги и базовые боевые действия. Это ещё не финальная графика уровня Path of Exile 2. Следующие этапы — художественные модели персонажей и окружения, анимации, VFX, полноценный HUD, инвентарь, навыки и оптимизация под конкретные Android-устройства.
