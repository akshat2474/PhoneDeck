import CryptoKit
import Foundation

public struct SemVer: Comparable, Sendable, Equatable, CustomStringConvertible {
    public let major: Int
    public let minor: Int
    public let patch: Int

    public init(_ major: Int, _ minor: Int, _ patch: Int) {
        self.major = major
        self.minor = minor
        self.patch = patch
    }

    public init?(parsing raw: String) {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        let withoutPrefix = trimmed.hasPrefix("v") || trimmed.hasPrefix("V")
            ? String(trimmed.dropFirst())
            : trimmed
        let core = withoutPrefix.split(separator: "-", maxSplits: 1).first.map(String.init) ?? withoutPrefix
        let parts = core.split(separator: ".")
        guard parts.count >= 2 && parts.count <= 3 else { return nil }
        guard let maj = Int(parts[0]), let min = Int(parts[1]) else { return nil }
        let pat = parts.count == 3 ? (Int(parts[2]) ?? -1) : 0
        guard maj >= 0, min >= 0, pat >= 0 else { return nil }
        self.major = maj
        self.minor = min
        self.patch = pat
    }

    public static func < (lhs: SemVer, rhs: SemVer) -> Bool {
        if lhs.major != rhs.major { return lhs.major < rhs.major }
        if lhs.minor != rhs.minor { return lhs.minor < rhs.minor }
        return lhs.patch < rhs.patch
    }

    public var description: String { "\(major).\(minor).\(patch)" }
}

public struct ReleaseUpdate: Sendable, Equatable {
    public let version: SemVer
    public let tagName: String
    public let releaseURL: URL
    public let assetName: String
    public let assetURL: URL
    public let assetSizeBytes: Int64
    public let checksumsURL: URL?
    public let notes: String

    public init(
        version: SemVer,
        tagName: String,
        releaseURL: URL,
        assetName: String,
        assetURL: URL,
        assetSizeBytes: Int64,
        checksumsURL: URL?,
        notes: String
    ) {
        self.version = version
        self.tagName = tagName
        self.releaseURL = releaseURL
        self.assetName = assetName
        self.assetURL = assetURL
        self.assetSizeBytes = assetSizeBytes
        self.checksumsURL = checksumsURL
        self.notes = notes
    }
}

public enum UpdateState: Sendable, Equatable {
    case idle
    case checking
    case upToDate(current: String)
    case available(ReleaseUpdate, willResetPermissions: Bool = false)
    case downloading(version: String, progress: Double)
    case installing(version: String)
    case failed(String)
}

public enum UpdateCheckerError: Error, LocalizedError, Sendable {
    case badResponse(Int)
    case missingAsset(String)
    case missingChecksum(String)
    case checksumMismatch(expected: String, actual: String)
    case mountFailed(String)
    case missingAppInDmg
    case codeSignatureInvalid
    case permissionResetConfirmationRequired
    case notInstalledAsAppBundle

    public var errorDescription: String? {
        switch self {
        case .badResponse(let code): return "GitHub returned HTTP \(code)"
        case .missingAsset(let arch): return "No macOS \(arch) DMG in release"
        case .missingChecksum(let name): return "SHA-256 missing for \(name)"
        case .checksumMismatch: return "SHA-256 integrity check failed"
        case .mountFailed(let msg): return "Failed to mount DMG: \(msg)"
        case .missingAppInDmg: return "PhoneDeck.app not found in DMG"
        case .codeSignatureInvalid: return "Downloaded app signature invalid"
        case .permissionResetConfirmationRequired: return "Update changes code signature — manual confirmation required to re-grant macOS permissions"
        case .notInstalledAsAppBundle: return "Run PhoneDeck.app from /Applications to self-update"
        }
    }
}

private struct GitHubReleaseResponse: Decodable {
    struct Asset: Decodable {
        let name: String
        let size: Int64
        let browserDownloadURL: String

