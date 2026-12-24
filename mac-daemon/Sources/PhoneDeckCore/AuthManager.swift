import CryptoKit
import Foundation

/// Persisted authentication record for paired Android devices.
private struct AuthStoreFile: Codable, Sendable {
    var secretHex: String
    var pairedDevices: [String: String] // deviceId -> deviceName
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
    case authorized(token: String, pinRotated: Bool)
    case rejected(reason: String, message: String)
}

/// Manages 6-digit pairing PINs with brute-force lockout, auto-rotation, device revocation,
/// and persistent HMAC-SHA256 device tokens.
public actor AuthManager {
    public static let maxFailedPinAttempts = 5
    public static let lockoutDurationSeconds: TimeInterval = 60

    private let storeURL: URL
    private let nowProvider: @Sendable () -> Date
    private let autoRotateOnPair: Bool
    private var secretData: Data
    private var pairedDevices: [String: String]
    private var failedPinAttempts = 0
    private var lockedUntil: Date?
    public private(set) var currentPin: String

    public init(
        configDirectory: URL? = nil,
        fixedPin: String? = nil,
        autoRotateOnPair: Bool = true,
        nowProvider: @escaping @Sendable () -> Date = Date.init
    ) {
        let dir = configDirectory ?? FileManager.default.homeDirectoryForCurrentUser
            .appendingPathComponent(".config/phonedeck", isDirectory: true)
        self.storeURL = dir.appendingPathComponent("auth.json")
        self.nowProvider = nowProvider
        self.autoRotateOnPair = fixedPin == nil ? autoRotateOnPair : false
        self.currentPin = fixedPin ?? Self.generatePin()

        if let loaded = Self.loadStore(from: storeURL), let data = Data(hexString: loaded.secretHex) {
            self.secretData = data
            self.pairedDevices = loaded.pairedDevices
        } else {
            let key = SymmetricKey(size: .bits256)
            self.secretData = key.withUnsafeBytes { Data($0) }
            self.pairedDevices = [:]
            Self.saveStore(
                AuthStoreFile(secretHex: secretData.hexEncodedString(), pairedDevices: [:]),
                to: storeURL
            )
        }
    }

    public func rotatePin() -> String {
        currentPin = Self.generatePin()
        failedPinAttempts = 0
        lockedUntil = nil
        return currentPin
    }

    public func authenticate(_ request: AuthRequestPayload) -> AuthOutcome {
        let deviceId = request.deviceId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !deviceId.isEmpty else {
            return .rejected(reason: "invalid_device", message: "Missing deviceId")
        }

        if let token = request.token, !token.isEmpty {
            return verifyExistingToken(token, deviceId: deviceId)
        }

        return verifyPinAndPair(request, deviceId: deviceId)
    }

    public func pairedDeviceNames() -> [String] {
        Array(pairedDevices.values).sorted()
    }

    public func pairedDevicesList() -> [PairedDeviceInfo] {
        pairedDevices
            .map { PairedDeviceInfo(deviceId: $0.key, deviceName: $0.value) }
            .sorted { $0.deviceName.localizedCaseInsensitiveCompare($1.deviceName) == .orderedAscending }
    }

    @discardableResult
    public func revokeDevice(deviceId: String) -> Bool {
        guard pairedDevices.removeValue(forKey: deviceId) != nil else { return false }
        persist()
        return true
    }

    public func pairingURI(host: String, port: UInt16) -> String {
        "phonedeck://\(host):\(port)?pin=\(currentPin)"
    }

    private func verifyPinAndPair(_ request: AuthRequestPayload, deviceId: String) -> AuthOutcome {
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
        pairedDevices[deviceId] = request.deviceName
        persist()

        var rotated = false
        if autoRotateOnPair {
            currentPin = Self.generatePin()
            rotated = true
        }
        return .authorized(token: computeToken(for: deviceId), pinRotated: rotated)
    }

    private func verifyExistingToken(_ token: String, deviceId: String) -> AuthOutcome {
        guard pairedDevices[deviceId] != nil else {
            return .rejected(reason: "unknown_device", message: "Device is not paired")
        }
        let expected = computeToken(for: deviceId)
        guard constantTimeEquals(token, expected) else {
            return .rejected(reason: "invalid_token", message: "Invalid device token")
        }
        return .authorized(token: expected, pinRotated: false)
    }

    private func computeToken(for deviceId: String) -> String {
        let key = SymmetricKey(data: secretData)
        let mac = HMAC<SHA256>.authenticationCode(for: Data(deviceId.utf8), using: key)
        return "pd_" + Data(mac).hexEncodedString()
    }

    private func persist() {
        let record = AuthStoreFile(
            secretHex: secretData.hexEncodedString(),
            pairedDevices: pairedDevices
        )
        Self.saveStore(record, to: storeURL)
    }

    private static func generatePin() -> String {
        String(format: "%06d", Int.random(in: 0...999_999))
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

    init?(hexString: String) {
        guard hexString.count.isMultiple(of: 2) else { return nil }
        var bytes = Data(capacity: hexString.count / 2)
        var idx = hexString.startIndex
        while idx < hexString.endIndex {
            let next = hexString.index(idx, offsetBy: 2)
            guard let byte = UInt8(hexString[idx..<next], radix: 16) else { return nil }
            bytes.append(byte)
            idx = next
        }
        self = bytes
    }
}
