# PhoneDeck iOS — Architecture Plan & Agent Handoff

> **Branch:** `feat/ios-app` (branched from `main` at `2d994be`)
> **Isolation rule:** `android-app/` and `mac-daemon/` MUST remain 0-diff untouched (`git diff main -- android-app/ mac-daemon/` is verified empty).

## Goal
Ship a native **Swift 6 + SwiftUI** iOS client (`ios-app/`) with **zero third-party dependencies** that matches PhoneDeck's OLED hardware console design system and speaks the full **v1.1.0 hardened protocol**:
- Pinned **TLS 1.3 (`wss://`, `TLS_AES_256_GCM_SHA384`)** via `Network.framework` (`NWConnection` + `NWProtocolTLS` + `NWProtocolWebSocket`)
- **Mutual HMAC-SHA256 challenge–response** authentication (`clientProof` & `serverProof` verified before transitioning to `.connected`)
- **iOS Keychain** (`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`) per-Mac secret + pinned leaf-cert SHA-256 fingerprint + cached MacBook wallpaper poster
- **Bonjour (`_phonedeck._tcp`)** auto-discovery + `NetService` host/port resolution
- **120Hz ProMotion H.264 Remote Screen** via `AVSampleBufferDisplayLayer` + `AVSampleBufferVideoRenderer` + Annex-B → AVCC converter + touch/scroll/drag/right-click/keyboard input + Accessibility-missing banner
- **OLED Hardware Control Deck**: real-time Mac telemetry (`CPU · MEM · GPU · BAT`), Remote Screen banner, live Media artwork + transport controls, full-height vertical Volume/Brightness faders + Night Shift toggle, Audio Output / Mic Mute / Keep Awake / More Tools (Window Snap, Screenshot, Lock), Dual Clipboard + 2-way SHA-256 verified File Browser & Transfer engine, and auto-morphing App Profile Rail + 8 tactile keycaps.

## Verified Environment
- **Xcode:** 27.1 (`27A9275`), iOS 27.1 SDK + Simulator SDK
- **Simulator:** `iPhone 17 Pro` (`10E89B17-E060-4706-B034-7560534DB3E4`, iOS 26.0 runtime)
- **Project generator:** `xcodegen` (`/opt/homebrew/bin/xcodegen`) → `ios-app/project.yml`
- **Live Mac daemon test target:** `/Applications/PhoneDeck.app` (`v1.1.0`, TLS 1.3). iOS Simulator shares macOS loopback `127.0.0.1`, enabling live end-to-end TLS 1.3 + mutual auth verification without a physical iPhone.

## Milestones & Live Status

- [x] **M0 — Branch & XcodeGen Scaffold** (commit `71898c5`)
  - Created `feat/ios-app` branch cleanly isolated from `android-app/` & `mac-daemon/`.
  - Added `ios-app/project.yml`, full-bleed edge-to-edge 1024×1024 B2 AppIcon, bundled `Instrument Sans` & `JetBrains Mono` fonts, `Info.plist` permissions (`NSLocalNetworkUsageDescription`, `_phonedeck._tcp`, `NSCameraUsageDescription`, `phonedeck://` URL scheme), and this handoff doc.
- [x] **M1 — Protocol, Security & Persistence Layer**
  - `Protocol/DeckProtocol.swift` — Wire-compatible Swift 6 protocol v1 + binary `0x01`/`0x02`/`0x03` codecs matching `mac-daemon/Sources/PhoneDeckCore/Protocol.swift`.
  - `Transport/MutualAuthCrypto.swift` — `CryptoKit` HMAC-SHA256 `clientProof`/`serverProof`, constant-time leaf-cert SHA-256 verification, `PairingURIParser` (`&fp=`).
  - `Transport/KeychainTokenStore.swift` — Keychain per-Mac secret + pinned TLS SHA-256 fingerprint + wallpaper JPEG cache.
- [x] **M2 — Transport, Discovery, 120Hz H.264 & File Engine**
  - `Transport/BonjourDiscovery.swift` — `NWBrowser` (`_phonedeck._tcp`) + `NetService` resolver for `.local` hostname & real port.
  - `Transport/DeckTransportClient.swift` — `NWConnection` using `NWEndpoint.url(wss://host:port/)` + `NWProtocolTLS` (TLS 1.3 leaf-cert SHA-256 pinning) + `NWProtocolWebSocket` + mutual challenge–response + `@Observable` state. All `Network.framework` / BoringSSL callbacks are isolated in `nonisolated static` helpers for Swift 6 strict concurrency safety.
  - `Transport/H264DisplayLayerView.swift` — `AVSampleBufferDisplayLayer` + thread-safe `AVSampleBufferVideoRenderer` + Annex-B → AVCC `CMSampleBuffer` hardware decode.
  - `Transport/FileTransferClient.swift` — 2-way `0x03` chunked binary transfers + `CryptoKit.SHA256` verification + iOS Files export/import.
