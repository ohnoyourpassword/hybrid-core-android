# Технический аудит Hybrid Core Android

**Дата аудита:** 2026-12-12  
**Репозиторий:** `/home/dev/hybrid-core-android`  
**Ветка:** `main`  
**HEAD:** `d079532f2ab565f3142e6d1b8b387a89a895a6fa` — `Add settings screen` (2026-11-01)  
**Рабочее дерево:** чистое (`git status --short` пуст)  
**Режим:** read-only. Исходный код, Gradle-конфиги, зависимости и файлы репозитория не изменялись. Коммиты и push не выполнялись. Установка пакетов не выполнялась.

---

## 0. Легенда статусов

Используются только разрешённые статусы:

- `[IMPLEMENTED]` — функциональность присутствует в коде и подтверждена статическим анализом. Это **не** означает, что она проверена на устройстве или в рантайме.
- `[PARTIAL]` — реализовано частично либо реализовано с существенными ограничениями/оговорками.
- `[MISSING]` — функциональность отсутствует.
- `[UNVERIFIED]` — проверить не удалось из-за отсутствия инструментов, зависимостей, SDK, устройства или сети.
- `[FAILED]` — подтверждённая ошибка, делающая сценарий нерабочим (синтаксис, логика, конфигурация).

---

## 1. Краткое резюме

Репозиторий представляет собой **preview-проект из четырёх частей**:

1. **Android-приложение** (Kotlin + Jetpack Compose + `VpnService` + `libbox`).
2. **Python FastAPI backend** (управление профилями, подписками и процессами sing-box/Xray).
3. **Qt 6 desktop frontend** (legacy/reference).
4. **Vendor-архивы** (исходники sing-box, Cronet-Go, Android-бинарники Xray).

Главные выводы:

- **Backend — самая зрелая часть.** В нём есть реальное управление процессами sing-box/Xray, генерация конфигов, доменный Hybrid-режим, SQLite-хранилище, импорт подписок, SSRF-проверки и тесты. Но тесты в этой среде не запускались.
- **Android-приложение — частично рабочая интеграция sing-box.** Есть UI, импорт URI/Base64, `VpnService`, `CommandServer`, `PlatformInterface`, защита сокетов через `VpnService.protect()`. Однако обнаружена **подтверждённая логическая ошибка: адреса TUN добавляются как маршруты, а не как адреса интерфейса**. Кроме того, нет Xray/Hybrid, persist-хранилища, удалённых подписок, Clash/YAML/JSON, ping и статистики.
- **Qt frontend не компилируется** из-за двух строковых литералов с «сырым» переводом строки внутри `QStringLiteral(...)`.
- **Сборки APK/AAR не выполнялись**, AAR в репозитории отсутствует, Android SDK/NDK/JDK/Go/Gradle в среде нет.
- **Python-тесты не запускались**: отсутствуют `pyyaml`, `fastapi`, `httpx`, `pydantic`, `uvicorn`, `pytest`; установка запрещена условиями аудита.
- **Называть APK рабочим нельзя**: он не только не собран, но и содержит блокирующую логику TUN-адресов; поведение на устройстве не проверялось.

---

## 2. Методика и ограничения

### 2.1. Что делалось

- Прочитаны все Kotlin-исходники Android, `AndroidManifest.xml`, Gradle-файлы, ProGuard-правила, README-документы.
- Прочитаны все Python-модули backend и все тестовые файлы.
- Прочитаны C++/Qt-исходники frontend и `CMakeLists.txt`.
- Проверены CI-workflow, shell/PowerShell-скрипты сборки и проверки AAR/Xray.
- Распакован `vendor/sing-box-testing.zip` в `/tmp/hybrid-audit/singbox` и сверен фактический Go-API `PlatformInterface`, `TunOptions`, `CommandServerHandler`, формат DNS-настроек.
- Сверены контрольные суммы vendor-архивов с `manifest-libbox-build.json`.
- Проверено наличие инструментов в среде и отсутствие AAR/APK.
- Выполнен статический поиск секретов, TODO/FIXME/заглушек, ошибок строковых литералов.

### 2.2. Чего не делалось

- Не запускался Gradle, `assembleDebug`, `assembleRelease`.
- Не собирался `libbox.aar` (нет Go, JDK 17, Android SDK/NDK).
- Не устанавливался APK и не выполнялись device-тесты.
- Не запускались Python-тесты (нет зависимостей; установка запрещена).
- Не собирался Qt frontend (нет Qt/CMake).
- Не запускались Android-бинарники Xray (это Android ELF, а не host-бинарники).
- Не проверялась работа VPN/DNS/маршрутизации в реальной сети.

### 2.3. Важное ограничение статусов

`[IMPLEMENTED]` в этом отчёте означает «код присутствует и логически связен по статическому чтению», а не «проверено в работе». Все выводы о рантайме Android помечены `[UNVERIFIED]`, если они не следуют напрямую из кода.

---

## 3. Подтверждённые факты

### 3.1. Состояние репозитория

- Ветка `main`, HEAD `d079532`, 8 коммитов, рабочее дерево чистое.
- Последние коммиты: `d079532 Add settings screen`, `ed1119e Fix excluded route address conversion`, `88c1570 Fix IP prefix route handling`, `881f0a8 Integrate sing-box with Android VPN service`.
- `android/app/libs/libbox.aar` отсутствует; в каталоге только `README.md`.
- `artifacts/libbox/` содержит только `README.md`; AAR/APK намеренно не закоммичены (`.gitignore` исключает `artifacts/libbox/*.aar` и `android/app/libs/*.aar`).

### 3.2. Проверенная структура

- Android: 4 Kotlin-файла приложения (`MainActivity.kt`, `ProfileParser.kt`, `ProxyUriParser.kt`, `HybridVpnService.kt`, `SingBoxRuntime.kt`, `AndroidPlatformInterface.kt`) — всего ~963 строки в `data/` и `vpn/`.
- Backend: `main.py`, `engines.py`, `config_builder.py`, `parser.py`, `service.py`, `store.py`, `settings.py`, `models.py`.
- Тесты: 4 файла `unittest` (`test_api.py`, `test_core.py`, `test_engine_runtime.py`, `test_hardening.py`).
- Frontend: `main.cpp`, `api_client.cpp/.h`, `server_model.cpp/.h`, `main_window.cpp/.h`.
- Vendor: `sing-box-testing.zip`, `cronet-go-main.zip`, `xray-android-arm64-v8a.zip`, `xray-android-x86_64.zip`.

