#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
APP_BUNDLE="${PHONEDECK_APP_BUNDLE:-/Applications/PhoneDeck.app}"
APP_BIN="$APP_BUNDLE/Contents/MacOS/PhoneDeckDaemon"
PLIST_PATH="$HOME/Library/LaunchAgents/com.phonedeck.daemon.plist"

if [ ! -x "$APP_BIN" ]; then
  "$ROOT_DIR/scripts/build-mac-app.sh"
fi

mkdir -p "$HOME/Library/LaunchAgents"

cat > "$PLIST_PATH" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key>
    <string>com.phonedeck.daemon</string>
    <key>ProgramArguments</key>
    <array>
        <string>${APP_BIN}</string>
    </array>
    <key>RunAtLoad</key>
    <true/>
    <key>KeepAlive</key>
    <dict>
        <key>SuccessfulExit</key>
        <false/>
    </dict>
    <key>ProcessType</key>
    <string>Interactive</string>
    <key>StandardOutPath</key>
    <string>/tmp/phonedeck-launchd.out.log</string>
    <key>StandardErrorPath</key>
    <string>/tmp/phonedeck-launchd.err.log</string>
</dict>
</plist>
PLIST

launchctl bootout "gui/$(id -u)/com.phonedeck.daemon" 2>/dev/null || true
pkill -x PhoneDeckDaemon 2>/dev/null || true
sleep 0.5
launchctl bootstrap "gui/$(id -u)" "$PLIST_PATH"
launchctl kickstart -k "gui/$(id -u)/com.phonedeck.daemon"
echo "Installed and started PhoneDeck LaunchAgent: $PLIST_PATH"
