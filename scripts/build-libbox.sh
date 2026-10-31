#!/usr/bin/env bash
set -Eeuo pipefail

# Build libbox.aar + libbox-legacy.aar from the exact SagerNet source ZIP
# bundled in ../vendor. No git clone or floating branch update is performed.

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ABI="${1:-all}" # all | arm64-v8a | x86_64
SOURCE_ZIP="${SING_BOX_ZIP:-$ROOT/vendor/sing-box-testing.zip}"
WORK_DIR="$ROOT/.build/libbox"
OUTPUT_DIR="$ROOT/artifacts/libbox"
EXPECTED_NDK="28.0.13004108"
GOMOBILE_VERSION="v0.1.13"
EXPECTED_SOURCE_SHA="ddc143c44c9fc7298ad0ba0ad3a2ce9a940940ac0e2e38a4a71d2907d119fc83"

fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
need() { command -v "$1" >/dev/null 2>&1 || fail "Required command not found: $1"; }

case "$ABI" in
  all) PLATFORM=""; REQUIRED_ABIS=(arm64-v8a x86_64) ;;
  arm64-v8a) PLATFORM="android/arm64"; REQUIRED_ABIS=(arm64-v8a) ;;
  x86_64) PLATFORM="android/amd64"; REQUIRED_ABIS=(x86_64) ;;
  *) fail "Usage: $0 [all|arm64-v8a|x86_64]" ;;
esac

need go
need java
need unzip
need python3

[[ -f "$SOURCE_ZIP" ]] || fail "Sing-box source ZIP not found: $SOURCE_ZIP"
SOURCE_SHA="$(sha256sum "$SOURCE_ZIP" | awk '{print $1}')"
[[ "$SOURCE_SHA" == "$EXPECTED_SOURCE_SHA" ]] || fail "Sing-box source ZIP SHA256 mismatch; expected $EXPECTED_SOURCE_SHA, got $SOURCE_SHA"

# Validate the companion Xray Android executables (inspection only, never execute them here).
python3 "$ROOT/scripts/verify-xray.py" "$ROOT/vendor/xray-android-arm64-v8a.zip" arm64-v8a
python3 "$ROOT/scripts/verify-xray.py" "$ROOT/vendor/xray-android-x86_64.zip" x86_64
SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
[[ -n "$SDK_ROOT" && -d "$SDK_ROOT" ]] || fail "Set ANDROID_SDK_ROOT to your installed Android SDK."
[[ -f "$SDK_ROOT/licenses/android-sdk-license" ]] || fail "Android SDK license missing. Run: sdkmanager --licenses"
NDK_DIR="$SDK_ROOT/ndk/$EXPECTED_NDK"
[[ -f "$NDK_DIR/source.properties" ]] || fail "Install Android NDK $EXPECTED_NDK using sdkmanager."
[[ -f "$SDK_ROOT/platforms/android-35/android.jar" ]] || fail "Install Android SDK Platform 35 using sdkmanager."

JAVA_VERSION="$(java --version 2>&1 | head -n 1)"
[[ "$JAVA_VERSION" == *"openjdk 17"* ]] || fail "This checkout explicitly requires OpenJDK 17; detected: $JAVA_VERSION"

export ANDROID_HOME="$SDK_ROOT"
export ANDROID_SDK_ROOT="$SDK_ROOT"
export ANDROID_NDK_HOME="$NDK_DIR"
export NDK="$NDK_DIR"
export GOTOOLCHAIN=go1.25.5

rm -rf "$WORK_DIR/unpacked"
mkdir -p "$WORK_DIR/unpacked" "$OUTPUT_DIR"
unzip -q "$SOURCE_ZIP" -d "$WORK_DIR/unpacked"

BUILD_MAIN="$(find "$WORK_DIR/unpacked" -path '*/cmd/internal/build_libbox/main.go' -print -quit)"
[[ -n "$BUILD_MAIN" ]] || fail "The source ZIP does not contain cmd/internal/build_libbox/main.go"
SOURCE_ROOT="$(dirname "$BUILD_MAIN")/../../.."
SOURCE_ROOT="$(cd "$SOURCE_ROOT" && pwd)"
[[ -f "$SOURCE_ROOT/go.mod" ]] || fail "Could not locate sing-box go.mod"

