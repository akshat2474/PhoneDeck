import CryptoKit
import Foundation
import Security

/// Per-device credential with unique rotatable 256-bit secret and rolling expiration.
private struct DeviceCredentialRecord: Codable, Sendable {
    var deviceName: String
    var secret: String
    var issuedAtMs: Int64
    var expiresAtMs: Int64
}

/// Persisted authentication store for paired Android devices.
private struct AuthStoreFile: Codable, Sendable {
    var version: Int?
    var secretHex: String?
    var pairedDevices: [String: String]?
    var credentials: [String: DeviceCredentialRecord]?
}

/// Public summary of a paired device for Menu Bar management & revocation.
public struct PairedDeviceInfo: Codable, Sendable, Equatable, Identifiable {
    public var id: String { deviceId }
    public let deviceId: String
    public let deviceName: String

    public init(deviceId: String, deviceName: String) {
        self.deviceId = deviceId
        self.deviceName = deviceName
    }
}

/// Result of authenticating an incoming WebSocket client.
public enum AuthOutcome: Sendable, Equatable {
    case authorized(token: String, serverProof: String?, expiresAtMs: Int64, pinRotated: Bool)
    case rejected(reason: String, message: String)
}

/// Manages 6-digit pairing PINs with brute-force lockout, auto-rotation, device revocation,
/// per-device rotatable secrets with rolling TTL, and mutual HMAC-SHA256 challenge-response auth.
public actor AuthManager {
    public static let maxFailedPinAttempts = 5
    public static let lockoutDurationSeconds: TimeInterval = 60
    public static let defaultCredentialTTLSeconds: TimeInterval = 30 * 24 * 3600

    private let storeURL: URL
    private let nowProvider: @Sendable () -> Date
    private let autoRotateOnPair: Bool
    private let credentialTTL: TimeInterval
    private var credentials: [String: DeviceCredentialRecord]
    private var failedPinAttempts = 0
    private var lockedUntil: Date?
    public private(set) var currentPin: String

    public init(
        configDirectory: URL? = nil,
        fixedPin: String? = nil,
        autoRotateOnPair: Bool = true,
        credentialTTL: TimeInterval = AuthManager.defaultCredentialTTLSeconds,
        nowProvider: @escaping @Sendable () -> Date = Date.init
    ) {
        let dir = configDirectory ?? FileManager.default.homeDirectoryForCurrentUser
            .appendingPathComponent(".config/phonedeck", isDirectory: true)
        self.storeURL = dir.appendingPathComponent("auth.json")
        self.nowProvider = nowProvider
        self.autoRotateOnPair = fixedPin == nil ? autoRotateOnPair : false
        self.credentialTTL = credentialTTL
        self.currentPin = fixedPin ?? Self.generatePin()

        if let loaded = Self.loadStore(from: storeURL) {
            if let existing = loaded.credentials {
                self.credentials = existing
            } else {
                // Force clean re-pairing from legacy static shared-secret format.
                self.credentials = [:]
                Self.saveStore(AuthStoreFile(version: 2, credentials: [:]), to: storeURL)
            }
        } else {
            self.credentials = [:]
            Self.saveStore(AuthStoreFile(version: 2, credentials: [:]), to: storeURL)
        }
    }

    public static func generateNonce(byteCount: Int = 32) -> String {
        var bytes = [UInt8](repeating: 0, count: byteCount)
        _ = SecRandomCopyBytes(kSecRandomDefault, byteCount, &bytes)
        return bytes.map { String(format: "%02x", $0) }.joined()
    }

    public static func computeClientProof(
        secret: String,
        serverNonce: String,
        clientNonce: String,
        deviceId: String
    ) -> String {
        let key = SymmetricKey(data: Data(secret.utf8))
        let msg = Data("client|\(serverNonce)|\(clientNonce)|\(deviceId)".utf8)
        let mac = HMAC<SHA256>.authenticationCode(for: msg, using: key)
        return Data(mac).hexEncodedString()
    }

    public static func computeServerProof(
        secret: String,
        serverNonce: String,
        clientNonce: String,
        deviceId: String
    ) -> String {
        let key = SymmetricKey(data: Data(secret.utf8))
        let msg = Data("server|\(serverNonce)|\(clientNonce)|\(deviceId)".utf8)
        let mac = HMAC<SHA256>.authenticationCode(for: msg, using: key)
        return Data(mac).hexEncodedString()
    }

    public func rotatePin() -> String {
        currentPin = Self.generatePin()
        failedPinAttempts = 0
        lockedUntil = nil
        return currentPin
    }

    /// Authenticates either via mutual challenge-response (`clientNonce` + `clientProof`) or via
    /// one-time 6-digit PIN pairing. Static bearer tokens are rejected whenever `serverNonce` is present.
    public func authenticate(_ request: AuthRequestPayload, serverNonce: String? = nil) -> AuthOutcome {
        let deviceId = request.deviceId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !deviceId.isEmpty else {
            return .rejected(reason: "invalid_device", message: "Missing deviceId")
        }

        if let proof = request.clientProof, !proof.isEmpty {
            return verifyChallengeProof(request, deviceId: deviceId, serverNonce: serverNonce, clientProof: proof)
        }

        if let token = request.token, !token.isEmpty {
            if serverNonce != nil {
                return .rejected(
                    reason: "challenge_required",
                    message: "Static bearer tokens are disabled; update PhoneDeck and re-pair"
                )
            }
            return verifyLegacyDirectTokenForTests(token, deviceId: deviceId)
        }

        return verifyPinAndPair(request, deviceId: deviceId, serverNonce: serverNonce)
    }

    public func pairedDeviceNames() -> [String] {
        credentials.values.map(\.deviceName).sorted()
    }

    public func pairedDevicesList() -> [PairedDeviceInfo] {
        credentials
            .map { PairedDeviceInfo(deviceId: $0.key, deviceName: $0.value.deviceName) }
            .sorted { $0.deviceName.localizedCaseInsensitiveCompare($1.deviceName) == .orderedAscending }
    }

    @discardableResult
    public func revokeDevice(deviceId: String) -> Bool {
        guard credentials.removeValue(forKey: deviceId) != nil else { return false }
        persist()
        return true
    }

    public func revokeAllDevices() {
        credentials.removeAll()
        persist()
    }

    public func pairingURI(host: String, port: UInt16, certFingerprint: String? = nil) -> String {
        var uri = "phonedeck://\(host):\(port)?pin=\(currentPin)"
        if let fp = certFingerprint, !fp.isEmpty {
            uri += "&fp=\(fp)"
        }
        return uri
    }

    private func verifyPinAndPair(_ request: AuthRequestPayload, deviceId: String, serverNonce: String?) -> AuthOutcome {
        let now = nowProvider()
        if let until = lockedUntil, now < until {
            let remaining = max(1, Int(ceil(until.timeIntervalSince(now))))
            return .rejected(
                reason: "rate_limited",
                message: "Too many wrong PIN attempts. Retry in \(remaining)s."
            )
        }

        guard let pin = request.pin?.trimmingCharacters(in: .whitespacesAndNewlines), !pin.isEmpty else {
            return .rejected(reason: "pin_required", message: "Enter the 6-digit PIN from your Mac menu bar")
        }

        guard constantTimeEquals(pin, currentPin) else {
            failedPinAttempts += 1
            if failedPinAttempts >= Self.maxFailedPinAttempts {
                lockedUntil = now.addingTimeInterval(Self.lockoutDurationSeconds)
                failedPinAttempts = 0
                return .rejected(
                    reason: "rate_limited",
                    message: "Too many wrong PIN attempts. Locked for \(Int(Self.lockoutDurationSeconds))s."
                )
            }
            return .rejected(reason: "invalid_pin", message: "Incorrect pairing PIN")
        }

        failedPinAttempts = 0
        lockedUntil = nil
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        let expiresMs = Int64(now.addingTimeInterval(credentialTTL).timeIntervalSince1970 * 1000)
        let deviceSecret = "pd_" + Self.generateNonce(byteCount: 32)
        credentials[deviceId] = DeviceCredentialRecord(
            deviceName: request.deviceName,
            secret: deviceSecret,
            issuedAtMs: nowMs,
            expiresAtMs: expiresMs
        )
        persist()

        var rotated = false
        if autoRotateOnPair {
            currentPin = Self.generatePin()
            rotated = true
        }

        let serverProof: String? = if let sNonce = serverNonce, let cNonce = request.clientNonce, !cNonce.isEmpty {
            Self.computeServerProof(secret: deviceSecret, serverNonce: sNonce, clientNonce: cNonce, deviceId: deviceId)
        } else {
            nil
        }

        return .authorized(
            token: deviceSecret,
            serverProof: serverProof,
            expiresAtMs: expiresMs,
            pinRotated: rotated
        )
    }

    private func verifyChallengeProof(
        _ request: AuthRequestPayload,
        deviceId: String,
        serverNonce: String?,
        clientProof: String
    ) -> AuthOutcome {
        guard let sNonce = serverNonce, !sNonce.isEmpty,
              let cNonce = request.clientNonce, cNonce.count >= 32 else {
            return .rejected(reason: "invalid_challenge", message: "Missing challenge nonce")
        }
        guard var cred = credentials[deviceId] else {
            return .rejected(reason: "unknown_device", message: "Device is not paired")
        }
        let now = nowProvider()
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        if nowMs > cred.expiresAtMs {
            credentials.removeValue(forKey: deviceId)
            persist()
            return .rejected(reason: "token_expired", message: "Device pairing expired; re-pair with PIN")
        }

        let expectedClient = Self.computeClientProof(
            secret: cred.secret,
            serverNonce: sNonce,
            clientNonce: cNonce,
            deviceId: deviceId
        )
        guard constantTimeEquals(clientProof.lowercased(), expectedClient) else {
            return .rejected(reason: "invalid_token", message: "Challenge verification failed")
        }

        // Refresh rolling TTL and device name on valid mutual auth without resending secret on wire.
        let nextExpiresMs = Int64(now.addingTimeInterval(credentialTTL).timeIntervalSince1970 * 1000)
        cred.expiresAtMs = nextExpiresMs
        cred.deviceName = request.deviceName
        credentials[deviceId] = cred
        persist()

        let serverProof = Self.computeServerProof(
            secret: cred.secret,
            serverNonce: sNonce,
            clientNonce: cNonce,
            deviceId: deviceId
        )
        return .authorized(
            token: "",
            serverProof: serverProof,
            expiresAtMs: nextExpiresMs,
            pinRotated: false
        )
    }

    private func verifyLegacyDirectTokenForTests(_ token: String, deviceId: String) -> AuthOutcome {
        guard let cred = credentials[deviceId] else {
            return .rejected(reason: "unknown_device", message: "Device is not paired")
        }
        let nowMs = Int64(nowProvider().timeIntervalSince1970 * 1000)
        if nowMs > cred.expiresAtMs {
            return .rejected(reason: "token_expired", message: "Device pairing expired")
        }
        guard constantTimeEquals(token, cred.secret) else {
            return .rejected(reason: "invalid_token", message: "Invalid device token")
        }
        return .authorized(token: cred.secret, serverProof: nil, expiresAtMs: cred.expiresAtMs, pinRotated: false)
    }

    private func persist() {
        let record = AuthStoreFile(version: 2, credentials: credentials)
        Self.saveStore(record, to: storeURL)
    }

    private static func generatePin() -> String {
        var bytes = [UInt8](repeating: 0, count: 4)
        _ = SecRandomCopyBytes(kSecRandomDefault, 4, &bytes)
        let val = (UInt32(bytes[0]) << 24) | (UInt32(bytes[1]) << 16) | (UInt32(bytes[2]) << 8) | UInt32(bytes[3])
        return String(format: "%06u", val % 1_000_000)
    }

    private static func loadStore(from url: URL) -> AuthStoreFile? {
        guard let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(AuthStoreFile.self, from: data)
    }

    private static func saveStore(_ file: AuthStoreFile, to url: URL) {
        let fm = FileManager.default
        try? fm.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        guard let data = try? JSONEncoder().encode(file) else { return }
        try? data.write(to: url, options: .atomic)
        try? fm.setAttributes([.posixPermissions: 0o600], ofItemAtPath: url.path)
    }
}

private func constantTimeEquals(_ lhs: String, _ rhs: String) -> Bool {
    let a = Array(lhs.utf8)
    let b = Array(rhs.utf8)
    guard a.count == b.count else { return false }
    var diff: UInt8 = 0
    for index in a.indices {
        diff |= a[index] ^ b[index]
    }
    return diff == 0
}

private extension Data {
    func hexEncodedString() -> String {
        map { String(format: "%02x", $0) }.joined()
    }
}