### 3.3. Проверка API libbox

- `AndroidPlatformInterface` реализует **все 28 методов** `PlatformInterface` из распакованного снимка `experimental/libbox/platform.go`. Проверка множества методов показала отсутствие пропусков.
- `GetHTTPProxyMatchDomain()` относится к интерфейсу `TunOptions` (`experimental/libbox/tun.go:38`), **а не** к `PlatformInterface`. Утверждение о «недостающем `getHTTPProxyMatchDomain` в `AndroidPlatformInterface`» **не подтверждается** и в отчёт как дефект не включается.
- `HybridVpnService` реализует все методы `CommandServerHandler` (`ServiceStop`, `ServiceReload`, `GetSystemProxyStatus`, `SetSystemProxyEnabled`, `TriggerNativeCrash`, `WriteDebugMessage`, `ConnectSSHAgent`).
- `StringBox` в снимке имеет поле `Value`; Kotlin-обращение `options.dnsMode.value` соответствует сгенерированному getter-у.

### 3.4. Проверка vendor-архивов

- SHA256 `vendor/sing-box-testing.zip` = `ddc143c44c9fc7298ad0ba0ad3a2ce9a940940ac0e2e38a4a71d2907d119fc83`, совпадает с `manifest-libbox-build.json`.
- `manifest-libbox-build.json` фиксирует Go `1.25.5`, NDK `28.0.13004108`, gomobile/gobind `v0.1.13`, Cronet-Go pin `b3c2ed82ac97b79cd051f7ec59ccbd2e014bb6de`.
- Xray-архивы содержат Android ELF-бинарник `xray`, `geoip.dat`, `geosite.dat`, `LICENSE`, `README.md`; это не AAR/JNI-библиотека.

### 3.5. Секреты

- При статическом поиске по tracked-файлам **не найдено** приватных ключей, keystore, паролей или токенов в открытом виде.
- Значения из тестовых/примерных конфигов в отчёт не переносятся.
- Отдельно отмечу: backend по дизайну хранит учётные данные профилей в SQLite и включает их в backup; это не «утечка секрета в репозиторий», а свойство архитектуры (см. BE-01, BE-05).

### 3.6. Подтверждённые дефекты

1. **TUN-адреса не назначаются** (`AndroidPlatformInterface.kt:164-165`, `:271-276`).
2. **Qt frontend содержит синтаксическую ошибку** (`frontend/src/main_window.cpp:665-666`, `:671-672`).
3. **Android не содержит Xray/Hybrid** (`HybridVpnService.kt:21-22`, `MainActivity.kt:225-227`).
4. **Android не сохраняет профили** (`MainActivity.kt:53-54`).
5. **Нет Android-тестов и проверки сборки в CI**.
6. **Чистый checkout не конфигурируется без `libbox.aar`** (`android/app/build.gradle.kts:38-42`).

---

## 4. Предположения (не подтверждено рантаймом)

1. Предполагается, что `libbox.aar` будет собран именно из `vendor/sing-box-testing.zip` (так утверждает `scripts/build-libbox.sh`), поэтому Java-API AAR совпадёт с проверенным Go-API. Компиляцией это не подтверждено.
2. Предполагается, что после исправления TUN-адресов sing-box сможет работать через `VpnService` на реальном устройстве. Это требует device-тестов.
3. Предполагается, что Python-тесты пройдут после установки зависимостей; в этой среде они не запускались.
4. Предполагается, что Xray можно интегрировать в Android по схеме backend (локальный SOCKS + sing-box TUN/маршрутизация), но это архитектурная рекомендация, а не проверенный факт.
5. Предполагается, что `android:exported="true"` для VPN-сервиса был выбран для системного bind; безопасность этого решения требует отдельной проверки на устройстве.

---

## 5. Компоненты: результаты проверки

### 5.1. Git и состав репозитория — `[IMPLEMENTED]`

Репозиторий целостен, рабочее дерево чистое, история из 8 коммитов. Все ключевые каталоги присутствуют. Секретов в tracked-файлах не обнаружено.

### 5.2. Android Gradle-сборка — `[PARTIAL]`

**Файл:** `android/app/build.gradle.kts`

- `compileSdk = 35`, `minSdk = 26`, `targetSdk = 35` (строки 9, 13, 14).
- Java/Kotlin target 17 (строки 27-30).
- Compose BOM `2024.12.01`, activity-compose `1.10.0`, material3, lifecycle, coroutines, okhttp (строки 44-53).
- ProGuard: `-keep class io.nekohasekai.** { *; }` и `com.hybridcore.app.vpn.**` — корректно для gomobile-классов.
- **Критично:** в блоке `dependencies` на этапе конфигурации выполняется `require(libboxAar.isFile)` (строки 38-42). Без `android/app/libs/libbox.aar` **любая** Gradle-задача, включая `./gradlew tasks`, завершится ошибкой конфигурации. Это ожидаемо по документации, но делает чистый checkout неконфигурируемым.
- `datastore-preferences` и `okhttp` объявлены, но в коде не используются; `lifecycle-viewmodel-compose` также не используется. Это не ошибка сборки, но признак незавершённых функций.

### 5.3. AndroidManifest — `[PARTIAL]`

**Файл:** `android/app/src/main/AndroidManifest.xml`

Присутствуют:

- `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` (строки 2-5).
- `HybridVpnService` с `BIND_VPN_SERVICE`, `foregroundServiceType="specialUse"`, `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` (строки 17-24).

Проблемы:

- **Нет `POST_NOTIFICATIONS`** (строки 2-5). При `targetSdk = 35` на Android 13+ уведомление foreground-сервиса не будет показано без runtime-разрешения. Сам сервис может продолжить работу, но пользователь не увидит статус; это ухудшает UX и диагностику.
- **`android:exported="true"` для сервиса** (строка 20) без проверки вызывающего. Другой app может отправить explicit intent `ACTION_START` с произвольным `EXTRA_PROFILE_URI` (см. `MainActivity.kt:123-127`), если VPN-разрешение уже выдано. Это риск принудительного подключения к чужому серверу.
- `usesCleartextTraffic="false"` (строка 10) сейчас не мешает, поскольку Android-приложение не делает HTTP-запросов; при добавлении удалённых подписок это придётся учитывать.

