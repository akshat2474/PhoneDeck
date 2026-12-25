<div align="center">
  <img src="assets/icon/icon-mac-1024.png" alt="PhoneDeck Icon" width="112" height="112" />
  <h1>PhoneDeck</h1>
  <p><strong>Turn your Android phone into a 120Hz Mac remote screen, OLED hardware control console, live clipboard bridge, and 2-way binary file hub.</strong></p>

  <p>
    <a href="https://phonedeck-psi.vercel.app"><img src="https://img.shields.io/badge/Website-phonedeck--psi.vercel.app-000000?style=flat-square&logo=vercel&logoColor=white" alt="Website" /></a>
    <a href="https://github.com/akshat2474/PhoneDeck/releases/tag/v1.0.0"><img src="https://img.shields.io/badge/Release-v1.0.0-D71921?style=flat-square" alt="Release v1.0.0" /></a>
    <img src="https://img.shields.io/badge/macOS-15%2B%20Apple%20Silicon-181818?style=flat-square&logo=apple&logoColor=white" alt="macOS 15+ Apple Silicon" />
    <img src="https://img.shields.io/badge/Android-10%2B%20(120Hz)-181818?style=flat-square&logo=android&logoColor=white" alt="Android 10+" />
  </p>

  <p>
    <a href="https://phonedeck-psi.vercel.app"><strong>Live Website & Interactive Console</strong></a> ·
    <a href="https://github.com/akshat2474/PhoneDeck/releases/tag/v1.0.0"><strong>Download v1.0.0</strong></a> ·
    <a href="https://github.com/akshat2474/PhoneDeck/releases/download/v1.0.0/PhoneDeck-Demo.mp4"><strong>Watch Full 60fps Demo</strong></a>
  </p>
</div>

<br />

<div align="center">
  <img src="assets/PhoneDeck-Preview.gif" alt="PhoneDeck 120Hz Remote Screen Demo" width="800" />
  <br />
  <sub>Live 120Hz VideoToolbox H.264 mirror over local USB loopback. <a href="https://github.com/akshat2474/PhoneDeck/releases/download/v1.0.0/PhoneDeck-Demo.mp4">Watch the full 80-second 1080p 60fps dual-screen launch video</a> or try the interactive deck at <a href="https://phonedeck-psi.vercel.app">phonedeck-psi.vercel.app</a>.</sub>
</div>

---

## Download (`v1.0.0`)

