# Local native engine libraries

`build-libbox.ps1` / `build-libbox.sh` copies the main SagerNet artifact here as `libbox.aar` after a successful build.

This app currently has `minSdk = 26`, so it uses the API-24 `libbox.aar`. Keep `libbox-legacy.aar` in `artifacts/libbox/` for API-21 builds; do not add both AAR variants to the same application variant.

The `.aar` is generated locally and is intentionally not committed to source control. Never place signing keystores or VPN secrets in this directory.