GO_DIRECTIVE="$(awk '$1=="go" {print $2; exit}' "$SOURCE_ROOT/go.mod")"
[[ "$GO_DIRECTIVE" == "1.25.5" ]] || fail "Unexpected Go directive '$GO_DIRECTIVE'; this build kit is pinned to source snapshot requiring 1.25.5."
CRONET_PIN="$(tr -d '\r\n' < "$SOURCE_ROOT/.github/CRONET_GO_VERSION")"
[[ ${#CRONET_PIN} -eq 40 ]] || fail "Invalid CRONET_GO_VERSION pin in source snapshot."
CRONET_SHORT="${CRONET_PIN:0:12}"
grep -Fq "github.com/sagernet/cronet-go v0.0.0-20261023060337-$CRONET_SHORT" "$SOURCE_ROOT/go.mod" || fail "Cronet-Go pin in go.mod does not match .github/CRONET_GO_VERSION."

printf 'Source: %s\n' "$SOURCE_ROOT"
printf 'Go directive: %s\nCronet-Go commit: %s\n' "$GO_DIRECTIVE" "$CRONET_PIN"
printf 'JDK: %s\nAndroid NDK: %s\nABI: %s\n' "$JAVA_VERSION" "$EXPECTED_NDK" "$ABI"

# Install SagerNet's tool fork outside the sing-box module, as required by
# Go's package@version install semantics. The source Makefile pins v0.1.13.
GOPATH_VALUE="$(go env GOPATH)"
export PATH="$GOPATH_VALUE/bin:$PATH"
(
  cd "$ROOT"
  go install "github.com/sagernet/gomobile/cmd/gomobile@$GOMOBILE_VERSION"
  go install "github.com/sagernet/gomobile/cmd/gobind@$GOMOBILE_VERSION"
)
command -v gomobile >/dev/null 2>&1 || fail "gomobile was not installed"
command -v gobind >/dev/null 2>&1 || fail "gobind was not installed"

cd "$SOURCE_ROOT"
# Running a Go command from the module root selects Go 1.25.5 via go.mod.
go version
gomobile init
go mod download

BUILD_ARGS=(run ./cmd/internal/build_libbox -target android)
if [[ -n "$PLATFORM" ]]; then
  BUILD_ARGS+=( -platform "$PLATFORM" )
fi
go "${BUILD_ARGS[@]}"

[[ -s "$SOURCE_ROOT/libbox.aar" ]] || fail "build_libbox returned without libbox.aar"
[[ -s "$SOURCE_ROOT/libbox-legacy.aar" ]] || fail "build_libbox returned without libbox-legacy.aar"
cp -f "$SOURCE_ROOT/libbox.aar" "$OUTPUT_DIR/libbox.aar"
cp -f "$SOURCE_ROOT/libbox-legacy.aar" "$OUTPUT_DIR/libbox-legacy.aar"

python3 "$ROOT/scripts/verify-aar.py" "$OUTPUT_DIR/libbox.aar" "${REQUIRED_ABIS[@]}"
python3 "$ROOT/scripts/verify-aar.py" "$OUTPUT_DIR/libbox-legacy.aar" "${REQUIRED_ABIS[@]}"

# This app has minSdk 26, so it consumes the API-24 main AAR only.
mkdir -p "$ROOT/android/app/libs"
cp -f "$OUTPUT_DIR/libbox.aar" "$ROOT/android/app/libs/libbox.aar"

sha256sum "$OUTPUT_DIR/libbox.aar" "$OUTPUT_DIR/libbox-legacy.aar" > "$OUTPUT_DIR/SHA256SUMS"
GO_VERSION="$(go version)"
cat > "$OUTPUT_DIR/build-info.txt" <<INFO
Hybrid Core libbox build
Source archive SHA256: $SOURCE_SHA
Go module directive: $GO_DIRECTIVE
Go runtime: $GO_VERSION
JDK: $JAVA_VERSION
Android NDK: $EXPECTED_NDK
Cronet-Go source commit pin: $CRONET_PIN
ABI selection: $ABI
SagerNet gomobile/gobind CLI: $GOMOBILE_VERSION
Artifacts: libbox.aar (Android API 24), libbox-legacy.aar (Android API 21)
The source ZIP has no .git metadata; upstream git describe version is unavailable.
INFO
printf '\nSUCCESS. Artifacts: %s\nMain AAR copied to: %s/android/app/libs/libbox.aar\n' "$OUTPUT_DIR" "$ROOT"
