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

# NOTE: The `cargo ndk build` step above already generated the Kotlin bindings
# via `core/build.rs` (which calls `uniffi_bindgen::generate_bindings`). There
# is no separate `uniffi-bindgen` CLI step: the standalone `uniffi-bindgen-cli`
# crate is not published for the 0.27.x series, so the `uniffi_bindgen` library
# is invoked directly from the build script.
echo ">> Bindings written to app/src/main/kotlin/uniffi/aeron_core/ (by core/build.rs)"
