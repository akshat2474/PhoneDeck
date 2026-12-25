import CryptoKit
import Foundation
import UniformTypeIdentifiers

public enum TransferDirection: String, Sendable {
    case macToPhone = "mac_to_phone"
    case phoneToMac = "phone_to_mac"
}

public enum TransferState: String, Sendable {
    case active
    case completed
    case failed
}

public struct IOSFileTransferRecord: Identifiable, Sendable, Equatable {
    public let id: String
    public let fileName: String
    public let sizeBytes: Int64
    public var transferredBytes: Int64
    public let direction: TransferDirection
    public var state: TransferState
    public var sha256Verified: Bool
    public var localURL: URL?
    public var savedPathLabel: String?
    public var error: String?

    public var progress: Double {
        guard sizeBytes > 0 else { return state == .completed ? 1.0 : 0.0 }
        return min(1.0, Double(transferredBytes) / Double(sizeBytes))
    }
}

/// Manages 2-way binary `0x03` chunked file transfers with SHA-256 verification and iOS Files storage.
public actor FileTransferClient {
    private struct IncomingState {
        let offer: FileOfferPayload
        let tempURL: URL
        let handle: FileHandle
        var hasher: SHA256
        var receivedBytes: Int64
        var nextExpectedSeq: UInt32
        var chunksSinceAck: Int
    }

    public static let chunkSize = 32 * 1024
    private let downloadsDir: URL
    private var incoming: [UUID: IncomingState] = [:]
    private var records: [IOSFileTransferRecord] = []
    private let onRecordsChanged: @Sendable ([IOSFileTransferRecord]) -> Void
    private let sendControl: @Sendable (Data) -> Void
    private let sendBinary: @Sendable (Data) -> Void

    public init(
        downloadsDirectory: URL? = nil,
        onRecordsChanged: @escaping @Sendable ([IOSFileTransferRecord]) -> Void,
        sendControl: @escaping @Sendable (Data) -> Void,
        sendBinary: @escaping @Sendable (Data) -> Void
    ) {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        self.downloadsDir = downloadsDirectory ?? docs.appendingPathComponent("PhoneDeck", isDirectory: true)
        self.onRecordsChanged = onRecordsChanged
        self.sendControl = sendControl
        self.sendBinary = sendBinary
        try? FileManager.default.createDirectory(at: self.downloadsDir, withIntermediateDirectories: true)
    }

    public func currentRecords() -> [IOSFileTransferRecord] {
        records
    }

    public static func sha256Hex(of fileURL: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: fileURL)
        defer { try? handle.close() }
        var hasher = SHA256()
        while autoreleasepool(invoking: {
            let chunk = (try? handle.read(upToCount: 256 * 1024)) ?? Data()
            if chunk.isEmpty { return false }
            hasher.update(data: chunk)
            return true
        }) {}
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    public func handleIncomingOffer(_ offer: FileOfferPayload) {
        guard let uuid = UUID(uuidString: offer.transferId) else { return }
        do {
            try FileManager.default.createDirectory(at: downloadsDir, withIntermediateDirectories: true)
            let tempURL = downloadsDir.appendingPathComponent(".\(uuid.uuidString).part")
            FileManager.default.createFile(atPath: tempURL.path, contents: nil)
            let handle = try FileHandle(forWritingTo: tempURL)
            incoming[uuid] = IncomingState(
                offer: offer,
                tempURL: tempURL,
                handle: handle,
                hasher: SHA256(),
                receivedBytes: 0,
                nextExpectedSeq: 0,
                chunksSinceAck: 0
            )
            upsertRecord(IOSFileTransferRecord(
                id: offer.transferId,
                fileName: offer.fileName,
                sizeBytes: offer.sizeBytes,
                transferredBytes: 0,
                direction: .macToPhone,
                state: .active,
                sha256Verified: false,
                localURL: nil,
                savedPathLabel: nil,
                error: nil
            ))
            emitAck(transferId: offer.transferId, receivedBytes: 0, nextSeq: 0)
        } catch {
            emitComplete(transferId: offer.transferId, ok: false, sha256Verified: false, error: error.localizedDescription)
        }
    }

    public func handleIncomingChunk(_ chunk: BinaryFileChunkCodec.DecodedChunk) {
        guard var state = incoming[chunk.transferId] else { return }
        guard chunk.seq == state.nextExpectedSeq else {
            try? state.handle.close()
            try? FileManager.default.removeItem(at: state.tempURL)
            incoming.removeValue(forKey: chunk.transferId)
            markFailed(id: state.offer.transferId, error: "Out-of-order chunk \(chunk.seq)")
            emitComplete(transferId: state.offer.transferId, ok: false, sha256Verified: false, error: "Out-of-order chunk")
            return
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
                let computed = state.hasher.finalize().map { String(format: "%02x", $0) }.joined()
                let expected = state.offer.sha256.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                let verified = expected.isEmpty || computed == expected
                guard verified else {
                    try? FileManager.default.removeItem(at: state.tempURL)
                    markFailed(id: state.offer.transferId, error: "SHA-256 mismatch")
                    emitComplete(transferId: state.offer.transferId, ok: false, sha256Verified: false, error: "SHA-256 mismatch")
                    return
                }
                let destURL = uniqueDestinationURL(fileName: state.offer.fileName)
                try FileManager.default.moveItem(at: state.tempURL, to: destURL)
                upsertRecord(IOSFileTransferRecord(
                    id: state.offer.transferId,
                    fileName: destURL.lastPathComponent,
                    sizeBytes: state.receivedBytes,
                    transferredBytes: state.receivedBytes,
                    direction: .macToPhone,
                    state: .completed,
                    sha256Verified: true,
                    localURL: destURL,
                    savedPathLabel: "Files/PhoneDeck",
                    error: nil
                ))
                emitComplete(transferId: state.offer.transferId, ok: true, sha256Verified: true, error: nil)
                return
            }

            incoming[chunk.transferId] = state
            updateProgress(id: state.offer.transferId, receivedBytes: state.receivedBytes)
            if state.chunksSinceAck >= 8 {
                state.chunksSinceAck = 0
                incoming[chunk.transferId] = state
                emitAck(transferId: state.offer.transferId, receivedBytes: state.receivedBytes, nextSeq: state.nextExpectedSeq)
            }
        } catch {
            try? state.handle.close()
            try? FileManager.default.removeItem(at: state.tempURL)
            incoming.removeValue(forKey: chunk.transferId)
            markFailed(id: state.offer.transferId, error: error.localizedDescription)
        }
    }

    public func sendFile(at url: URL, destinationDir: String?) async {
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }

        let transferUUID = UUID()
        let transferId = transferUUID.uuidString
        let fileName = url.lastPathComponent
        do {
            let attrs = try FileManager.default.attributesOfItem(atPath: url.path)
            let size = (attrs[.size] as? NSNumber)?.int64Value ?? 0
            let digest = try Self.sha256Hex(of: url)
            let mime = UTType(filenameExtension: url.pathExtension)?.preferredMIMEType ?? "application/octet-stream"

            upsertRecord(IOSFileTransferRecord(
                id: transferId,
                fileName: fileName,
                sizeBytes: size,
                transferredBytes: 0,
                direction: .phoneToMac,
                state: .active,
                sha256Verified: false,
                localURL: url,
                savedPathLabel: destinationDir,
                error: nil
            ))

            let offer = FileOfferPayload(
                transferId: transferId,
                fileName: fileName,
                sizeBytes: size,
                mimeType: mime,
                sha256: digest,
                direction: "phone_to_mac",
                destinationDir: destinationDir
            )
            if let encoded = try? JSONEncoder().encode(WireEnvelope(type: .fileOffer, payload: offer)) {
                sendControl(encoded)
            }

            let handle = try FileHandle(forReadingFrom: url)
            defer { try? handle.close() }
            var seq: UInt32 = 0
            var sent: Int64 = 0
            while true {
                let chunk = (try? handle.read(upToCount: Self.chunkSize)) ?? Data()
                let isFinal = chunk.count < Self.chunkSize || (sent + Int64(chunk.count) >= size)
                let packet = BinaryFileChunkCodec.encode(transferId: transferUUID, seq: seq, isFinal: isFinal, payload: chunk)
                sendBinary(packet)
                sent += Int64(chunk.count)
                seq += 1
                updateProgress(id: transferId, receivedBytes: sent)
                if isFinal { break }
                if seq % 8 == 0 {
                    try? await Task.sleep(for: .milliseconds(8))
                }
            }
        } catch {
            markFailed(id: transferId, error: error.localizedDescription)
        }
    }

    public func handleComplete(_ payload: FileCompletePayload) {
        if let idx = records.firstIndex(where: { $0.id == payload.transferId }) {
            records[idx].state = payload.ok ? .completed : .failed
            records[idx].sha256Verified = payload.sha256Verified
            if let saved = payload.savedPath { records[idx].savedPathLabel = saved }
            records[idx].error = payload.error
            if payload.ok { records[idx].transferredBytes = records[idx].sizeBytes }
            onRecordsChanged(records)
        }
    }

    private func emitAck(transferId: String, receivedBytes: Int64, nextSeq: UInt32) {
        let ack = FileChunkAckPayload(transferId: transferId, receivedBytes: receivedBytes, nextSeq: nextSeq)
        if let data = try? JSONEncoder().encode(WireEnvelope(type: .fileChunkAck, payload: ack)) {
            sendControl(data)
        }
    }

    private func emitComplete(transferId: String, ok: Bool, sha256Verified: Bool, error: String?) {
        let done = FileCompletePayload(transferId: transferId, ok: ok, savedPath: nil, sha256Verified: sha256Verified, error: error)
        if let data = try? JSONEncoder().encode(WireEnvelope(type: .fileComplete, payload: done)) {
            sendControl(data)
        }
    }

    private func upsertRecord(_ record: IOSFileTransferRecord) {
        if let idx = records.firstIndex(where: { $0.id == record.id }) {
            records[idx] = record
        } else {
            records.insert(record, at: 0)
            if records.count > 40 { records = Array(records.prefix(40)) }
        }
        onRecordsChanged(records)
    }

    private func updateProgress(id: String, receivedBytes: Int64) {
        guard let idx = records.firstIndex(where: { $0.id == id }) else { return }
        records[idx].transferredBytes = receivedBytes
        onRecordsChanged(records)
    }

    private func markFailed(id: String, error: String) {
        guard let idx = records.firstIndex(where: { $0.id == id }) else { return }
        records[idx].state = .failed
        records[idx].error = error
        onRecordsChanged(records)
    }

    private func uniqueDestinationURL(fileName: String) -> URL {
        let safe = (fileName as NSString).lastPathComponent
            .trimmingCharacters(in: CharacterSet(charactersIn: ". "))
        let baseName = safe.isEmpty ? "PhoneDeck-File" : safe
        let candidate = downloadsDir.appendingPathComponent(baseName)
        if !FileManager.default.fileExists(atPath: candidate.path) { return candidate }
        let ext = (baseName as NSString).pathExtension
        let stem = (baseName as NSString).deletingPathExtension
        for n in 2...999 {
            let nextName = ext.isEmpty ? "\(stem) (\(n))" : "\(stem) (\(n)).\(ext)"
            let next = downloadsDir.appendingPathComponent(nextName)
            if !FileManager.default.fileExists(atPath: next.path) { return next }
        }
        return downloadsDir.appendingPathComponent("\(UUID().uuidString.prefix(6))-\(baseName)")
    }
}
