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

- **120Hz Adaptive Zero-Copy Remote Screen** — `ScreenCaptureKit` → Apple Silicon `VideoToolbox` H.264 (adaptive AIMD bitrate from 3–48 Mbps @ 120Hz) → Android `MediaCodec` `Surface` with touch, smooth scroll, right-click, drag, and remote keyboard input.
- **Auto-Connect Launcher** — Shows your live MacBook wallpaper right on launch with 1-tap USB loopback (`127.0.0.1:7742`, <1ms RTT) and automatic Bonjour LAN (`_phonedeck._tcp`) failover.
- **Direct macOS Hardware Controls** — Smooth vertical faders for system **Volume** and **Display Brightness**, plus 1-tap **Night Shift**, **Mic Mute (0%)**, **Keep Awake (`caffeinate`)**, and **Audio Output** switcher.
- **Live Media Auto-Detection** — Automatically detects active macOS media playback and syncs album artwork, title, and play/pause/skip controls without touching your phone.
- **Window Snapping & Instant Screenshots** — Native Accessibility `Left`, `Right`, `Center`, and `Maximize` window actions plus instant Desktop screenshot capture.
- **Auto-Morphing App Profiles** — Event-driven `NSWorkspace` focus detection automatically swaps your 8-keycap console across **Brave**, **Finder**, **Xcode**, **Antigravity**, **VS Code**, **Chrome**, and **Discord**.
- **Privacy-First Dual Clipboard** — Live clipboard sync is **opt-in** (disabled by default in the Mac Menu Bar), concealed/password-manager pasteboard types (`org.nspasteboard.ConcealedType`, `TransientType`, 1Password) are always stripped, and explicit 1-tap copy/paste works on demand.
- **Sandboxed 2-Way Binary File Hub** — Browse non-hidden user folders from Android (hidden dotfiles like `~/.ssh`, `~/.aws`, `~/.zshrc`, `~/Library`, and `~/Applications` are always blocked), choose any phone destination folder (SAF), and write only to `~/Downloads`, `~/Desktop`, or `~/Documents` with **SHA-256 verification**.
- **SHA-256 Verified Auto-Updates** — Both the macOS Menu Bar app and Android app check GitHub Releases automatically, verify `SHA256SUMS.txt`, and install new versions seamlessly (atomic post-exit DMG replacement on macOS; native `FileProvider` APK installer on Android).
- **Pinned TLS 1.3 & Mutual Auth** — Every connection runs over encrypted **`wss://` (TLS 1.3)** with leaf-certificate SHA-256 pinning (`fp=` in QR URI, `usesCleartextTraffic="false"` on Android), per-device rotatable 256-bit secrets with 30-day rolling TTL, mutual HMAC-SHA256 challenge–response (no static bearer token sent on reconnect), and opt-in + per-command Mac confirmation for remote shell.

---

## Requirements & Setup

### System Requirements
- **Mac:** macOS 15 (Sequoia) or newer on Apple Silicon (`arm64`).
- **Phone:** Android 10 (API 29) or newer (120Hz display recommended for Remote Screen).
- **Permissions on Mac (granted once in System Settings):**
  - **Accessibility** — required for remote clicks, scrolling, typing, window snapping, and shortcuts.
  - **Screen Recording** — required for 120Hz Remote Screen streaming.
  - **Local Network** — required on macOS 15+ if connecting over Wi-Fi (click **Allow** when macOS prompts on first launch).
- **For USB Mode (optional, <1ms RTT & 48 Mbps streaming):**
  1. Enable **Developer Options → USB Debugging** on your Android phone.
  2. Install Android Platform Tools on Mac (`brew install android-platform-tools`).
  3. Connect your phone via USB and run `./scripts/usb-connect.sh` (or `adb reverse tcp:7742 tcp:7742`).
- **For Wi-Fi / LAN Mode:**
  - Connect your Mac and Android phone to the **same local Wi-Fi subnet** (client/AP isolation must be off; hotel or guest Wi-Fi often blocks peer-to-peer LAN traffic—use USB mode there).
  - Scan the Menu Bar QR code (`phonedeck://host:port?pin=XXXXXX&fp=<sha256>`) to pair and pin your Mac's TLS 1.3 certificate automatically, or verify the 8-character TLS fingerprint shown in the Mac Menu Bar.

---

## Security Model

