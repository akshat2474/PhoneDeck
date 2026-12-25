import Foundation
import Security

/// Classification of a macOS bundle's Designated Requirement (`csreq`) for TCC continuity across updates.
public enum CodeSigningMode: String, Sendable, Equatable {
    /// Apple-anchored certificate (e.g. Developer ID Application / Apple Development).
    case developerID
    /// Persistent self-signed / custom certificate (`certificate leaf = H"..."`, no `cdhash`).
    case stableCertificate
    /// Ad-hoc signed (`cdhash H"..."`): every binary change invalidates macOS TCC grants.
    case adHoc
    /// Unsigned or unreadable code signature.
    case unsigned

    /// True when macOS TCC permissions can survive a binary update signed with the same identity.
    public var supportsSilentAutoUpdate: Bool {
        switch self {
        case .developerID, .stableCertificate: return true
        case .adHoc, .unsigned: return false
        }
    }
}

public struct CodeSignatureInfo: Sendable, Equatable {
    public let mode: CodeSigningMode
    public let designatedRequirement: String?

    public init(mode: CodeSigningMode, designatedRequirement: String?) {
        self.mode = mode
        self.designatedRequirement = designatedRequirement
    }
}

/// Uses `Security.framework` to inspect a bundle's Designated Requirement and verify whether an
/// incoming update satisfies the currently running bundle's requirement (preserving macOS TCC grants).
public enum CodeSignatureInspector {
    public static func classify(designatedRequirement dr: String?) -> CodeSigningMode {
        guard let dr, !dr.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return .unsigned
        }
        let lower = dr.lowercased()
        if lower.contains("cdhash ") {
            return .adHoc
        }
        if lower.contains("anchor apple generic") || lower.contains("anchor apple") {
            return .developerID
        }
        if lower.contains("certificate leaf") {
            return .stableCertificate
        }
        return .unsigned
    }

    public static func inspect(at url: URL) -> CodeSignatureInfo {
        guard let req = copyDesignatedRequirement(at: url) else {
            return CodeSignatureInfo(mode: .unsigned, designatedRequirement: nil)
        }
        var cfStr: CFString?
        let status = SecRequirementCopyString(req, [], &cfStr)
        let dr = (status == errSecSuccess) ? (cfStr as String?) : nil
        return CodeSignatureInfo(mode: classify(designatedRequirement: dr), designatedRequirement: dr)
    }

    /// Returns `true` only if `currentAppURL` has a non-`cdhash` Designated Requirement AND
    /// `incomingAppURL` cryptographically satisfies that exact requirement via `SecStaticCodeCheckValidity`.
    public static func willPreservePermissions(currentAppURL: URL, incomingAppURL: URL) -> Bool {
        let currentInfo = inspect(at: currentAppURL)
        guard currentInfo.mode.supportsSilentAutoUpdate,
              let currentReq = copyDesignatedRequirement(at: currentAppURL),
              let incomingCode = createStaticCode(at: incomingAppURL) else {
            return false
        }
        return SecStaticCodeCheckValidity(incomingCode, [], currentReq) == errSecSuccess
    }

    private static func createStaticCode(at url: URL) -> SecStaticCode? {
        var code: SecStaticCode?
        let status = SecStaticCodeCreateWithPath(url as CFURL, [], &code)
        return status == errSecSuccess ? code : nil
    }

    private static func copyDesignatedRequirement(at url: URL) -> SecRequirement? {
        guard let code = createStaticCode(at: url) else { return nil }
        var req: SecRequirement?
        let status = SecCodeCopyDesignatedRequirement(code, [], &req)
        return status == errSecSuccess ? req : nil
    }
}
