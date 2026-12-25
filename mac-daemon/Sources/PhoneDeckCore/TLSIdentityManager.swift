import CryptoKit
import Foundation
import Network
import Security

public enum TLSIdentityError: Error, LocalizedError, Sendable {
    case generationFailed(String)
    case pkcs12ImportFailed(OSStatus)
    case missingIdentity
    case missingCertificate

    public var errorDescription: String? {
        switch self {
        case .generationFailed(let msg): return "TLS certificate generation failed: \(msg)"
        case .pkcs12ImportFailed(let status): return "TLS identity import failed (OSStatus \(status))"
        case .missingIdentity: return "PKCS#12 bundle did not contain a TLS identity"
        case .missingCertificate: return "Could not read leaf certificate from TLS identity"
        }
    }
}

/// Manages a persistent self-signed ECDSA P-256 TLS 1.3 identity for the local WebSocket server
/// and exposes its exact DER SHA-256 fingerprint for certificate pinning on Android.
public struct TLSIdentityBundle: @unchecked Sendable {
    public let identity: SecIdentity
    public let certificateDER: Data
    public let fingerprintHex: String

    /// Short 8-character human-readable verification code (e.g. `A4F2-9C18`) for Menu Bar display.
    public var shortFingerprint: String {
        let prefix = fingerprintHex.prefix(8).uppercased()
        guard prefix.count == 8 else { return prefix }
        let mid = prefix.index(prefix.startIndex, offsetBy: 4)
        return "\(prefix[..<mid])-\(prefix[mid...])"
    }

    public func makeServerTLSOptions() -> NWProtocolTLS.Options {
        let tlsOptions = NWProtocolTLS.Options()
        let secOptions = tlsOptions.securityProtocolOptions
        if let secIdentity = sec_identity_create(identity) {
            sec_protocol_options_set_local_identity(secOptions, secIdentity)
        }
        sec_protocol_options_set_min_tls_protocol_version(secOptions, .TLSv13)
        return tlsOptions
    }
}

public enum TLSIdentityManager {
    public static func loadOrCreate(configDirectory: URL? = nil, hostName: String = "PhoneDeck") throws -> TLSIdentityBundle {
        let dir = configDirectory ?? FileManager.default.homeDirectoryForCurrentUser
            .appendingPathComponent(".config/phonedeck", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)

        let p12URL = dir.appendingPathComponent("tls.p12")
        let passURL = dir.appendingPathComponent("tls.pass")

        if FileManager.default.fileExists(atPath: p12URL.path),
           FileManager.default.fileExists(atPath: passURL.path),
           let pass = try? String(contentsOf: passURL, encoding: .utf8).trimmingCharacters(in: .whitespacesAndNewlines),
           !pass.isEmpty,
           let loaded = try? importPKCS12(at: p12URL, password: pass) {
            return loaded
        }

        let password = randomHex(byteCount: 24)
        try generatePKCS12(at: p12URL, password: password, hostName: hostName)
        try password.write(to: passURL, atomically: true, encoding: .utf8)
        try? FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: p12URL.path)
        try? FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: passURL.path)

        return try importPKCS12(at: p12URL, password: password)
    }

    public static func sha256Hex(of derData: Data) -> String {
        SHA256.hash(data: derData).map { String(format: "%02x", $0) }.joined()
    }

    private static func importPKCS12(at url: URL, password: String) throws -> TLSIdentityBundle {
        let p12Data = try Data(contentsOf: url)
        let options: NSDictionary = [kSecImportExportPassphrase as String: password]
        var items: CFArray?
        let status = SecPKCS12Import(p12Data as CFData, options, &items)
        guard status == errSecSuccess else {
            throw TLSIdentityError.pkcs12ImportFailed(status)
        }
        guard let list = items as? [[String: Any]],
              let first = list.first,
              let rawIdentity = first[kSecImportItemIdentity as String] else {
            throw TLSIdentityError.missingIdentity
        }
        let identity = rawIdentity as! SecIdentity
        var certOpt: SecCertificate?
        let certStatus = SecIdentityCopyCertificate(identity, &certOpt)
        guard certStatus == errSecSuccess, let cert = certOpt else {
            throw TLSIdentityError.missingCertificate
        }
        let der = SecCertificateCopyData(cert) as Data
        return TLSIdentityBundle(
            identity: identity,
            certificateDER: der,
            fingerprintHex: sha256Hex(of: der)
        )
    }

    private static func generatePKCS12(at p12URL: URL, password: String, hostName: String) throws {
        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("phonedeck-tls-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let keyURL = tmpDir.appendingPathComponent("key.pem")
        let certURL = tmpDir.appendingPathComponent("cert.pem")
        let safeCN = hostName
            .filter { $0.isLetter || $0.isNumber || $0 == "-" || $0 == " " || $0 == "_" }
            .prefix(48)
        let cn = safeCN.isEmpty ? "PhoneDeck" : String(safeCN)

        // Generate ECDSA P-256 key & 10-year self-signed X.509 cert via system OpenSSL/LibreSSL.
        try runOpenSSL([
            "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", keyURL.path
        ])
        try runOpenSSL([
            "req", "-new", "-x509",
            "-key", keyURL.path,
            "-out", certURL.path,
            "-days", "3650",
            "-sha256",
            "-subj", "/CN=\(cn)/O=PhoneDeck Local"
        ])
        try runOpenSSL([
            "pkcs12", "-export",
            "-inkey", keyURL.path,
            "-in", certURL.path,
            "-out", p12URL.path,
            "-passout", "pass:\(password)",
            "-name", "PhoneDeck Local TLS"
        ])
    }

    private static func runOpenSSL(_ args: [String]) throws {
        let proc = Process()
        proc.executableURL = URL(fileURLWithPath: "/usr/bin/openssl")
        proc.arguments = args
        let errPipe = Pipe()
        proc.standardError = errPipe
        proc.standardOutput = FileHandle.nullDevice
        try proc.run()
        proc.waitUntilExit()
        guard proc.terminationStatus == 0 else {
            let err = String(decoding: errPipe.fileHandleForReading.readDataToEndOfFile(), as: UTF8.self)
            throw TLSIdentityError.generationFailed(err.trimmingCharacters(in: .whitespacesAndNewlines))
        }
    }

    private static func randomHex(byteCount: Int) -> String {
        var bytes = [UInt8](repeating: 0, count: byteCount)
        _ = SecRandomCopyBytes(kSecRandomDefault, byteCount, &bytes)
        return bytes.map { String(format: "%02x", $0) }.joined()
    }
}