### 5.4. UI и состояние — `[PARTIAL]`

**Файл:** `android/app/src/main/java/com/hybridcore/app/MainActivity.kt`

Реализовано:

- Compose-экран `HomeScreen` со статусом, списком серверов, выбором и кнопкой Connect/Disconnect (строки 139-208).
- Импорт файла через `ActivityResultContracts.GetContent()` (строки 45-52).
- Запрос VPN-разрешения через `VpnService.prepare()` (строки 121-134).
- Приём статусов через `BroadcastReceiver` (строки 59-66, 96-110).
- Settings-экран (строки 211-248).

Ограничения:

- `importedProfiles` и `selectedId` — обычные `mutableStateOf` в Activity (строки 53-54). **Профили не сохраняются**: после смерти процесса/перезапуска список пуст.
- Нет ping/задержки, нет статистики трафика, нет логов engine в UI.
- Settings-экран **информационный**: Xray/Hybrid карточки отключены (строки 225-227), внизу прямо написано, что опции не активны (строки 242-245).

### 5.5. Импорт и парсинг — `[PARTIAL]`

**Файлы:** `ProfileParser.kt`, `ProxyUriParser.kt`

- `ProfileParser.parseText()` принимает только текст/Base64-список URI и режет по строкам (`ProfileParser.kt:5-13`).
- Поддержаны схемы: `vless`, `vmess`, `trojan`, `ss`, `shadowsocks`, `hysteria2`, `hy2`, `tuic` (`ProxyUriParser.kt:11`).
- Генерируется sing-box outbound + TUN + DNS + route (`ProxyUriParser.kt:68-118`).
- Для доменного адреса proxy добавлен bootstrap DNS `1.1.1.1` с `detour: direct`, чтобы не было DNS-loop (`ProxyUriParser.kt:91-106`, `:218-222`).

Ограничения:

- **Нет Clash YAML/JSON**, нет удалённой подписки по URL, нет автообновления. Это подтверждается кодом и README (`android/README.md`, раздел «Not yet implemented»).
- `decodeSubscription()` декодирует Base64 только если строка без `://` и без `\n` (`ProxyUriParser.kt:60-66`); многострочный Base64 останется как есть.
- `query()` использует `associate`, поэтому дублирующиеся query-параметры теряются (`ProxyUriParser.kt:288-293`).
- Для VMess ожидается чистый Base64-payload до `#` (`ProxyUriParser.kt:132-134`); нестандартные варианты могут не разобраться.
- Ошибки парсинга возвращают `null`/пустой список без детальной диагностики пользователю (`ProxyUriParser.kt:13-58`).

### 5.6. sing-box runtime — `[PARTIAL]`

**Файлы:** `SingBoxRuntime.kt`, `HybridVpnService.kt`

- `SingBoxRuntime.initialize()` вызывает `Libbox.setup()` с `basePath`, `workingPath`, `tempPath`, `fixAndroidStack = true`, `logMaxLines = 3000`, debug-флагом и platform metadata (`SingBoxRuntime.kt:19-53`).
- `checkConfig()` вызывает `Libbox.checkConfig()` (`SingBoxRuntime.kt:55-59`).
- `HybridVpnService` создаёт **один** `CommandServer` и **один** TUN (`HybridVpnService.kt:21-22`, `:51-77`).
- Конфиг строится из URI, проверяется и передаётся в `startOrReloadService()` (`HybridVpnService.kt:58-67`).
- Остановка закрывает сервис, command server, TUN и platform (`HybridVpnService.kt:79-109`).
- `onRevoke()` корректно останавливает движок (`HybridVpnService.kt:123-126`).

Ограничения:

- Нет Xray, нет Hybrid, нет переключения движков.
- Нет обработки `onTaskRemoved`, нет `setUnderlyingNetworks`, нет явной политики восстановления после kill.
- `serviceReload()` использует последний `activeConfig`; при ошибке reload только логирует (`HybridVpnService.kt:151-157`).
- `serviceStop()` и `stopEngine()` имеют гонки при остановке во время старта; на практике требует device-тестов.

### 5.7. PlatformInterface и TUN — `[FAILED]` (ключевой дефект)

**Файл:** `android/app/src/main/java/com/hybridcore/app/vpn/AndroidPlatformInterface.kt`

Что реализовано корректно:

- `VpnService.protect(fd)` для исходящих сокетов движка (`:46-48`).
- `getInterfaces()` собирает интерфейсы, адреса, DNS, gateway (`:90-125`).
- `startDefaultInterfaceMonitor()` регистрирует `NetworkCallback` (`:231-249`).
- `openTun()` создаёт `VpnService.Builder`, ставит MTU, DNS, маршруты, allowed/disallowed packages, HTTP proxy (`:156-217`).
- Реализованы все методы `PlatformInterface`.

**Дефект:** адреса TUN добавляются как маршруты, а не как адреса.

- В `openTun()`:
  - `addPrefixes(options.inet4Address, builder)` — строка 164;
  - `addPrefixes(options.inet6Address, builder)` — строка 165.
- helper `addPrefixes()`:
  - `builder.addRoute(prefix.address(), prefix.prefix())` — строки 271-276.
- `builder.addAddress(...)` **не вызывается нигде** в файле (проверено поиском).
- При этом `options.inet4Address`/`inet6Address` — это именно адреса интерфейса из `TunOptions.GetInet4Address()`/`GetInet6Address()` (в снимке `experimental/libbox/tun.go:81-88`).
- Конфиг задаёт адреса `172.19.0.1/30` и `fdfe:dcba:9876::1/126` (`ProxyUriParser.kt:85`), но они не назначаются интерфейсу.

**Последствия:** TUN не получает IPv4/IPv6-адрес. В зависимости от версии Android `VpnService.Builder.establish()` может отклонить конфигурацию или создать интерфейс без адреса; в любом случае маршрутизация/DNS через TUN будут нерабочими. Это блокирует реальный VPN-сценарий.

**Исправление:** разделить помощники:

