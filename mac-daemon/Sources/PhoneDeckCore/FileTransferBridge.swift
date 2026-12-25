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
        let destinationDirectory: URL
        let tempURL: URL
        let handle: FileHandle
        var hasher: SHA256
        var receivedBytes: Int64
        var nextExpectedSeq: UInt32
        var chunksSinceAck: Int
    }

    public struct DirectoryListing: Sendable, Equatable {
        public let folderKey: String
        public let currentPath: String
        public let displayPath: String
        public let parentPath: String?
        public let items: [MacFileItem]
    }

    public let downloadsDirectory: URL
    private var incoming: [UUID: IncomingTransfer] = [:]
    private var outgoingAcks: [String: OutgoingAckState] = [:]
    private var nextAckWaitId: UInt64 = 0
    private var cancelledIds: Set<String> = []
    private var recentRecords: [MacTransferRecord] = []

    private struct OutgoingAckState {
        var receivedBytes: Int64 = 0
        var nextSeq: UInt32 = 0
        var wait: AckWait?
    }

    private struct AckWait {
        let id: UInt64
        let minNextSeq: UInt32
        let minReceivedBytes: Int64
        let continuation: CheckedContinuation<Void, Never>
        var timeoutTask: Task<Void, Never>?
    }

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

    public static func homeRootDirectory() -> URL {
        FileManager.default.homeDirectoryForCurrentUser.standardizedFileURL.resolvingSymlinksInPath()
    }

    private static let deniedTopLevelHomeDirs: Set<String> = [
        "library",
        "applications"
    ]

    private static let allowedWriteRoots: Set<String> = [
        "downloads",
        "desktop",
        "documents"
    ]

    public static func isPathInsideHome(_ url: URL) -> Bool {
        let homePath = homeRootDirectory().path
        let targetPath = url.standardizedFileURL.resolvingSymlinksInPath().path
        return targetPath == homePath || targetPath.hasPrefix(homePath + "/")
    }

    /// Rejects hidden files/directories (any path component starting with `.` such as `~/.ssh`,
    /// `~/.gnupg`, `~/.aws`, `~/.kube`, `~/.config`, `~/.zshrc`), `~/Library` (browser profiles,
    /// Keychains, LaunchAgents), and `~/Applications` after full symlink canonicalization.
    public static func isSafeUserPath(_ url: URL) -> Bool {
        let homePath = homeRootDirectory().path
        let resolved = url.standardizedFileURL.resolvingSymlinksInPath().path
        guard resolved == homePath || resolved.hasPrefix(homePath + "/") else { return false }
        if resolved == homePath { return true }

        let relative = String(resolved.dropFirst(homePath.count + 1))
        let components = relative.split(separator: "/").map(String.init)
        guard !components.isEmpty else { return true }
        if deniedTopLevelHomeDirs.contains(components[0].lowercased()) {
            return false
        }
        return !components.contains { $0.hasPrefix(".") }
    }

    /// Restricts phone-to-Mac writes strictly to non-hidden paths inside `~/Downloads`,
    /// `~/Desktop`, or `~/Documents` (never `$HOME` root, hidden dirs, or `~/Library`).
    public static func isAuthorizedWriteDirectory(_ url: URL) -> Bool {
        guard isSafeUserPath(url) else { return false }
        let homePath = homeRootDirectory().path
        let resolved = url.standardizedFileURL.resolvingSymlinksInPath().path
        guard resolved.hasPrefix(homePath + "/") else { return false }
        let relative = String(resolved.dropFirst(homePath.count + 1))
        guard let first = relative.split(separator: "/").first else { return false }
        return allowedWriteRoots.contains(first.lowercased())
    }

    public static func displayPath(for url: URL) -> String {
        let homePath = homeRootDirectory().path
        let targetPath = url.standardizedFileURL.resolvingSymlinksInPath().path
        if targetPath == homePath {
            return "~"
        }
        if targetPath.hasPrefix(homePath + "/") {
            return "~" + targetPath.dropFirst(homePath.count)
        }
        return targetPath
    }

    public static func allowedBrowseDirectory(for folder: String) -> URL {
        let home = homeRootDirectory()
        switch folder.lowercased() {
        case "home", "~":
            return home
        case "desktop":
            return home.appendingPathComponent("Desktop", isDirectory: true)
        case "documents":
            return home.appendingPathComponent("Documents", isDirectory: true)
        default:
            return home.appendingPathComponent("Downloads", isDirectory: true)
        }
    }

    public static func resolveDirectoryPath(_ rawPath: String?) -> URL? {
        guard let trimmed = rawPath?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else {
            return nil
        }
        let expanded = (trimmed as NSString).expandingTildeInPath
        let candidate = URL(fileURLWithPath: expanded).standardizedFileURL.resolvingSymlinksInPath()
        guard isSafeUserPath(candidate) else { return nil }
        var isDir: ObjCBool = false
        guard FileManager.default.fileExists(atPath: candidate.path, isDirectory: &isDir), isDir.boolValue else {
            return nil
        }
        return candidate
    }

    public static func isAuthorizedPullPath(_ rawPath: String) -> URL? {
        let expanded = (rawPath as NSString).expandingTildeInPath
        let candidate = URL(fileURLWithPath: expanded).standardizedFileURL.resolvingSymlinksInPath()
        guard isSafeUserPath(candidate) else {
            return nil
        }
        var isDir: ObjCBool = false
        guard FileManager.default.fileExists(atPath: candidate.path, isDirectory: &isDir), !isDir.boolValue else {
            return nil
        }
        return candidate
    }

    public func listMacDirectory(folder: String, path: String? = nil, limit: Int = 120) -> DirectoryListing {
        let dir = Self.resolveDirectoryPath(path) ?? Self.allowedBrowseDirectory(for: folder)
        let resolvedDir = dir.standardizedFileURL.resolvingSymlinksInPath()
        let homePath = Self.homeRootDirectory().path
        let parentPath: String? = (resolvedDir.path != homePath && Self.isPathInsideHome(resolvedDir.deletingLastPathComponent()))
            ? resolvedDir.deletingLastPathComponent().path
            : nil

        let fm = FileManager.default
        let keys: [URLResourceKey] = [
            .isRegularFileKey,
            .isDirectoryKey,
            .isPackageKey,
            .fileSizeKey,
            .contentModificationDateKey,
            .isHiddenKey
        ]
        let urls = (try? fm.contentsOfDirectory(at: resolvedDir, includingPropertiesForKeys: keys, options: [.skipsHiddenFiles])) ?? []

        var dirs: [MacFileItem] = []
        var files: [MacFileItem] = []
        for url in urls {
            guard Self.isSafeUserPath(url),
                  let vals = try? url.resourceValues(forKeys: Set(keys)),
                  vals.isHidden != true else {
                continue
            }
            let modMs = Int64(((vals.contentModificationDate ?? .distantPast).timeIntervalSince1970 * 1000.0).rounded())
            if vals.isDirectory == true && vals.isPackage != true {
                dirs.append(MacFileItem(
                    name: url.lastPathComponent,
                    path: url.path,
                    sizeBytes: 0,
                    modifiedMs: modMs,
                    mimeType: "inode/directory",
                    isDirectory: true
                ))
            } else if vals.isRegularFile == true {
                let size = Int64(vals.fileSize ?? 0)
                files.append(MacFileItem(
                    name: url.lastPathComponent,
                    path: url.path,
                    sizeBytes: size,
                    modifiedMs: modMs,
                    mimeType: Self.mimeType(for: url),
                    isDirectory: false
                ))
            }
        }
        dirs.sort { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        files.sort { $0.modifiedMs > $1.modifiedMs }
        let combined = Array((dirs + files).prefix(limit))

        let inferredKey: String
        let lowerPath = resolvedDir.path.lowercased()
        if resolvedDir.path == homePath {
            inferredKey = "home"
        } else if lowerPath.hasPrefix(homePath.lowercased() + "/desktop") {
            inferredKey = "desktop"
        } else if lowerPath.hasPrefix(homePath.lowercased() + "/documents") {
            inferredKey = "documents"
        } else if lowerPath.hasPrefix(homePath.lowercased() + "/downloads") {
            inferredKey = "downloads"
        } else {
            inferredKey = folder
        }

        return DirectoryListing(
            folderKey: inferredKey,
            currentPath: resolvedDir.path,
            displayPath: Self.displayPath(for: resolvedDir),
            parentPath: parentPath,
            items: combined
        )
    }

    public func listMacFiles(folder: String, limit: Int = 40) -> [MacFileItem] {
        listMacDirectory(folder: folder, path: nil, limit: limit).items
    }

    private func resolveIncomingDestinationDirectory(_ rawDir: String?) -> URL {
        if let custom = Self.resolveDirectoryPath(rawDir),
           Self.isAuthorizedWriteDirectory(custom),
           FileManager.default.isWritableFile(atPath: custom.path) {
            return custom
        }
        return downloadsDirectory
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
            let targetDir = resolveIncomingDestinationDirectory(offer.destinationDir)
            try FileManager.default.createDirectory(at: targetDir, withIntermediateDirectories: true)
            let tempURL = targetDir.appendingPathComponent(".\(uuid.uuidString).part")
            FileManager.default.createFile(atPath: tempURL.path, contents: nil)
            let handle = try FileHandle(forWritingTo: tempURL)
            incoming[uuid] = IncomingTransfer(
                offer: offer,
                destinationDirectory: targetDir,
                tempURL: tempURL,
                handle: handle,
                hasher: SHA256(),
                receivedBytes: 0,
                nextExpectedSeq: 0,
                chunksSinceAck: 0
            )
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

                let destURL = Self.uniqueDestinationURL(in: state.destinationDirectory, fileName: state.offer.fileName)
                try FileManager.default.moveItem(at: state.tempURL, to: destURL)
                let prettyPath = Self.displayPath(for: destURL)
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
                        savedPath: prettyPath,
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

    public func beginOutgoingTransfer(_ transferId: String) {
        finishAckWait(transferId: transferId)
        outgoingAcks[transferId] = OutgoingAckState()
    }

    public func noteAck(_ ack: FileChunkAckPayload) {
        guard var state = outgoingAcks[ack.transferId] else { return }
        // Handshake / idle ACKs carry no progress and must not satisfy a window.
        if ack.receivedBytes <= 0 && ack.nextSeq == 0 {
            return
        }
        let advanced = ack.nextSeq > state.nextSeq || ack.receivedBytes > state.receivedBytes
        guard advanced else { return }

        state.nextSeq = max(state.nextSeq, ack.nextSeq)
        state.receivedBytes = max(state.receivedBytes, ack.receivedBytes)

        if let wait = state.wait, windowSatisfied(state, wait: wait) {
            state.wait = nil
            outgoingAcks[ack.transferId] = state
            wait.timeoutTask?.cancel()
            wait.continuation.resume()
            return
        }
        outgoingAcks[ack.transferId] = state
    }

    public func noteCancel(_ transferId: String) {
        cancelledIds.insert(transferId)
        if let uuid = UUID(uuidString: transferId) {
            cancelIncoming(transferId: uuid)
        }
        finishAckWait(transferId: transferId)
    }

    public func isCancelled(_ transferId: String) -> Bool {
        cancelledIds.contains(transferId)
    }

    public func clearTransferFlags(_ transferId: String) {
        cancelledIds.remove(transferId)
        finishAckWait(transferId: transferId)
        outgoingAcks.removeValue(forKey: transferId)
    }

    public func waitForAck(
        transferId: String,
        minNextSeq: UInt32,
        minReceivedBytes: Int64,
        timeoutMs: Int = 4000
    ) async {
        if cancelledIds.contains(transferId) {
            return
        }
        if outgoingAcks[transferId] == nil {
            outgoingAcks[transferId] = OutgoingAckState()
        }

        await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
            guard var state = outgoingAcks[transferId] else {
                cont.resume()
                return
            }
            if cancelledIds.contains(transferId) || windowSatisfied(state, minNextSeq: minNextSeq, minReceivedBytes: minReceivedBytes) {
                cont.resume()
                return
            }
            if state.wait != nil {
                finishAckWait(transferId: transferId)
                state = outgoingAcks[transferId] ?? OutgoingAckState()
            }

            nextAckWaitId += 1
            let waitId = nextAckWaitId
            let timeoutTask = Task { [weak self] in
                do {
                    try await Task.sleep(for: .milliseconds(timeoutMs))
                    await self?.timeoutAckWaiter(transferId: transferId, waitId: waitId)
                } catch {
                    return
                }
            }
            state.wait = AckWait(
                id: waitId,
                minNextSeq: minNextSeq,
                minReceivedBytes: minReceivedBytes,
                continuation: cont,
                timeoutTask: timeoutTask
            )
            outgoingAcks[transferId] = state
        }
    }

    private func windowSatisfied(_ state: OutgoingAckState, wait: AckWait) -> Bool {
        windowSatisfied(state, minNextSeq: wait.minNextSeq, minReceivedBytes: wait.minReceivedBytes)
    }

    private func windowSatisfied(_ state: OutgoingAckState, minNextSeq: UInt32, minReceivedBytes: Int64) -> Bool {
        if minNextSeq > 0 && state.nextSeq >= minNextSeq {
            return true
        }
        if minReceivedBytes > 0 && state.receivedBytes >= minReceivedBytes {
            return true
        }
        return false
    }

    private func timeoutAckWaiter(transferId: String, waitId: UInt64) {
        guard var state = outgoingAcks[transferId], let wait = state.wait, wait.id == waitId else {
            return
        }
        state.wait = nil
        outgoingAcks[transferId] = state
        wait.continuation.resume()
    }

    private func finishAckWait(transferId: String) {
        guard var state = outgoingAcks[transferId], let wait = state.wait else { return }
        state.wait = nil
        outgoingAcks[transferId] = state
        wait.timeoutTask?.cancel()
        wait.continuation.resume()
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
