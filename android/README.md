# Hybrid Core Android 0.1.0 preview

Android becomes the primary client platform. The previous Qt desktop application is retained in `../frontend` as a separate legacy desktop target; it is not part of the Android build.

## Android architecture

- Kotlin + Jetpack Compose UI.
- Android `VpnService` owns the OS VPN permission and lifecycle.
- Native engine integration is intended through sing-box `libbox` (Android AAR/JNI) and an Android-compatible Xray-core build.
- Only one component may own the Android TUN file descriptor. Hybrid routing must happen inside the selected primary engine/adapter and dispatch whole flows, never split a TCP flow between engines.
- Profile parsing currently imports common URI formats as a preview. It is not yet feature-equivalent to the Python desktop parser.
- Python FastAPI is retained as a desktop/reference backend only. It is not required or launched on Android.

## Build

Open this `android/` directory in Android Studio (JDK 17, Android SDK Platform 35, Build Tools 35.0.0 installed), sync Gradle, then run `app` on an Android 8.0+ device/emulator. CLI build: `./gradlew assembleDebug` (Windows: `gradlew.bat assembleDebug`). The wrapper pins Gradle 8.9, compatible with the project's Android Gradle Plugin 8.7.3.

### Build and add sing-box libbox

From the project root, install Go 1.25.5 (or a Go version with automatic toolchain download enabled), OpenJDK 17, Android SDK Platform 35, and Android NDK 28.0.13004108. Then run `scripts/build-libbox.ps1` on Windows or `scripts/build-libbox.sh` on Linux/macOS. Full steps are in [`../README_LIBBOX_BUILD_RU.md`](../README_LIBBOX_BUILD_RU.md).

The script verifies both AARs and copies only `libbox.aar` into `android/app/libs/`. This app has `minSdk = 26`, so it uses the main API-24 AAR. `libbox-legacy.aar` is kept as an output for a separate API-21 app flavor and must not be added beside the main AAR in the same variant.

## Current implementation boundary

This is an Android application scaffold, not a functioning VPN release yet. The UI, profile URI import shell, VPN permission request and foreground service lifecycle are present. The service does **not** establish a TUN interface or start sing-box/Xray yet. No engine binaries/AARs are bundled. Connect currently demonstrates the Android VPN consent/lifecycle path only; it must not be treated as a working tunnel.

## Required next engineering steps

1. Pin compatible sing-box/libbox and Xray versions and build/import Android artifacts for `arm64-v8a` and `x86_64` (optionally `armeabi-v7a`).
2. Implement a single TUN-FD handoff contract and lifecycle-safe engine adapter in the service.
3. Port the complete URI + Base64 + Clash YAML parser and profile storage to Android.
4. Add configuration generation, DNS/routing/TUN settings, traffic stats, logs, subscription refresh and secure credential storage.
5. Implement Hybrid flow routing and validate with real devices and real engine builds.
6. Add foreground-service policy compliance, notification actions, always-on VPN behavior, IPv6 handling, DNS leak tests and reconnect handling.

Do not copy desktop `sing-box` or `xray` executables into the APK. Android needs Android-targeted native libraries/artifacts and ABI packaging.
