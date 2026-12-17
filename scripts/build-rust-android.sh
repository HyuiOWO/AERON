#!/usr/bin/env bash
#
# Build the AERON Rust core for Android and generate the Kotlin (UniFFI)
# bindings, placing the resulting .so libraries and .kt file into the app
# module. Used both by local developers and by the GitHub Actions build.
#
# Requirements (installed automatically in CI):
#   - Rust + cargo + cargo-ndk
#   - Android NDK (point ANDROID_NDK_HOME / NDK_HOME at it)
#
set -euo pipefail
cd "$(dirname "$0")/.."

TARGETS="${AERON_ABI:-arm64-v8a armeabi-v7a}"
NDK_HOME="${ANDROID_NDK_HOME:-${NDK_HOME:-${ANDROID_HOME:-$HOME/Android/Sdk}/ndk-bundle}}"
OUT="app/src/main/jniLibs"
BINDINGS_TMP="$(mktemp -d)"

if [ ! -d "$NDK_HOME" ]; then
  echo "ERROR: Android NDK not found at $NDK_HOME (set ANDROID_NDK_HOME)." >&2
  exit 1
fi
export ANDROID_NDK_HOME="$NDK_HOME"
export NDK_HOME="$NDK_HOME"

echo ">> Building Rust core for Android: $TARGETS"
TARGET_ARGS=""
for t in $TARGETS; do TARGET_ARGS="$TARGET_ARGS -t $t"; done
( cd core && cargo ndk $TARGET_ARGS -o "../$OUT" build --release )

echo ">> Generating Kotlin bindings from metadata"
LIB="$OUT/arm64-v8a/libuniffi_aeron_core.so"
if [ ! -f "$LIB" ]; then
  # Fall back to the first available ABI if arm64 was not built.
  LIB="$(find "$OUT" -name 'libuniffi_aeron_core.so' | head -n1)"
fi
# `uniffi-bindgen` must be installed separately: `cargo install uniffi-bindgen-cli --version 0.27`
uniffi-bindgen generate --library "$LIB" --language kotlin --out-dir "$BINDINGS_TMP"

mkdir -p app/src/main/kotlin/uniffi/aeron_core
find "$BINDINGS_TMP" -name '*.kt' -exec cp {} app/src/main/kotlin/uniffi/aeron_core/ \;
echo ">> Bindings written to app/src/main/kotlin/uniffi/aeron_core/"
