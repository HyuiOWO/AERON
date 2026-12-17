#!/usr/bin/env bash
# Post-create setup for the AERON dev container.
set -euo pipefail

export ANDROID_HOME=/opt/android-sdk
export ANDROID_NDK_HOME=/opt/android-ndk
export PATH="/root/.cargo/bin:${PATH}"

echo ">> Accepting Android licenses"
yes | "${ANDROID_HOME}/cmdline-tools/latest/bin/sdkmanager" --licenses >/dev/null 2>&1 || true

echo ">> Installing Android platform + build-tools + NDK"
"${ANDROID_HOME}/cmdline-tools/latest/bin/sdkmanager" \
  "platform-tools" "platforms;android-34" "build-tools;34.0.0" "ndk;26.1.10909125"

echo ">> Installing cargo-ndk"
cargo install cargo-ndk

echo ">> Installing uniffi-bindgen-cli (used to emit Kotlin bindings)"
cargo install uniffi-bindgen-cli --version "0.27"

echo ">> Dev environment ready. Build with: bash scripts/build-rust-android.sh"
