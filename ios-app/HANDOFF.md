# PhoneDeck iOS — Architecture Plan & Agent Handoff

> **Branch:** `feat/ios-app` (branched from `main` at `2d994be`)
> **Isolation rule:** `android-app/` and `mac-daemon/` MUST remain 0-diff untouched (`git diff main -- android-app/ mac-daemon/` must be empty).

## Goal
Ship a native **Swift 6 + SwiftUI** iOS client (`ios-app/`) with zero third-party dependencies that matches PhoneDeck's OLED hardware console design system and speaks the full **v1.1.0 hardened protocol** (pinned TLS 1.3 `wss://`, mutual HMAC-SHA256 challenge–response auth, Keychain storage, Bonjour discovery, 120Hz `AVSampleBufferDisplayLayer` Remote Screen, hardware faders/toggles, auto-morphing app profiles, live media artwork, dual clipboard, and 2-way SHA-256 binary file transfer).

## Verified Environment
- **Xcode:** 27.1 (`27A9275`), iOS 27.1 SDK + Simulator SDK
- **Simulator:** `iPhone 17 Pro` (`10E89B17-E060-4706-B034-7560534DB3E4`, iOS 26.0 runtime)
- **Project generator:** `xcodegen` (`/opt/homebrew/bin/xcodegen`) → `ios-app/project.yml`
- **Live Mac daemon test target:** `/Applications/PhoneDeck.app` listening on `wss://127.0.0.1:7742` (iOS Simulator shares macOS loopback `127.0.0.1`, enabling live end-to-end TLS 1.3 testing without hardware!)

## Milestones & Live Status

- [x] **M0 — Branch & XcodeGen Scaffold**
  - Created `feat/ios-app` branch cleanly isolated from `android-app/` & `mac-daemon/`.
  - Added `ios-app/project.yml`, B2 AppIcon (`1024x1024`), bundled `Instrument Sans` & `JetBrains Mono` fonts, and this handoff doc.
- [ ] **M1 — Protocol, Security & Persistence Layer**
  - `Protocol/DeckProtocol.swift` (wire-compatible with `mac-daemon/Sources/PhoneDeckCore/Protocol.swift` + binary `0x01`/`0x02`/`0x03` codecs)
  - `Transport/MutualAuthCrypto.swift` (`CryptoKit` HMAC-SHA256 `clientProof`/`serverProof`, `PairingURIParser` with `&fp=`)
  - `Transport/KeychainTokenStore.swift` (Keychain `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` per-Mac secret + pinned TLS SHA-256 fingerprint + wallpaper cache)
- [ ] **M2 — Transport, Discovery, 120Hz H.264 & File Engine**
  - `Transport/BonjourDiscovery.swift` (`NWBrowser` for `_phonedeck._tcp`)
  - `Transport/DeckTransportClient.swift` (`NWConnection` + `NWProtocolTLS` TLS 1.3 leaf-cert SHA-256 pinning + `NWProtocolWebSocket` + mutual challenge–response + `@Observable` state)
  - `Transport/H264DisplayLayerView.swift` (`AVSampleBufferDisplayLayer` + Annex-B → AVCC `CMSampleBuffer` zero-copy hardware decode)
  - `Transport/FileTransferClient.swift` (2-way `0x03` chunked binary transfers + `CryptoKit.SHA256` verification + iOS Files export/import)
- [ ] **M3 — OLED SwiftUI Views & Haptics**
  - `Theme/DeckTheme.swift` (exact `#000000` / `#111115` / `#18181D` / `#D71921` / dot-matrix backdrop / `UIImpactFeedbackGenerator`)
  - `Views/ConnectionLauncherView.swift` (live MacBook wallpaper card, nearby Bonjour Macs, QR scanner + manual host/PIN pairing)
  - `Views/ControlDeckView.swift` (telemetry header, Remote Screen banner, live Media artwork card, draggable Volume/Brightness faders + Night Shift, Audio/Mic/Awake/More tiles, Clipboard card, auto-morphing App Profile rail + 8 tactile keycaps)
  - `Views/RemoteScreenView.swift` (full-screen landscape/portrait 120Hz H.264 display, Click/Scroll/Drag/R-Click/Keyboard controls, Accessibility-missing banner)
  - `Views/FilesAndSheetsView.swift` (Mac Home directory browser, Transfers log, Audio Output sheet, More Tools window snapping & screenshot, Dual Clipboard sheet)
- [ ] **M4 — XCTest Suite & Simulator Build**
  - `PhoneDeckIOSTests/PhoneDeckIOSTests.swift` (protocol round-trip, mutual auth proofs, cert-pinning logic, `PairingURIParser`, H.264 Annex-B → AVCC NAL splitting, binary file chunk codec, SHA-256 verify)
  - `xcodegen generate && xcodebuild test -scheme PhoneDeckIOS -destination 'platform=iOS Simulator,name=iPhone 17 Pro'`
- [ ] **M5 — Live End-to-End Verification on iPhone 17 Pro Simulator**
  - Boot iPhone 17 Pro Simulator, install & launch `PhoneDeckIOS.app`.
  - Pair & connect over **TLS 1.3 (`wss://127.0.0.1:7742`)** to live `/Applications/PhoneDeck.app`.
  - Capture & visually inspect real Simulator screenshots (Launcher, Connected OLED Deck, App Profile morph, Remote Screen, File Browser).
  - Verify `git diff main -- android-app/ mac-daemon/` is empty.

## Remaining Nice-to-Haves (Post-MVP for Future Agents)
- iOS Share Extension (`ShareExtension` target) for sharing links/files from Safari/Photos directly to Mac.
- Optional direct wired USB via `usbmuxd` (`/var/run/usbmuxd`) for offline environments without USB Hotspot / Wi-Fi.
- Apple Developer Team signing + TestFlight / App Store archive workflow.

## Commands to Resume / Verify
```bash
cd /Users/akshat/Desktop/PhoneDeck/ios-app
xcodegen generate
xcodebuild test \
  -project PhoneDeckIOS.xcodeproj \
  -scheme PhoneDeckIOS \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' \
  -derivedDataPath /tmp/phonedeck-ios-dd
```
