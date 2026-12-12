# TASK 001 — отчёт о реализации жизненного цикла sing-box

**Дата:** 2026-12-12  
**Ветка:** `main`  
**HEAD до изменений:** `d079532f2ab565f3142e6d1b8b387a89a895a6fa` — `Add settings screen`  
**Коммиты/push:** не выполнялись.  
**Режим:** изменения только в рабочем дереве.

---

## 1. Краткое описание изменений

В рамках TASK 001 реализован управляемый жизненный цикл sing-box на Android без Xray и Hybrid:

- Добавлена потокобезопасная state machine: `DISCONNECTED`, `CONNECTING`, `CONNECTED`, `DISCONNECTING`, `ERROR`.
- Подключение стало идемпотентным: повторный `ACTION_START` не создаёт второй TUN/CommandServer.
- Отключение стало идемпотентным: повторный `ACTION_STOP` не освобождает ресурсы дважды.
- Все переходы состояния публикуются в UI через broadcast; при пересоздании Activity состояние запрашивается у сервиса.
- UI больше не показывает `DISCONNECTED` сразу после нажатия Disconnect: он показывает `DISCONNECTING` до фактического завершения.
- Исправлен подтверждённый дефект TUN: адреса интерфейса теперь добавляются через `builder.addAddress()`, а не `builder.addRoute()`.
- Добавлена безопасная очистка `CommandServer`, TUN fd и `AndroidPlatformInterface` под lock с обнулением ссылок.
- Добавлен санитайзер логов/сообщений, чтобы не писать URI, UUID, пароли, private key, JSON-конфиг и длинный Base64.
- Добавлены JVM unit-тесты для state machine, санитайзера и TUN-планировщика.
- Добавлен `testImplementation("junit:junit:4.13.2")`.

**Важно:** APK не собран, Kotlin-компиляция не проверена, device-тесты не выполнены. Причины — в разделе 5.

---

## 2. Список изменённых файлов

### 2.1. Новые файлы

| Файл | Назначение |
|---|---|
| `android/app/src/main/java/com/hybridcore/app/vpn/VpnState.kt` | `VpnState` и потокобезопасная `VpnStateMachine` |
| `android/app/src/main/java/com/hybridcore/app/vpn/VpnLog.kt` | Санитайзер логов и сообщений |
| `android/app/src/main/java/com/hybridcore/app/vpn/TunPlan.kt` | Чистый `TunPlanner` для адресов/маршрутов |
| `android/app/src/test/java/com/hybridcore/app/vpn/VpnStateMachineTest.kt` | Тесты переходов состояний |
| `android/app/src/test/java/com/hybridcore/app/vpn/VpnLogTest.kt` | Тесты санитайзера |
| `android/app/src/test/java/com/hybridcore/app/vpn/TunPlannerTest.kt` | Тесты разделения address/route |

### 2.2. Изменённые файлы

| Файл | Изменения |
|---|---|
| `android/app/src/main/java/com/hybridcore/app/vpn/HybridVpnService.kt` | State machine, идемпотентность, `DISCONNECTING`, status query, очистка ресурсов, санитизированные логи |
| `android/app/src/main/java/com/hybridcore/app/vpn/AndroidPlatformInterface.kt` | `addAddress()`, `TunPlanner`, удалены ошибочные helper-функции, санитизация логов |
| `android/app/src/main/java/com/hybridcore/app/MainActivity.kt` | Реальные состояния UI, запрос статуса, обработка отказа VPN-разрешения, защита от повторного STOP |
| `android/app/build.gradle.kts` | JUnit для unit-тестов |

### 2.3. Файлы документации

| Файл | Назначение |
|---|---|
| `TASK_001_PROGRESS_RU.md` | Поэтапный прогресс |
| `TASK_001_REPORT_RU.md` | Этот отчёт |

---

## 3. Технические решения

### 3.1. State machine

`VpnStateMachine` — обычный JVM-класс без Android-зависимостей. Все методы `@Synchronized`.

Переходы:

- `DISCONNECTED`/`ERROR` → `CONNECTING` (`beginConnect`);
- `CONNECTING` → `CONNECTED` (`markConnected`);
- `CONNECTING`/`CONNECTED`/`ERROR` → `DISCONNECTING` (`beginDisconnect`);
- `DISCONNECTING` → `DISCONNECTED` (`markDisconnected`);
- любое состояние, кроме `ERROR`, → `ERROR` (`markError`).

Ключевые свойства:

- `beginConnect()` возвращает `false` для `CONNECTING`/`CONNECTED`/`DISCONNECTING`;
- `markConnected()` возвращает `false`, если пользователь уже нажал Disconnect во время старта;
- `beginDisconnect()` возвращает `false` для `DISCONNECTED`/`DISCONNECTING`;
- повторный `markDisconnected()`/`markError()` не меняет состояние.

Благодаря этому:
- повторное подключение не создаёт второй TUN;
- повторное отключение не вызывает двойного `close()`;
- STOP во время CONNECTING не приводит к ложному `CONNECTED`.

