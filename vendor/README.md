# Vendored build inputs

These archives were supplied in this conversation and are included here to keep the Hybrid Core build inputs together.

| File | Purpose | SHA256 |
|---|---|---|
| `sing-box-testing.zip` | SagerNet sing-box source snapshot used to build `libbox.aar` | `ddc143c44c9fc7298ad0ba0ad3a2ce9a940940ac0e2e38a4a71d2907d119fc83` |
| `cronet-go-main.zip` | Cronet-Go source reference; actual module versions used by the build are pinned in sing-box `go.mod`/`go.sum` | `6595b4d5a2c61683f4b3bf573461f04bb949612ea094fae238c5fd00058c9506` |
| `xray-android-arm64-v8a.zip` | Xray Android ARM64 executable + geo databases + license/readme | `1be0ea7dc4fd967b7dd784d9d8281aab19da3bfc5d78c2da7dcb7d690e25299f` |
| `xray-android-x86_64.zip` | Xray Android x86_64 executable + geo databases + license/readme | `7fda59f39c06308c82c3c873590febcfd8acb2db29431eea1459d86408d44618` |

Xray archives were structurally inspected: each contains an ELF64 PIE executable with the expected architecture and `/system/bin/linker64` interpreter. They were not executed and are not yet integrated into the APK.
