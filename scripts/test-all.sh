#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
SWIFT_SCRATCH_DIR="${PHONEDECK_SWIFT_SCRATCH:-/tmp/phonedeck-swift-build}"

RUN_SWIFT=true
RUN_ANDROID=true

for arg in "$@"; do
  case "$arg" in
    --swift-only)
      RUN_ANDROID=false
      ;;
    --android-only)
      RUN_SWIFT=false
      ;;
    *)
      echo "Unknown option: $arg (supported: --swift-only, --android-only)" >&2
      exit 2
      ;;
  esac
done

if [ "$RUN_SWIFT" = true ]; then
  echo "==> Running Swift unit tests (mac-daemon)..."
  (cd "$ROOT_DIR/mac-daemon" && swift test --scratch-path "$SWIFT_SCRATCH_DIR")
fi

if [ "$RUN_ANDROID" = true ]; then
  echo "==> Running Android unit tests (android-app)..."
  find "$ROOT_DIR/android-app/app/build" -name '* 2.*' -delete 2>/dev/null || true
  (cd "$ROOT_DIR/android-app" && ./gradlew testDebugUnitTest --no-daemon)
fi

echo "==> All requested PhoneDeck checks passed."
