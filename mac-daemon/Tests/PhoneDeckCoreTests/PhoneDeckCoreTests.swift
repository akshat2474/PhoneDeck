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
        guard case .authorized(let token) = goodPin else {
            XCTFail("Expected authorized token")
            return
        }
        XCTAssertTrue(token.hasPrefix("pd_"))

        let tokenReauth = await auth.authenticate(AuthRequestPayload(deviceId: "s25", deviceName: "Galaxy S25", token: token))
        XCTAssertEqual(tokenReauth, .authorized(token: token))

        let badToken = await auth.authenticate(AuthRequestPayload(deviceId: "s25", deviceName: "Galaxy S25", token: "pd_wrong"))
        if case .rejected(let reason, _) = badToken {
            XCTAssertEqual(reason, "invalid_token")
        } else {
            XCTFail("Expected invalid_token rejection")
        }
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
    }

    @MainActor
    func testAppLauncherListsInstalledApps() {
        let apps = AppLauncherBridge.listApps()
        XCTAssertFalse(apps.isEmpty)
        XCTAssertTrue(apps.contains { $0.bundleId == "com.brave.Browser" || $0.bundleId == "com.apple.finder" })
    }
}