        enum CodingKeys: String, CodingKey {
            case name, size
            case browserDownloadURL = "browser_download_url"
        }
    }

    let tagName: String
    let htmlURL: String
    let body: String?
    let draft: Bool?
    let prerelease: Bool?
    let assets: [Asset]

    enum CodingKeys: String, CodingKey {
        case tagName = "tag_name"
        case htmlURL = "html_url"
        case body, draft, prerelease, assets
    }
}

public struct UpdateChecker: Sendable {
    public static let defaultRepo = "akshat2474/PhoneDeck"
    public let repo: String

    public init(repo: String = UpdateChecker.defaultRepo) {
        self.repo = repo
    }

    public static func currentAppVersion(bundle: Bundle = .main) -> SemVer {
        let raw = bundle.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0.0"
        return SemVer(parsing: raw) ?? SemVer(1, 0, 0)
    }

    public static func currentArch() -> String {
        #if arch(arm64)
        return "arm64"
        #else
        return "x86_64"
        #endif
    }

    public static func parseRelease(
        data: Data,
        currentVersion: SemVer,
        arch: String = currentArch()
    ) throws -> ReleaseUpdate? {
        let release = try JSONDecoder().decode(GitHubReleaseResponse.self, from: data)
        if release.draft == true || release.prerelease == true { return nil }
        guard let latest = SemVer(parsing: release.tagName), latest > currentVersion else { return nil }
        guard let releaseURL = URL(string: release.htmlURL) else { return nil }

        let dmgAsset = release.assets.first {
            $0.name.lowercased().hasSuffix(".dmg") && $0.name.lowercased().contains(arch.lowercased())
        } ?? release.assets.first {
            $0.name.lowercased().hasSuffix(".dmg")
        }

        guard let asset = dmgAsset, let assetURL = URL(string: asset.browserDownloadURL) else {
            throw UpdateCheckerError.missingAsset(arch)
        }

        let checksumAsset = release.assets.first { $0.name.uppercased() == "SHA256SUMS.TXT" }
        let checksumsURL = checksumAsset.flatMap { URL(string: $0.browserDownloadURL) }

        return ReleaseUpdate(
            version: latest,
            tagName: release.tagName,
            releaseURL: releaseURL,
            assetName: asset.name,
            assetURL: assetURL,
            assetSizeBytes: asset.size,
            checksumsURL: checksumsURL,
            notes: release.body ?? ""
        )
    }

    public static func parseChecksums(_ text: String) -> [String: String] {
        var map: [String: String] = [:]
        for line in text.split(whereSeparator: \.isNewline) {
            let parts = line.split(maxSplits: 1, omittingEmptySubsequences: true) { $0 == " " || $0 == "\t" }
            guard parts.count == 2 else { continue }
            let digest = String(parts[0]).lowercased()
            let fileName = String(parts[1]).trimmingCharacters(in: CharacterSet(charactersIn: " *"))
            guard digest.count == 64 else { continue }
            map[fileName] = digest
        }
        return map
    }

    public static func sha256Hex(of fileURL: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: fileURL)
        defer { try? handle.close() }
        var hasher = SHA256()
        while autoreleasepool(invoking: {
            let chunk = handle.readData(ofLength: 256 * 1024)
            if chunk.isEmpty { return false }
            hasher.update(data: chunk)
            return true
        }) {}
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    public static func verifyFileDigest(fileURL: URL, fileName: String, checksumsText: String) throws {
        let map = parseChecksums(checksumsText)
        guard let expected = map[fileName] else {
            throw UpdateCheckerError.missingChecksum(fileName)
        }
        let actual = try sha256Hex(of: fileURL)
        guard actual == expected else {
            throw UpdateCheckerError.checksumMismatch(expected: expected, actual: actual)
        }
    }