- `addAddresses(iterator, builder)` → `builder.addAddress(prefix.address(), prefix.prefix())` для `inet4Address`/`inet6Address`;
- `addRoutes(iterator, builder)` → `builder.addRoute(...)` для `inet4RouteAddress`/`inet6RouteAddress`/`inet4RouteRange`/`inet6RouteRange`.

Не менять путь `inet4RouteRange` (строки 185-186), где `addRoute` корректен.

### 5.8. Xray и Hybrid на Android — `[MISSING]`

- `HybridVpnService` запускает только sing-box (`HybridVpnService.kt:21-22`, `:51-77`).
- В `MainActivity` Xray и Hybrid явно помечены как неинтегрированные (`MainActivity.kt:225-227`).
- В `android/README.md` прямо сказано: «Xray is not yet started by this Android service».
- В `vendor/` Xray присутствует только как Android ELF-бинарники, без AAR/JNI и без process-launcher.
- Hybrid-логика существует **только в backend** (`backend/engines.py:205-221`, `backend/config_builder.py:254-256`): Xray local SOCKS + sing-box TUN + доменные правила.

**Последствие:** Android-приложение не является Hybrid Core в смысле заявленного Hybrid-режима; это sing-box-only клиент.

### 5.9. Backend API — `[IMPLEMENTED]` / `[PARTIAL]`

**Файл:** `backend/main.py`

Реализованы endpoint-ы:

- `/api/health`, `/api/system`, `/api/engines` (строки 139-166).
- `/api/settings` GET/PUT (строки 169-182).
- `/api/subscriptions/import`, list, refresh, delete (строки 184-222).
- `/api/profiles`, `/api/profiles/{id}/ping` (строки 225-247).
- `/api/connect`, `/api/disconnect`, `/api/status`, `/api/logs` (строки 249-298).
- `/api/backup/export`, `/api/backup/import` (строки 301-317).

`/api/connect` выбирает режим, домены и TUN, подставляет пути бинарников, запускает runtime и обрабатывает ошибки (`main.py:249-273`).

Ограничения:

- **Нет аутентификации/токена.** API рассчитан на loopback; `scripts/start_backend.sh:9` запускает `uvicorn --host 127.0.0.1 --port 8765`. Если пользователь запустит с `--host 0.0.0.0`, API станет доступен в сети без авторизации.
- Нет rate limiting.
- Нет CSRF-защиты (для loopback-API это менее критично, но при открытии наружу — критично).
- Нет версионирования API/контракта.

### 5.10. Backend engine runtime — `[IMPLEMENTED]`

**Файл:** `backend/engines.py`

- `EngineRuntime.start()` поддерживает `sing-box`, `xray`, `hybrid` (`:145-243`).
- Для `xray`/`hybrid` проверяет поддержку протокола/транспорта (`:142-143`, `:161-167`).
- Для `hybrid` требует непустой список доменов (`:164`).
- Запускает Xray local SOCKS, ждёт порт, затем sing-box TUN с доменными правилами (`:205-221`).
- Для `xray + TUN` поднимает sing-box как TUN/SOCKS-адаптер (`:196-203`).
- Валидирует конфиги через `sing-box check` и `xray run -test` (`:97-105`).
- Останавливает процессы с `terminate()` → `kill()` и закрывает логи (`:250-270`).
- Конфиги пишутся атомарно с `0600` (`:59-80`).

Это соответствует описанию в `BUILD_REPORT.md`. Runtime не запускался (нет бинарников), поэтому статус «реализовано» статический.

### 5.11. Backend config builder — `[IMPLEMENTED]`

**Файл:** `backend/config_builder.py`

- Генерирует sing-box outbound для VLESS/VMess/Trojan/Shadowsocks/Hysteria2/TUIC (`:61-109`).
- Генерирует Xray outbound и stream settings (`:116-160`).
- Генерирует sing-box TUN inbound, DNS, route (`:163-284`).
- Hybrid: добавляет SOCKS-outbound `via-xray` и правило `domain_suffix` (`:254-256`).
- Xray config: SOCKS inbound, sniffing, outbound, DNS (`:286-340`).

Ограничения:

- Покрытие протоколов/транспортов неполное; неподдерживаемое должно явно падать.
- Hybrid — доменный, а не «50/50»; это корректно описано в `engines.py:231-232`.

### 5.12. Backend parser — `[PARTIAL]`

**Файл:** `backend/parser.py`

- Поддержаны URI VLESS/VMess/Trojan/Shadowsocks/Hysteria2/TUIC.
- Clash: `parse_clash_subscription()` читает `yaml.safe_load`, требует `proxies` (строки 319-338), `_parse_clash_proxy()` поддерживает ограниченный набор полей.
- Неподдерживаемые proxy пропускаются с накоплением ошибок; если не осталось ни одного — ошибка (`:326-338`).

Ограничения:

- Это не полный Clash-совместимый парсер; сложные транспорты/плагины могут не поддерживаться.
- `parse_clash_subscription` молча пропускает частично неподдерживаемые proxy, если есть хотя бы один валидный; пользователь не видит полного списка пропусков.

### 5.13. Backend persistence и безопасность — `[PARTIAL]`

**Файл:** `backend/store.py`

- SQLite-таблицы `profiles`, `subscriptions`, `subscription_profiles` (`:21-24`).
- Каталог `0700`, файл БД `0600` (`:17-28`).
- Профили хранятся как JSON в поле `payload` (`:45-64`), включая credentials.
- Export/import backup (`:124-150`).

Проблема:

- **Учётные данные хранятся в открытом виде** внутри SQLite. Права `0600` защищают от других пользователей ОС, но не от процессов того же пользователя, backup-копий и случайного копирования файла.
- Рекомендация: шифрование на уровне приложения (OS keyring / libsodium / Android Keystore на мобильной стороне), либо явное предупреждение и ротация.

### 5.14. Subscription fetch и SSRF — `[IMPLEMENTED]` / `[PARTIAL]`

**Файл:** `backend/service.py`

- Разрешены только `http`/`https`, запрещены userinfo и fragment (`:23-30`).
- Резолвит host и требует, чтобы **все** адреса были `is_global` (`:36-47`).
- Запрещает редиректы на приватные адреса, ограничивает 4 редиректами (`:51-61`).
- Ограничивает размер 2 МБ (`:63-72`).

Ограничения:

