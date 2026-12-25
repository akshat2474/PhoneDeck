import Foundation
import XCTest
@testable import PhoneDeckIOS

final class PhoneDeckIOSTests: XCTestCase {
    func testMutualAuthCryptoMatchesMacDomainSeparation() {
        let secret = "pd_0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        let sNonce = String(repeating: "aa", count: 32)
        let cNonce = String(repeating: "bb", count: 32)

        let c1 = MutualAuthCrypto.computeClientProof(secret: secret, serverNonce: sNonce, clientNonce: cNonce, deviceId: "iphone-17")
        let c2 = MutualAuthCrypto.computeClientProof(secret: secret, serverNonce: sNonce, clientNonce: cNonce, deviceId: "iphone-17")
        let s1 = MutualAuthCrypto.computeServerProof(secret: secret, serverNonce: sNonce, clientNonce: cNonce, deviceId: "iphone-17")
        let diff = MutualAuthCrypto.computeClientProof(secret: secret, serverNonce: String(repeating: "cc", count: 32), clientNonce: cNonce, deviceId: "iphone-17")

        XCTAssertEqual(c1.count, 64)
        XCTAssertEqual(c1, c2)
        XCTAssertNotEqual(c1, s1)
        XCTAssertNotEqual(c1, diff)
        XCTAssertTrue(MutualAuthCrypto.constantTimeEquals(c1, c2))
        XCTAssertFalse(MutualAuthCrypto.constantTimeEquals(c1, s1))
    }

    func testLeafFingerprintVerification() {
        let fp = String(repeating: "a1b2c3d4", count: 8)
        let wrong = String(repeating: "f1e2d3c4", count: 8)
        XCTAssertTrue(MutualAuthCrypto.verifyLeafFingerprint(observedHex: fp, expectedHex: fp))
        XCTAssertTrue(MutualAuthCrypto.verifyLeafFingerprint(observedHex: fp.uppercased(), expectedHex: fp))
        XCTAssertFalse(MutualAuthCrypto.verifyLeafFingerprint(observedHex: wrong, expectedHex: fp))
        XCTAssertTrue(MutualAuthCrypto.verifyLeafFingerprint(observedHex: fp, expectedHex: nil))
        XCTAssertEqual(MutualAuthCrypto.shortFingerprint(fp), "A1B2-C3D4")
    }

    func testPairingURIParserHandlesPinAndFingerprint() {
        let fp = String(repeating: "0123456789abcdef", count: 4)
        let parsed = PairingURIParser.parse("phonedeck://192.168.1.42:7742?pin=482910&fp=\(fp)")
        XCTAssertEqual(parsed?.host, "192.168.1.42")
        XCTAssertEqual(parsed?.port, 7742)
        XCTAssertEqual(parsed?.pin, "482910")
        XCTAssertEqual(parsed?.certFingerprint, fp)

        let badFp = PairingURIParser.parse("phonedeck://127.0.0.1:7742?pin=123456&fp=bad")
        XCTAssertEqual(badFp?.pin, "123456")
        XCTAssertNil(badFp?.certFingerprint)

        XCTAssertNil(PairingURIParser.parse("https://example.com"))
    }

    func testBinaryFileChunkCodecRoundTrip() {
        let id = UUID()
        let payload = Data("PhoneDeck iOS binary chunk test!".utf8)
        let encoded = BinaryFileChunkCodec.encode(transferId: id, seq: 7, isFinal: true, payload: payload)
        XCTAssertTrue(BinaryFileChunkCodec.isFileChunkPacket(encoded))

        let decoded = BinaryFileChunkCodec.decode(encoded)
        XCTAssertEqual(decoded?.transferId, id)
        XCTAssertEqual(decoded?.seq, 7)
        XCTAssertEqual(decoded?.isFinal, true)
        XCTAssertEqual(decoded?.payload, payload)
    }

    func testH264AnnexBSplitAndAVCCConversion() {
        // SPS (type 7) + PPS (type 8) + IDR slice (type 5) with 4-byte & 3-byte start codes
        var annexB = Data([0x00, 0x00, 0x00, 0x01, 0x67, 0x64, 0x00, 0x28])
        annexB.append(contentsOf: [0x00, 0x00, 0x01, 0x68, 0xEE, 0x3C, 0x80])
        annexB.append(contentsOf: [0x00, 0x00, 0x00, 0x01, 0x65, 0x88, 0x84, 0x21, 0xA0])

        let au = H264AnnexBConverter.parseAccessUnit(from: annexB)
        XCTAssertEqual(au.sps, Data([0x67, 0x64, 0x00, 0x28]))
        XCTAssertEqual(au.pps, Data([0x68, 0xEE, 0x3C, 0x80]))
        XCTAssertTrue(au.isKeyframe)
        XCTAssertEqual(au.vclNals.count, 1)
        XCTAssertEqual(au.vclNals[0], Data([0x65, 0x88, 0x84, 0x21, 0xA0]))

        let avcc = H264AnnexBConverter.makeAVCCPayload(from: au.vclNals)
        XCTAssertEqual(avcc.prefix(4), Data([0x00, 0x00, 0x00, 0x05]))
        XCTAssertEqual(avcc.dropFirst(4), au.vclNals[0])
    }