    public func checkLatest(currentVersion: SemVer = UpdateChecker.currentAppVersion()) async throws -> ReleaseUpdate? {
        guard let url = URL(string: "https://api.github.com/repos/\(repo)/releases/latest") else { return nil }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 15)
        request.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        request.setValue("PhoneDeck/\(currentVersion)", forHTTPHeaderField: "User-Agent")

        let (data, response) = try await URLSession.shared.data(for: request)
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            throw UpdateCheckerError.badResponse(http.statusCode)
        }
        return try Self.parseRelease(data: data, currentVersion: currentVersion)
    }

    public func downloadAndVerify(
        update: ReleaseUpdate,
        onProgress: @Sendable @escaping (Double) -> Void
    ) async throws -> URL {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("phonedeck-update-\(update.version)", isDirectory: true)
        try? FileManager.default.removeItem(at: tempDir)
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)

        let dmgDest = tempDir.appendingPathComponent(update.assetName)
        try await streamDownload(from: update.assetURL, to: dmgDest, expectedBytes: update.assetSizeBytes, onProgress: onProgress)

        if let sumsURL = update.checksumsURL {
            var req = URLRequest(url: sumsURL, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 15)
            req.setValue("PhoneDeck", forHTTPHeaderField: "User-Agent")
            let (sumsData, resp) = try await URLSession.shared.data(for: req)
            if let http = resp as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
                throw UpdateCheckerError.badResponse(http.statusCode)
            }
            let sumsText = String(decoding: sumsData, as: UTF8.self)
            try Self.verifyFileDigest(fileURL: dmgDest, fileName: update.assetName, checksumsText: sumsText)
        }
        return dmgDest
    }

    private func streamDownload(
        from url: URL,
        to destination: URL,
        expectedBytes: Int64,
        onProgress: @Sendable @escaping (Double) -> Void
    ) async throws {
        var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 60)
        req.setValue("PhoneDeck", forHTTPHeaderField: "User-Agent")
        let (bytes, response) = try await URLSession.shared.bytes(for: req)
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            throw UpdateCheckerError.badResponse(http.statusCode)
        }
        let total = response.expectedContentLength > 0 ? response.expectedContentLength : max(expectedBytes, 1)
        FileManager.default.createFile(atPath: destination.path, contents: nil)
        let handle = try FileHandle(forWritingTo: destination)
        defer { try? handle.close() }

        var buffer = Data()
        buffer.reserveCapacity(128 * 1024)
        var received: Int64 = 0
        var lastReported = -1.0

        for try await byte in bytes {
            buffer.append(byte)
            if buffer.count >= 64 * 1024 {
                handle.write(buffer)
                received += Int64(buffer.count)
                buffer.removeAll(keepingCapacity: true)
                let pct = min(0.99, Double(received) / Double(total))
                if pct - lastReported >= 0.02 {
                    lastReported = pct
                    onProgress(pct)
                }
            }
        }
        if !buffer.isEmpty {
            handle.write(buffer)
        }
        onProgress(1.0)
    }

    /// Mounts the verified DMG, validates the signed app bundle inside, checks Designated Requirement
    /// continuity for macOS TCC permissions, and spawns a detached updater that waits for this PID
    /// to exit before atomically replacing `targetAppBundle` and relaunching.
    public func stageAndSpawnInstaller(
        dmgURL: URL,
        targetAppBundle: URL,
        currentPid: Int32,
        allowPermissionReset: Bool = true
    ) throws {
        guard targetAppBundle.pathExtension == "app" else {
            throw UpdateCheckerError.notInstalledAsAppBundle
        }
        let mountPoint = FileManager.default.temporaryDirectory
            .appendingPathComponent("phonedeck-mnt-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: mountPoint, withIntermediateDirectories: true)

        let attach = runCommand("/usr/bin/hdiutil", [
            "attach", dmgURL.path, "-mountpoint", mountPoint.path, "-nobrowse", "-readonly", "-quiet"
        ])
        guard attach.exitCode == 0 else {
            try? FileManager.default.removeItem(at: mountPoint)
            throw UpdateCheckerError.mountFailed(attach.stderr)
        }

        let mountedApp = mountPoint.appendingPathComponent("PhoneDeck.app")
        guard FileManager.default.fileExists(atPath: mountedApp.path) else {
            _ = runCommand("/usr/bin/hdiutil", ["detach", mountPoint.path, "-quiet"])
            throw UpdateCheckerError.missingAppInDmg
        }

        let verify = runCommand("/usr/bin/codesign", ["--verify", "--deep", "--strict", mountedApp.path])
        guard verify.exitCode == 0 else {
            _ = runCommand("/usr/bin/hdiutil", ["detach", mountPoint.path, "-quiet"])
            throw UpdateCheckerError.codeSignatureInvalid
        }

        let preservesPermissions = CodeSignatureInspector.willPreservePermissions(
            currentAppURL: targetAppBundle,
            incomingAppURL: mountedApp
        )
        if !preservesPermissions && !allowPermissionReset {
            _ = runCommand("/usr/bin/hdiutil", ["detach", mountPoint.path, "-quiet"])
            try? FileManager.default.removeItem(at: mountPoint)
            throw UpdateCheckerError.permissionResetConfirmationRequired
        }

        let bundleId = Bundle(url: targetAppBundle)?.bundleIdentifier ?? "com.phonedeck.daemon"
        let resetTccFlag = preservesPermissions ? "0" : "1"

        let script = """
        MOUNT="$1"
        TARGET="$2"
        PID="$3"
        DMG="$4"
        RESET_TCC="$5"
        BUNDLE_ID="$6"
        i=0
        while kill -0 "$PID" 2>/dev/null && [ "$i" -lt 40 ]; do
            sleep 0.1
            i=$((i + 1))
        done
        sleep 0.2
        TMP_STAGE="${TARGET}.updating"
        rm -rf "$TMP_STAGE"
        if /usr/bin/ditto "$MOUNT/PhoneDeck.app" "$TMP_STAGE"; then
            rm -rf "$TARGET"
            mv "$TMP_STAGE" "$TARGET"
            /usr/bin/xattr -cr "$TARGET" 2>/dev/null || true
            if [ "$RESET_TCC" = "1" ]; then
                /usr/bin/tccutil reset Accessibility "$BUNDLE_ID" >/dev/null 2>&1 || true
                /usr/bin/tccutil reset ScreenCapture "$BUNDLE_ID" >/dev/null 2>&1 || true
            fi
        fi
        /usr/bin/hdiutil detach "$MOUNT" -quiet 2>/dev/null || true
        rmdir "$MOUNT" 2>/dev/null || true
        rm -rf "$(dirname "$DMG")" 2>/dev/null || true
        /usr/bin/open -n "$TARGET"
        """
        let proc = Process()
        proc.executableURL = URL(fileURLWithPath: "/bin/sh")
        proc.arguments = [
            "-c", script, "--",
            mountPoint.path, targetAppBundle.path, String(currentPid), dmgURL.path,
            resetTccFlag, bundleId
        ]
        proc.standardInput = FileHandle.nullDevice
        proc.standardOutput = FileHandle.nullDevice
        proc.standardError = FileHandle.nullDevice
        try proc.run()
    }

    private func runCommand(_ path: String, _ args: [String]) -> (exitCode: Int32, stderr: String) {
        let proc = Process()
        proc.executableURL = URL(fileURLWithPath: path)
        proc.arguments = args
        let errPipe = Pipe()
        proc.standardError = errPipe
        proc.standardOutput = FileHandle.nullDevice
        do {
            try proc.run()
            proc.waitUntilExit()
            let errData = errPipe.fileHandleForReading.readDataToEndOfFile()
            return (proc.terminationStatus, String(decoding: errData, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines))
        } catch {
            return (-1, error.localizedDescription)
        }
    }
}
