#!/usr/bin/env bash
set -euo pipefail

VERSION="${1:-1.0.0}"
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DIST_DIR="$ROOT_DIR/dist"
STAGE_DIR="/tmp/phonedeck-dmg-stage-$VERSION"
ARCH="$(uname -m)"
DMG_NAME="PhoneDeck-${VERSION}-macOS-${ARCH}.dmg"
APK_NAME="PhoneDeck-${VERSION}-android.apk"
DMG_PATH="$DIST_DIR/$DMG_NAME"
APK_PATH="$DIST_DIR/$APK_NAME"

mkdir -p "$DIST_DIR"

echo "==> 1. Building macOS release bundle..."
"$ROOT_DIR/scripts/build-mac-app.sh"
APP_BUNDLE="${PHONEDECK_APP_BUNDLE:-/Applications/PhoneDeck.app}"

echo "==> 2. Staging macOS DMG ($DMG_NAME)..."
rm -rf "$STAGE_DIR" "$DMG_PATH" "/tmp/phonedeck-rw.dmg"
mkdir -p "$STAGE_DIR"
ditto "$APP_BUNDLE" "$STAGE_DIR/PhoneDeck.app"
ln -s /Applications "$STAGE_DIR/Applications"

cat > "$STAGE_DIR/First Launch Guide.txt" <<'TXT'
PhoneDeck for macOS (Apple Silicon, macOS 15+)
==============================================

1. Drag PhoneDeck.app into the Applications folder.
2. First launch (unnotarized open-source build):
   If macOS says PhoneDeck cannot be verified, run this once in Terminal:
     xattr -cr /Applications/PhoneDeck.app
   Then open /Applications/PhoneDeck.app.
3. Click the PhoneDeck icon in your Menu Bar and grant:
   - Accessibility (remote input, window snapping, shortcuts)
   - Screen Recording (120Hz remote screen streaming)
4. Install PhoneDeck on your Android phone (PhoneDeck APK) and connect
   over USB (adb reverse tcp:7742 tcp:7742) or local Wi-Fi (Bonjour).

Project & source: https://github.com/akshat2474/PhoneDeck
TXT

if [ -f "$ROOT_DIR/assets/icon/AppIcon.icns" ]; then
  cp "$ROOT_DIR/assets/icon/AppIcon.icns" "$STAGE_DIR/.VolumeIcon.icns"
  if command -v SetFile >/dev/null 2>&1; then
    SetFile -a C "$STAGE_DIR" || true
  fi
fi

hdiutil create \
  -volname "PhoneDeck $VERSION" \
  -srcfolder "$STAGE_DIR" \
  -ov \
  -format UDZO \
  -imagekey zlib-level=9 \
  "$DMG_PATH"

echo "==> 3. Verifying mounted DMG & code signature..."
MOUNT_POINT="/tmp/phonedeck-dmg-verify-$VERSION"
mkdir -p "$MOUNT_POINT"
hdiutil attach "$DMG_PATH" -mountpoint "$MOUNT_POINT" -nobrowse -readonly -quiet
codesign --verify --deep --strict "$MOUNT_POINT/PhoneDeck.app"
DMG_DR="$(codesign -d -r - "$MOUNT_POINT/PhoneDeck.app" 2>&1 | sed -n 's/^designated => //p')"
echo "    DMG Designated Requirement: ${DMG_DR:-<none>}"
if [[ "$DMG_DR" == *"cdhash "* ]]; then
  echo "    WARNING: Packaged app is ad-hoc signed (cdhash DR). Auto-updates will prompt users to re-grant macOS permissions."
fi
test -L "$MOUNT_POINT/Applications"
hdiutil detach "$MOUNT_POINT" -quiet
rmdir "$MOUNT_POINT"
rm -rf "$STAGE_DIR"

if [ -n "${PHONEDECK_NOTARY_PROFILE:-}" ] && [[ "$DMG_DR" == *"anchor apple generic"* ]]; then
  echo "==> 3b. Notarizing & stapling DMG via notarytool profile '$PHONEDECK_NOTARY_PROFILE'..."
  xcrun notarytool submit "$DMG_PATH" --keychain-profile "$PHONEDECK_NOTARY_PROFILE" --wait
  xcrun stapler staple "$DMG_PATH"
  xcrun stapler validate "$DMG_PATH"
fi

echo "==> 4. Building Android release APK ($APK_NAME)..."
cd "$ROOT_DIR/android-app"
./gradlew assembleRelease --no-daemon
APK_CANDIDATES=(
  "/tmp/phonedeck-android-build/app/outputs/apk/release/app-release.apk"
  "$ROOT_DIR/android-app/app/build/outputs/apk/release/app-release.apk"
)
BUILT_APK=""
for cand in "${APK_CANDIDATES[@]}"; do
  if [ -f "$cand" ]; then BUILT_APK="$cand"; break; fi
done
if [ -z "$BUILT_APK" ]; then
  echo "ERROR: Could not locate release APK." >&2
  exit 1
fi
cp "$BUILT_APK" "$APK_PATH"

APKSIGNER="$(find "${ANDROID_HOME:-$HOME/Library/Android/sdk}/build-tools" -name apksigner 2>/dev/null | sort -V | tail -n 1 || true)"
if [ -n "$APKSIGNER" ]; then
  echo "==> 5. Verifying APK signature via apksigner..."
  CERT_INFO="$("$APKSIGNER" verify --print-certs "$APK_PATH")"
  echo "$CERT_INFO"
  if echo "$CERT_INFO" | grep -qi "Android Debug"; then
    echo "ERROR: Refusing to package release APK signed with CN=Android Debug!" >&2
    exit 1
  fi
fi

echo "==> 6. Writing SHA256SUMS.txt..."
cd "$DIST_DIR"
shasum -a 256 "$DMG_NAME" "$APK_NAME" > "$DIST_DIR/SHA256SUMS.txt"

echo "==> Release artifacts ready in $DIST_DIR:"
ls -lh "$DMG_PATH" "$APK_PATH" "$DIST_DIR/SHA256SUMS.txt"
cat "$DIST_DIR/SHA256SUMS.txt"
