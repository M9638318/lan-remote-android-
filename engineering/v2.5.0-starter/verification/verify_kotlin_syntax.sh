#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${TMPDIR:-/tmp}/lan-touchpad-2.5-kotlin"
mkdir -p "$OUT"
kotlinc "$ROOT"/verification/stubs/*.kt \
  "$ROOT"/android/app/src/main/java/com/example/lantouchpad/TouchFrameProtocol.kt \
  "$ROOT"/android/app/src/main/java/com/example/lantouchpad/AdaptiveViewport.kt \
  "$ROOT"/android/app/src/main/java/com/example/lantouchpad/GamepadProfileStore.kt \
  "$ROOT"/android/app/src/main/java/com/example/lantouchpad/ResumableTransferLedger.kt \
  "$ROOT"/android/app/src/main/java/com/example/lantouchpad/H264SurfaceDecoder.kt \
  -d "$OUT/android-modules.jar"
kotlinc "$ROOT"/android/app/src/main/java/com/example/lantouchpad/AdaptiveViewport.kt \
  "$ROOT"/verification/AdaptiveViewportCheck.kt -include-runtime -d "$OUT/viewport-check.jar"
java -jar "$OUT/viewport-check.jar"
echo "Kotlin source syntax checks passed against local API stubs. This is not a Gradle/Android SDK build."
