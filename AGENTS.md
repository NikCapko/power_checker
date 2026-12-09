# AGENTS.md

Краткая шпаргалка для кодовых агентов, работающих с этим репозиторием.

## Что это за проект

**Red LED Watch** (`com.nikcapko.powerchecker`) — Android-приложение на Kotlin/Compose, которое через камеру следит за красным светодиодом индикатора и сигналит о смене состояния. Вся обработка кадров идёт на устройстве. Основная логика живёт в foreground-сервисе с типом `camera`, поэтому приложение продолжает работать при погашенном экране.

- `minSdk = 24`, `targetSdk = 37`, `compileSdk = 37`
- AGP `9.5.0`, Kotlin `2.2.10`, Compose BOM `2026.02.01`, CameraX `1.4.1`
- Java target — 11, Gradle daemon — JDK 25 (см. `gradle/gradle-daemon-jvm.properties`)

## Команды

```bash
./gradlew :app:compileDebugKotlin   # быстрая проверка компиляции — запускайте после правок
./gradlew :app:assembleDebug        # debug APK
./gradlew :app:installDebug         # установка на устройство
./gradlew :app:testDebugUnitTest    # unit-тесты (сейчас почти пустые)
./gradlew :app:lintDebug            # lint
./gradlew :app:assembleRelease      # release, подпись из keystore.properties
```

Сборка уже настроена с configuration cache и build cache. Не отключайте их без причины.

## Архитектура и поток данных

```
LedService (CameraX: Preview + ImageAnalysis)
   └─ LedAnalyzer ──► MonitorEngine.onFrame()        // singleton-состояние
                          ├─ машина состояний: сглаживание, гистерезис, confirmFrames
                          ├─ Beeper (звук/вибрация)
                          └─ SharedFlow<LedEvent> ──► уведомления
LedViewModel ── combine(settings, state, running) ──► UiState ──► Compose UI
```

- `MonitorEngine` — единственный источник истины для настроек и состояния. UI не хранит настройки у себя.
- `LedViewModel` только транслирует действия в `MonitorEngine` и собирает `UiState`.
- `LedActions` (`MainActivity.kt`) — набор лямбд для UI; `internal`, чтобы его могли использовать `SettingsSheet`/`DiagnosticsSection` в том же пакете.
- `CameraHub` передаёт `PreviewView.surfaceProvider` между сервисом и Activity. `Preview`/`ImageAnalysis` привязываются в сервисе и **не** отвязываются при уходе Activity.
- `SettingsStore` — SharedPreferences-персистентность (`powerchecker_settings`).

## Правила и подводные камни

1. **Не убирайте `Modifier.onSizeChanged { actions.setViewSize(...) }`** с камеры. При `viewWidth/viewHeight = 0` анализатор считает ROI невалидным, и детекция молча перестаёт работать.
2. **Сохранение настроек — только через `MonitorEngine.update { ... }` или `calibrate()`**. `setViewSize()` намеренно вызывает `settings.update` напрямую и **не** пишет в prefs: `viewWidth`/`viewHeight` транзитные.
3. **Не вызывайте `unbindAll()`** в `LedService`. Отвязывайте только конкретные `Preview`/`ImageAnalysis`, иначе ломается совместное владение камерой.
4. **Учитывайте `PreviewView.FILL_CENTER`** при маппинге ROI: `LedAnalyzer` пересчитывает координаты с учётом поворота кадра и обрезки. Меняя `scaleType`, обязательно поправьте этот расчёт.
5. **`PreviewView` в режиме `COMPATIBLE` (TextureView) может рисовать за границы вью.** Поэтому он обёрнут в `ClippedFrameLayout` (`CameraPreview.kt`). Не заменяйте контейнер обычным `Box`/`FrameLayout` без клиппинга.
6. **Нижняя панель должна оставаться непрозрачной** (`Surface` с фоном): превью камеры не должно просвечивать под текстом «Сигнал».
7. **Машина состояний чувствительна к сбросу.** После изменения режима/калибровки вызывайте `resetState()` там, где это уже делается (`toggleMonitoring`, ручной сброс).
8. **Уведомления**: на Android 13+ требуется `POST_NOTIFICATIONS`. Сервис стартуйте через `ContextCompat.startForegroundService` (в т.ч. для `ACTION_REBIND`), а не через `startService`.
9. **Не гасите экран силой** — только флаг `keepScreenOn`, управляемый из настроек.
10. **Язык UI-текстов — русский.** Комментарии в коде тоже на русском; придерживайтесь этого стиля.

## Стиль кода

- Kotlin, официальный стиль (`kotlin.code.style=official`).
- Compose: небольшие `@Composable`-функции, состояние поднимается наверх, побочные эффекты — в `LaunchedEffect`/`DisposableEffect`.
- Новые файлы кладите в `com.nikcapko.powerchecker` (исторический пакет `ui/` сейчас содержит только неиспользуемую тему; не добавляйте туда новый код без необходимости).
- Не добавляйте зависимости без явной необходимости — в проекте сознательно минимум библиотек.

## Секреты

`keystore.properties` и `release-key.jks` **закоммичены в репозиторий**. Не выводите их содержимое в чат/логи/PR. Если репозиторий станет публичным — ключ нужно считать скомпрометированным и заменить, а файлы убрать из истории.
