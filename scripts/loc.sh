#!/usr/bin/env bash
#
# AERON Lines-Of-Code report.
#
# Measures code size in five groups so we can track the Rust-port progress and
# enforce the "Kotlin logic + platform must shrink" budget (target: <= 800 LOC
# by the end of stage 6). Auto-generated code (UniFFI bindings under
# app/src/main/kotlin/uniffi, and anything in target/) is excluded.
#
# Groups:
#   - Rust core (src)        : core/src            (excludes core/tests)
#   - Rust tests             : core/tests
#   - Kotlin UI              : app/.../ui/**
#   - Kotlin logic           : model/ data/ viewmodel/ browser/AdblockManager.kt
#                               (matches docs/ARCHITECTURE.md §6 + TODO.md)
#   - Kotlin platform        : MainActivity, AERONApplication, DeepLinkHandler,
#                               TabWebViewManager, DownloadUtil/Coordinator,
#                               util/CrashReporter
#
# Usage:
#   bash scripts/loc.sh
#
# If BASE_REF is set to a git ref (e.g. origin/main), a baseline for the
# "Kotlin logic" group is computed from that ref and an increase emits a
# GitHub Actions `::warning::` annotation.
#
# "Code lines" = non-blank lines minus lines that are purely `//` comments.
# Block comments are not subtracted (they are rare in this codebase); this is a
# stable, reproducible proxy rather than an exact SLoC count.

set -euo pipefail
cd "$(dirname "$0")/.."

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
  app/src/main/kotlin/com/aeron/browser/browser/DownloadUtil.kt
  app/src/main/kotlin/com/aeron/browser/browser/DownloadCoordinator.kt
  app/src/main/kotlin/com/aeron/browser/util/CrashReporter.kt
)
RUST_SRC=(core/src)
RUST_TEST=(core/tests)

# count <ref|""> <paths...>
count() {
  local ref="$1"; shift
  local total=0 f n c content
  while IFS= read -r f; do
    if [ -n "$ref" ]; then
      content=$(git show "$ref:$f" 2>/dev/null) || continue
      n=$(printf '%s\n' "$content" | grep -vcE '^[[:space:]]*$')
      c=$(printf '%s\n' "$content" | grep -cE '^[[:space:]]*//')
    else
      [ -f "$f" ] || continue
      n=$(grep -vcE '^[[:space:]]*$' "$f")
      c=$(grep -cE '^[[:space:]]*//' "$f")
    fi
    total=$((total + n - c))
  done < <(find "$@" \( -name '*.kt' -o -name '*.rs' \) 2>/dev/null)
  echo "$total"
}

rust_src=$(count "" "${RUST_SRC[@]}")
rust_test=$(count "" "${RUST_TEST[@]}")
k_ui=$(count "" "${KOTLIN_UI[@]}")
k_logic=$(count "" "${KOTLIN_LOGIC[@]}")
k_platform=$(count "" "${KOTLIN_PLATFORM[@]}")

echo "=== AERON LOC report ==="
printf "%-26s %8s\n" "Rust core (src)" "$rust_src"
printf "%-26s %8s\n" "Rust tests" "$rust_test"
printf "%-26s %8s\n" "Kotlin UI" "$k_ui"
printf "%-26s %8s\n" "Kotlin logic" "$k_logic"
printf "%-26s %8s\n" "Kotlin platform" "$k_platform"
printf "%-26s %8s\n" "Kotlin logic+platform" "$((k_logic + k_platform))"
echo "========================="

if [ -n "${BASE_REF:-}" ] && git rev-parse --verify "$BASE_REF" >/dev/null 2>&1; then
  base_logic=$(count "$BASE_REF" "${KOTLIN_LOGIC[@]}")
  delta=$((k_logic - base_logic))
  echo "Kotlin logic baseline ($BASE_REF): $base_logic ; delta: $delta"
  if [ "$delta" -gt 0 ]; then
    echo "::warning::Kotlin logic LOC increased by $delta vs $BASE_REF — prefer moving logic into the Rust core."
  fi
fi
