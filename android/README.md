# Hybrid Core Android

Android is the primary client platform. The previous Qt desktop application and Python backend remain separate legacy/reference targets and are not launched by the Android app.

## Android architecture

- Kotlin + Jetpack Compose UI.
- Android `VpnService` owns the single OS VPN permission, foreground-service lifecycle and TUN file descriptor.
- SagerNet `libbox.aar` is called through its generated Java API (`Libbox`, `CommandServer`, `PlatformInterface`).
- `AndroidPlatformInterface` creates the Android `VpnService.Builder` TUN and protects outbound engine sockets to prevent VPN loops.
- `HybridVpnService` starts/stops one sing-box `CommandServer` and passes the profile-derived JSON configuration to `startOrReloadService()`.
- Xray is not yet started by this Android service. Hybrid mode must later dispatch complete connections between engines while preserving this one-TUN ownership model.
- Python FastAPI is retained as a desktop/reference backend only. It is not required or launched on Android.

## Build

The project uses JDK 17, Android SDK Platform 35, Build Tools 35.0.0, Android Gradle Plugin 8.7.3 and Gradle 8.9. Run `./gradlew :app:assembleDebug` from this directory once `app/libs/libbox.aar` is available.

The app has `minSdk = 26`, so it uses the main `libbox.aar` (Android API 24+). Do not package `libbox-legacy.aar` beside it: both AARs contain the same generated Java classes. The legacy AAR is intended for a separate app variant with a lower minimum API level.

The all-ABI AAR may exceed GitHub's 100 MB per-file Git limit, so it is not committed to this repository. Use the `Build Hybrid Core Android APK` workflow to download `libbox.aar` from a successful AAR-build run and compile the APK. Instructions are in [`../ANDROID_LIBBOX_INTEGRATION_RU.md`](../ANDROID_LIBBOX_INTEGRATION_RU.md).

## Current implementation boundary

This is the first real sing-box + Android TUN integration stage, not a release-ready VPN client. It includes engine setup, JSON validation, a `CommandServer` lifecycle, a `PlatformInterface` implementation and profile-link conversion for VLESS, VMess, Trojan, Shadowsocks, Hysteria2 and TUIC. Actual connection behavior still must be verified on physical Android devices.

Not yet implemented: Xray runtime, hybrid flow dispatch, complete Clash/YAML/JSON subscription support, remote subscription refresh, profile persistence, traffic statistics, detailed engine logs, system proxy mode, root-only bridge/auto-redirect and advanced DNS platform integrations. Unsupported shell/root capabilities are deliberately disabled rather than falsely advertised.

Before calling this production-ready, test at least: connect/disconnect, invalid credentials/configuration, IPv4 and IPv6, DNS resolution and leak behavior, mobile/Wi-Fi handover, sleep/wake, battery restrictions, revoking VPN permission and process recreation.
