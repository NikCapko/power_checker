# Red LED Watch (PowerChecker)

Android-приложение, которое через камеру следит за красным светодиодом индикатора и сообщает о смене его состояния звуком, вибрацией и уведомлениями. Работает в фоне через foreground-сервис с типом `camera`, в том числе при погашенном экране.

## Возможности

- Выбор зоны наблюдения тапом или перетаскиванием прямо на превью камеры.
- Анализ кадров полностью на устройстве — изображение никуда не отправляется.
- Фоновая детекция через `LedService` (foreground service, тип `camera`).
- Сигнал «ВКЛ» настраиваемой длительности, короткий сигнал «ВЫКЛ».
- Уведомления о смене состояния и постоянное уведомление о работе сервиса.
- Калибровка «ВЫКЛ»/«ВКЛ», порог срабатывания, гистерезис, подтверждение по нескольким кадрам.
- Сохранение настроек между запусками (`SharedPreferences`).
- Тёмная и светлая темы Material 3.

## Как это работает

1. `LedService` биндит CameraX `Preview` и `ImageAnalysis` (ориентир 1280×720, 16:9, формат `RGBA_8888`).
2. `LedAnalyzer` пересчитывает нормализованную зону интереса (ROI) в координаты кадра с учётом поворота и `PreviewView.FILL_CENTER`.
3. Внутри зоны считается доля «красных» пикселей:
   - `R - max(G, B) >= rednessMin` и яркость `>= minLuma`;
   - отдельно учитывается пересвеченное белое ядро светодиода.
4. Оценка сглаживается, применяется гистерезис и подтверждение по `confirmFrames` кадрам подряд.
5. При подтверждённой смене `MonitorEngine` обновляет состояние, `Beeper` играет сигнал/вибрирует, а `LedService` отправляет уведомление.
6. UI получает состояние через `LedViewModel` → `StateFlow<UiState>`.

## Структура проекта

| Файл | Назначение |
|---|---|
| `MainActivity.kt` | Activity, тема, экран: камера + нижняя панель (статус, старт/стоп, настройки) |
| `SettingsSheet.kt` | Нижний `ModalBottomSheet` со всеми настройками |
| `DiagnosticsSection.kt` | Секция диагностики и журнала смен |
| `MonitorEngine.kt` | Singleton: настройки, состояние, машина состояний, события |
| `LedAnalyzer.kt` | `Settings`/`Roi`, разбор кадров и расчёт «красности» |
| `LedService.kt` | Foreground-сервис, владелец камеры, уведомления, watchdog |
| `CameraHub.kt` | Передача surface между сервисом и Activity |
| `CameraPreview.kt` | `PreviewView` в Compose с обрезкой по границам |
| `Beeper.kt` | Генерация WAV-сигналов и вибрация |
| `SettingsStore.kt` | Сохранение настроек в `SharedPreferences` |
| `Diagnostics.kt` | Счётчики кадров/rebind, состояние камеры, журнал `Journal` |
| `LedViewModel.kt` | `UiState` для Compose |
| `Helpers.kt` | Запрос исключения из оптимизации батареи |
| `App.kt` | Инициализация движка и журнала |
| `ServiceLifecycle.kt` | `LifecycleOwner` для CameraX внутри сервиса |

Пакет приложения: `com.nikcapko.powerchecker`, название на устройстве — **Red LED Watch**.

## Сборка и запуск

Требования:

- Android Studio с поддержкой AGP 9.5;
- Android SDK с API 37 (`compileSdk`/`targetSdk` = 37, `minSdk` = 24);
- JDK для Gradle-демона — 25 (см. `gradle/gradle-daemon-jvm.properties`);
- исходный код на Kotlin 2.2.10 и Compose BOM 2026.02.01, CameraX 1.4.1.

Команды:

```bash
./gradlew :app:assembleDebug      # debug APK
./gradlew :app:installDebug       # установка на подключённое устройство
./gradlew :app:assembleRelease    # release APK (подпись из keystore.properties)
./gradlew :app:compileDebugKotlin # быстрая проверка компиляции
./gradlew :app:testDebugUnitTest  # unit-тесты
./gradlew :app:lintDebug          # lint
```

APK после сборки: `app/build/outputs/apk/`.

## Разрешения

- `CAMERA` — анализ кадров;
- `POST_NOTIFICATIONS` (Android 13+) — уведомления;
- `FOREGROUND_SERVICE` и `FOREGROUND_SERVICE_CAMERA` — фоновая работа;
- `WAKE_LOCK` — удержание процессора при погашенном экране;
- `VIBRATE` — вибрация;
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` — запрос исключения из Doze (опционально).

Без отключения оптимизации батареи система может останавливать камеру в фоне — в приложении есть кнопка запроса исключения.

## Настройки

Сохраняются в `SharedPreferences` (файл `powerchecker_settings`): зона ROI, порог, гистерезис, параметры анализа, звук/вибрация, пауза, калибровка, «не гасить экран», длительность сигнала. Транзитные `viewWidth`/`viewHeight` не сохраняются и пересчитываются по размеру вью.

## Ограничения

- Приложение рассчитано на наведение камеры на конкретный светодиод; качество зависит от освещения и экспозиции.
- Автоматических UI-тестов нет — основные сценарии проверяются на устройстве.
- Некоторые прошивки aggressively убивают фоновые сервисы даже с foreground-уведомлением.