- Разрешён `http://` — трафик подписки может быть перехвачен/изменён.
- TOCTOU/DNS rebinding: адрес проверяется через `getaddrinfo`, затем `httpx` резолвит повторно; теоретически возможна подмена DNS между проверкой и запросом.
- Нет проверки `Content-Type`.

### 5.15. Qt frontend — `[FAILED]`

**Файл:** `frontend/src/main_window.cpp`

Подтверждённая синтаксическая ошибка C++:

- строки 665-666:
  ```cpp
  directDomainsEdit_->setPlaceholderText(QStringLiteral("local.example
  internal.example"));
  ```
- строки 671-672:
  ```cpp
  blockDomainsEdit_->setPlaceholderText(QStringLiteral("ads.example
  tracker.example"));
  ```

Внутри обычного строкового литерала стоит «сырой» перевод строки. По стандарту C++ строковый литерал не может содержать несэкранированный newline; компилятор выдаст ошибку вида `missing terminating " character`. Это **не** raw string literal (`R"(...)"`), поэтому многострочность недопустима.

**Последствие:** Qt frontend не компилируется. Это подтверждено статически; компилятор в среде отсутствует.

**Исправление:** заменить на `QStringLiteral("local.example\ninternal.example")` и `QStringLiteral("ads.example\ntracker.example")` (как сделано в строке 455) или использовать raw string literal.

Остальной frontend (API client, model, settings pages) статически выглядит связным, но не собирался.

### 5.16. CI — `[PARTIAL]`

- `.github/workflows/build-libbox.yml`: собирает AAR на Ubuntu 24.04, ставит Go 1.25.5, JDK 17, SDK 35, NDK 28.0.13004108, запускает `scripts/build-libbox.sh`, загружает `hybrid-core-libbox-all` (строки 1-110).
- `.github/workflows/build-android-apk.yml`: требует ручной input `libbox_run_id` (строки 5-9), скачивает artifact `hybrid-core-libbox-all` (строки 49-56), копирует AAR и запускает `:app:assembleDebug` (строки 58-68).
- **Нет workflow для Python-тестов**, нет Android unit/instrumentation tests, нет lint.
- APK-сборка не автоматизирована цепочкой «AAR → APK»: нужно вручную передать run id.

### 5.17. Тесты — `[UNVERIFIED]`

- 4 файла `unittest`, ~30+ тестов: API-контракт, парсеры, конфиги, engine runtime, hardening, SSRF, Xray DNS.
- Запуск невозможен: `pyyaml`, `fastapi`, `httpx`, `pydantic`, `uvicorn`, `pytest` отсутствуют. Установка запрещена.
- Тесты engine runtime используют fake-бинарники и не требуют реальных sing-box/Xray, но требуют импорта backend-модулей, а значит PyYAML/fastapi и т.д.
- **Ни один тест в этой среде не выполнялся.** Нельзя утверждать, что они проходят.

### 5.18. Vendor — `[IMPLEMENTED]`

- `sing-box-testing.zip` соответствует манифесту по SHA256.
- `build-libbox.sh` использует локальный ZIP, не клонирует ветку, проверяет Go/NDK/JDK и валидирует AAR через `verify-aar.py`.
- `verify-aar.py` проверяет `classes.jar`, `AndroidManifest.xml`, ABI и ELF machine/class.
- Xray-архивы проверяются `verify-xray.py` (ELF, PIE, interpreter, Android note).

---

## 6. Реестр проблем

### Сводная таблица

| ID | Статус | Компонент | Кратко |
|---|---|---|---|
| AND-01 | `[FAILED]` | Android TUN | Адреса TUN добавляются как маршруты, `addAddress` не вызывается |
| AND-02 | `[MISSING]` | Android engine | Xray/Hybrid не интегрированы |
| AND-03 | `[MISSING]` | Android state | Профили не сохраняются |
| AND-04 | `[MISSING]` | Android import | Нет remote subscription, Clash YAML/JSON, автообновления |
| AND-05 | `[MISSING]` | Android UI | Нет ping, статистики, логов engine |
| AND-06 | `[PARTIAL]` | Android UI | Settings — информационный, движки отключены |
| AND-07 | `[PARTIAL]` | Manifest | Нет `POST_NOTIFICATIONS` |
| AND-08 | `[PARTIAL]` | Manifest | VPN-сервис `exported=true` без проверки вызывающего |
| AND-09 | `[PARTIAL]` | Gradle | Чистый checkout не конфигурируется без AAR |
| AND-10 | `[PARTIAL]` | Android tests | Нет unit/instrumentation tests |
| AND-11 | `[PARTIAL]` | Gradle | Неиспользуемые зависимости |
| AND-12 | `[UNVERIFIED]` | Android runtime | Поведение TUN/DNS/fd на устройстве |
| AND-13 | `[UNVERIFIED]` | Android build | Компиляция Kotlin против AAR не выполнялась |
| BE-01 | `[PARTIAL]` | Storage | Учётные данные в SQLite в открытом виде |
| BE-02 | `[PARTIAL]` | API | Нет аутентификации; loopback только по скрипту |
| BE-03 | `[PARTIAL]` | Subscription | Разрешён HTTP, возможен DNS rebinding TOCTOU |
| BE-04 | `[UNVERIFIED]` | Tests | Python-тесты не запускались |
| BE-05 | `[PARTIAL]` | Backup | Backup содержит секреты (по дизайну, с предупреждением) |
| FE-01 | `[FAILED]` | Qt frontend | Сырой newline внутри `QStringLiteral` |
| FE-02 | `[UNVERIFIED]` | Qt frontend | Сборка Qt не выполнялась |
| CI-01 | `[PARTIAL]` | CI | APK workflow требует ручной `libbox_run_id` |
| CI-02 | `[PARTIAL]` | CI | Нет CI для тестов и Android-проверок |
| DOC-01 | `[PARTIAL]` | Docs | Документация частично устарела/противоречива |

---

### AND-01 — `[FAILED]` TUN-адреса не назначаются

