# Интеграция sing-box в Hybrid Core (Android)

## Что подключено

- `libbox.aar` добавляется Gradle как локальная зависимость. Приложение использует основной AAR для Android API 24+, поскольку `minSdk = 26`.
- `libbox-legacy.aar` не добавляется в тот же модуль: в нём дублируется Java API основного AAR.
- `SingBoxRuntime` инициализирует libbox через `Libbox.setup()` и проверяет JSON через `Libbox.checkConfig()`.
- `AndroidPlatformInterface` реализует мост `PlatformInterface`, создаёт Android `VpnService.Builder` TUN и вызывает `VpnService.protect()` для сокетов движка.
- Для DNS добавлен отдельный direct bootstrap-resolver: доменное имя proxy-сервера разрешается независимо от основного DNS, который отправляется через proxy. Это предотвращает DNS bootstrap loop.
- `HybridVpnService` создаёт `CommandServer`, передаёт конфигурацию в `startOrReloadService()` и управляет остановкой.
- Импорт URI поддерживает VLESS, VMess, Trojan, Shadowsocks, Hysteria2 и TUIC. Поддержка сложных вариантов транспорта/плагинов ограничена; неподдерживаемый тип транспорта должен завершаться диагностируемой ошибкой.

## Важные ограничения этого этапа

1. Это первая реализация интеграции sing-box и Android TUN; она прошла проверку Kotlin-сигнатур против Java API собранного AAR и компиляцию Kotlin-файлов с Android framework stubs. Полноценную Gradle-сборку APK в этой среде выполнить не удалось: Android SDK здесь отсутствует, а загрузка Gradle wrapper блокируется сетевым DNS. APK workflow в GitHub Actions предназначен для полной проверки Gradle на runner. После сборки обязательны реальные тесты на устройстве: маршрутизация/DNS, переключение сетей, сон/пробуждение и отзыв VPN-разрешения.
2. Автоматическое перенаправление через root, bridge/root shell, локальный DNS transport и системный HTTP proxy пока не реализованы. Эти возможности явно отключены, а не имитируются.
3. Импорт подписки пока рассчитан на список URI в тексте или Base64-список; полноценная поддержка форматов YAML/JSON/remote subscription ещё не добавлена.
4. Hybrid Mode с Xray не включён. Сначала требуется стабильно запустить один движок через один TUN. Нельзя поднимать два независимых VPN туннеля.
5. Сборка APK требует локального `libbox.aar`; AAR намеренно не хранится в Git репозитории.

## Применение с телефона через Termux

Положить ZIP с интеграцией в `Download`, затем:

```bash
cd ~/hybrid_core
unzip -o ~/storage/downloads/hybrid_core_libbox_kotlin_integration_0.2.zip -d ~/hybrid_core
```

Убедиться, что локальный AAR на месте:

```bash
ls -lh android/app/libs/libbox.aar
```

AAR должен лежать локально, но не должен попадать в Git: он больше лимита GitHub на один файл и уже доступен как Actions Artifact.

Отправить Kotlin-код и workflow:

```bash
git add .github/workflows/build-android-apk.yml android/app/build.gradle.kts android/app/src/main android/app/libs/README.md android/README.md ANDROID_LIBBOX_INTEGRATION_RU.md
git commit -m "Integrate sing-box with Android VPN service"
git push
```

## Сборка APK на GitHub Actions

Найти Run ID успешной сборки AAR:

```bash
gh run list --workflow build-libbox.yml --limit 10 --json databaseId,conclusion,displayTitle
```

Выбрать ID запуска, у которого `conclusion` равно `success`, затем запустить сборку APK:

```bash
gh workflow run build-android-apk.yml -f libbox_run_id=ВСТАВЬ_RUN_ID
```

Проверить состояние:

```bash
gh run list --workflow build-android-apk.yml --limit 3
```

Когда запуск завершится успешно, получить APK:

```bash
gh run download ПОСЛЕДНИЙ_RUN_ID -n hybrid-core-android-debug-apk -D ~/storage/downloads/hybrid-core-apk
```

Альтернатива: открыть GitHub → Actions → `Build Hybrid Core Android APK` → Run workflow и вставить Run ID в поле `libbox_run_id`. APK появится в Artifacts.

Workflow скачивает `libbox.aar` из существующего Actions Artifact, поэтому AAR не нужно коммитить в Git.

## Локальное подключение AAR

Для локальной сборки положить `libbox.aar` в `android/app/libs/libbox.aar`. Не добавлять `libbox-legacy.aar` в этот же модуль.