- **Transport encryption (`wss://`, TLS 1.3):** On first launch, PhoneDeck generates a persistent ECDSA P-256 TLS identity stored with `0600` permissions in `~/.config/phonedeck/tls.p12`. Plaintext `ws://` is disabled on both Mac and Android (`android:usesCleartextTraffic="false"`).
- **Certificate pinning (anti-MITM):** The Mac's leaf certificate SHA-256 fingerprint is embedded in the pairing QR (`&fp=`) and pinned per saved Mac on Android. Any certificate mismatch fails closed with a security alert.
- **Mutual challenge–response authentication:** Each paired device receives a unique 256-bit random secret stored in Android Keystore (AES-GCM, excluded from cloud backups) with a 30-day rolling expiry. On reconnect, neither side transmits the secret—both prove possession via fresh per-session `serverNonce` + `clientNonce` HMAC-SHA256 proofs.
- **Least-privilege defaults:**
  - **Live clipboard sync:** OFF by default (toggle in Menu Bar). Password-manager / concealed pasteboard markers are always stripped.
  - **Remote shell (`run_shell`):** OFF by default (toggle in Menu Bar), AND requires clicking **Run** on a macOS confirmation dialog displaying the exact command before execution.
  - **File transfer sandbox:** Hidden files/folders (any `.`-prefixed path segment such as `~/.ssh`, `~/.gnupg`, `~/.aws`, `~/.config`, `~/.zshrc`), `~/Library`, and `~/Applications` are blocked after symlink canonicalization. Incoming writes are restricted to `~/Downloads`, `~/Desktop`, and `~/Documents`.

---

## Troubleshooting

- **"PhoneDeck is damaged / cannot be verified" on macOS:** Because releases are open-source unnotarized builds, drag `PhoneDeck.app` to `/Applications` and run once:
  ```bash
  xattr -cr /Applications/PhoneDeck.app
  ```
- **Remote Screen taps or typing do nothing:** Ensure **Accessibility** is enabled for `/Applications/PhoneDeck.app` in *System Settings → Privacy & Security → Accessibility* (Android shows a red Accessibility banner at the top of Remote Screen whenever it is missing). If you rebuilt or moved the app, toggle Accessibility off and back on, then click **Restart** in the Menu Bar.
- **Black screen or "Screen Recording needed":** Enable **Screen Recording** for `/Applications/PhoneDeck.app` in *System Settings → Privacy & Security → Screen Recording* and click **Restart** in the Menu Bar.
- **Phone can't discover Mac over Wi-Fi:** Verify both devices are on the same subnet, allow PhoneDeck in *System Settings → Privacy & Security → Local Network*, check that macOS Firewall allows incoming connections for PhoneDeck, or switch to USB mode (`adb reverse tcp:7742 tcp:7742`).
- **"TLS certificate mismatch" after reinstalling Mac / deleting `~/.config/phonedeck`:** Remove the old Mac card on Android and re-pair via the Menu Bar QR code to pin the new certificate.
- **`adb: no devices/emulators found`:** Check that your USB cable supports data (not charge-only), **USB Debugging** is enabled, and you tapped **Allow USB debugging** on your phone.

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

## Code Signing & Permission-Safe Auto-Updates (macOS)

macOS TCC keys **Accessibility** and **Screen Recording** grants to an app's **Designated Requirement (DR)** (`codesign -dv -r - /Applications/PhoneDeck.app`):

- **Ad-hoc signed (`codesign -s -`):** DR is pinned to the binary's exact `cdhash`. Any update changes the hash and invalidates TCC grants.
- **Persistent certificate / Developer ID:** DR is pinned to the certificate identity (`certificate leaf = H"..."` or `anchor apple generic and certificate leaf[subject.OU] = "<TEAM>"`), so TCC grants survive updates automatically when the new release is signed with the same identity.

PhoneDeck checks `SecStaticCodeCheckValidity` against the running app's Designated Requirement **before** replacing `/Applications/PhoneDeck.app`:
- If the incoming update satisfies the running app's DR, silent auto-updates preserve Accessibility and Screen Recording untouched.
- If the running build is ad-hoc or the signing identity changes, PhoneDeck **disables silent auto-install**, warns you in the Menu Bar popover, and clears stale TCC ghost entries (`tccutil reset`) automatically when you confirm the update so you can cleanly re-enable permissions once.

To sign & notarize with an Apple Developer ID:
```bash
export PHONEDECK_CODESIGN_IDENTITY="Developer ID Application: Your Name (TEAMID)"
export PHONEDECK_NOTARY_PROFILE="your-notarytool-profile"
./scripts/release.sh 1.2.0 "Signed & notarized release"
```

### Android Release Signing & iOS Client
- **Android APK signing (`v1.1.1+`):** Signed with a dedicated 4096-bit RSA release keystore (`CN=PhoneDeck, OU=Release, O=PhoneDeck, C=IN`, SHA-256 `B6:E2:16:87:1D:35:F3:29:2D:2E:92:91:D8:84:F0:D3:D7:32:B0:E7:87:E8:1E:6C:BD:66:3C:B8:83:46:F4:22`). Release builds refuse to fall back to `CN=Android Debug`. *(Upgrading from `v1.1.0` debug-signed APK requires a one-time uninstall before installing `v1.1.1`; all future updates upgrade in-place.)*
- **iOS client (beta):** A native Swift 6 + SwiftUI iOS client (`ios-app/`, zero third-party deps, TLS 1.3 + mutual auth + 120Hz `AVSampleBufferDisplayLayer`) is actively developed on branch [`feat/ios-app`](https://github.com/akshat2474/PhoneDeck/tree/feat/ios-app) — see `ios-app/HANDOFF.md` to build in Xcode.

## License

MIT License — see [LICENSE](LICENSE) for details.
