import CryptoKit
import Foundation
import UniformTypeIdentifiers

/// Binary frame framing for high-speed 2-way file transfer chunks over WebSocket.
/// Header layout (24 bytes, big-endian):
/// - Byte 0: frameType = 0x03 (FILE_CHUNK)
/// - Byte 1: flags (0x01 = final chunk)
/// - Bytes 2..3: reserved (0x0000)
/// - Bytes 4..19: 16-byte raw UUID bytes (transferId)
/// - Bytes 20..23: UInt32 chunk sequence index (big-endian)
/// - Bytes 24..N: raw file payload bytes
public enum BinaryFileChunkCodec {
    public static let frameType: UInt8 = 0x03
    public static let flagFinal: UInt8 = 0x01
    public static let headerSize = 24
    public static let defaultChunkSize = 128 * 1024 // 128 KB

    public struct DecodedChunk: Sendable, Equatable {
        public let transferId: UUID
        public let seq: UInt32
        public let isFinal: Bool
        public let payload: Data
    }

    public static func isFileChunkPacket(_ data: Data) -> Bool {
        data.count >= headerSize && data[data.startIndex] == frameType
    }

    public static func encode(transferId: UUID, seq: UInt32, isFinal: Bool, payload: Data) -> Data {
        var packet = Data(capacity: headerSize + payload.count)
        packet.append(frameType)
        packet.append(isFinal ? flagFinal : 0x00)
        packet.append(0x00)
        packet.append(0x00)
        withUnsafeBytes(of: transferId.uuid) { packet.append(contentsOf: $0) }
        var beSeq = seq.bigEndian
        withUnsafeBytes(of: &beSeq) { packet.append(contentsOf: $0) }
        packet.append(payload)
        return packet
    }

    public static func decode(_ data: Data) -> DecodedChunk? {
        guard data.count >= headerSize else { return nil }
        let base = data.startIndex
        guard data[base] == frameType else { return nil }
        let isFinal = (data[base + 1] & flagFinal) != 0

        let uuidBytes: uuid_t = (
            data[base + 4], data[base + 5], data[base + 6], data[base + 7],
            data[base + 8], data[base + 9], data[base + 10], data[base + 11],
            data[base + 12], data[base + 13], data[base + 14], data[base + 15],
            data[base + 16], data[base + 17], data[base + 18], data[base + 19]
        )
        let transferId = UUID(uuid: uuidBytes)

        let seq: UInt32 = (UInt32(data[base + 20]) << 24)
            | (UInt32(data[base + 21]) << 16)
            | (UInt32(data[base + 22]) << 8)
            | UInt32(data[base + 23])

        let payload = data.subdata(in: (base + headerSize)..<data.endIndex)
        return DecodedChunk(transferId: transferId, seq: seq, isFinal: isFinal, payload: payload)
    }
}

/// Summary of a completed or active Mac-side file transfer for Menu Bar status display.
public struct MacTransferRecord: Sendable, Equatable, Identifiable {
    public let id: String
    public let fileName: String
    public let sizeBytes: Int64
    public let direction: String
    public let savedPath: String?
    public let completedAt: Date
    public let ok: Bool

    public init(
        id: String,
        fileName: String,
        sizeBytes: Int64,
        direction: String,
        savedPath: String?,
        completedAt: Date = Date(),
        ok: Bool
    ) {
        self.id = id
        self.fileName = fileName
        self.sizeBytes = sizeBytes
        self.direction = direction
        self.savedPath = savedPath
        self.completedAt = completedAt
        self.ok = ok
    }
}

