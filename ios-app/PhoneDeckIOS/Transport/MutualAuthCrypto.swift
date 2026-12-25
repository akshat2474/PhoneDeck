import CryptoKit
import Foundation
import Security

/// Pure mutual challenge-response HMAC-SHA256 helpers matching Mac `AuthManager` byte-for-byte.
public enum MutualAuthCrypto {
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
        hmacSha256Hex(secret: secret, message: "client|\(serverNonce)|\(clientNonce)|\(deviceId)")
    }

    public static func computeServerProof(
        secret: String,
        serverNonce: String,
        clientNonce: String,
        deviceId: String
    ) -> String {
        hmacSha256Hex(secret: secret, message: "server|\(serverNonce)|\(clientNonce)|\(deviceId)")
    }

    public static func constantTimeEquals(_ lhs: String, _ rhs: String) -> Bool {
        let a = Array(lhs.utf8)
        let b = Array(rhs.utf8)
        guard a.count == b.count else { return false }
        var diff: UInt8 = 0
        for i in a.indices {
            diff |= a[i] ^ b[i]
        }
        return diff == 0
    }

    public static func sha256Hex(of data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    public static func verifyLeafFingerprint(observedHex: String, expectedHex: String?) -> Bool {
        guard let expected = expectedHex?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
              !expected.isEmpty else {
            return true
        }
        return constantTimeEquals(observedHex.lowercased(), expected)
    }

    public static func shortFingerprint(_ hex: String) -> String {
        let prefix = hex.prefix(8).uppercased()
        guard prefix.count == 8 else { return String(prefix) }
        let mid = prefix.index(prefix.startIndex, offsetBy: 4)
        return "\(prefix[..<mid])-\(prefix[mid...])"
    }

    private static func hmacSha256Hex(secret: String, message: String) -> String {
        let key = SymmetricKey(data: Data(secret.utf8))
        let mac = HMAC<SHA256>.authenticationCode(for: Data(message.utf8), using: key)
        return Data(mac).map { String(format: "%02x", $0) }.joined()
    }
}

public struct PairingTarget: Sendable, Equatable {
    public let host: String
    public let port: UInt16
    public let pin: String?
    public let certFingerprint: String?
}

/// Parses `phonedeck://host:port?pin=XXXXXX&fp=<64-hex-sha256>` QR & deep-link URIs.
public enum PairingURIParser {
    public static func parse(_ raw: String?) -> PairingTarget? {
        guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty,
              let components = URLComponents(string: trimmed),
              components.scheme?.lowercased() == "phonedeck",
              let host = components.host?.trimmingCharacters(in: .whitespacesAndNewlines), !host.isEmpty else {
            return nil
        }
        let portNum = components.port ?? 7742
        let port = (1...65535).contains(portNum) ? UInt16(portNum) : 7742
        let query = components.queryItems ?? []
        let pin = query.first(where: { $0.name == "pin" })?.value?
            .filter(\.isNumber)
        let validPin = (pin?.count == 6) ? pin : nil
        let fpRaw = query.first(where: { $0.name == "fp" })?.value?
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
        let validFp: String? = if let fp = fpRaw, fp.count == 64, fp.allSatisfy({ $0.isHexDigit }) {
            fp
        } else {
            nil
        }
        return PairingTarget(host: host, port: port, pin: validPin, certFingerprint: validFp)
    }
}
