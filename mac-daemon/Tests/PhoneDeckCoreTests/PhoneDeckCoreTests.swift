import Foundation
import XCTest
@testable import PhoneDeckCore

final class PhoneDeckCoreTests: XCTestCase {
    private let fixturesDir = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent() // PhoneDeckCoreTests
        .deletingLastPathComponent() // Tests
        .deletingLastPathComponent() // mac-daemon
        .deletingLastPathComponent() // PhoneDeck
        .appendingPathComponent("protocol/fixtures")

    func testSharedProtocolFixturesRoundTrip() throws {
        let decoder = JSONDecoder()

        let authOk = try decoder.decode(
            WireEnvelope<AuthOkPayload>.self,
            from: Data(contentsOf: fixturesDir.appendingPathComponent("auth_ok.json"))
        )
        XCTAssertEqual(authOk.v, 1)
        XCTAssertEqual(authOk.type, .authOk)
        XCTAssertEqual(authOk.payload.pCoreCount, 5)
        XCTAssertEqual(authOk.payload.eCoreCount, 6)

        let focus = try decoder.decode(
            WireEnvelope<FocusChangedPayload>.self,
            from: Data(contentsOf: fixturesDir.appendingPathComponent("focus_changed.json"))
        )
        XCTAssertEqual(focus.type, .focusChanged)
        XCTAssertEqual(focus.payload.bundleId, "com.google.antigravity")
        XCTAssertEqual(focus.payload.profile.actions.count, 5)

        let telemetry = try decoder.decode(
            WireEnvelope<TelemetryPayload>.self,
            from: Data(contentsOf: fixturesDir.appendingPathComponent("telemetry.json"))
        )
        XCTAssertEqual(telemetry.type, .telemetry)
        XCTAssertEqual(telemetry.payload.ramPressure, .normal)
        XCTAssertEqual(telemetry.payload.batteryPct, 86)

        let invoke = try decoder.decode(
            WireEnvelope<ActionInvokePayload>.self,
            from: Data(contentsOf: fixturesDir.appendingPathComponent("action_invoke.json"))
        )
        XCTAssertEqual(invoke.payload.actionId, "ide.run")

        let result = try decoder.decode(
            WireEnvelope<ActionResultPayload>.self,
            from: Data(contentsOf: fixturesDir.appendingPathComponent("action_result.json"))
        )
        XCTAssertTrue(result.payload.ok)

        let ports = try decoder.decode(
            WireEnvelope<PortListPayload>.self,
            from: Data(contentsOf: fixturesDir.appendingPathComponent("port_list.json"))
        )
        XCTAssertEqual(ports.payload.ports.count, 2)
        XCTAssertEqual(ports.payload.ports[0].port, 3000)

        let tabs = try decoder.decode(
            WireEnvelope<BrowserTabsPayload>.self,
            from: Data(contentsOf: fixturesDir.appendingPathComponent("browser_tabs.json"))
        )
        XCTAssertEqual(tabs.type, .browserTabs)
        XCTAssertEqual(tabs.payload.tabs.count, 2)

        let screen = try decoder.decode(
            WireEnvelope<ScreenStreamStatusPayload>.self,
            from: Data(contentsOf: fixturesDir.appendingPathComponent("screen_stream_status.json"))
        )
        XCTAssertEqual(screen.type, .screenStreamStatus)
        XCTAssertTrue(screen.payload.streaming)
        XCTAssertEqual(screen.payload.displayCount, 2)

        let remoteInput = try decoder.decode(
            WireEnvelope<RemoteInputPayload>.self,
            from: Data(contentsOf: fixturesDir.appendingPathComponent("remote_input.json"))
        )
        XCTAssertEqual(remoteInput.type, .remoteInput)
        XCTAssertEqual(remoteInput.payload.kind, "text")

        let apps = try decoder.decode(
            WireEnvelope<AppListPayload>.self,
            from: Data(contentsOf: fixturesDir.appendingPathComponent("app_list.json"))
        )
        XCTAssertEqual(apps.type, .appList)
        XCTAssertEqual(apps.payload.apps.count, 2)

        let textFocus = try decoder.decode(
            WireEnvelope<TextInputFocusPayload>.self,
            from: Data(contentsOf: fixturesDir.appendingPathComponent("text_input_focus.json"))
        )
        XCTAssertEqual(textFocus.type, .textInputFocus)
        XCTAssertTrue(textFocus.payload.isTextInput)
        XCTAssertEqual(textFocus.payload.role, "AXTextField")

        let windowList = try decoder.decode(
            WireEnvelope<WindowListPayload>.self,
            from: Data(contentsOf: fixturesDir.appendingPathComponent("window_list.json"))
        )
        XCTAssertEqual(windowList.type, .windowList)
        XCTAssertEqual(windowList.payload.windows.count, 2)
        XCTAssertEqual(windowList.payload.windows[0].windowId, 102)
    }