### 3.2. Lifecycle сервиса

`HybridVpnService`:

- `ACTION_START` → `handleStart()`:
  - `beginConnect()`;
  - проверка профиля;
  - `startForeground()`;
  - публикация `CONNECTING`;
  - `worker.execute { startEngine(...) }`.
- `ACTION_STOP` → `handleStop()`:
  - `beginDisconnect()`;
  - публикация `DISCONNECTING`;
  - `worker.execute { stopEngine(...) }`.
- `ACTION_QUERY_STATUS` → публикация текущего состояния (нужно после пересоздания Activity).
- `onRevoke()` → STOP с сообщением `VPN permission revoked`.
- `serviceStop()` (запрос от libbox) → STOP с сообщением `Stopped by sing-box`.
- `serviceReload()` → reload в worker; ошибка переводит в `ERROR` и очищает ресурсы.
- `onDestroy()` → очистка, публикация `DISCONNECTED` (кроме `ERROR`), `worker.shutdown()`.

Все операции с движком выполняются в одном `newSingleThreadExecutor`. Это исключает параллельный запуск/остановку.

### 3.3. Очистка ресурсов

`cleanupResources()`:

1. Под `resourceLock` забирает `commandServer`, `platform`, `tunDescriptor`, `activeConfig`.
2. Обнуляет поля, чтобы повторный вызов не закрыл те же объекты.
3. Вызывает `closeService()` и `close()` у `CommandServer`.
4. Закрывает `ParcelFileDescriptor`.
5. Вызывает `AndroidPlatformInterface.dispose()`.

`setTunDescriptor()` также синхронизирован: при повторной установке TUN старый fd закрывается, при `destroyed` новый fd сразу закрывается.

`onDestroy()` не закрывает `CommandServer`, если state = `CONNECTING`: `startEngine()` сам увидит `destroyed` и выполнит cleanup после возврата из libbox. Это снижает риск гонки с libbox.

### 3.4. TUN-адреса (AND-01)

До исправления:

```kotlin
addPrefixes(options.inet4Address, builder)
addPrefixes(options.inet6Address, builder)
// addPrefixes → builder.addRoute(...)
```

После исправления:

- `TunPlanner.plan(...)` формирует `addresses`, `routes`, `excludedRoutes`;
- `builder.addAddress(...)` используется для `addresses`;
- `builder.addRoute(...)` используется для `routes`;
- `builder.excludeRoute(...)` используется для `excludedRoutes` (API 33+).

Маршруты:

- API 33+: explicit `inet4RouteAddress`/`inet6RouteAddress`, fallback на `0.0.0.0/0` и `::/0`;
- API < 33: `inet4RouteRange`/`inet6RouteRange`.

Это устраняет ситуацию, когда TUN оставался без IP-адреса.

### 3.5. UI

`MainActivity`:

- `CONNECTED`/`CONNECTING` → кнопка `DISCONNECT`;
- `DISCONNECTING` → кнопка `DISCONNECTING…` и disabled;
- `ERROR` → `Connection failed`, кнопка `CONNECT` для повтора;
- `DISCONNECTED` → `Disconnected`.

При `onStart` Activity отправляет `ACTION_QUERY_STATUS` в сервис. Это важно, потому что broadcast о `CONNECTED` мог прийти, пока Activity была остановлена (например, во время системного диалога VPN-разрешения).

При отказе в VPN-разрешении UI получает `ERROR` и сообщение `VPN permission denied`.

При нажатии Disconnect UI ставит `DISCONNECTING`, но окончательный `DISCONNECTED` приходит только от сервиса.

### 3.6. Логирование и секреты

`VpnLog.sanitize()` заменяет:

- JSON-фрагменты `{...}` → `<config>`;
- share-link URI (`vless://`, `vmess://`, `trojan://`, `ss://`, `hysteria2://`, `tuic://`) → `<uri>`;
- UUID → `<uuid>`;
- `password=`, `uuid=`, `secret=`, `token=`, `pbk=`, `private_key=`, `auth=` → `key=***`;
- длинный Base64 (≥40 символов) → `<base64>`;
- схлопывает whitespace и ограничивает длину.

Все сообщения об ошибках старта/остановки/reload, debug-сообщения libbox, notification title/body и status broadcast проходят через санитайзер. Полные конфиги и URI в логи не пишутся.

---

## 4. Результаты тестов

### 4.1. Добавленные тесты

| Файл | Что проверяет |
|---|---|
| `VpnStateMachineTest` | Начальное состояние, duplicate connect, connect→connected, disconnect→disconnected, stop во время connect, retry после error, идемпотентность error |
| `VpnLogTest` | URI, UUID, password, JSON, Base64, `describe()`, обрезка |
| `TunPlannerTest` | Address не становится route, explicit routes, route ranges, excluded routes, отсутствие default route без адресов |

### 4.2. Фактический запуск

