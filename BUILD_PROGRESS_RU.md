# Hybrid Core Android — отчёт о выполненной работе

Дата проверки: 31 октября 2026 г.

## Что изменено в проекте

- Добавлены воспроизводимые сценарии `scripts/build-libbox.ps1` и `scripts/build-libbox.sh`.
- Добавлена проверка структуры AAR и ELF ABI: `scripts/verify-aar.py`.
- Добавлена проверка Xray Android executable ZIP без запуска бинарников: `scripts/verify-xray.py`.
- В `vendor/` собраны загруженные входные архивы sing-box, Cronet-Go и Xray ARM64/x86_64.
- Добавлен manifest с версиями, commit pin и SHA256 исходного снимка.
- Добавлен GitHub Actions workflow `.github/workflows/build-libbox.yml` для сборки AAR и debug APK на runner с Go/JDK/Android SDK/NDK.
- Добавлен Gradle Wrapper 8.9 и скрипты `scripts/build-android-debug.ps1` / `scripts/build-android-debug.sh`.
- Android Gradle подключает локальный `app/libs/libbox.aar`, если этот файл уже собран. Для текущего `minSdk=26` используется основной AAR; legacy AAR не подключается в тот же variant.
- Добавлены keep rules для сгенерированных gomobile-классов.

## Подтверждено по загруженному sing-box snapshot

| Параметр | Фактическое значение |
|---|---|
| Go directive | `1.25.5` |
| Java check внутри `build_libbox` | строго `openjdk 17` |
| Предпочитаемый NDK | `28.0.13004108` |
| Основной AAR | Android API 24 |
| Legacy AAR | Android API 21 |
| Legacy tags | исключён `with_naive_outbound` |
| Gomobile/gobind CLI из Makefile | `v0.1.13` |
| gomobile module в `go.mod` | `v0.1.12` |
| Cronet-Go commit pin | `b3c2ed82ac97b79cd051f7ec59ccbd2e014bb6de` |

Теги генерируются непосредственно `cmd/internal/build_libbox/main.go`; внешняя переменная `TAGS` не используется как override. Android-теги отличаются от Apple: `with_dhcp`/`grpcnotrace` принадлежат Apple build path, а не Android.

Снимок sing-box пришёл ZIP-архивом без `.git`. Поэтому `git describe --tags` не даст версию upstream и linker metadata будет `unknown`. Build script сохраняет SHA256 ZIP, чтобы зафиксировать именно этот снимок.

## Проверки, которые выполнены здесь

- `python3 -m pytest -q`: **33 passed, 4 subtests passed**.
- `bash -n scripts/build-libbox.sh`: успешно.
- `py_compile` для обоих Python-валидаторов: успешно.
- `verify-aar.py` прогнан на синтетическом тестовом AAR: структура, Java classes и ELF ABI проверены. Это тест валидатора, не результат реальной сборки libbox.
- `verify-xray.py` проверил оба загруженных Xray ZIP:
  - ARM64: ELF64 PIE, `AArch64`, Android API note 24, interpreter `/system/bin/linker64`;
  - x86_64: ELF64 PIE, `x86-64`, Android API note 24, interpreter `/system/bin/linker64`.
  Оба файла динамически зависят только от стандартных Android `liblog.so`, `libdl.so`, `libc.so`. Сами бинарники не запускались.

## Что не удалось выполнить в этой среде

Настоящий `libbox.aar` здесь не собран. Причины проверены:

- установлен Go `1.23.2`, а исходник требует `1.25.5`;
- попытка автоматического выбора Go 1.25.5 завершилась ошибкой DNS при скачивании `golang.org/toolchain` с `proxy.golang.org`;
- Android SDK и NDK не установлены;
- доступна Java 21, а код сборщика отвергает любую версию, кроме OpenJDK 17;
- установленного Gradle/Android SDK для APK-сборки также нет; wrapper добавлен, но фактический Gradle sync/assemble здесь не выполнялся.

Поэтому никакие файлы `libbox.aar`, `libbox-legacy.aar` или APK не выдаются за созданные. Build kit настроен так, чтобы сборка проходила на машине с нужными инструментами и сетью.

## Следующий реальный этап разработки

1. Запустить один из build scripts на машине с Go 1.25.5, OpenJDK 17, SDK Platform 35 и NDK 28.0.13004108.
2. Получить и проверить два AAR.
3. Подключить `CommandServer` и `PlatformInterface` sing-box в `HybridVpnService`; перенести минимально необходимые Android callbacks из SagerNet SFA, а не его интерфейс или ключ подписи.
4. Реализовать `openTun(TunOptions)` через Android `VpnService.Builder` и передать FD ядру; проверить start/stop/revoke/reconnect.
5. Отдельно интегрировать Xray. Загруженный Xray — PIE executable, а не JNI library; способ его запуска в APK должен быть протестирован на Android 10+ перед тем, как считать движок встроенным.
6. Только после двух одиночных рабочих движков проектировать Hybrid: sing-box остаётся единственным TUN owner, а Xray принимает целые соединения через локальный proxy inbound/outbound. Никакого разбиения одного TCP flow между движками.
