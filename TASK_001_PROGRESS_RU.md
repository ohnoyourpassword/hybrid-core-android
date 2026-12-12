# TASK 001 — прогресс реализации жизненного цикла sing-box

**Дата:** 2026-12-12  
**Ветка:** `main`  
**HEAD:** `d079532f2ab565f3142e6d1b8b387a89a895a6fa` — `Add settings screen`  
**Режим:** реализация без `git commit` и `git push`.  
**Ограничение среды:** JDK, Gradle runtime, Android SDK/NDK, Go и `android/app/libs/libbox.aar` отсутствуют. Устройство/эмулятор не подключены.

---

## Этап 1. Предварительное изучение

### 1.1. Состояние репозитория

- `git status --short`: рабочее дерево содержало только untracked `AUDIT_REPORT_RU.md`; исходники не были изменены.
- Ветка `main`, HEAD `d079532`.
- `android/app/libs/` содержит только `README.md`; `libbox.aar` отсутствует.
- `android/app/src/main/java` содержит фактические классы:
  - `MainActivity.kt`
  - `data/Profile.kt`
  - `data/ProfileParser.kt`
  - `data/ProxyUriParser.kt`
  - `vpn/AndroidPlatformInterface.kt`
  - `vpn/HybridVpnService.kt`
  - `vpn/SingBoxRuntime.kt`

### 1.2. Что изучено

- `AUDIT_REPORT_RU.md` — подтверждённый дефект TUN-адресов, отсутствие Hybrid/Xray, ограничения lifecycle.
- `HybridVpnService.kt` — один `CommandServer`, один TUN, `onStartCommand`, `stopEngine`, `onDestroy`, `onRevoke`.
- `SingBoxRuntime.kt` — `Libbox.setup`, `Libbox.checkConfig`.
- `AndroidPlatformInterface.kt` — `openTun`, `addPrefixes`, `VpnService.protect`, `PlatformInterface`.
- `MainActivity.kt` — Compose UI, `VpnService.prepare`, импорт профилей, `BroadcastReceiver`.
- `ProxyUriParser.kt` — генерация sing-box config для URI.
- `android/app/build.gradle.kts`, `android/build.gradle.kts`, `AndroidManifest.xml`.
- Go-исходники `vendor/sing-box-testing.zip` (распакованы в `/tmp/hybrid-audit/singbox`):
  - `CommandServer.StartOrReloadService` блокируется до `STARTED` или ошибки;
  - `CommandServer.Close()` закрывает gRPC и `StartedService`, но не заменяет `CloseService()`;
  - `StartedService.StartOrReloadService` при ошибке обновляет статус `FATAL`;
  - `OpenTun` возвращает fd, libbox делает `dup(fd)` для своего использования.

### 1.3. Найденные проблемы текущего lifecycle

1. **TUN-адреса не назначались**: `openTun()` вызывал `addPrefixes()` для `inet4Address`/`inet6Address`, а helper использовал `builder.addRoute()`. `addAddress()` не вызывался.
2. **Нет явной state machine**: UI и сервис не имели состояний `DISCONNECTING`; повторные `START`/`STOP` могли ставить несколько задач в worker.
3. **Отключение не было идемпотентным**: `onDestroy`, `stopEngine`, `serviceStop`, `onRevoke` могли конкурировать за одни и те же `CommandServer`, `ParcelFileDescriptor`, `AndroidPlatformInterface`.
4. **UI оптимистично ставил `DISCONNECTED`** при нажатии Disconnect, не дожидаясь фактического завершения движка.
5. **При пересоздании Activity состояние не запрашивалось у сервиса**.
6. **Ошибки старта/остановки/перезагрузки логировались с сырыми сообщениями**, которые могли содержать URI/UUID/JSON конфигурации.
7. **Ошибка `startOrReloadService` не всегда приводила к полной очистке ресурсов**.

---

## Этап 2. Реализация

### 2.1. Новые файлы

| Файл | Назначение |
|---|---|
| `android/app/src/main/java/com/hybridcore/app/vpn/VpnState.kt` | `VpnState` + потокобезопасная `VpnStateMachine` |
| `android/app/src/main/java/com/hybridcore/app/vpn/VpnLog.kt` | Санитайзер логов и сообщений UI |
| `android/app/src/main/java/com/hybridcore/app/vpn/TunPlan.kt` | Чистый `TunPlanner`, разделяющий адреса и маршруты |

### 2.2. Изменённые файлы

| Файл | Что изменено |
|---|---|
| `vpn/HybridVpnService.kt` | State machine, идемпотентные start/stop, `DISCONNECTING`, безопасная очистка, status query, санитизированные логи |
| `vpn/AndroidPlatformInterface.kt` | `addAddress()` для TUN-адресов, `TunPlanner`, удалены ошибочные `addPrefixes`/`addIpPrefixRoutes`/`addExcludedRoutes` |
| `MainActivity.kt` | Реальные состояния UI, запрос статуса при `onStart`, отказ в VPN-разрешении, защита от повторного STOP, `DISCONNECTING` |
| `android/app/build.gradle.kts` | `testImplementation("junit:junit:4.13.2")` |

### 2.3. Реализованная последовательность подключения

