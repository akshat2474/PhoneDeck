# PhoneDeck

Turn your Android phone into a **wireless / USB 120Hz context-aware Stream Deck, live Apple Silicon `btop`-style monitor, Mac browser tab controller, app launcher, and low-latency remote Mac screen**.

## Architecture

- **`mac-daemon/`** — Native **Swift 6** macOS Menu Bar app (`PhoneDeck.app`) with zero third-party dependencies:
  - `NSWorkspace` event-driven focus & sleep/wake switching across **Xcode**, **Antigravity / Antigravity IDE / VS Code**, **Brave**, **Chrome**, **Discord**, and a global fallback deck.
  - Rootless Apple Silicon telemetry via Mach `host_processor_info` (per-core P-core & E-core load), `host_statistics64` (Activity Monitor–accurate RAM & pressure), IOKit `IOAccelerator` (GPU %), `IOPSCopyPowerSourcesInfo` + `AppleSmartBattery` (Battery %, watts, remaining time), and thermal state (~0.4% daemon CPU at 4Hz; automatically paused while idle with no connected clients).
  - Native `Network.framework` WebSocket server + Bonjour (`_phonedeck._tcp`) with optional **USB-only (`127.0.0.1`) loopback mode**, 6-digit PIN brute-force lockout & auto-rotation, persistent HMAC-SHA256 tokens, and one-click device revocation in the Menu Bar.
  - **ScreenCaptureKit** live Mac display streamer with multi-display support, per-client backpressure, and `CGEvent` remote touch/drag/scroll/Unicode keyboard injection.
  - **Brave & Chrome Tab Manager**, **Mac App Launcher**, and **lsof Port Killer**.
  - Hot-reloadable profile config at `~/.config/phonedeck/profiles.json` (resilient to atomic editor saves).
- **`android-app/`** — Native **Kotlin + Jetpack Compose** 120Hz Android app:
  - Four workspaces: **Deck**, **Tabs**, **Screen** (with multi-display switch, last-pointer right-click, drag mode, two-finger scroll, and remote keyboard), and **Apps**, plus Android Share-to-Mac (`ACTION_SEND`).
  - USB-first (`ws://127.0.0.1:7742` via `adb reverse`) with automatic Bonjour Wi-Fi failover (`NsdManager`).
  - QR / `phonedeck://host:port?pin=XXXXXX` deep-link pairing (scan the Mac Menu Bar QR code with your phone camera) and Android Keystore AES-GCM token storage excluded from cloud backups.
  - Zero-recomposition draw-phase `BtopTelemetryCockpit`, tactile keycaps with hardware haptics, and `ViewModel`-scoped transport surviving orientation changes.
- **`protocol/`** — Shared v1 JSON Schema (23 message types + 8-byte binary JPEG frame spec) and 10 fixture vectors validated by both Swift and Kotlin unit test suites.

## Quick Start

### 1. Build & Launch the Mac Daemon
```bash
./scripts/build-mac-app.sh
open /Applications/PhoneDeck.app
```
> Installing into `/Applications/PhoneDeck.app` keeps the signed app bundle outside iCloud Drive (`~/Desktop`) so macOS TCC validates Accessibility and Screen Recording cleanly.
Click the **PhoneDeck** icon in the macOS Menu Bar to view your **6-digit Pairing PIN** / QR code, toggle **USB-only mode**, manage paired devices, and grant **Accessibility** / **Screen Recording** permissions.

### 2. Connect Your Android Phone (USB or Wi-Fi)
For ultra-low-latency USB mode (<1ms RTT):
```bash
./scripts/usb-connect.sh
```
Or scan the Menu Bar QR code with your phone's camera (opens `phonedeck://` directly) or connect over local Wi-Fi via Bonjour (`_phonedeck._tcp`).

### 3. Run All Tests & Benchmarks
```bash
./scripts/test-all.sh
python3 scripts/benchmark-daemon.py
```

### 4. Customize Decks
Edit `~/.config/phonedeck/profiles.json` — changes hot-reload live onto your phone (including atomic editor saves) without restarting either app.
