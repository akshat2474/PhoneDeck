import Foundation
import os
import PhoneDeckCore
import XCTest

final class SecurityHardeningTests: XCTestCase {
    func testTLSIdentityGeneratesValidECDSACertAndStableFingerprint() throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("pd-tls-test-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let first = try TLSIdentityManager.loadOrCreate(configDirectory: dir, hostName: "TestMac")
        XCTAssertEqual(first.fingerprintHex.count, 64)
        XCTAssertEqual(first.shortFingerprint.count, 9) // XXXX-XXXX

        let second = try TLSIdentityManager.loadOrCreate(configDirectory: dir, hostName: "TestMac")
        XCTAssertEqual(first.fingerprintHex, second.fingerprintHex)
    }

    func testMutualChallengeResponseAuthBlocksStaticReplayAndExpiry() async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("pd-auth-test-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let clock = OSAllocatedUnfairLock(initialState: Date(timeIntervalSince1970: 1_700_000_000))
        let manager = AuthManager(
            configDirectory: dir,
            fixedPin: "424242",
            credentialTTL: 3600,
            nowProvider: { clock.withLock { $0 } }
        )

        // 1. Pair with PIN + nonces -> receive per-device secret and valid serverProof
        let sNonce1 = AuthManager.generateNonce()
        let cNonce1 = AuthManager.generateNonce()
        let pairRes = await manager.authenticate(
            AuthRequestPayload(deviceId: "s25-1", deviceName: "Galaxy S25", pin: "424242", clientNonce: cNonce1),
            serverNonce: sNonce1
        )
        guard case .authorized(let secret, let serverProof, _, _) = pairRes else {
            return XCTFail("Expected authorized on PIN pair")
        }
        XCTAssertTrue(secret.hasPrefix("pd_"))
        XCTAssertEqual(
            serverProof,
            AuthManager.computeServerProof(secret: secret, serverNonce: sNonce1, clientNonce: cNonce1, deviceId: "s25-1")
        )

        // 2. Static bearer token must be REJECTED when serverNonce is active
        let sNonce2 = AuthManager.generateNonce()
        let staticAttempt = await manager.authenticate(
            AuthRequestPayload(deviceId: "s25-1", deviceName: "Galaxy S25", token: secret),
            serverNonce: sNonce2
        )
        guard case .rejected(let reason, _) = staticAttempt else {
            return XCTFail("Static bearer token should be rejected on live session")
        }
        XCTAssertEqual(reason, "challenge_required")

        // 3. Valid challenge-response succeeds and proves Mac identity back
        let cNonce2 = AuthManager.generateNonce()
        let proof2 = AuthManager.computeClientProof(secret: secret, serverNonce: sNonce2, clientNonce: cNonce2, deviceId: "s25-1")
        let reconnectRes = await manager.authenticate(
            AuthRequestPayload(deviceId: "s25-1", deviceName: "Galaxy S25", clientNonce: cNonce2, clientProof: proof2),
            serverNonce: sNonce2
        )
        guard case .authorized(let wireToken, let sProof2, _, _) = reconnectRes else {
            return XCTFail("Valid challenge-response should succeed")
        }
        XCTAssertEqual(wireToken, "") // secret never re-transmitted on reconnect
        XCTAssertEqual(
            sProof2,
            AuthManager.computeServerProof(secret: secret, serverNonce: sNonce2, clientNonce: cNonce2, deviceId: "s25-1")
        )

        // 4. Replaying proof2 against a new serverNonce must FAIL
        let sNonce3 = AuthManager.generateNonce()
        let replayAttempt = await manager.authenticate(
            AuthRequestPayload(deviceId: "s25-1", deviceName: "Galaxy S25", clientNonce: cNonce2, clientProof: proof2),
            serverNonce: sNonce3
        )
        guard case .rejected(let replayReason, _) = replayAttempt else {
            return XCTFail("Replayed proof must be rejected")
        }
        XCTAssertEqual(replayReason, "invalid_token")

        // 5. Expired credential must FAIL
        clock.withLock { $0 = $0.addingTimeInterval(7200) }
        let expiredProof = AuthManager.computeClientProof(secret: secret, serverNonce: sNonce3, clientNonce: cNonce2, deviceId: "s25-1")
        let expiredAttempt = await manager.authenticate(
            AuthRequestPayload(deviceId: "s25-1", deviceName: "Galaxy S25", clientNonce: cNonce2, clientProof: expiredProof),
            serverNonce: sNonce3
        )
        guard case .rejected(let expReason, _) = expiredAttempt else {
            return XCTFail("Expired credential must be rejected")
        }
        XCTAssertEqual(expReason, "token_expired")
    }

