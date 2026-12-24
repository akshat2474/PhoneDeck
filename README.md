# PhoneDeck

Turn your Android phone into a **wireless / USB 120Hz context-aware Stream Deck + live Apple Silicon `btop`-style Mac monitor**.

## Architecture

- **`mac-daemon/`** — Native **Swift 6** macOS Menu Bar app (`PhoneDeck.app`) with zero third-party dependencies:
  - `NSWorkspace` event-driven focus switching (0ms polling) across **Xcode**, **Antigravity / Antigravity IDE / VS Code**, **Brave**, **Chrome**, **Discord**, and a global fallback deck.
  - Rootless Apple Silicon telemetry via Mach `host_processor_info` (per-core P-core & E-core load), `host_statistics64` (Activity Monitor–accurate RAM & pressure), IOKit `IOAccelerator` (GPU %), `IOPSCopyPowerSourcesInfo` + `AppleSmartBattery` (Battery %, watts, remaining time), and thermal state (~0.4% daemon CPU at 4Hz).
  - Native `Network.framework` WebSocket server + Bonjour (`_phonedeck._tcp`) with 6-digit PIN → persistent HMAC-SHA256 pairing.
  - Hot-reloadable profile config at `~/.config/phonedeck/profiles.json`.
- **`android-app/`** — Native **Kotlin + Jetpack Compose** 120Hz Android app:
  - USB-first (`ws://127.0.0.1:7742` via `adb reverse`) with automatic Bonjour Wi-Fi failover (`NsdManager`).
  - Zero-recomposition draw-phase `BtopTelemetryDial` (`Modifier.drawWithCache` + `Path.rewind()` + 120Hz VSync smoothing).
  - Anodized tactile keycaps with `VibrationEffect.Composition` hardware haptics and closed-loop LED execution feedback.
  - Interactive **Kill Port** sheet backed by live `lsof` port discovery on your Mac.
- **`protocol/`** — Shared v1 JSON Schema and fixture test vectors validated by both `swift test` and `./gradlew testDebugUnitTest`.

## Quick Start

### 1. Build & Launch the Mac Daemon
```bash
./scripts/build-mac-app.sh
open dist/PhoneDeck.app
```
Click the **PhoneDeck** icon in the macOS Menu Bar to view your **6-digit Pairing PIN**, QR code, and grant **Accessibility** permission for keyboard shortcuts.

### 2. Connect Your Android Phone (USB or Wi-Fi)
For ultra-low-latency USB mode (<2ms RTT):
```bash
./scripts/usb-connect.sh
```
Or stay on the same Wi-Fi network — PhoneDeck discovers your Mac automatically over Bonjour (`_phonedeck._tcp`).

### 3. Customize Decks
Edit `~/.config/phonedeck/profiles.json` — changes hot-reload live onto your phone without restarting either app.
