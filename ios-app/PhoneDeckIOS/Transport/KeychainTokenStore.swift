import Foundation
import Security

public struct SavedMacDevice: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public var hostName: String
    public var chipName: String
    public var lanHost: String?
    public var port: UInt16
    public var lastTransport: String
    public var lastConnectedAtMs: Int64
    public var certFingerprint: String?
    public var thumbnailFileName: String?
    public var lastActiveApp: String?
    public var lastBatteryPct: Int?

    public init(
        id: String,
        hostName: String,
        chipName: String = "Apple Silicon",
        lanHost: String? = nil,
        port: UInt16 = 7742,
        lastTransport: String = "Wi-Fi",
        lastConnectedAtMs: Int64 = 0,
        certFingerprint: String? = nil,
        thumbnailFileName: String? = nil,
        lastActiveApp: String? = nil,
        lastBatteryPct: Int? = nil
    ) {
        self.id = id
        self.hostName = hostName
        self.chipName = chipName
        self.lanHost = lanHost
        self.port = port
        self.lastTransport = lastTransport
        self.lastConnectedAtMs = lastConnectedAtMs
        self.certFingerprint = certFingerprint
        self.thumbnailFileName = thumbnailFileName
        self.lastActiveApp = lastActiveApp
        self.lastBatteryPct = lastBatteryPct
    }
}

public enum SavedMacRegistry {
    public static func normalizeId(hostName: String, fallbackHost: String) -> String {
        let base = hostName.trimmingCharacters(in: .whitespacesAndNewlines)
        return (base.isEmpty ? fallbackHost.trimmingCharacters(in: .whitespacesAndNewlines) : base).lowercased()
    }

    public static func sanitizeLanHost(_ raw: String?) -> String? {
        guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else { return nil }
        if trimmed == "127.0.0.1" || trimmed.lowercased() == "localhost" { return nil }
        return trimmed
    }

    public static func upsert(existing: [SavedMacDevice], incoming: SavedMacDevice) -> [SavedMacDevice] {
        let incomingLan = sanitizeLanHost(incoming.lanHost)
        let matched = existing.first { item in
            item.id == incoming.id || (incomingLan != null && sanitizeLanHost(item.lanHost) == incomingLan)
        }
        let merged = SavedMacDevice(
            id: incoming.id,
            hostName: incoming.hostName,
            chipName: incoming.chipName,
            lanHost: incomingLan ?? sanitizeLanHost(matched?.lanHost),
            port: incoming.port,
            lastTransport: incoming.lastTransport,
            lastConnectedAtMs: incoming.lastConnectedAtMs,
            certFingerprint: incoming.certFingerprint ?? matched?.certFingerprint,
            thumbnailFileName: incoming.thumbnailFileName ?? matched?.thumbnailFileName,
            lastActiveApp: incoming.lastActiveApp ?? matched?.lastActiveApp,
            lastBatteryPct: incoming.lastBatteryPct ?? matched?.lastBatteryPct
        )
        let retained = existing.filter { $0.id != incoming.id && $0.id != matched?.id }
        return ([merged] + retained).sorted { $0.lastConnectedAtMs > $1.lastConnectedAtMs }
    }
}

private let null: String? = nil

/// Stores per-Mac 256-bit secrets inside iOS Keychain (`AfterFirstUnlockThisDeviceOnly`, never backed up to iCloud)
/// and caches saved host metadata + MacBook wallpaper previews locally.
public final class KeychainTokenStore: @unchecked Sendable {
    private let service = "com.phonedeck.ios.credentials"
    private let defaults: UserDefaults
    private let cacheDir: URL
    private let devicesKey = "phonedeck.savedMacDevices.v1"
    private let deviceIdKey = "phonedeck.deviceId"

    public let deviceId: String

    public init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        self.cacheDir = base.appendingPathComponent("PhoneDeckPreviews", isDirectory: true)
        try? FileManager.default.createDirectory(at: cacheDir, withIntermediateDirectories: true)