    func testProfileMatchingAllTargetApps() async {
        let store = ProfileStore(useDefaultsOnly: true)

        let xcode = await store.matchProfile(forBundleId: "com.apple.dt.Xcode")
        XCTAssertEqual(xcode.id, "xcode")

        let agy = await store.matchProfile(forBundleId: "com.google.antigravity")
        let agyIde = await store.matchProfile(forBundleId: "com.google.antigravity-ide")
        let vscode = await store.matchProfile(forBundleId: "com.microsoft.VSCode")
        XCTAssertEqual(agy.id, "ide_code")
        XCTAssertEqual(agyIde.id, "ide_code")
        XCTAssertEqual(vscode.id, "ide_code")

        let brave = await store.matchProfile(forBundleId: "com.brave.Browser")
        let chrome = await store.matchProfile(forBundleId: "com.google.Chrome")
        XCTAssertEqual(brave.id, "browser")
        XCTAssertEqual(chrome.id, "browser")

        let discord = await store.matchProfile(forBundleId: "com.hnc.Discord")
        XCTAssertEqual(discord.id, "discord")

        let fallback = await store.matchProfile(forBundleId: "com.apple.finder")
        XCTAssertEqual(fallback.id, "global")
    }

    func testAuthManagerPairingAndRejection() async {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let auth = AuthManager(configDirectory: tempDir, fixedPin: "424242")

        let badPin = await auth.authenticate(AuthRequestPayload(deviceId: "s25", deviceName: "Galaxy S25", pin: "000000"))
        if case .rejected(let reason, _) = badPin {
            XCTAssertEqual(reason, "invalid_pin")
        } else {
            XCTFail("Expected invalid_pin rejection")
        }

        let goodPin = await auth.authenticate(AuthRequestPayload(deviceId: "s25", deviceName: "Galaxy S25", pin: "424242"))
        guard case .authorized(let token, _) = goodPin else {
            XCTFail("Expected authorized token")
            return
        }
        XCTAssertTrue(token.hasPrefix("pd_"))

        let tokenReauth = await auth.authenticate(AuthRequestPayload(deviceId: "s25", deviceName: "Galaxy S25", token: token))
        XCTAssertEqual(tokenReauth, .authorized(token: token, pinRotated: false))

        let badToken = await auth.authenticate(AuthRequestPayload(deviceId: "s25", deviceName: "Galaxy S25", token: "pd_wrong"))
        if case .rejected(let reason, _) = badToken {
            XCTAssertEqual(reason, "invalid_token")
        } else {
            XCTFail("Expected invalid_token rejection")
        }

        // Revocation invalidates existing token immediately
        let revoked = await auth.revokeDevice(deviceId: "s25")
        XCTAssertTrue(revoked)
        let afterRevoke = await auth.authenticate(AuthRequestPayload(deviceId: "s25", deviceName: "Galaxy S25", token: token))
        if case .rejected(let reason, _) = afterRevoke {
            XCTAssertEqual(reason, "unknown_device")
        } else {
            XCTFail("Expected unknown_device after revocation")
        }
    }

