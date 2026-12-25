#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DAEMON_DIR="$ROOT_DIR/mac-daemon"
DIST_DIR="$ROOT_DIR/dist"
APP_VERSION="${PHONEDECK_VERSION:-$(cat "$ROOT_DIR/VERSION" 2>/dev/null | tr -d '[:space:]' || echo 1.0.0)}"
APP_BUNDLE="${PHONEDECK_APP_BUNDLE:-/Applications/PhoneDeck.app}"
if [ ! -w "$(dirname "$APP_BUNDLE")" ]; then
  APP_BUNDLE="$HOME/Applications/PhoneDeck.app"
fi

SCRATCH_DIR="/tmp/phonedeck-swift-build"
STAGE_BUNDLE="$SCRATCH_DIR/PhoneDeck.app"
echo "Building PhoneDeckDaemon (release)..."
cd "$DAEMON_DIR"
swift build --scratch-path "$SCRATCH_DIR" -c release

BIN_PATH="$(swift build --scratch-path "$SCRATCH_DIR" -c release --show-bin-path)/PhoneDeckDaemon"

rm -rf "$STAGE_BUNDLE"
mkdir -p "$STAGE_BUNDLE/Contents/MacOS" "$STAGE_BUNDLE/Contents/Resources"
cp "$BIN_PATH" "$STAGE_BUNDLE/Contents/MacOS/PhoneDeckDaemon"

cp "$ROOT_DIR/assets/icon/AppIcon.icns" "$STAGE_BUNDLE/Contents/Resources/AppIcon.icns"

cat > "$STAGE_BUNDLE/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleDevelopmentRegion</key>
    <string>en</string>
    <key>CFBundleExecutable</key>
    <string>PhoneDeckDaemon</string>
    <key>CFBundleIconFile</key>
    <string>AppIcon</string>
    <key>CFBundleIdentifier</key>
    <string>com.phonedeck.daemon</string>
    <key>CFBundleInfoDictionaryVersion</key>
    <string>6.0</string>
    <key>CFBundleName</key>
    <string>PhoneDeck</string>
    <key>CFBundlePackageType</key>
    <string>APPL</string>
    <key>CFBundleShortVersionString</key>
    <string>${APP_VERSION}</string>
    <key>CFBundleVersion</key>
    <string>${APP_VERSION}</string>
    <key>LSMinimumSystemVersion</key>
    <string>15.0</string>
    <key>LSUIElement</key>
    <true/>
    <key>NSAppleEventsUsageDescription</key>
    <string>PhoneDeck sends Apple Events to Brave and Google Chrome to copy active tab URLs and toggle tab mute.</string>
    <key>NSLocalNetworkUsageDescription</key>
    <string>PhoneDeck listens on the local network so your Android phone can connect wirelessly as a Stream Deck.</string>
    <key>NSBonjourServices</key>
    <array>
        <string>_phonedeck._tcp</string>
    </array>
</dict>
</plist>
PLIST

xattr -cr "$STAGE_BUNDLE"

SIGN_IDENTITY="${PHONEDECK_CODESIGN_IDENTITY:-}"
if [ -z "$SIGN_IDENTITY" ]; then
  DEV_ID_CERT="$(security find-identity -v -p codesigning 2>/dev/null | sed -n 's/.*"\(Developer ID Application:[^"]*\)".*/\1/p' | head -n 1 || true)"
  if [ -n "$DEV_ID_CERT" ]; then
    SIGN_IDENTITY="$DEV_ID_CERT"
  elif security find-identity -p codesigning 2>/dev/null | grep -q '"PhoneDeck Local Dev"'; then
    SIGN_IDENTITY="PhoneDeck Local Dev"
  else
    DEV_CERT="$(security find-identity -v -p codesigning 2>/dev/null | sed -n 's/.*"\(Apple Development:[^"]*\)".*/\1/p' | head -n 1 || true)"
    SIGN_IDENTITY="${DEV_CERT:--}"
  fi
fi

if [ "$SIGN_IDENTITY" = "-" ]; then
  codesign --force --deep --sign - --identifier com.phonedeck.daemon "$STAGE_BUNDLE"
  SIGN_NOTE="ad-hoc signed (WARNING: cdhash-keyed DR resets TCC permissions on update)"
  # Ad-hoc CDHash changes on every build; purge stale TCC entries so ghost toggles never linger.
  tccutil reset Accessibility com.phonedeck.daemon >/dev/null 2>&1 || true
  tccutil reset ScreenCapture com.phonedeck.daemon >/dev/null 2>&1 || true
elif [[ "$SIGN_IDENTITY" == Developer\ ID\ Application:* ]]; then
  codesign --force --deep --options runtime --timestamp --sign "$SIGN_IDENTITY" --identifier com.phonedeck.daemon "$STAGE_BUNDLE"
  SIGN_NOTE="Developer ID signed with Hardened Runtime ('$SIGN_IDENTITY')"
else
  codesign --force --deep --sign "$SIGN_IDENTITY" --identifier com.phonedeck.daemon "$STAGE_BUNDLE"
  SIGN_NOTE="signed with persistent certificate ('$SIGN_IDENTITY')"
fi

rm -rf "$APP_BUNDLE"
mkdir -p "$(dirname "$APP_BUNDLE")"
ditto "$STAGE_BUNDLE" "$APP_BUNDLE"
xattr -cr "$APP_BUNDLE" 2>/dev/null || true
codesign --verify --deep --strict "$APP_BUNDLE"
DR_LINE="$(codesign -d -r - "$APP_BUNDLE" 2>&1 | sed -n 's/^designated => //p')"
echo "Built, verified, and $SIGN_NOTE: $APP_BUNDLE"
echo "Designated Requirement: ${DR_LINE:-<none>}"