**Тесты не запускались.**

Причины:

- нет JDK (`java`, `javac` отсутствуют);
- нет Gradle runtime (`./gradlew --version` падает с `JAVA_HOME is not set`);
- нет `android/app/libs/libbox.aar`;
- нет Android SDK/NDK;
- нет устройства/эмулятора (`adb devices` пуст).

Следовательно, нельзя утверждать, что тесты проходят. Это ограничение среды, а не подтверждённый успех.

---

## 5. Результат Gradle-сборки

Команда:

```bash
cd android
./gradlew --version
```

Фактический результат:

```text
ERROR: JAVA_HOME is not set and no 'java' command could be found in your PATH.

Please set the JAVA_HOME variable in your environment to match the
location of your Java installation.
```

`./gradlew :app:assembleDebug` не запускался по той же причине. Дополнительно отсутствует `libbox.aar`, без которого `android/app/build.gradle.kts` падает на этапе конфигурации (`require(libboxAar.isFile)`).

**Debug APK не собран. Kotlin-компиляция не подтверждена.**

---

## 6. Известные ограничения

1. **Нет сборки и компиляции.** Статический review выполнен, но JDK/Gradle/SDK/NDK/AAR недоступны.
2. **Нет device-тестов.** Не проверены: `establish()`, DNS, IPv4/IPv6, `protect(fd)`, revoke, sleep/wake, Wi-Fi/cellular handover, повторный connect.
3. **Тихая смерть движка не детектируется.** `CommandServer` не даёт callback о `FATAL`; для этого нужен `CommandClient`/subscription, API которого нет в проверенном наборе. Ошибки старта/reload/остановки и запросы `serviceStop()` обрабатываются.
4. **POST_NOTIFICATIONS не добавлен.** На Android 13+ foreground-уведомление может быть не видно без runtime-разрешения. Это отдельная задача; в TASK 001 не расширялось.
5. **Xray/Hybrid не реализованы** — согласно условиям задания.
6. **Импорт подписок, Clash/YAML, persistence не реализованы** — согласно условиям задания.
7. **`libbox.aar` в Git не добавлялся.**
8. **Коммиты/push не выполнялись.**

---

## 7. Что осталось нереализованным

- Фактическая сборка `libbox.aar` и debug APK.
- Запуск unit-тестов.
- Device smoke test и проверка реального прохождения трафика.
- Runtime-запрос `POST_NOTIFICATIONS`.
- Детект неожиданного завершения движка через status subscription.
- Автоматическое восстановление после kill/restart.
- Xray/Hybrid, импорт подписок, persistence — вне TASK 001.

---

## 8. Критерии завершения TASK 001

Ниже разделены «реализовано в коде» и «подтверждено проверкой». Второй столбец не отмечается как выполненный без сборки/устройства.

| Критерий | Реализовано в коде | Подтверждено проверкой |
|---|---|---|
| VPN-разрешение Android обрабатывается | Да | Нет (device-тест не проводился) |
| VpnService запускается | Да | Нет (APK не собран) |
| TUN создаётся корректно | Да (исправлен `addAddress`) | Нет (device-тест не проводился) |
| libbox инициализируется | Да | Нет (AAR отсутствует) |
| CommandServer запускается | Да | Нет (AAR отсутствует) |
| sing-box получает корректную конфигурацию | Да (config + `checkConfig`) | Нет (рантайм не проверен) |
| Состояние соответствует реальному движку | Да (state machine + broadcast + query) | Нет (рантайм не проверен) |
| Отключение освобождает ресурсы | Да (идемпотентный cleanup) | Нет (рантайм не проверен) |
| Повторное подключение без конфликтов | Да (state machine) | Нет (тесты не запускались) |
| Ошибки обрабатываются | Да (start/TUN/config/CommandServer/reload/stop) | Нет (рантайм не проверен) |
| Debug APK успешно собирается | — | **Нет** (JDK/SDK/AAR отсутствуют) |
| Результаты документированы | Да | Да |

**Итог:** задание реализовано на уровне кода и документации, но **не может считаться полностью завершённым** до успешной сборки APK и device-проверки.

---

## 9. Рекомендации для следующего этапа

1. Предоставить окружение: JDK 17, Android SDK 35, NDK 28, Go 1.25.5, собранный `libbox.aar`.
2. Выполнить `./gradlew :app:testDebugUnitTest` и `./gradlew :app:assembleDebug`.
3. Устранить ошибки компиляции, если появятся (особенно сигнатуры gomobile-классов).
4. Провести device-тесты по чек-листу: connect, traffic, disconnect, reconnect, revoke, sleep/wake, смена сети.
5. Отдельной задачей добавить `POST_NOTIFICATIONS` и runtime-запрос.
6. Отдельной задачей добавить status subscription для детекта `FATAL`/неожиданного завершения движка.
7. Не переходить к Xray/Hybrid до подтверждения стабильного sing-box lifecycle на устройстве.