    func testAuthManagerPinRateLimitAndAutoRotation() async {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let clock = LockBox(Date(timeIntervalSince1970: 1_700_000_000))
        let auth = AuthManager(configDirectory: tempDir, fixedPin: nil, autoRotateOnPair: true) {
            clock.get()
        }
        let initialPin = await auth.currentPin

        // Initial probe with no PIN or token requests pairing without counting toward rate limit
        let probe = await auth.authenticate(AuthRequestPayload(deviceId: "s25", deviceName: "Galaxy S25"))
        if case .rejected(let reason, _) = probe {
            XCTAssertEqual(reason, "pin_required")
        } else {
            XCTFail("Expected pin_required for empty initial probe")
        }

        for attempt in 1..<AuthManager.maxFailedPinAttempts {
            let res = await auth.authenticate(AuthRequestPayload(deviceId: "attacker", deviceName: "Bad", pin: "999999"))
            if case .rejected(let reason, _) = res {
                XCTAssertEqual(reason, "invalid_pin", "Attempt \(attempt)")
            } else {
                XCTFail("Expected invalid_pin on attempt \(attempt)")
            }
        }

        // 5th failed attempt triggers rate limit lockout
        let locked = await auth.authenticate(AuthRequestPayload(deviceId: "attacker", deviceName: "Bad", pin: "999999"))
        if case .rejected(let reason, _) = locked {
            XCTAssertEqual(reason, "rate_limited")
        } else {
            XCTFail("Expected rate_limited on 5th failed attempt")
        }

        // Even the correct PIN is blocked during lockout
        let blockedCorrect = await auth.authenticate(AuthRequestPayload(deviceId: "s25", deviceName: "Galaxy S25", pin: initialPin))
        if case .rejected(let reason, _) = blockedCorrect {
            XCTAssertEqual(reason, "rate_limited")
        } else {
            XCTFail("Expected rate_limited during lockout window")
        }

        // Advance clock past lockout window -> pairing succeeds and rotates PIN
        clock.set(Date(timeIntervalSince1970: 1_700_000_065))
        let paired = await auth.authenticate(AuthRequestPayload(deviceId: "s25", deviceName: "Galaxy S25", pin: initialPin))
        guard case .authorized(_, let pinRotated) = paired else {
            XCTFail("Expected authorized after lockout expired")
            return
        }
        XCTAssertTrue(pinRotated)
        let newPin = await auth.currentPin
        XCTAssertEqual(newPin.count, 6)
    }

    func testProfileStoreHotReloadSurvivesAtomicReplace() async throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let configURL = tempDir.appendingPathComponent("profiles.json")
        let store = ProfileStore(configURL: configURL, useDefaultsOnly: false)

        let reloadCount = LockBox(0)
        await store.startWatching {
            reloadCount.update { $0 + 1 }
        }
        defer { Task { await store.stopWatching() } }

        // Perform two consecutive atomic writes (simulating VS Code / vim save-and-rename)
        for idx in 1...2 {
            let customProfile = ConfiguredProfile(
                id: "global",
                name: "Custom Deck \(idx)",
                accentHex: "#FF5A1F",
                bundleIds: [],
                columns: 4,
                actions: []
            )
            let data = try JSONEncoder().encode(ProfilesFile(version: 1, profiles: [customProfile]))
            let tmpURL = tempDir.appendingPathComponent("profiles.tmp.\(idx)")
            try data.write(to: tmpURL)
            _ = try FileManager.default.replaceItemAt(configURL, withItemAt: tmpURL)
            try await Task.sleep(for: .milliseconds(220))
        }