    func testSavedMacRegistryDeduplicatesAndPreservesPin() {
        let fp = String(repeating: "ab", count: 32)
        let first = SavedMacDevice(id: "akshats macbook pro", hostName: "Akshat's MacBook Pro", lanHost: "192.168.1.11", lastConnectedAtMs: 100, certFingerprint: fp)
        let second = SavedMacDevice(id: "akshats macbook pro", hostName: "Akshat's MacBook Pro", lanHost: "127.0.0.1", lastConnectedAtMs: 200, certFingerprint: nil)
        let merged = SavedMacRegistry.upsert(existing: [first], incoming: second)
        XCTAssertEqual(merged.count, 1)
        XCTAssertEqual(merged[0].lanHost, "192.168.1.11")
        XCTAssertEqual(merged[0].certFingerprint, fp)
    }

    func testFileTransferClientVerifiesSha256AndRejectsMismatch() async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("pd-ios-ft-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let client = FileTransferClient(
            downloadsDirectory: dir,
            onRecordsChanged: { _ in },
            sendControl: { _ in },
            sendBinary: { _ in }
        )

        let payload = Data("Hello from Mac to iPhone over TLS 1.3!".utf8)
        let expectedSha = MutualAuthCrypto.sha256Hex(of: payload)
        let tid = UUID()

        await client.handleIncomingOffer(FileOfferPayload(
            transferId: tid.uuidString,
            fileName: "hello.txt",
            sizeBytes: Int64(payload.count),
            mimeType: "text/plain",
            sha256: expectedSha,
            direction: "mac_to_phone",
            destinationDir: nil
        ))
        await client.handleIncomingChunk(BinaryFileChunkCodec.DecodedChunk(
            transferId: tid,
            seq: 0,
            isFinal: true,
            payload: payload
        ))

        let records = await client.currentRecords()
        XCTAssertEqual(records.first?.state, .completed)
        XCTAssertEqual(records.first?.sha256Verified, true)
        let saved = try XCTUnwrap(records.first?.localURL)
        XCTAssertEqual(try Data(contentsOf: saved), payload)

        // Tampered digest must fail and leave no file
        let badId = UUID()
        await client.handleIncomingOffer(FileOfferPayload(
            transferId: badId.uuidString,
            fileName: "bad.txt",
            sizeBytes: Int64(payload.count),
            mimeType: "text/plain",
            sha256: String(repeating: "0", count: 64),
            direction: "mac_to_phone",
            destinationDir: nil
        ))
        await client.handleIncomingChunk(BinaryFileChunkCodec.DecodedChunk(
            transferId: badId,
            seq: 0,
            isFinal: true,
            payload: payload
        ))
        let afterBad = await client.currentRecords()
        XCTAssertEqual(afterBad.first(where: { $0.id == badId.uuidString })?.state, .failed)
    }

    @MainActor
    func testMakeWebSocketURLFormatting() {
        XCTAssertEqual(
            DeckTransportClient.makeWebSocketURL(host: "127.0.0.1", port: 7742)?.absoluteString,
            "wss://127.0.0.1:7742/"
        )
        XCTAssertEqual(
            DeckTransportClient.makeWebSocketURL(host: "Akshats-MacBook-Pro.local.", port: 17745)?.absoluteString,
            "wss://Akshats-MacBook-Pro.local:17745/"
        )
        XCTAssertEqual(
            DeckTransportClient.makeWebSocketURL(host: "::1", port: 7742)?.absoluteString,
            "wss://[::1]:7742/"
        )
        XCTAssertNil(DeckTransportClient.makeWebSocketURL(host: "   ", port: 7742))
    }

    @MainActor
    func testReconnectBackoffScheduleClampsCleanly() {
        XCTAssertEqual(DeckTransportClient.reconnectBackoffSeconds(attempt: 0), 1)
        XCTAssertEqual(DeckTransportClient.reconnectBackoffSeconds(attempt: 1), 2)
        XCTAssertEqual(DeckTransportClient.reconnectBackoffSeconds(attempt: 2), 4)
        XCTAssertEqual(DeckTransportClient.reconnectBackoffSeconds(attempt: 3), 8)
        XCTAssertEqual(DeckTransportClient.reconnectBackoffSeconds(attempt: 4), 15)
        XCTAssertEqual(DeckTransportClient.reconnectBackoffSeconds(attempt: 99), 15)
    }
}