- **Файл:** `android/app/src/main/java/com/hybridcore/app/vpn/AndroidPlatformInterface.kt`
- **Класс/функции:** `AndroidPlatformInterface.openTun()` (строки 156-217), `addPrefixes()` (строки 271-276).
- **Причина:** `openTun()` вызывает `addPrefixes(options.inet4Address, builder)` и `addPrefixes(options.inet6Address, builder)` (строки 164-165), а `addPrefixes()` вызывает `builder.addRoute(...)`, не `builder.addAddress(...)`.
- **Последствия:** интерфейс TUN не получает адрес; `establish()` может упасть или создать нерабочий интерфейс; маршрутизация и DNS через TUN не работают. Это блокирует основной сценарий VPN.
- **Исправление:** добавить отдельный helper `addAddresses()` с `builder.addAddress(prefix.address(), prefix.prefix())` для `inet4Address`/`inet6Address`; для `inet4RouteAddress`/`inet6RouteAddress`/`inet4RouteRange`/`inet6RouteRange` оставить `addRoute`. После исправления проверить на устройстве, что `ip addr` показывает адрес TUN и трафик идёт.

### AND-02 — `[MISSING]` Xray/Hybrid не интегрированы

- **Файлы:** `HybridVpnService.kt:21-22`, `:51-77`; `MainActivity.kt:225-227`; `android/README.md`.
- **Причина:** сервис создаёт один `CommandServer` sing-box; Xray отсутствует как runtime; Hybrid-логика есть только в backend.
- **Последствия:** Android-клиент не поддерживает Xray и Hybrid, хотя UI/документация упоминают их как будущие режимы.
- **Исправление:** выбрать стратегию: (а) локальный SOCKS Xray + sing-box TUN/маршрутизация, как в backend; (б) JNI/process-launcher для Xray. Сохранить одного владельца TUN; не поднимать второй VPN. До реализации явно скрыть/заблокировать режимы (частично уже сделано).

### AND-03 — `[MISSING]` Профили не сохраняются

- **Файл:** `MainActivity.kt:53-54`.
- **Причина:** `importedProfiles` и `selectedId` — `mutableStateOf` в Activity, без DataStore/Room/файла.
- **Последствия:** после перезапуска приложения или смерти процесса список серверов и выбранный профиль теряются.
- **Исправление:** сохранять профили в DataStore/Room; для секретов — в Android Keystore/EncryptedSharedPreferences; восстанавливать выбранный профиль.

### AND-04 — `[MISSING]` Нет удалённых подписок и Clash/JSON

- **Файлы:** `ProfileParser.kt:5-13`, `ProxyUriParser.kt:60-66`, `MainActivity.kt:45-52`.
- **Причина:** импорт только через файл и только URI/Base64-список; нет HTTP-клиента подписок, нет YAML/JSON-парсера.
- **Последствия:** Android-клиент не эквивалентен desktop/backend; нельзя вставить URL подписки, обновить её, импортировать Clash.
- **Исправление:** добавить HTTP-клиент с SSRF-проверками (аналог `backend/service.py`), YAML/JSON-парсер (порт `backend/parser.py`), хранение и периодическое обновление.

### AND-05 — `[MISSING]` Нет ping/статистики/логов

- **Файл:** `MainActivity.kt` (список серверов, строки 190-204).
- **Причина:** UI показывает только имя/протокол/хост/порт; нет проверки задержки, счётчиков, логов.
- **Последствия:** пользователь не видит доступность сервера и состояние трафика; сложно диагностировать.
- **Исправление:** добавить TCP/HTTP ping, статус последнего подключения, счётчики трафика из libbox, экран логов.

### AND-06 — `[PARTIAL]` Settings информационный

- **Файл:** `MainActivity.kt:211-248`.
- **Причина:** карточки Xray/Hybrid отключены; настройки не влияют на runtime.
- **Последствия:** UI может создавать впечатление наличия настроек, которых нет.
- **Исправление:** либо реализовать настройки (DNS, routing, MTU, engine), либо явно помечать как preview (сейчас частично сделано текстом внизу).

### AND-07 — `[PARTIAL]` Нет `POST_NOTIFICATIONS`

- **Файл:** `AndroidManifest.xml:2-5`.
- **Причина:** permission отсутствует; `targetSdk=35`.
- **Последствия:** на Android 13+ уведомление foreground-сервиса не отображается без runtime-разрешения; статус VPN не виден.
- **Исправление:** добавить `<uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>` и запросить разрешение в Activity; учесть отказ.

### AND-08 — `[PARTIAL]` VPN-сервис `exported=true`

- **Файл:** `AndroidManifest.xml:17-24`.
- **Причина:** сервис экспортирован, принимает explicit `ACTION_START` с `EXTRA_PROFILE_URI` (`MainActivity.kt:123-127`), не проверяет вызывающего.
- **Последствия:** стороннее приложение может инициировать подключение к произвольному серверу при уже выданном VPN-разрешении.
- **Исправление:** проверить необходимость `exported=true` для системного bind; если можно — `exported=false`. Иначе проверять package/signature вызывающего и игнорировать внешние `ACTION_START`.

### AND-09 — `[PARTIAL]` Чистый checkout не конфигурируется без AAR

- **Файл:** `android/app/build.gradle.kts:38-42`.
- **Причина:** `require(libboxAar.isFile)` в блоке `dependencies` выполняется на этапе конфигурации.
- **Последствия:** `./gradlew` падает до выполнения любых задач, если AAR не скачан. Это ожидаемо по документации, но плохо для воспроизводимости.
- **Исправление:** вынести проверку в отдельную задачу/`doFirst` или использовать Gradle property/remote artifact; в CI скачивать AAR до конфигурации (сейчас так и делается).

### AND-10 — `[PARTIAL]` Нет Android-тестов

- **Файлы:** в `android/` отсутствуют `src/test` и `src/androidTest`.
- **Последствия:** нет проверки парсера, config builder, lifecycle, TUN-логики.
- **Исправление:** добавить unit tests для `ProxyUriParser`/`ProfileParser`, instrumentation tests для `HybridVpnService`/`AndroidPlatformInterface` (по возможности), lint в CI.

### AND-11 — `[PARTIAL]` Неиспользуемые зависимости

- **Файл:** `android/app/build.gradle.kts:49-53`.
- **Причина:** `datastore-preferences`, `okhttp`, `lifecycle-viewmodel-compose` объявлены, но не используются.
- **Последствия:** лишний размер APK, путаница.
- **Исправление:** удалить или использовать по назначению.

### AND-12 — `[UNVERIFIED]` Рантайм TUN/DNS/fd