Prebuilt, verified binaries are published directly on [GitHub Releases](https://github.com/akshat2474/PhoneDeck/releases/tag/v1.0.0):

| Platform | Download | Size | SHA-256 |
| --- | --- | --- | --- |
| **macOS 15+ (Apple Silicon)** | [`PhoneDeck-1.0.0-macOS-arm64.dmg`](https://github.com/akshat2474/PhoneDeck/releases/download/v1.0.0/PhoneDeck-1.0.0-macOS-arm64.dmg) | 3.9 MB | `d7e09c1ad725e41aaf00a9784cfa21e24d5b8b860dfa08fe654be0c566e8a0c7` |
| **Android 10+ (API 29+)** | [`PhoneDeck-1.0.0-android.apk`](https://github.com/akshat2474/PhoneDeck/releases/download/v1.0.0/PhoneDeck-1.0.0-android.apk) | 3.3 MB | `a5643390922050c4777c37ff51cbf0ad852da7b72cda43301df219e8266af70f` |

> **First launch on macOS (unnotarized open-source build):**
> Drag `PhoneDeck.app` into `/Applications`. If macOS Gatekeeper warns on first launch, run once in Terminal:
> ```bash
> xattr -cr /Applications/PhoneDeck.app
> open /Applications/PhoneDeck.app
> ```
> Then click the **PhoneDeck** icon in the Menu Bar and grant **Accessibility** and **Screen Recording**.

---

## Features

- **120Hz Zero-Copy Remote Screen** — `ScreenCaptureKit` → Apple Silicon `VideoToolbox` H.264 (up to 48 Mbps @ 120Hz) → Android `MediaCodec` `Surface` with touch, smooth scroll, right-click, drag, and remote keyboard input.
- **Auto-Connect Launcher** — Shows your live MacBook wallpaper right on launch with 1-tap USB loopback (`127.0.0.1:7742`, <1ms RTT) and automatic Bonjour LAN (`_phonedeck._tcp`) failover.
- **Direct macOS Hardware Controls** — Smooth vertical faders for system **Volume** and **Display Brightness**, plus 1-tap **Night Shift**, **Mic Mute (0%)**, **Keep Awake (`caffeinate`)**, and **Audio Output** switcher.
- **Live Media Auto-Detection** — Automatically detects active macOS media playback and syncs album artwork, title, and play/pause/skip controls without touching your phone.
- **Window Snapping & Instant Screenshots** — Native Accessibility `Left`, `Right`, `Center`, and `Maximize` window actions plus instant Desktop screenshot capture.
- **Auto-Morphing App Profiles** — Event-driven `NSWorkspace` focus detection automatically swaps your 8-keycap console across **Brave**, **Finder**, **Xcode**, **Antigravity**, **VS Code**, **Chrome**, and **Discord**.
- **2-Way Dual Clipboard** — View both Mac and Android clipboards side-by-side and paste straight from your phone into the active Mac app in one tap.
- **2-Way Binary File Hub** — Browse your entire Mac Home directory tree from Android, choose any phone destination folder (SAF), send files to Mac, or pull files with **SHA-256 verification** and instant open.
- **SHA-256 Verified Auto-Updates** — Both the macOS Menu Bar app and Android app check GitHub Releases automatically, verify `SHA256SUMS.txt`, and install new versions seamlessly (atomic post-exit DMG replacement on macOS; native `FileProvider` APK installer on Android).
- **Zero Cloud & Local Security** — Rotating 6-digit PIN with brute-force lockout, QR / `phonedeck://` deep-link pairing, HMAC-SHA256 tokens stored in hardware-backed Android Keystore (excluded from cloud backups), and one-click device revocation in the Menu Bar.

---

## Architecture

- **`mac-daemon/`** — Native **Swift 6** macOS Menu Bar app (`PhoneDeck.app`) with zero third-party dependencies:
  - `ScreenStreamer.swift`: Zero-copy `VideoToolbox` H.264 encoder & `ScreenCaptureKit` multi-display streamer with per-client backpressure.
  - `MacSystemControlBridge.swift` & `MacMediaBridge.swift`: CoreAudio volume/mic/output routing, Display brightness & Night Shift, `caffeinate` assertions, Accessibility window snapping, and live MediaRemote bridge.
  - `FileTransferBridge.swift`: Home-scoped directory browsing and windowed binary `0x03` chunk streaming with off-actor SHA-256 verification.
  - `TelemetrySampler.swift`: Rootless Apple Silicon Mach & IOKit CPU/RAM/GPU/battery telemetry (~0.4% CPU active; paused while idle).
  - `WebSocketServer.swift` & `AuthManager.swift`: Native `Network.framework` WebSocket server, Bonjour advertising, USB-only loopback toggle, and persistent device pairing.
- **`android-app/`** — Native **Kotlin + Jetpack Compose** 120Hz OLED Android app:
  - OLED darkroom UI (`#000000` canvas, dot-matrix backdrop, `#D71921` signal red accent, Instrument Sans & JetBrains Mono).
  - USB-first transport with automatic Bonjour (`NsdManager`) failover and hardware `MediaCodec` H.264 decoder.
  - Full-screen Mac directory browser, Android SAF folder picker, and 2-way transfer activity monitor.
- **`protocol/`** — Shared v1 JSON Schema + binary frame specs (`0x01` JPEG, `0x02` H.264 NAL, `0x03` File Chunk) with cross-platform fixtures verified by Swift and Kotlin test suites.
- **`website/`** — Static OLED landing page and interactive hardware console simulator deployed on [Vercel](https://phonedeck-psi.vercel.app).

---

## Build from Source

### 1. Build & Install the Mac Menu Bar Daemon
```bash
./scripts/build-mac-app.sh
open /Applications/PhoneDeck.app
```
> Installing into `/Applications/PhoneDeck.app` keeps the signed app bundle outside iCloud Drive (`~/Desktop`) so macOS TCC validates Accessibility and Screen Recording cleanly.

### 2. Connect Android (USB or Wi-Fi)
For sub-millisecond USB mode:
```bash
./scripts/usb-connect.sh
```
Or scan the Menu Bar QR code with your phone camera (opens `phonedeck://` directly) or tap your discovered Mac card over local Wi-Fi.

### 3. Publish a New Version (Auto-Updates Mac, Android & Website)
```bash
./scripts/release.sh 1.1.0 "Release notes here"
```
This bumps `VERSION` and `android-app/app/build.gradle.kts`, runs all tests, packages and verifies the `.dmg`, `.apk`, and `SHA256SUMS.txt`, pushes the tag, and publishes a GitHub Release—automatically rolling out to every macOS user, Android user, and the [live website](https://phonedeck-psi.vercel.app).

### 4. Run All Tests & Benchmarks
```bash
./scripts/test-all.sh
python3 scripts/benchmark-daemon.py
```

### 5. Customize App Profiles
Edit `~/.config/phonedeck/profiles.json` — changes hot-reload live onto your phone (including atomic editor saves) without restarting either app.
