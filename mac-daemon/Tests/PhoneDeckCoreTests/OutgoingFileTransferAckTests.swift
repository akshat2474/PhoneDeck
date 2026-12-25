import Foundation
import XCTest
@testable import PhoneDeckCore

final class OutgoingFileTransferAckTests: XCTestCase {
    private static let windowSeq: UInt32 = 8
    private static let windowBytes: Int64 = 8 * 128 * 1024
    private static let halfSeq: UInt32 = 4
    private static let halfBytes: Int64 = 4 * 128 * 1024

    func testEarlyAckUnblocksWaitWithoutTimeout() async {
        let bridge = FileTransferBridge()
        let transferId = UUID().uuidString
        await bridge.beginOutgoingTransfer(transferId)

        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: Self.windowBytes,
            nextSeq: Self.windowSeq
        ))

        let started = ContinuousClock.now
        await bridge.waitForAck(
            transferId: transferId,
            minNextSeq: Self.windowSeq,
            minReceivedBytes: Self.windowBytes,
            timeoutMs: 1500
        )
        let elapsedMs = started.duration(to: .now).milliseconds
        XCTAssertLessThan(elapsedMs, 400, "Early ACK should satisfy wait immediately")
    }

    func testLateAckUnblocksWait() async {
        let bridge = FileTransferBridge()
        let transferId = UUID().uuidString
        await bridge.beginOutgoingTransfer(transferId)

        let finished = Flag()
        let waiter = Task {
            await bridge.waitForAck(
                transferId: transferId,
                minNextSeq: Self.windowSeq,
                minReceivedBytes: Self.windowBytes,
                timeoutMs: 1500
            )
            finished.set()
        }

        try? await Task.sleep(for: .milliseconds(40))
        XCTAssertFalse(finished.get())

        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: Self.windowBytes,
            nextSeq: Self.windowSeq
        ))
        await waiter.value
        XCTAssertTrue(finished.get())
    }

    func testPartialAndroidAckDoesNotSatisfyEightChunkWindow() async {
        let bridge = FileTransferBridge()
        let transferId = UUID().uuidString
        await bridge.beginOutgoingTransfer(transferId)

        let finished = Flag()
        let waiter = Task {
            await bridge.waitForAck(
                transferId: transferId,
                minNextSeq: Self.windowSeq,
                minReceivedBytes: Self.windowBytes,
                timeoutMs: 1500
            )
            finished.set()
        }

        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: Self.halfBytes,
            nextSeq: Self.halfSeq
        ))
        try? await Task.sleep(for: .milliseconds(60))
        XCTAssertFalse(finished.get(), "ACK every 4 chunks must not release an 8-chunk window")

        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: Self.windowBytes,
            nextSeq: Self.windowSeq
        ))
        await waiter.value
        XCTAssertTrue(finished.get())
    }

    func testReceivedBytesCanMatchWindowWhenNextSeqLags() async {
        let bridge = FileTransferBridge()
        let transferId = UUID().uuidString
        await bridge.beginOutgoingTransfer(transferId)

        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: Self.windowBytes,
            nextSeq: 1
        ))

        let started = ContinuousClock.now
        await bridge.waitForAck(
            transferId: transferId,
            minNextSeq: Self.windowSeq,
            minReceivedBytes: Self.windowBytes,
            timeoutMs: 1500
        )
        XCTAssertLessThan(started.duration(to: .now).milliseconds, 400)
    }

    func testStaleDuplicateAndZeroAcksAreIgnored() async {
        let bridge = FileTransferBridge()
        let transferId = UUID().uuidString
        await bridge.beginOutgoingTransfer(transferId)

        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: 0,
            nextSeq: 0
        ))
        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: Self.windowBytes,
            nextSeq: Self.windowSeq
        ))
        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: Self.halfBytes,
            nextSeq: Self.halfSeq
        ))
        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: Self.windowBytes,
            nextSeq: Self.windowSeq
        ))

        let started = ContinuousClock.now
        await bridge.waitForAck(
            transferId: transferId,
            minNextSeq: Self.windowSeq,
            minReceivedBytes: Self.windowBytes,
            timeoutMs: 1500
        )
        XCTAssertLessThan(started.duration(to: .now).milliseconds, 400)

        let finished = Flag()
        let waiter = Task {
            await bridge.waitForAck(
                transferId: transferId,
                minNextSeq: 16,
                minReceivedBytes: Self.windowBytes * 2,
                timeoutMs: 250
            )
            finished.set()
        }
        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: Self.windowBytes,
            nextSeq: Self.windowSeq
        ))
        try? await Task.sleep(for: .milliseconds(50))
        XCTAssertFalse(finished.get(), "Duplicate/stale ACK must not satisfy the next window")
        await waiter.value
        XCTAssertTrue(finished.get())
    }

    func testUnregisteredAckIsIgnored() async {
        let bridge = FileTransferBridge()
        let transferId = UUID().uuidString

        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: Self.windowBytes,
            nextSeq: Self.windowSeq
        ))
        await bridge.beginOutgoingTransfer(transferId)

        let started = ContinuousClock.now
        await bridge.waitForAck(
            transferId: transferId,
            minNextSeq: Self.windowSeq,
            minReceivedBytes: Self.windowBytes,
            timeoutMs: 80
        )
        XCTAssertGreaterThanOrEqual(started.duration(to: .now).milliseconds, 60)
    }

    func testTimeoutFallbackReturnsWithoutAck() async {
        let bridge = FileTransferBridge()
        let transferId = UUID().uuidString
        await bridge.beginOutgoingTransfer(transferId)

        let started = ContinuousClock.now
        await bridge.waitForAck(
            transferId: transferId,
            minNextSeq: Self.windowSeq,
            minReceivedBytes: Self.windowBytes,
            timeoutMs: 70
        )
        let elapsedMs = started.duration(to: .now).milliseconds
        XCTAssertGreaterThanOrEqual(elapsedMs, 50)
        XCTAssertLessThan(elapsedMs, 800)
    }

    func testOrphanTimeoutDoesNotWakeLaterWait() async {
        let bridge = FileTransferBridge()
        let transferId = UUID().uuidString
        await bridge.beginOutgoingTransfer(transferId)

        let first = Task {
            await bridge.waitForAck(
                transferId: transferId,
                minNextSeq: Self.windowSeq,
                minReceivedBytes: Self.windowBytes,
                timeoutMs: 180
            )
        }
        try? await Task.sleep(for: .milliseconds(20))
        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: Self.windowBytes,
            nextSeq: Self.windowSeq
        ))
        await first.value

        let finished = Flag()
        let second = Task {
            await bridge.waitForAck(
                transferId: transferId,
                minNextSeq: 16,
                minReceivedBytes: Self.windowBytes * 2,
                timeoutMs: 600
            )
            finished.set()
        }

        try? await Task.sleep(for: .milliseconds(260))
        XCTAssertFalse(finished.get(), "Cancelled first-wait timeout must not resume the next wait")

        await bridge.noteAck(FileChunkAckPayload(
            transferId: transferId,
            receivedBytes: Self.windowBytes * 2,
            nextSeq: 16
        ))
        await second.value
        XCTAssertTrue(finished.get())
    }

    func testCancelUnblocksWaitAndMarksCancelled() async {
        let bridge = FileTransferBridge()
        let transferId = UUID().uuidString
        await bridge.beginOutgoingTransfer(transferId)

        let finished = Flag()
        let waiter = Task {
            await bridge.waitForAck(
                transferId: transferId,
                minNextSeq: Self.windowSeq,
                minReceivedBytes: Self.windowBytes,
                timeoutMs: 1500
            )
            finished.set()
        }

        try? await Task.sleep(for: .milliseconds(30))
        XCTAssertFalse(finished.get())
        await bridge.noteCancel(transferId)
        await waiter.value
        XCTAssertTrue(finished.get())
        let cancelled = await bridge.isCancelled(transferId)
        XCTAssertTrue(cancelled)

        let started = ContinuousClock.now
        await bridge.waitForAck(
            transferId: transferId,
            minNextSeq: Self.windowSeq,
            minReceivedBytes: Self.windowBytes,
            timeoutMs: 1500
        )
        XCTAssertLessThan(started.duration(to: .now).milliseconds, 400)

        await bridge.clearTransferFlags(transferId)
        let cleared = await bridge.isCancelled(transferId)
        XCTAssertFalse(cleared)
    }
}

private extension Duration {
    var milliseconds: Int {
        let comps = components
        return Int(comps.seconds * 1000 + comps.attoseconds / 1_000_000_000_000_000)
    }
}

private final class Flag: @unchecked Sendable {
    private let lock = NSLock()
    private var value = false

    func set() {
        lock.lock()
        value = true
        lock.unlock()
    }

    func get() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return value
    }
}
