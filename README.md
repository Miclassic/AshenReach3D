# Ashen Reach 3D

Мобильный 3D action-RPG starter для Unity. Первая сборка создаёт тестовую арену, персонажа, преследующих врагов, камеру сверху и сенсорное управление.

## Сборка APK с телефона
1. Добавьте в GitHub Secrets репозитория секрет `UNITY_LICENSE` со своей Unity Personal license-файлом (содержимое .ulf).
2. Откройте Actions → **Build Android APK** → Run workflow.
3. После завершения скачайте artifact `AshenReach3D-Android`.

Требования: Unity 2022.3 LTS, Android Build Support (SDK/NDK + OpenJDK). Workflow использует GameCI и требует действующую Unity license.

Это ранний играбельный 3D graybox: геометрия пока процедурная, не финальные художественные модели. Следующие этапы — импорт лицензированных персонажей/анимаций, окружения, VFX, UI и оптимизация под конкретные устройства.