- **Файлы:** `AndroidPlatformInterface.kt`, `HybridVpnService.kt`.
- **Что не проверено:** поведение `establish()`, DNS hijack, IPv6, API < 33 route ranges, владение fd (double-close), `Libbox.findConnectionOwner`, переключение сетей, sleep/wake, revoke.
- **Причина:** нет устройства/эмулятора и собранного APK.
- **Исправление:** после AND-01 собрать APK и провести device-тесты по чек-листу из `android/README.md`.

### AND-13 — `[UNVERIFIED]` Компиляция Kotlin против AAR

- **Файлы:** все Kotlin-исходники.
- **Что не проверено:** сигнатуры сгенерированного Java API AAR, nullability, exceptions, фактические имена методов.
- **Причина:** AAR отсутствует, Gradle/JDK/SDK нет.
- **Исправление:** собрать AAR в CI и выполнить `:app:assembleDebug`; устранить ошибки компиляции.

### BE-01 — `[PARTIAL]` Учётные данные в SQLite в открытом виде

- **Файл:** `backend/store.py:21-28`, `:45-64`.
- **Причина:** JSON-профили с паролями/UUID хранятся в `payload` без шифрования; защита только `0600`.
- **Последствия:** компрометация файла/backup/процесса пользователя раскрывает все credentials.
- **Исправление:** шифрование at-rest (keyring/OS secret store), ротация, минимизация хранения.

### BE-02 — `[PARTIAL]` Нет аутентификации API

- **Файл:** `backend/main.py` (все endpoint-ы), `scripts/start_backend.sh:9`.
- **Причина:** API без токена; безопасность держится на bind `127.0.0.1`.
- **Последствия:** при запуске на `0.0.0.0` или через reverse proxy любой в сети получит доступ к управлению VPN и credentials.
- **Исправление:** токен/сессия, проверка `Origin`, явный отказ от внешнего bind, документация.

### BE-03 — `[PARTIAL]` HTTP-подписки и DNS rebinding

- **Файл:** `backend/service.py:23-47`, `:51-61`.
- **Причина:** разрешён `http`, проверка IP и последующий запрос разделены.
- **Последствия:** подмена контента по HTTP; теоретический SSRF через DNS rebinding.
- **Исправление:** требовать HTTPS по умолчанию, проверять IP на уровне соединения (custom transport), запретить redirects на не-global.

### BE-04 — `[UNVERIFIED]` Python-тесты

- **Файлы:** `tests/*.py`.
- **Причина:** отсутствуют зависимости; установка запрещена.
- **Последствия:** нельзя утверждать, что тесты проходят.
- **Исправление:** запустить в окружении с `pip install -e .` (или `requirements.txt`) и `python -m pytest` / `python -m unittest`.

### BE-05 — `[PARTIAL]` Backup содержит секреты

- **Файл:** `backend/main.py:301-311`.
- **Причина:** `includes_secrets: True`, `data: store.export_data()`.
- **Последствия:** файл backup — фактически секрет; при утечке раскрываются credentials.
- **Исправление:** предупреждение уже есть (строка 308); добавить шифрование backup паролем и явное подтверждение.

### FE-01 — `[FAILED]` Синтаксическая ошибка Qt

- **Файл:** `frontend/src/main_window.cpp:665-666`, `:671-672`.
- **Причина:** «сырой» newline внутри `QStringLiteral("...")`.
- **Последствия:** frontend не компилируется.
- **Исправление:** `\n` или raw string literal.

### FE-02 — `[UNVERIFIED]` Сборка Qt

- **Файл:** `frontend/CMakeLists.txt`.
- **Причина:** нет Qt/CMake.
- **Последствия:** нельзя проверить остальные ошибки компиляции/линковки.
- **Исправление:** собрать в окружении с Qt 6.4+.

### CI-01 — `[PARTIAL]` Ручной `libbox_run_id`

- **Файл:** `.github/workflows/build-android-apk.yml:5-9`, `:49-56`.
- **Причина:** APK workflow не связан с AAR workflow автоматически.
- **Последствия:** лишний ручной шаг, риск взять неверный run id.
- **Исправление:** `workflow_run`/`workflow_call` или единый pipeline.

### CI-02 — `[PARTIAL]` Нет CI для тестов

- **Файлы:** `.github/workflows/` (только build-libbox и build-android-apk).
- **Последствия:** Python-тесты и Android-проверки не выполняются автоматически.
- **Исправление:** добавить job с `pytest`/`unittest`, `./gradlew lint`, unit tests.

### DOC-01 — `[PARTIAL]` Документация частично устарела

- **Файлы:** `README.md`, `android/README.md`, `ANDROID_MIGRATION_REPORT.md`, `ANDROID_LIBBOX_INTEGRATION_RU.md`, `BUILD_REPORT.md`.
- **Причина:** документы писались на разных этапах; `ANDROID_MIGRATION_REPORT.md` говорит, что TUN/engine не реализованы, хотя код уже есть; `ANDROID_LIBBOX_INTEGRATION_RU.md` утверждает проверку сигнатур/компиляцию Kotlin, которую в этой среде подтвердить нельзя.
- **Последствия:** читатель может переоценить готовность.
- **Исправление:** синхронизировать статусы, явно разделить «код есть» / «собрано» / «проверено на устройстве».

---

## 7. Что не удалось проверить

| Проверка | Причина | Статус |
|---|---|---|
| `./gradlew :app:assembleDebug` | Нет JDK, Gradle, Android SDK/NDK, `libbox.aar` | `[UNVERIFIED]` |
| Сборка `libbox.aar` | Нет Go 1.25.5, JDK 17, NDK, сети | `[UNVERIFIED]` |
| Установка/запуск APK | Нет собранного APK и устройства | `[UNVERIFIED]` |
| Python-тесты | Нет `pyyaml`, `fastapi`, `httpx`, `pydantic`, `uvicorn`, `pytest` | `[UNVERIFIED]` |
| Qt-сборка | Нет Qt/CMake | `[UNVERIFIED]` |
| Запуск Xray | Android ELF, не host-бинарник | `[UNVERIFIED]` |
| Реальный VPN/DNS/маршрутизация | Нет устройства/сети | `[UNVERIFIED]` |
| Проверка AAR Java API | AAR отсутствует | `[UNVERIFIED]` |
| Проверка подписи/keystore | Нет keystore, release не собирался | `[UNVERIFIED]` |