        let matched = await store.matchProfile(forBundleId: "com.apple.finder")
        XCTAssertEqual(matched.name, "Custom Deck 2")
        XCTAssertGreaterThanOrEqual(reloadCount.get(), 2)
    }

    func testRemoteInputUnicodeChunksAndDisplayBounds() {
        let chunks = RemoteInputInjector.utf16Chunks(for: "Hi🚀")
        XCTAssertEqual(chunks.count, 3)
        XCTAssertEqual(chunks[0].count, 1) // 'H'
        XCTAssertEqual(chunks[1].count, 1) // 'i'
        XCTAssertEqual(chunks[2].count, 2) // surrogate pair for 🚀

        let secondaryBounds = CGRect(x: 1920, y: 0, width: 2560, height: 1440)
        let center = RemoteInputInjector.displayPoint(xNorm: 0.5, yNorm: 0.5, bounds: secondaryBounds)
        XCTAssertEqual(center.x, 3200, accuracy: 0.01)
        XCTAssertEqual(center.y, 720, accuracy: 0.01)

        // Editable vs non-editable Accessibility role classification
        XCTAssertTrue(RemoteInputInjector.isEditableElement(role: "AXTextField", subrole: nil, editableAttr: nil, valueSettable: true, selectedTextSettable: true))
        XCTAssertTrue(RemoteInputInjector.isEditableElement(role: "AXTextArea", subrole: nil, editableAttr: nil, valueSettable: true, selectedTextSettable: true))
        XCTAssertTrue(RemoteInputInjector.isEditableElement(role: "AXGroup", subrole: nil, editableAttr: true, valueSettable: false, selectedTextSettable: false))
        XCTAssertTrue(RemoteInputInjector.isEditableElement(role: "AXGroup", subrole: "AXSearchField", editableAttr: nil, valueSettable: false, selectedTextSettable: false))
        XCTAssertFalse(RemoteInputInjector.isEditableElement(role: "AXButton", subrole: nil, editableAttr: false, valueSettable: false, selectedTextSettable: false))
        XCTAssertFalse(RemoteInputInjector.isEditableElement(role: "AXLink", subrole: nil, editableAttr: nil, valueSettable: false, selectedTextSettable: false))
        XCTAssertFalse(RemoteInputInjector.isEditableElement(role: "AXStaticText", subrole: nil, editableAttr: false, valueSettable: false, selectedTextSettable: false))
    }

    func testLiveAppleSiliconTelemetryInvariants() async {
        let sampler = TelemetrySampler()
        try? await Task.sleep(for: .milliseconds(80))
        let sample = await sampler.sample()

        XCTAssertGreaterThanOrEqual(sample.cpuTotalPct, 0.0)
        XCTAssertLessThanOrEqual(sample.cpuTotalPct, 100.0)
        XCTAssertGreaterThan(sample.ramTotalBytes, 0)
        XCTAssertGreaterThan(sample.ramUsedBytes, 0)
        XCTAssertLessThanOrEqual(sample.ramUsedBytes, sample.ramTotalBytes)
        XCTAssertGreaterThanOrEqual(sample.gpuUtilPct, 0.0)
        XCTAssertLessThanOrEqual(sample.gpuUtilPct, 100.0)
        XCTAssertGreaterThanOrEqual(sample.batteryPct, 0)
        XCTAssertLessThanOrEqual(sample.batteryPct, 100)
        XCTAssertEqual(sample.pCoreLoads.count, sampler.hardware.pCoreCount)
        XCTAssertEqual(sample.eCoreLoads.count, sampler.hardware.eCoreCount)
    }

    func testLsofPortParsingAndFiltering() {
        let raw = """
        p1234
        cnode
        n127.0.0.1:3000
        n[::1]:3000
        p5678
        cPhoneDeckDaemon
        n*:7742
        p9012
        cvite
        n*:5173
        """
        let parsed = DevToolsBridge.parseLsofOutput(raw)
        XCTAssertEqual(parsed.count, 2)
        XCTAssertEqual(parsed[0], ListeningPort(pid: 1234, process: "node", port: 3000, address: "127.0.0.1"))
        XCTAssertEqual(parsed[1], ListeningPort(pid: 9012, process: "vite", port: 5173, address: "*"))
    }

    func testKeystrokeLookup() {
        XCTAssertNotNil(KeystrokeInjector.keyCode(for: "r"))
        XCTAssertNotNil(KeystrokeInjector.keyCode(for: "f5"))
        XCTAssertNotNil(KeystrokeInjector.keyCode(for: "escape"))
        XCTAssertNil(KeystrokeInjector.keyCode(for: "nonexistent_key"))
        let flags = KeystrokeInjector.eventFlags(for: ["cmd", "shift"])
        XCTAssertTrue(flags.contains(.maskCommand))
        XCTAssertTrue(flags.contains(.maskShift))
    }

    func testBrowserTabParsingAndUrlNormalization() {
        let raw = "1\t1\tfalse\tYouTube\thttps://youtube.com\n1\t2\ttrue\tWhatsApp\thttps://web.whatsapp.com\n"
        let tabs = BrowserBridge.parseTabLines(raw)
        XCTAssertEqual(tabs.count, 2)
        XCTAssertFalse(tabs[0].isActive)
        XCTAssertTrue(tabs[1].isActive)
        XCTAssertEqual(tabs[1].title, "WhatsApp")

        XCTAssertEqual(BrowserBridge.normalizeUserURL("github.com"), "https://github.com")
        XCTAssertEqual(BrowserBridge.normalizeUserURL("https://example.com/a"), "https://example.com/a")
        XCTAssertTrue(BrowserBridge.normalizeUserURL("apple silicon m3").contains("search.brave.com"))
    }

    func testBinaryScreenFrameEncoding() {
        let fakeJpeg = Data([0xFF, 0xD8, 0xFF, 0xD9])
        let packet = BinaryFrameCodec.encodeJpegFrame(width: 1280, height: 832, jpegData: fakeJpeg)
        XCTAssertEqual(packet.count, 12)
        XCTAssertEqual(packet[0], 0x50)
        XCTAssertEqual(packet[1], 0x44)
        XCTAssertEqual(packet[2], 0x01)
        let w = (Int(packet[4]) << 8) | Int(packet[5])
        let h = (Int(packet[6]) << 8) | Int(packet[7])
        XCTAssertEqual(w, 1280)
        XCTAssertEqual(h, 832)

        let fakeNalu = Data([0x00, 0x00, 0x00, 0x01, 0x65, 0x88])
        let h264Packet = BinaryFrameCodec.encodeH264Frame(width: 1600, height: 1040, isKeyframe: true, annexBData: fakeNalu)
        XCTAssertTrue(BinaryFrameCodec.isH264Packet(h264Packet))
        XCTAssertTrue(BinaryFrameCodec.isKeyframePacket(h264Packet))
        let h264P = BinaryFrameCodec.encodeH264Frame(width: 1600, height: 1040, isKeyframe: false, annexBData: fakeNalu)
        XCTAssertTrue(BinaryFrameCodec.isH264Packet(h264P))
        XCTAssertFalse(BinaryFrameCodec.isKeyframePacket(h264P))
    }

    @MainActor
    func testAppLauncherListsInstalledApps() {
        let apps = AppLauncherBridge.listApps()
        XCTAssertFalse(apps.isEmpty)
        XCTAssertTrue(apps.contains { $0.bundleId == "com.brave.Browser" || $0.bundleId == "com.apple.finder" })
    }

    func testBinaryFileChunkCodecAndBridgeSha256Integrity() async throws {
        let tid = UUID()
        let chunkData = Data((0..<4096).map { UInt8($0 & 0xFF) })
        let encoded = BinaryFileChunkCodec.encode(transferId: tid, seq: 7, isFinal: true, payload: chunkData)
        XCTAssertTrue(BinaryFileChunkCodec.isFileChunkPacket(encoded))
        let decoded = try XCTUnwrap(BinaryFileChunkCodec.decode(encoded))
        XCTAssertEqual(decoded.transferId, tid)
        XCTAssertEqual(decoded.seq, 7)
        XCTAssertTrue(decoded.isFinal)
        XCTAssertEqual(decoded.payload, chunkData)

        // Path traversal sanitization
        XCTAssertEqual(FileTransferBridge.sanitizeFileName("../../etc/passwd"), "passwd")
        XCTAssertNil(FileTransferBridge.isAuthorizedPullPath("/etc/passwd"))

        // End-to-end FileTransferBridge incoming write + SHA-256 verification + dedupe
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let srcFile = tempDir.appendingPathComponent("src.bin")
        let fullPayload = Data((0..<200_000).map { UInt8(($0 * 31) & 0xFF) })
        try fullPayload.write(to: srcFile)
        let expectedSha = try FileTransferBridge.computeSha256(of: srcFile)

        let bridge = FileTransferBridge(downloadsDirectory: tempDir.appendingPathComponent("recv"))
        let transferId = UUID()
        let offer = FileOfferPayload(
            transferId: transferId.uuidString,
            fileName: "sample.bin",
            sizeBytes: Int64(fullPayload.count),
            mimeType: "application/octet-stream",
            sha256: expectedSha,
            direction: "phone_to_mac"
        )
        let started = await bridge.beginIncomingTransfer(offer)
        XCTAssertTrue(started.ok)

        let half = fullPayload.count / 2
        let res1 = await bridge.appendIncomingChunk(
            BinaryFileChunkCodec.DecodedChunk(transferId: transferId, seq: 0, isFinal: false, payload: fullPayload.prefix(half))
        )
        if case .failed(let f) = res1 { XCTFail("Unexpected failure on chunk 0: \(f.error ?? "")") }

        let res2 = await bridge.appendIncomingChunk(
            BinaryFileChunkCodec.DecodedChunk(transferId: transferId, seq: 1, isFinal: true, payload: fullPayload.dropFirst(half))
        )
        guard case .completed(let done, let record) = res2 else {
            XCTFail("Expected transfer completion on final chunk")
            return
        }
        XCTAssertTrue(done.ok)
        XCTAssertTrue(done.sha256Verified)
        XCTAssertEqual(record.sizeBytes, Int64(fullPayload.count))
        let savedPath = try XCTUnwrap(record.savedPath)
        let diskBytes = try Data(contentsOf: URL(fileURLWithPath: savedPath))
        XCTAssertEqual(diskBytes, fullPayload)

        // Home-jail enforcement: paths outside ~ must be rejected for browsing & pulling
        XCTAssertNil(FileTransferBridge.resolveDirectoryPath("/etc"))
        XCTAssertNil(FileTransferBridge.isAuthorizedPullPath("/etc/passwd"))
        let homeListing = await bridge.listMacDirectory(folder: "home", path: nil)
        XCTAssertEqual(homeListing.displayPath, "~")
        XCTAssertNil(homeListing.parentPath)
        XCTAssertTrue(homeListing.items.contains(where: { $0.isDirectory }))

        // Custom destinationDir inside ~ routes upload directly into chosen subfolder
        let customSubdir = FileTransferBridge.homeRootDirectory()
            .appendingPathComponent("Downloads/PhoneDeck/.test_custom_dest_\(UUID().uuidString.prefix(8))", isDirectory: true)
        try FileManager.default.createDirectory(at: customSubdir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: customSubdir) }

        let customId = UUID()
        let miniData = Data("PhoneDeck custom destination check".utf8)
        let customOffer = FileOfferPayload(
            transferId: customId.uuidString,
            fileName: "custom.txt",
            sizeBytes: Int64(miniData.count),
            mimeType: "text/plain",
            sha256: "",
            direction: "phone_to_mac",
            destinationDir: customSubdir.path
        )
        let customStart = await bridge.beginIncomingTransfer(customOffer)
        XCTAssertTrue(customStart.ok)
        let customRes = await bridge.appendIncomingChunk(
            BinaryFileChunkCodec.DecodedChunk(transferId: customId, seq: 0, isFinal: true, payload: miniData)
        )
        guard case .completed(let customDone, let customRec) = customRes else {
            XCTFail("Expected custom destination completion")
            return
        }
        XCTAssertTrue(customDone.ok)
        XCTAssertTrue((customRec.savedPath ?? "").hasPrefix(customSubdir.path))
        XCTAssertEqual(try Data(contentsOf: URL(fileURLWithPath: try XCTUnwrap(customRec.savedPath))), miniData)
    }
}

private final class LockBox<Value: Sendable>: @unchecked Sendable {
    private let lock = NSLock()
    private var value: Value

    init(_ value: Value) {
        self.value = value
    }

    func get() -> Value {
        lock.lock()
        defer { lock.unlock() }
        return value
    }

    func set(_ newValue: Value) {
        lock.lock()
        value = newValue
        lock.unlock()
    }

    func update(_ transform: (Value) -> Value) {
        lock.lock()
        value = transform(value)
        lock.unlock()
    }
}
