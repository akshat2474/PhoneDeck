#!/usr/bin/env bash
set -euo pipefail

if [ $# -lt 1 ]; then
  echo "Usage: $0 <version> [release-notes]" >&2
  echo "Example: $0 1.1.0 \"Auto-updates and faster clipboard sync\"" >&2
  exit 1
fi

NEW_VERSION="${1#v}"
NOTES="${2:-PhoneDeck v${NEW_VERSION} release}"
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
GRADLE_FILE="$ROOT_DIR/android-app/app/build.gradle.kts"
ARCH="$(uname -m)"

if ! [[ "$NEW_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "ERROR: Version must be SemVer X.Y.Z (got '$NEW_VERSION')." >&2
  exit 1
fi

echo "==> 1. Bumping version to $NEW_VERSION..."
printf '%s\n' "$NEW_VERSION" > "$ROOT_DIR/VERSION"

python3 - "$GRADLE_FILE" "$NEW_VERSION" <<'PY'
import re, sys
path, ver = sys.argv[1], sys.argv[2]
text = open(path, 'r', encoding='utf-8').read()
m = re.search(r'versionCode\s*=\s*(\d+)', text)
if not m:
    raise SystemExit("versionCode not found in build.gradle.kts")
next_code = int(m.group(1)) + 1
text = re.sub(r'versionCode\s*=\s*\d+', f'versionCode = {next_code}', text, count=1)
text = re.sub(r'versionName\s*=\s*"[^"]+"', f'versionName = "{ver}"', text, count=1)
open(path, 'w', encoding='utf-8').write(text)
print(f"Android build.gradle.kts -> versionName={ver}, versionCode={next_code}")
PY

echo "==> 2. Running full Swift + Kotlin test suites..."
"$ROOT_DIR/scripts/test-all.sh"

echo "==> 3. Packaging macOS DMG + Android APK + SHA256SUMS.txt..."
PHONEDECK_VERSION="$NEW_VERSION" "$ROOT_DIR/scripts/package-release.sh" "$NEW_VERSION"

DMG_PATH="$ROOT_DIR/dist/PhoneDeck-${NEW_VERSION}-macOS-${ARCH}.dmg"
APK_PATH="$ROOT_DIR/dist/PhoneDeck-${NEW_VERSION}-android.apk"
SUMS_PATH="$ROOT_DIR/dist/SHA256SUMS.txt"

echo "==> 4. Committing version bump & pushing main..."
cd "$ROOT_DIR"
git add VERSION android-app/app/build.gradle.kts
git commit -m "release: bump PhoneDeck to v${NEW_VERSION}"
git push origin main

echo "==> 5. Publishing GitHub Release v${NEW_VERSION}..."
gh release create "v${NEW_VERSION}" \
  "$DMG_PATH" \
  "$APK_PATH" \
  "$SUMS_PATH" \
  --title "PhoneDeck v${NEW_VERSION}" \
  --notes "${NOTES}

\`\`\`
$(cat "$SUMS_PATH")
\`\`\`"

echo "==> Done! v${NEW_VERSION} is now live:"
echo "    - macOS apps will detect & install v${NEW_VERSION} automatically."
echo "    - Android apps will prompt to install v${NEW_VERSION} on launch."
echo "    - https://phonedeck-psi.vercel.app now serves v${NEW_VERSION} automatically."