        if let existing = defaults.string(forKey: deviceIdKey), !existing.isEmpty {
            self.deviceId = existing
        } else {
            let fresh = UUID().uuidString
            defaults.set(fresh, forKey: deviceIdKey)
            self.deviceId = fresh
        }
    }

    public func listSavedDevices() -> [SavedMacDevice] {
        guard let data = defaults.data(forKey: devicesKey),
              let decoded = try? JSONDecoder().decode([SavedMacDevice].self, from: data) else {
            return []
        }
        return decoded.sorted { $0.lastConnectedAtMs > $1.lastConnectedAtMs }
    }

    @discardableResult
    public func upsertSavedDevice(
        hostName: String,
        chipName: String,
        lanHost: String?,
        port: UInt16,
        lastTransport: String,
        secret: String?,
        certFingerprint: String?
    ) -> [SavedMacDevice] {
        let id = SavedMacRegistry.normalizeId(hostName: hostName, fallbackHost: lanHost ?? "127.0.0.1")
        if let secret, !secret.isEmpty {
            saveSecret(secret, forDeviceId: id)
        }
        let incoming = SavedMacDevice(
            id: id,
            hostName: hostName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Mac" : hostName,
            chipName: chipName.isEmpty ? "Apple Silicon" : chipName,
            lanHost: SavedMacRegistry.sanitizeLanHost(lanHost),
            port: port,
            lastTransport: lastTransport,
            lastConnectedAtMs: Int64(Date().timeIntervalSince1970 * 1000),
            certFingerprint: certFingerprint?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        )
        let updated = SavedMacRegistry.upsert(existing: listSavedDevices(), incoming: incoming)
        persist(updated)
        return updated
    }

    @discardableResult
    public func removeSavedDevice(id: String) -> [SavedMacDevice] {
        deleteSecret(forDeviceId: id)
        let current = listSavedDevices()
        if let victim = current.first(where: { $0.id == id }), let thumb = victim.thumbnailFileName {
            try? FileManager.default.removeItem(at: cacheDir.appendingPathComponent(thumb))
        }
        let updated = current.filter { $0.id != id }
        persist(updated)
        return updated
    }

    @discardableResult
    public func saveThumbnail(hostName: String, jpegBase64: String) -> [SavedMacDevice] {
        guard let bytes = Data(base64Encoded: jpegBase64), !bytes.isEmpty else { return listSavedDevices() }
        let id = SavedMacRegistry.normalizeId(hostName: hostName, fallbackHost: "mac")
        let safeName = id.map { $0.isLetter || $0.isNumber ? $0 : "_" }
        let fileName = "\(String(safeName)).jpg"
        let url = cacheDir.appendingPathComponent(fileName)
        try? bytes.write(to: url, options: .atomic)
        let updated = listSavedDevices().map { dev -> SavedMacDevice in
            guard dev.id == id || dev.hostName.caseInsensitiveCompare(hostName) == .orderedSame else { return dev }
            var copy = dev
            copy.thumbnailFileName = fileName
            return copy
        }
        persist(updated)
        return updated
    }

    public func thumbnailURL(for device: SavedMacDevice) -> URL? {
        guard let name = device.thumbnailFileName else { return nil }
        let url = cacheDir.appendingPathComponent(name)
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    public func readSecret(forDeviceId id: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: id,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    public func saveSecret(_ secret: String, forDeviceId id: String) {
        let data = Data(secret.utf8)
        let base: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: id
        ]
        SecItemDelete(base as CFDictionary)
        var add = base
        add[kSecValueData as String] = data
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(add as CFDictionary, nil)
    }

    public func deleteSecret(forDeviceId id: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: id
        ]
        SecItemDelete(query as CFDictionary)
    }

    private func persist(_ devices: [SavedMacDevice]) {
        if let data = try? JSONEncoder().encode(devices) {
            defaults.set(data, forKey: devicesKey)
        }
    }
}