1. UI проверяет выбранный профиль.
2. Вызывается `VpnService.prepare()`.
3. При необходимости показывается системный запрос VPN-разрешения.
4. При отказе UI получает `ERROR` и сообщение.
5. При согласии вызывается `startForegroundService()` с `ACTION_START`.
6. Сервис переводит state machine в `CONNECTING`, вызывает `startForeground()`.
7. Worker инициализирует `SingBoxRuntime` (`Libbox.setup`).
8. Строится и проверяется sing-box config.
9. Создаётся `AndroidPlatformInterface` и `CommandServer`.
10. Вызываются `server.start()` и `server.startOrReloadService()`.
11. Только после успешного возврата state machine переходит в `CONNECTED`; UI получает broadcast.
12. Ошибка на любом шаге переводит state machine в `ERROR`, очищает ресурсы и удаляет foreground-уведомление.

### 2.4. Реализованная последовательность отключения

1. UI переводит кнопку в `DISCONNECTING` и отправляет `ACTION_STOP`.
2. Сервис вызывает `beginDisconnect()`; повторный STOP игнорируется.
3. Worker вызывает `stopEngine()`.
4. `cleanupResources()` под lock забирает и обнуляет `CommandServer`, `ParcelFileDescriptor`, `AndroidPlatformInterface`.
5. Вызываются `closeService()`, `close()`, закрывается TUN fd, вызывается `dispose()`.
6. Публикуется `DISCONNECTED`, удаляется foreground-уведомление, вызывается `stopSelf()`.
7. Повторный вызов cleanup видит `null` и ничего не закрывает повторно.

### 2.5. TUN-адреса

`TunPlanner.plan()` возвращает:
- `addresses` — `inet4Address` + `inet6Address`;
- `routes` — explicit routes (API 33+) или route ranges (API < 33), с fallback `0.0.0.0/0` и `::/0`;
- `excludedRoutes` — только для API 33+.

`AndroidPlatformInterface.openTun()` применяет:
- `builder.addAddress(...)` для `addresses`;
- `builder.addRoute(...)` для `routes`;
- `builder.excludeRoute(...)` для `excludedRoutes`.

Это устраняет подтверждённый дефект AND-01 из аудита.

---

## Этап 3. Тесты

Добавлены JVM-тесты:

- `android/app/src/test/java/com/hybridcore/app/vpn/VpnStateMachineTest.kt`
  - начальное состояние;
  - повторный connect;
  - connect → connected;
  - disconnect → disconnected;
  - stop во время connect;
  - retry после error;
  - идемпотентность error.
- `android/app/src/test/java/com/hybridcore/app/vpn/VpnLogTest.kt`
  - URI, UUID, password, JSON, Base64;
  - `describe()` для исключений;
  - обрезка длины.
- `android/app/src/test/java/com/hybridcore/app/vpn/TunPlannerTest.kt`
  - адреса не попадают в routes;
  - explicit routes;
  - route ranges для старого Android;
  - excluded routes для нового Android;
  - отсутствие адресов не создаёт default route.

Тесты **не запускались**: нет JDK/Gradle runtime и `libbox.aar`; установка инструментов в этой среде не выполнялась.

---

## Этап 4. Проверки

| Проверка | Команда | Результат |
|---|---|---|
| Целостность diff | `git diff --check` | успешно, exit 0 |
| Баланс скобок Kotlin | Python smoke-check | 0 дисбалансов во всех `.kt` |
| Gradle wrapper | `./gradlew --version` | ошибка: `JAVA_HOME is not set and no 'java' command could be found` |
| Устройство | `adb devices` | список пуст |
| AAR | `ls android/app/libs` | только `README.md`, `libbox.aar` отсутствует |
| Python-тесты | `python3 -c "import pytest, yaml, fastapi..."` | зависимости отсутствуют (к Android-задаче не относятся) |

---

## Обнаруженные проблемы и ограничения

1. **Сборка не выполнялась**: отсутствуют JDK, Gradle runtime, Android SDK/NDK, Go и `libbox.aar`.
2. **Kotlin-компиляция не подтверждена**: статический review выполнен, но компилятор недоступен.
3. **Device-тесты не выполнялись**: нет устройства/эмулятора.
4. **Тихая смерть движка не детектируется**: используемый `CommandServer` не даёт callback о `FATAL`; для этого нужен `CommandClient`/status subscription, API которого нет в проверенном наборе. Это ограничение зафиксировано в отчёте.
5. **POST_NOTIFICATIONS** не добавлен в рамках TASK 001, чтобы не расширять границы задания.
6. **Xray/Hybrid, импорт подписок, persistence** не реализовывались согласно условиям задания.

---

## Следующие шаги

1. Предоставить JDK 17 + Android SDK 35 + NDK 28 + собранный `libbox.aar`.
2. Запустить `./gradlew :app:testDebugUnitTest` и `:app:assembleDebug`.
3. Устранить ошибки компиляции, если они появятся.
4. Провести device smoke test: connect → traffic → disconnect → reconnect → revoke → sleep/wake.
5. Отдельной задачей добавить `POST_NOTIFICATIONS` и runtime-запрос.
6. Отдельной задачей добавить status subscription для детекта неожиданного завершения движка.
