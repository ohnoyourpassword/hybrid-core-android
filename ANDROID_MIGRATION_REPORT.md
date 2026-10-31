# Android migration report

## What changed
- Added a native Kotlin/Jetpack Compose Android app module.
- Added a dark minimal connection screen and server list.
- Added a basic URI importer for VLESS, VMess, Trojan, Shadowsocks, Hysteria2 and TUIC schemes.
- Added Android VPN permission flow and a foreground `VpnService` lifecycle shell.
- Documented the engine/TUN architecture and Android-specific work remaining.

## What is not done
- No sing-box `libbox` or Xray Android native artifact is bundled.
- The service does not create a TUN interface or run a proxy engine.
- The Android profile importer is not yet equivalent to the desktop parser and does not parse Clash YAML.
- No APK has been built or device-tested in this environment.

## Important architecture decision
Android's `VpnService` must own the TUN lifecycle. Desktop process-launch assumptions cannot be carried over unchanged. Native engines must be built for Android ABIs and integrated as libraries/JNI or through a supported Android wrapper. Hybrid mode must use one TUN owner and route complete independent flows between engines.
