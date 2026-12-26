#!/usr/bin/env bash
#
# AERON Lines-Of-Code report (formatted-lines measurement, v0.6.3 PR4).
#
# All Kotlin sources are formatted with Spotless/ktlint (see .editorconfig,
# 120 columns), so the counts below are post-formatting lines: one statement
# per line. They are therefore NOT comparable to the pre-0.6.3 "packed" numbers
# (when logic+platform was capped at <= 800 by squeezing many statements onto
# single lines). The old absolute budget is replaced by a RATIO budget:
#
#     Rust core src  :  Kotlin logic  >=  3.0
#
# i.e. the Rust core must stay at least 3x the size of the Kotlin logic group
# (model/ + data/ + viewmodel/ + browser/AdblockManager.kt). Adding Kotlin
# logic is fine as long as Rust grows with it; moving logic to Rust improves
# the ratio. Exits non-zero when the budget is violated (CI guard).
#
# Auto-generated code (UniFFI bindings under app/src/main/kotlin/uniffi, and
# anything in target/) is excluded.
#
# Groups:
#   - Rust core (src)        : core/src            (excludes core/tests)
#   - Rust tests             : core/tests
#   - Kotlin UI              : app/.../ui/**
#   - Kotlin logic           : model/ data/ viewmodel/ browser/AdblockManager.kt
#                               (matches docs/ARCHITECTURE.md §6 + TODO.md)
#   - Kotlin platform        : MainActivity, AERONApplication, DeepLinkHandler,
#                               browser/* platform glue (TabWebViewManager,
#                               WebViewExtras, CacheManager, FilterListRegistry,
#                               FilterListDownloader, DownloadUtil/Coordinator),
#                               util/CrashReporter
#
# Usage:
#   bash scripts/loc.sh
#
# "Code lines" = non-blank lines minus lines that are purely `//` comments.
# Block comments are not subtracted (they are rare in this codebase); this is a
# stable, reproducible proxy rather than an exact SLoC count.

set -euo pipefail
cd "$(dirname "$0")/.."

RATIO_MIN="3.0"

# --- file groups (relative to repo root) ---
KOTLIN_UI=(app/src/main/kotlin/com/aeron/browser/ui)
KOTLIN_LOGIC=(
  app/src/main/kotlin/com/aeron/browser/model
  app/src/main/kotlin/com/aeron/browser/data
  app/src/main/kotlin/com/aeron/browser/viewmodel
  app/src/main/kotlin/com/aeron/browser/browser/AdblockManager.kt
)
KOTLIN_PLATFORM=(
  app/src/main/kotlin/com/aeron/browser/MainActivity.kt
  app/src/main/kotlin/com/aeron/browser/AERONApplication.kt
  app/src/main/kotlin/com/aeron/browser/DeepLinkHandler.kt
  app/src/main/kotlin/com/aeron/browser/browser/TabWebViewManager.kt
  app/src/main/kotlin/com/aeron/browser/browser/ThumbnailCapturer.kt
  app/src/main/kotlin/com/aeron/browser/browser/FullscreenController.kt
  app/src/main/kotlin/com/aeron/browser/browser/VideoUxOverlay.kt
  app/src/main/kotlin/com/aeron/browser/browser/WebFeatureActions.kt
  app/src/main/kotlin/com/aeron/browser/browser/PipController.kt
  app/src/main/kotlin/com/aeron/browser/browser/PipParamsFactory.kt
  app/src/main/kotlin/com/aeron/browser/browser/PipActionReceiver.kt
  app/src/main/kotlin/com/aeron/browser/browser/VideoProbeLoop.kt
  app/src/main/kotlin/com/aeron/browser/browser/VideoGestureOverlay.kt
  app/src/main/kotlin/com/aeron/browser/browser/WebViewSettingsApplier.kt
  app/src/main/kotlin/com/aeron/browser/browser/FindInPageController.kt
  app/src/main/kotlin/com/aeron/browser/browser/AeronWebViewClient.kt
  app/src/main/kotlin/com/aeron/browser/browser/AeronChromeClient.kt
  app/src/main/kotlin/com/aeron/browser/browser/FaviconStore.kt
  app/src/main/kotlin/com/aeron/browser/browser/VideoScripts.kt
  app/src/main/kotlin/com/aeron/browser/browser/DownloadUtil.kt
  app/src/main/kotlin/com/aeron/browser/browser/DownloadTracker.kt
  app/src/main/kotlin/com/aeron/browser/browser/BackupController.kt
  app/src/main/kotlin/com/aeron/browser/browser/DownloadCoordinator.kt
  app/src/main/kotlin/com/aeron/browser/browser/WebViewExtras.kt
  app/src/main/kotlin/com/aeron/browser/browser/CacheManager.kt
  app/src/main/kotlin/com/aeron/browser/browser/FilterListRegistry.kt
  app/src/main/kotlin/com/aeron/browser/browser/FilterListDownloader.kt
  app/src/main/kotlin/com/aeron/browser/util/CrashReporter.kt
)
RUST_SRC=(core/src)
RUST_TEST=(core/tests)

# count <paths...>
count() {
  local total=0 f n c
  while IFS= read -r f; do
    [ -f "$f" ] || continue
    n=$(grep -vcE '^[[:space:]]*$' "$f")
    c=$(grep -cE '^[[:space:]]*//' "$f")
    total=$((total + n - c))
  done < <(find "$@" \( -name '*.kt' -o -name '*.rs' \) 2>/dev/null)
  echo "$total"
}

rust_src=$(count "${RUST_SRC[@]}")
rust_test=$(count "${RUST_TEST[@]}")
k_ui=$(count "${KOTLIN_UI[@]}")
k_logic=$(count "${KOTLIN_LOGIC[@]}")
k_platform=$(count "${KOTLIN_PLATFORM[@]}")

ratio=$(awk -v r="$rust_src" -v k="$k_logic" 'BEGIN { if (k == 0) { print "inf" } else { printf "%.2f", r / k } }')

echo "=== AERON LOC report (formatted lines) ==="
printf "%-26s %8s\n" "Rust core (src)" "$rust_src"
printf "%-26s %8s\n" "Rust tests" "$rust_test"
printf "%-26s %8s\n" "Kotlin UI" "$k_ui"
printf "%-26s %8s\n" "Kotlin logic" "$k_logic"
printf "%-26s %8s\n" "Kotlin platform" "$k_platform"
printf "%-26s %8s\n" "Kotlin logic+platform" "$((k_logic + k_platform))"
printf "%-26s %8s\n" "Rust src / Kotlin logic" "$ratio"
echo "========================="

ok=$(awk -v r="$rust_src" -v k="$k_logic" -v min="$RATIO_MIN" 'BEGIN { if (k == 0) { print 1 } else { print (r / k >= min) ? 1 : 0 } }')
if [ "$ok" != "1" ]; then
  echo "::error title=LOC ratio budget::Rust/Kotlin-logic ratio $ratio < $RATIO_MIN (Rust src=$rust_src, Kotlin logic=$k_logic). Move logic into Rust or grow the core."
  exit 1
fi
echo "Ratio budget OK: $ratio >= $RATIO_MIN"
