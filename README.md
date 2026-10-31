# Hybrid Core 0.2.0 / Android migration preview

The project contains a native Kotlin/Jetpack Compose Android app scaffold in `android/`. The previous Qt 6 desktop client remains in `frontend/`; the Python FastAPI backend remains available for desktop/reference use.

## Android development

Start with [`android/README.md`](android/README.md). The app is still an integration preview: its screen, URI import shell and `VpnService` lifecycle are present, but it is not yet a functional VPN tunnel.

## Build sing-box libbox

The uploaded SagerNet `sing-box-testing` source snapshot, Cronet-Go reference archive and Xray Android ARM64/x86_64 archives are included under `vendor/`. Build scripts for Windows PowerShell and Linux/macOS are in `scripts/`. Read [`README_LIBBOX_BUILD_RU.md`](README_LIBBOX_BUILD_RU.md) before building.

The build scripts target the exact uploaded source snapshot, validate its Go/Cronet pins, use OpenJDK 17 and Android NDK 28.0.13004108, run the official `cmd/internal/build_libbox` builder, verify both AAR files and copy the main API-24 AAR into `android/app/libs/` for Gradle. `libbox-legacy.aar` is retained separately for an API-21 flavor.

**No AAR or APK has been built in this environment.** It currently lacks Android SDK/NDK and JDK 17, and its terminal cannot resolve the Go module proxy. The scripts and pinned input set are ready for a machine with the Android toolchain and network access.

## Important architecture decision

Android's `VpnService` owns the single active TUN lifecycle. Hybrid mode must route whole connections behind one TUN owner. Do not split packets from one TCP/UDP flow between independent engines. The provided Xray files are Android executable binaries, not Android AAR/JNI libraries; integration needs a separate validated process/JNI strategy.

The Android module now includes a Gradle 8.9 wrapper. Once SDK Platform 35, Build Tools 35.0.0 and JDK 17 are installed, a debug APK can be built with `scripts/build-android-debug.ps1` or `scripts/build-android-debug.sh`. The result is still a preview app until the TUN and engine adapters are implemented.