/// Manages streaming Mac <-> Phone file transfers with SHA-256 verification,
/// atomic .part staging in ~/Downloads/PhoneDeck, and safe folder browsing.
public actor FileTransferBridge {
    private struct IncomingTransfer {
        let offer: FileOfferPayload
        let tempURL: URL
        let handle: FileHandle
        var hasher: SHA256
        var receivedBytes: Int64
        var nextExpectedSeq: UInt32
        var chunksSinceAck: Int
    }

    public let downloadsDirectory: URL
    private var incoming: [UUID: IncomingTransfer] = [:]
    private var ackWaiters: [String: CheckedContinuation<Int64, Never>] = [:]
    private var cancelledIds: Set<String> = []
    private var recentRecords: [MacTransferRecord] = []

    public init(downloadsDirectory: URL? = nil) {
        let defaultDir = FileManager.default.homeDirectoryForCurrentUser
            .appendingPathComponent("Downloads", isDirectory: true)
            .appendingPathComponent("PhoneDeck", isDirectory: true)
        self.downloadsDirectory = downloadsDirectory ?? defaultDir
    }

    public func recentTransfers() -> [MacTransferRecord] {
        recentRecords
    }

    // MARK: - Safe Filename & Folder Browsing

    public static func sanitizeFileName(_ raw: String) -> String {
        let lastComponent = (raw as NSString).lastPathComponent
        let forbidden = CharacterSet(charactersIn: "/:\\\0\n\r")
        let cleaned = lastComponent
            .components(separatedBy: forbidden)
            .joined(separator: "_")
            .trimmingCharacters(in: CharacterSet(charactersIn: ". "))
        if cleaned.isEmpty {
            return "PhoneDeck-File"
        }
        if cleaned.count > 180 {
            let ext = (cleaned as NSString).pathExtension
            let base = (cleaned as NSString).deletingPathExtension
            let trimmedBase = String(base.prefix(max(1, 175 - ext.count)))
            return ext.isEmpty ? trimmedBase : "\(trimmedBase).\(ext)"
        }
        return cleaned
    }

    public static func uniqueDestinationURL(in directory: URL, fileName: String) -> URL {
        let fm = FileManager.default
        let safe = sanitizeFileName(fileName)
        let candidate = directory.appendingPathComponent(safe)
        if !fm.fileExists(atPath: candidate.path) {
            return candidate
        }
        let ext = (safe as NSString).pathExtension
        let stem = (safe as NSString).deletingPathExtension
        for idx in 2...999 {
            let numbered = ext.isEmpty ? "\(stem) (\(idx))" : "\(stem) (\(idx)).\(ext)"
            let next = directory.appendingPathComponent(numbered)
            if !fm.fileExists(atPath: next.path) {
                return next
            }
        }
        return directory.appendingPathComponent("\(UUID().uuidString.prefix(8))-\(safe)")
    }

    public static func mimeType(for url: URL) -> String {
        if let type = UTType(filenameExtension: url.pathExtension), let mime = type.preferredMIMEType {
            return mime
        }
        return "application/octet-stream"
    }

    public static func computeSha256(of url: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var hasher = SHA256()
        while true {
            let chunk = try handle.read(upToCount: 256 * 1024) ?? Data()
            if chunk.isEmpty { break }
            hasher.update(data: chunk)
        }
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    public static func allowedBrowseDirectory(for folder: String) -> URL {
        let home = FileManager.default.homeDirectoryForCurrentUser
        switch folder.lowercased() {
        case "desktop":
            return home.appendingPathComponent("Desktop", isDirectory: true)
        case "documents":
            return home.appendingPathComponent("Documents", isDirectory: true)
        default:
            return home.appendingPathComponent("Downloads", isDirectory: true)
        }
    }

    public static func isAuthorizedPullPath(_ rawPath: String) -> URL? {
        let candidate = URL(fileURLWithPath: rawPath).standardizedFileURL.resolvingSymlinksInPath()
        let allowedRoots = ["downloads", "desktop", "documents"].map {
            allowedBrowseDirectory(for: $0).standardizedFileURL.resolvingSymlinksInPath().path
        }
        let targetPath = candidate.path
        guard allowedRoots.contains(where: { targetPath.hasPrefix($0 + "/") }) else {
            return nil
        }
        var isDir: ObjCBool = false
        guard FileManager.default.fileExists(atPath: targetPath, isDirectory: &isDir), !isDir.boolValue else {
            return nil
        }
        return candidate
    }

    public func listMacFiles(folder: String, limit: Int = 40) -> [MacFileItem] {
        let dir = Self.allowedBrowseDirectory(for: folder)
        let fm = FileManager.default
        let keys: [URLResourceKey] = [.isRegularFileKey, .fileSizeKey, .contentModificationDateKey, .isHiddenKey]
        guard let urls = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: keys, options: [.skipsHiddenFiles]) else {
            return []
        }

        var items: [MacFileItem] = []
        for url in urls {
            guard let vals = try? url.resourceValues(forKeys: Set(keys)),
                  vals.isRegularFile == true,
                  vals.isHidden != true else {
                continue
            }
            let size = Int64(vals.fileSize ?? 0)
            let modMs = Int64(((vals.contentModificationDate ?? .distantPast).timeIntervalSince1970 * 1000.0).rounded())
            items.append(MacFileItem(
                name: url.lastPathComponent,
                path: url.path,
                sizeBytes: size,
                modifiedMs: modMs,
                mimeType: Self.mimeType(for: url)
            ))
        }
        items.sort { $0.modifiedMs > $1.modifiedMs }
        return Array(items.prefix(limit))
    }

    // MARK: - Receiving (Phone -> Mac)

    public func beginIncomingTransfer(_ offer: FileOfferPayload) -> (ok: Bool, error: String?) {
        guard let uuid = UUID(uuidString: offer.transferId) else {
            return (false, "Invalid transferId")
        }
        guard offer.sizeBytes >= 0 else {
            return (false, "Invalid file size")
        }
        do {
            try FileManager.default.createDirectory(at: downloadsDirectory, withIntermediateDirectories: true)
            let tempURL = downloadsDirectory.appendingPathComponent(".\(uuid.uuidString).part")
            FileManager.default.createFile(atPath: tempURL.path, contents: nil)
            let handle = try FileHandle(forWritingTo: tempURL)
            incoming[uuid] = IncomingTransfer(
                offer: offer,
                tempURL: tempURL,
                handle: handle,
                hasher: SHA256(),
                receivedBytes: 0,
                nextExpectedSeq: 0,
                chunksSinceAck: 0
            )
            // Handle 0-byte empty file immediately
            if offer.sizeBytes == 0 {
                return (true, nil)
            }
            return (true, nil)
        } catch {
            return (false, error.localizedDescription)
        }
    }

    public enum ChunkProcessResult: Sendable {
        case ack(FileChunkAckPayload)
        case completed(FileCompletePayload, MacTransferRecord)
        case none
        case failed(FileCompletePayload)
    }

    public func appendIncomingChunk(_ chunk: BinaryFileChunkCodec.DecodedChunk) -> ChunkProcessResult {
        guard var state = incoming[chunk.transferId] else {
            return .none
        }
        if chunk.seq != state.nextExpectedSeq {
            cancelIncoming(transferId: chunk.transferId)
            return .failed(FileCompletePayload(
                transferId: chunk.transferId.uuidString,
                ok: false,
                error: "Out-of-order chunk \(chunk.seq) (expected \(state.nextExpectedSeq))"
            ))
        }

        do {
            if !chunk.payload.isEmpty {
                try state.handle.write(contentsOf: chunk.payload)
                state.hasher.update(data: chunk.payload)
                state.receivedBytes += Int64(chunk.payload.count)
            }
            state.nextExpectedSeq += 1
            state.chunksSinceAck += 1

            let done = chunk.isFinal || (state.offer.sizeBytes > 0 && state.receivedBytes >= state.offer.sizeBytes)
            if done {
                try state.handle.close()
                incoming.removeValue(forKey: chunk.transferId)

                let computedSha = state.hasher.finalize().map { String(format: "%02x", $0) }.joined()
                let expectedSha = state.offer.sha256.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                let shaVerified = expectedSha.isEmpty || computedSha == expectedSha

                guard shaVerified else {
                    try? FileManager.default.removeItem(at: state.tempURL)
                    return .failed(FileCompletePayload(
                        transferId: chunk.transferId.uuidString,
                        ok: false,
                        sha256Verified: false,
                        error: "SHA-256 integrity mismatch"
                    ))
                }

                let destURL = Self.uniqueDestinationURL(in: downloadsDirectory, fileName: state.offer.fileName)
                try FileManager.default.moveItem(at: state.tempURL, to: destURL)
                let record = MacTransferRecord(
                    id: state.offer.transferId,
                    fileName: destURL.lastPathComponent,
                    sizeBytes: state.receivedBytes,
                    direction: "phone_to_mac",
                    savedPath: destURL.path,
                    ok: true
                )
                recordHistory(record)
                return .completed(
                    FileCompletePayload(
                        transferId: state.offer.transferId,
                        ok: true,
                        savedPath: destURL.path,
                        sha256Verified: true
                    ),
                    record
                )
            }

            if state.chunksSinceAck >= 4 {
                state.chunksSinceAck = 0
                incoming[chunk.transferId] = state
                return .ack(FileChunkAckPayload(
                    transferId: state.offer.transferId,
                    receivedBytes: state.receivedBytes,
                    nextSeq: state.nextExpectedSeq
                ))
            }
            incoming[chunk.transferId] = state
            return .none
        } catch {
            cancelIncoming(transferId: chunk.transferId)
            return .failed(FileCompletePayload(
                transferId: state.offer.transferId,
                ok: false,
                error: error.localizedDescription
            ))
        }
    }

    public func cancelIncoming(transferId: UUID) {
        guard let state = incoming.removeValue(forKey: transferId) else { return }
        try? state.handle.close()
        try? FileManager.default.removeItem(at: state.tempURL)
    }

    // MARK: - Outgoing Flow Control (Mac -> Phone)

    public func noteAck(_ ack: FileChunkAckPayload) {
        if let waiter = ackWaiters.removeValue(forKey: ack.transferId) {
            waiter.resume(returning: ack.receivedBytes)
        }
    }

    public func noteCancel(_ transferId: String) {
        cancelledIds.insert(transferId)
        if let uuid = UUID(uuidString: transferId) {
            cancelIncoming(transferId: uuid)
        }
        if let waiter = ackWaiters.removeValue(forKey: transferId) {
            waiter.resume(returning: -1)
        }
    }

    public func isCancelled(_ transferId: String) -> Bool {
        cancelledIds.contains(transferId)
    }

    public func clearTransferFlags(_ transferId: String) {
        cancelledIds.remove(transferId)
        if let waiter = ackWaiters.removeValue(forKey: transferId) {
            waiter.resume(returning: -1)
        }
    }

    public func waitForAck(transferId: String, timeoutMs: Int = 4000) async {
        _ = await withCheckedContinuation { (cont: CheckedContinuation<Int64, Never>) in
            ackWaiters[transferId] = cont
            Task { [weak self] in
                try? await Task.sleep(for: .milliseconds(timeoutMs))
                await self?.timeoutAckWaiter(transferId: transferId)
            }
        }
    }

    private func timeoutAckWaiter(transferId: String) {
        if let waiter = ackWaiters.removeValue(forKey: transferId) {
            waiter.resume(returning: 0)
        }
    }

    public func recordOutgoingCompletion(transferId: String, fileName: String, sizeBytes: Int64, ok: Bool) {
        recordHistory(MacTransferRecord(
            id: transferId,
            fileName: fileName,
            sizeBytes: sizeBytes,
            direction: "mac_to_phone",
            savedPath: nil,
            ok: ok
        ))
    }

    private func recordHistory(_ rec: MacTransferRecord) {
        recentRecords.insert(rec, at: 0)
        if recentRecords.count > 12 {
            recentRecords = Array(recentRecords.prefix(12))
        }
    }
}
