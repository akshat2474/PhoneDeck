#!/usr/bin/env bash
set -euo pipefail

PORT="${1:-7742}"
DEVICES="$(adb devices | awk 'NR>1 && $2=="device" {print $1}')"

if [ -z "$DEVICES" ]; then
  echo "No online ADB devices found. Connect your Android phone with USB debugging enabled."
  exit 1
fi

for serial in $DEVICES; do
  adb -s "$serial" reverse "tcp:${PORT}" "tcp:${PORT}"
  echo "USB tunnel active on $serial -> tcp:${PORT} <-> Mac tcp:${PORT}"
done
