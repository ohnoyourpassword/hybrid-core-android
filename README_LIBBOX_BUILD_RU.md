# Сборка sing-box libbox для Hybrid Core (Android)

Документ относится к приложенному снимку исходников SagerNet `sing-box-testing.zip`, а не к произвольной будущей версии ветки `testing`.

## Что проверено непосредственно в загруженном исходном коде

- `go.mod` содержит директиву `go 1.25.5`.
- `cmd/internal/build_libbox/main.go` жёстко проверяет строку `openjdk 17` в выводе `java --version`.
- `cmd/internal/build_shared/sdk.go` ищет Android SDK по `ANDROID_HOME`, `$HOME/Android/Sdk` и другим стандартным местам. Для NDK предпочитает **28.0.13004108**; при отсутствии этой версии выбирает более новую с предупреждением.
- Для `libbox.aar` используется Android API 24. Для `libbox-legacy.aar` используется API 21 и исключается `with_naive_outbound`.
- `Makefile` устанавливает SagerNet gomobile/gobind CLI версии **v0.1.13**.
- `go.mod` при этом требует Go-пакет `github.com/sagernet/gomobile v0.1.12`. Это отдельная зависимость, не опечатка в скрипте.
- `build_libbox` сам задаёт теги. `TAGS=...` из старого гайда этот список не переопределяет.
- Снимок ZIP не содержит `.git`. `build_shared.ReadTag()` поэтому не сможет определить Git-тег и использует `unknown` для linker metadata. Само по себе это не блокирует сборку.
- В `.github/CRONET_GO_VERSION` записан commit `b3c2ed82ac97b79cd051f7ec59ccbd2e014bb6de`. `go.mod` закрепляет соответствующий модуль Cronet-Go как `v0.0.0-20261023060337-b3c2ed82ac97`. Go также закрепляет отдельные модули `cronet-go/lib/android_*` на версии `...d5437a0df01a`; они скачиваются Go Modules согласно `go.mod`/`go.sum`.

## Теги, которые реально включает этот снимок

Основная библиотека включает `with_quic`, `with_wireguard`, `with_utls`, `with_naive_outbound`, `with_clash_api`, `with_usbip`, `with_openvpn`, `with_openconnect`, `badlinkname`, `tfogo_checklinkname0`, `with_tailscale` и набор `ts_omit_*` из исходника. Legacy-библиотека исключает `with_naive_outbound`.

`with_dhcp` и `grpcnotrace` лежат в `darwinTags`, то есть относятся к Apple-сборке. В Android-ветке этого файла нет `with_grpc`. Поэтому не добавляйте эти теги через `export TAGS`: это не та точка настройки.

## Требования к машине сборки

Установить:

1. Go toolchain **ровно 1.25.5**. Скрипты задают `GOTOOLCHAIN=go1.25.5`, поэтому при отсутствии нужного toolchain Go скачает его из `proxy.golang.org`; без доступа к сети этот этап не пройдёт.
2. OpenJDK 17 (лучше Temurin/OpenJDK, не произвольный JRE).
3. Android SDK Platform 35.
4. Android Build Tools 35.0.0 (для APK).
5. Android NDK **28.0.13004108**.
6. Принятые Android SDK licenses.
7. Python 3 для проверки AAR после сборки.

SDK Manager команды:

```bash
sdkmanager --licenses
sdkmanager "platforms;android-35" "build-tools;35.0.0" "ndk;28.0.13004108"
```

Установить `JAVA_HOME`, `ANDROID_HOME` и `ANDROID_SDK_ROOT`. Скрипт сам выставит `ANDROID_NDK_HOME` и `NDK` на NDK 28.0.13004108.

## Сборка в Windows PowerShell

Из корня Hybrid Core:

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-17"
$env:ANDROID_SDK_ROOT = "$env:LOCALAPPDATA\Android\Sdk"
$env:ANDROID_HOME = $env:ANDROID_SDK_ROOT
$env:GOTOOLCHAIN = "go1.25.5"

Set-ExecutionPolicy -Scope Process Bypass
.\scripts\build-libbox.ps1 -Abi all
```

Режимы ABI:

```powershell
.\scripts\build-libbox.ps1 -Abi arm64-v8a
.\scripts\build-libbox.ps1 -Abi x86_64
.\scripts\build-libbox.ps1 -Abi all
```

## Сборка в Linux/macOS

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"
export ANDROID_HOME="$ANDROID_SDK_ROOT"
export GOTOOLCHAIN=go1.25.5

./scripts/build-libbox.sh all
# или только один ABI:
./scripts/build-libbox.sh arm64-v8a
./scripts/build-libbox.sh x86_64
```