- [x] **M3 — OLED SwiftUI Views & Haptics**
  - `Theme/DeckTheme.swift` — Exact `#000000` / `#111115` / `#18181D` / `#D71921` / `#2DD483` tokens, dot-matrix canvas, `DeckHaptics`.
  - `Views/ConnectionLauncherView.swift` — Live MacBook wallpaper poster card (`M3 Pro · TLS XXXX-XXXX`), nearby Bonjour Macs, QR scanner (`AVCaptureSession`), manual host/port/PIN pairing sheet.
  - `Views/ControlDeckView.swift` — Full-height OLED Control Deck (zero dead space): telemetry header, Remote Screen card, live Media artwork card, full-height draggable Volume/Brightness faders + Night Shift, 2×2 Audio/Mic/Awake/More tiles, Clipboard + Files card, auto-morphing Profile Rail + 8 tactile keycaps.
  - `Views/RemoteScreenView.swift` — Full-screen 120Hz H.264 display, Click/Scroll/Drag/R-Click/Keyboard controls, Window picker, Accessibility-missing banner.
  - `Views/FilesAndSheetsView.swift` — Mac Home directory browser, Transfers log + iOS Share Sheet export, Audio Output sheet, More Tools (Window Snap + Shot + Lock), Dual Clipboard sheet, Mac Apps launcher sheet.
- [x] **M4 — XCTest Suite & Simulator Build**
  - `PhoneDeckIOSTests/PhoneDeckIOSTests.swift` — **8/8 XCTests passing** in `0.011s` on `iPhone 17 Pro` Simulator:
    1. `testBinaryFileChunkCodecRoundTrip`
    2. `testFileTransferClientVerifiesSha256AndRejectsMismatch`
    3. `testH264AnnexBSplitAndAVCCConversion`
    4. `testLeafFingerprintVerification`
    5. `testMakeWebSocketURLFormatting`
    6. `testMutualAuthCryptoMatchesMacDomainSeparation`
    7. `testPairingURIParserHandlesPinAndFingerprint`
    8. `testSavedMacRegistryDeduplicatesAndPreservesPin`
- [x] **M5 — Live End-to-End Verification on iPhone 17 Pro Simulator**
  - Verified live TLS 1.3 handshake (`TLS_AES_256_GCM_SHA384` + `X25519MLKEM768` + pinned leaf SHA-256 `F8FB-80A3`) and mutual HMAC-SHA256 auth against real `/Applications/PhoneDeck.app` headless daemon (`--headless --port 17745 --pin 884422`), **0 crashes**.
  - Visually verified on iPhone 17 Pro Simulator:
    - Live OLED Launcher discovering nearby Bonjour Macs (`_phonedeck._tcp`)
    - Live Connected OLED Control Deck displaying real Apple Silicon telemetry (`CPU · MEM · GPU · BAT`), volume/brightness state, audio device, and profile rail
    - Clean relaunch verifying Keychain persistence, MacBook wallpaper poster card, and pinned `TLS F8FB-80A3` badge
  - Verified strict isolation: `git diff main -- android-app/ mac-daemon/` is **0 lines**.

## Important Swift 6 / Network.framework Implementation Notes (for Future Agents)
1. **Never pass `NWEndpoint.hostPort` to `NWProtocolWebSocket` on iOS:** `NWProtocolWebSocket` requires `NWEndpoint.url(URL(string: "wss://host:port/")!)` (`DeckTransportClient.makeWebSocketURL`); passing `.hostPort` fails immediately after TLS with `nw_ws_create_state_block_invoke: unable to create url endpoint` (`NWError 53`).
2. **Never capture `@MainActor` isolation in BoringSSL / `Network.framework` closures:** Keep `sec_protocol_options_set_verify_block`, `stateUpdateHandler`, and `receiveMessage` inside `private nonisolated static` helpers (`DeckTransportClient.swift` & `BonjourDiscovery.swift`), hopping back to `@MainActor` via `Task { @MainActor in }`. Otherwise Swift 6 trips `_dispatch_assert_queue_fail` on `networkQueue`.
3. **Debug E2E launch hook:** In `#if DEBUG`, setting `SIMCTL_CHILD_PHONEDECK_PAIR_URI="phonedeck://127.0.0.1:17745?pin=884422&fp=<sha256>"` auto-connects on launch for automated Simulator tests without touching the user's live port `7742`.

## What Is Left (Post-MVP / Optional Next Steps for Future Agents)
1. **Physical iPhone Testing & Signing:** Set `DEVELOPMENT_TEAM` in `ios-app/project.yml`, run `xcodegen generate`, and test on a physical iPhone (QR camera scan, 120Hz ProMotion hardware H.264 decode, real `UIImpactFeedbackGenerator` haptics, Local Network permission prompt).
2. **iOS Share Extension (`ShareExtension` target):** Allow sharing URLs/photos/files from Safari or Photos directly to Mac via App Group + queued transfer.
3. **Direct Wired USB (`usbmuxd`):** Optional `usbmuxd` tunnel support for offline wired connections without Wi-Fi or iPhone USB Hotspot.
4. **Release / Distribution:** TestFlight / App Store archive workflow, plus adding an iOS section to root `README.md` and `website/` once ready to merge `feat/ios-app` into `main`.

## Commands to Resume / Verify
```bash
cd /Users/akshat/Desktop/PhoneDeck/ios-app
xcodegen generate

# 1. Run all 8 unit tests on iPhone 17 Pro Simulator
xcodebuild test \
  -project PhoneDeckIOS.xcodeproj \
  -scheme PhoneDeckIOS \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' \
  -derivedDataPath /tmp/phonedeck-ios-dd \
  CODE_SIGNING_ALLOWED=NO

# 2. Verify zero impact on Android and Mac code
cd /Users/akshat/Desktop/PhoneDeck
git diff main -- android-app/ mac-daemon/
```