    func testFileTransferSandboxBlocksHiddenPathsLibraryAndArbitraryWrites() {
        let home = FileTransferBridge.homeRootDirectory()

        // Sensitive paths that MUST be denied for read & browse
        XCTAssertFalse(FileTransferBridge.isSafeUserPath(home.appendingPathComponent(".ssh/id_ed25519")))
        XCTAssertFalse(FileTransferBridge.isSafeUserPath(home.appendingPathComponent(".aws/credentials")))
        XCTAssertFalse(FileTransferBridge.isSafeUserPath(home.appendingPathComponent(".zshrc")))
        XCTAssertFalse(FileTransferBridge.isSafeUserPath(home.appendingPathComponent("Library/Application Support/BraveSoftware")))
        XCTAssertFalse(FileTransferBridge.isSafeUserPath(home.appendingPathComponent("Library/Keychains/login.keychain-db")))
        XCTAssertFalse(FileTransferBridge.isSafeUserPath(home.appendingPathComponent("Downloads/.hidden/secret.txt")))

        // Safe user directories MUST be allowed
        XCTAssertTrue(FileTransferBridge.isSafeUserPath(home.appendingPathComponent("Downloads/PhoneDeck/report.pdf")))
        XCTAssertTrue(FileTransferBridge.isSafeUserPath(home.appendingPathComponent("Desktop/notes.txt")))

        // Write destinations restricted strictly to Downloads / Desktop / Documents (never $HOME root or hidden dirs)
        XCTAssertTrue(FileTransferBridge.isAuthorizedWriteDirectory(home.appendingPathComponent("Downloads/PhoneDeck")))
        XCTAssertTrue(FileTransferBridge.isAuthorizedWriteDirectory(home.appendingPathComponent("Documents/Work")))
        XCTAssertFalse(FileTransferBridge.isAuthorizedWriteDirectory(home))
        XCTAssertFalse(FileTransferBridge.isAuthorizedWriteDirectory(home.appendingPathComponent(".config/phonedeck")))
        XCTAssertFalse(FileTransferBridge.isAuthorizedWriteDirectory(home.appendingPathComponent("Library/LaunchAgents")))
    }

    func testConcealedPasteboardTypesAreFiltered() {
        XCTAssertTrue(MacSystemControlBridge.isConcealedPasteboard(typeIdentifiers: ["public.utf8-plain-text", "org.nspasteboard.ConcealedType"]))
        XCTAssertTrue(MacSystemControlBridge.isConcealedPasteboard(typeIdentifiers: ["org.nspasteboard.TransientType"]))
        XCTAssertTrue(MacSystemControlBridge.isConcealedPasteboard(typeIdentifiers: ["com.agilebits.onepassword"]))
        XCTAssertFalse(MacSystemControlBridge.isConcealedPasteboard(typeIdentifiers: ["public.utf8-plain-text", "public.rtf"]))
    }

    func testAdaptiveBitrateControllerStepsDownOnCongestionAndRecovers() {
        var abr = AdaptiveBitrateController(fps: 120)
        XCTAssertEqual(abr.currentBitrate, 48_000_000)

        // Congestion event drops bitrate multiplicatively
        let step1 = abr.observe(dropped: true, inFlight: 8, maxInFlight: 8, nowNs: 1_000_000_000)
        XCTAssertNotNil(step1)
        XCTAssertLessThan(step1!, 48_000_000)

        // Within 450ms cooldown, another drop does not collapse bitrate immediately
        let suppressed = abr.observe(dropped: true, inFlight: 8, maxInFlight: 8, nowNs: 1_200_000_000)
        XCTAssertNil(suppressed)

        // Sustained congestion after cooldown steps down further
        let step2 = abr.observe(dropped: true, inFlight: 8, maxInFlight: 8, nowNs: 1_600_000_000)
        XCTAssertNotNil(step2)
        XCTAssertLessThan(step2!, step1!)

        // 4 clean intervals recover bitrate additively
        var recovered: Int?
        for i in 1...4 {
            recovered = abr.observe(dropped: false, inFlight: 1, maxInFlight: 8, nowNs: 2_500_000_000 + UInt64(i) * 600_000_000)
        }
        XCTAssertNotNil(recovered)
        XCTAssertGreaterThan(recovered!, step2!)
    }
}