Скрипты распаковывают зафиксированный ZIP в `.build/libbox`, ставят SagerNet `gomobile`/`gobind` v0.1.13, запускают `gomobile init`, загружают Go-модули и исполняют штатный `go run ./cmd/internal/build_libbox -target android`. Для одного ABI скрипт передаёт `-platform android/arm64` или `-platform android/amd64`.

Архивы Xray для `arm64-v8a` и `x86_64` тоже включены в `vendor/`; скрипт проверяет ELF-архитектуру, PIE-тип и Android linker, но не запускает их и не кладёт в APK. При первичном анализе `file` также показал Android API 24 и NDK r28b для обоих файлов. Архив `vendor/cronet-go-main.zip` оставлен в комплекте для изучения и сверки. Сборка использует не случайную локальную папку Cronet-Go, а версии модулей, записанные в `sing-box/go.mod` и `go.sum`, включая commit pin из `.github/CRONET_GO_VERSION`.

## Результат

После успешной сборки:

- `artifacts/libbox/libbox.aar` — основной AAR, Android API 24;
- `artifacts/libbox/libbox-legacy.aar` — legacy AAR, Android API 21, без Naive outbound;
- `artifacts/libbox/SHA256SUMS` — SHA256 файлов;
- `artifacts/libbox/build-info.txt` — параметры сборки.

Отдельные проверки загруженных Xray-архивов можно запустить так:

```bash
python3 scripts/verify-xray.py vendor/xray-android-arm64-v8a.zip arm64-v8a
python3 scripts/verify-xray.py vendor/xray-android-x86_64.zip x86_64
```

Скрипт проверяет ZIP-структуру AAR, `classes.jar`, Android manifest, ELF machine type и запрошенные ABI. Основной `libbox.aar` дополнительно копируется в `android/app/libs/libbox.aar`.

Текущий Hybrid Core Android-проект имеет `minSdk = 26`, поэтому Gradle подключает **только основной `libbox.aar`**. Не кладите `libbox.aar` и `libbox-legacy.aar` одновременно в зависимости одного app-варианта: это два варианта одной библиотеки с дублируемыми Java/JNI-классами.

## Сборка Android debug APK

После успешной сборки AAR и установки Build Tools 35.0.0:

```powershell
.\scripts\build-android-debug.ps1
```

Linux/macOS:

```bash
./scripts/build-android-debug.sh
```

Также можно открыть `android/` в Android Studio. Gradle Wrapper закреплён на версии 8.9. APK будет preview-сборкой: добавление AAR в Gradle ещё не реализует запуск ядра и VPN-туннеля.

## Важные ограничения

- Сборка AAR не равна готовому VPN. После неё ещё нужно реализовать `CommandServer`, `PlatformInterface.openTun`, TUN FD lifecycle, настройки маршрутов/DNS и управление конфигурацией. В загруженном SFA-проекте есть рабочие примеры этих API; их следует портировать выборочно, не копируя UI и signing keystore.
- Переданный Xray — Android ELF executable, не AAR. Он не может быть передан в Gradle как Android JNI library без отдельного решения по запуску и процессной изоляции. На Android 10+ запуск исполняемых файлов из приватного каталога приложения ограничен; этот способ нельзя считать готовой интеграцией без проверки на устройстве. Для надёжного Hybrid режима предпочтительнее завернуть Xray в поддерживаемый Android/JNI/Go binding либо использовать его как отдельный локальный proxy process после проверки способа запуска.
- Android даёт приложению один активный VPN-интерфейс на пользователя. Гибридная маршрутизация должна работать за одним `VpnService` и делить целые соединения между движками, а не посылать отдельные пакеты одного TCP-соединения в разные ядра.
- Не копируйте `release.keystore` из исходников SFA. В Hybrid Core его нет и не должно быть.
- Лицензии и обязательства при распространении sing-box/Xray/Cronet-Go нужно проверить перед публикацией приложения.

## Если сборка падает

Скрипты останавливаются на первом существенном сбое. Сохраняйте полный терминальный вывод. Частые причины:

- `go: downloading go1.25.5` не удаётся: сеть/прокси блокирует Go toolchain download;
- `android SDK not found`: не установлен `ANDROID_HOME` либо не принята лицензия `android-sdk-license`;
- `android NDK not found`: отсутствует NDK 28.0.13004108;
- `java version should be openjdk 17`: выбрана не JDK 17;
- `gomobile init` fails: проверьте JDK, SDK, NDK и ABI host tools.