---

## 8. Архитектурные рекомендации

1. **Сначала исправить TUN-адреса (AND-01).** Без этого любой дальнейший тест VPN бессмысленен.
2. **Один владелец TUN.** Не поднимать второй `VpnService`/TUN для Xray. Использовать схему backend: Xray local SOCKS + sing-box TUN/маршрутизация, либо JNI. Это уже зафиксировано в `README.md` и `android/README.md`.
3. **Разделить «есть код» и «работает».** Ввести матрицу: implemented / built / device-tested. Не называть APK рабочим по факту компиляции.
4. **Persist-слой.** DataStore/Room + Android Keystore для секретов; не хранить пароли в plaintext.
5. **Паритет парсеров.** Портировать Clash/YAML/JSON и remote subscription из backend, иначе Android останется урезанным.
6. **Безопасность API.** Токен, запрет внешнего bind, HTTPS для подписок, защита backup.
7. **CI-цепочка.** AAR → APK → tests/lint; убрать ручной run id.
8. **Документация.** Обновить статусы и убрать неподтверждённые утверждения о компиляции/проверке.

---

## 9. Следующие технические задачи (приоритет)

1. **P0:** Исправить `addAddress`/`addRoute` в `AndroidPlatformInterface.openTun()`; добавить unit-тест на формирование builder-вызовов (через abstraction/mock).
2. **P0:** Собрать `libbox.aar` и APK в CI; устранить ошибки компиляции Kotlin.
3. **P0:** Device smoke test: connect/disconnect, IPv4/IPv6, DNS, revoke, sleep/wake, Wi-Fi/cellular handover.
4. **P1:** Добавить `POST_NOTIFICATIONS` и runtime-запрос; проверить `exported` для VPN-сервиса.
5. **P1:** Persist-хранилище профилей и выбранного сервера.
6. **P1:** Импорт remote subscription + Clash YAML/JSON + периодическое обновление.
7. **P2:** Xray/Hybrid на Android по одной из архитектур; не ломать one-TUN ownership.
8. **P2:** Ping/статистика/логи engine.
9. **P2:** Python/Android тесты в CI, lint.
10. **P2:** Исправить Qt `QStringLiteral` (если frontend остаётся в проекте).
11. **P3:** Шифрование credentials/backup, токен API, HTTPS-подписки.

---

## 10. Заключение

- **Backend** — наиболее завершённая часть: реальные процессы, конфиги, Hybrid-маршрутизация, SQLite, SSRF-проверки, тесты (не запускались).
- **Android** — перспективная, но **не рабочая** интеграция: UI, импорт, `VpnService`, libbox lifecycle и `PlatformInterface` есть, но TUN-адреса не назначаются, Xray/Hybrid отсутствуют, persist/remote/Clash/ping/логи отсутствуют, device-тестов нет.
- **Qt frontend** — **не компилируется** из-за подтверждённой синтаксической ошибки.
- **Сборки и тесты** в этой среде не выполнялись; APK/AAR отсутствуют. Поэтому проект нельзя называть рабочим или production-ready.
- **Критический следующий шаг** — исправить AND-01, собрать APK и провести реальные device-тесты. До этого все остальные улучшения вторичны.

---

## Приложение A. Команды и результаты (кратко)

Выполнялись только read-only команды. Ключевые:

- `git status --short`, `git log --oneline`, `git rev-parse HEAD` — дерево чистое, HEAD `d079532`.
- `ls`, `find`, `wc -l`, `grep`, `nl -ba` — инвентаризация и точные номера строк.
- `unzip -l vendor/xray-android-*.zip`, `unzip -p ... README.md` — подтверждён состав Xray-архивов.
- `sha256sum vendor/*.zip` — сверка с `manifest-libbox-build.json`.
- `unzip` снимка sing-box в `/tmp/hybrid-audit/singbox` — проверка Go-API.
- `awk`/`grep` сравнение методов `PlatformInterface` и Kotlin-override — пропусков нет.
- `python3 -c "import yaml|fastapi|httpx|pydantic|uvicorn"` — все отсутствуют.
- `python3 -m pytest --version` — `No module named pytest`.
- `command -v java|javac|gradle|go|cmake|qmake` — не найдены.
- `git ls-files artifacts` — только `README.md`; AAR/APK отсутствуют.

## Приложение B. Проверенные файлы

**Android:** `MainActivity.kt`, `ProfileParser.kt`, `ProxyUriParser.kt`, `SingBoxRuntime.kt`, `HybridVpnService.kt`, `AndroidPlatformInterface.kt`, `AndroidManifest.xml`, `android/app/build.gradle.kts`, `android/build.gradle.kts`, `android/settings.gradle.kts`, `android/gradle/wrapper/gradle-wrapper.properties`, `proguard-rules.pro`, `res/values/strings.xml`, `android/README.md`, `android/app/libs/README.md`.

**Backend:** `main.py`, `engines.py`, `config_builder.py`, `parser.py`, `service.py`, `store.py`, `settings.py`, `models.py`, `__init__.py`, `requirements.txt`, `pyproject.toml`.

**Tests:** `test_api.py`, `test_core.py`, `test_engine_runtime.py`, `test_hardening.py`.

**Frontend:** `CMakeLists.txt`, `main.cpp`, `api_client.cpp/.h`, `server_model.cpp/.h`, `main_window.cpp/.h`.

**CI/scripts:** `.github/workflows/build-libbox.yml`, `.github/workflows/build-android-apk.yml`, `scripts/build-libbox.sh`, `scripts/build-libbox.ps1`, `scripts/verify-aar.py`, `scripts/verify-xray.py`, `scripts/build-android-debug.sh`, `scripts/build-android-debug.ps1`, `scripts/start_backend.sh`, `scripts/start_backend.ps1`.

**Vendor/docs:** `vendor/*.zip`, `manifest-libbox-build.json`, `README.md`, `README_LIBBOX_BUILD_RU.md`, `ANDROID_LIBBOX_INTEGRATION_RU.md`, `ANDROID_MIGRATION_REPORT.md`, `BUILD_REPORT.md`, `BUILD_PROGRESS_RU.md`.

---

**Аудит завершён. Изменения в исходный код не вносились. Коммиты и push не выполнялись.**
