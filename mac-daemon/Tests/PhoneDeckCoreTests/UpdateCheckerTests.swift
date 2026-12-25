import Foundation
import PhoneDeckCore
import XCTest

final class UpdateCheckerTests: XCTestCase {
    func testSemVerParsingAndOrdering() {
        XCTAssertEqual(SemVer(parsing: "v1.0.0"), SemVer(1, 0, 0))
        XCTAssertEqual(SemVer(parsing: "1.2"), SemVer(1, 2, 0))
        XCTAssertEqual(SemVer(parsing: "v2.3.4-beta1"), SemVer(2, 3, 4))
        XCTAssertNil(SemVer(parsing: "not-a-version"))

        XCTAssertTrue(SemVer(1, 0, 0) < SemVer(1, 0, 1))
        XCTAssertTrue(SemVer(1, 0, 9) < SemVer(1, 0, 10))
        XCTAssertTrue(SemVer(1, 9, 9) < SemVer(2, 0, 0))
        XCTAssertFalse(SemVer(1, 1, 0) < SemVer(1, 1, 0))
    }

    func testParseReleaseDetectsNewerVersionAndIgnoresCurrentOrOlder() throws {
        let json = """
        {
          "tag_name": "v1.2.0",
          "html_url": "https://github.com/akshat2474/PhoneDeck/releases/tag/v1.2.0",
          "body": "Auto-updates",
          "draft": false,
          "prerelease": false,
          "assets": [
            {
              "name": "PhoneDeck-1.2.0-macOS-arm64.dmg",
              "size": 4100000,
              "browser_download_url": "https://github.com/akshat2474/PhoneDeck/releases/download/v1.2.0/PhoneDeck-1.2.0-macOS-arm64.dmg"
            },
            {
              "name": "SHA256SUMS.txt",
              "size": 192,
              "browser_download_url": "https://github.com/akshat2474/PhoneDeck/releases/download/v1.2.0/SHA256SUMS.txt"
            }
          ]
        }
        """.data(using: .utf8)!

        let update = try UpdateChecker.parseRelease(data: json, currentVersion: SemVer(1, 0, 0), arch: "arm64")
        XCTAssertEqual(update?.version, SemVer(1, 2, 0))
        XCTAssertEqual(update?.assetName, "PhoneDeck-1.2.0-macOS-arm64.dmg")
        XCTAssertNotNil(update?.checksumsURL)

        let noneWhenCurrent = try UpdateChecker.parseRelease(data: json, currentVersion: SemVer(1, 2, 0), arch: "arm64")
        XCTAssertNil(noneWhenCurrent)

        let noneWhenNewer = try UpdateChecker.parseRelease(data: json, currentVersion: SemVer(1, 3, 0), arch: "arm64")
        XCTAssertNil(noneWhenNewer)
    }

    func testSha256VerificationAcceptsValidAndRejectsTamperedFile() throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("pd-update-test-\(UUID().uuidString).dmg")
        defer { try? FileManager.default.removeItem(at: tmp) }
        try Data("phonedeck-binary-payload".utf8).write(to: tmp)

        let realHash = try UpdateChecker.sha256Hex(of: tmp)
        let validSums = "\(realHash)  PhoneDeck-1.2.0-macOS-arm64.dmg\n"
        XCTAssertNoThrow(try UpdateChecker.verifyFileDigest(fileURL: tmp, fileName: "PhoneDeck-1.2.0-macOS-arm64.dmg", checksumsText: validSums))

        let badSums = String(repeating: "0", count: 64) + "  PhoneDeck-1.2.0-macOS-arm64.dmg\n"
        XCTAssertThrowsError(try UpdateChecker.verifyFileDigest(fileURL: tmp, fileName: "PhoneDeck-1.2.0-macOS-arm64.dmg", checksumsText: badSums))
    }

    func testCodeSignatureClassificationModes() {
        XCTAssertEqual(
            CodeSignatureInspector.classify(designatedRequirement: #"cdhash H"a617b022f9e1d47aa1b3dc2c29196ddd9ebb288b""#),
            .adHoc
        )
        XCTAssertFalse(CodeSigningMode.adHoc.supportsSilentAutoUpdate)

        XCTAssertEqual(
            CodeSignatureInspector.classify(designatedRequirement: #"identifier "com.phonedeck.daemon" and certificate leaf = H"ae5ec51bd74f3b1e5af38d660196264a0ca2c410""#),
            .stableCertificate
        )
        XCTAssertTrue(CodeSigningMode.stableCertificate.supportsSilentAutoUpdate)

        XCTAssertEqual(
            CodeSignatureInspector.classify(designatedRequirement: #"identifier "com.phonedeck.daemon" and anchor apple generic and certificate leaf[subject.OU] = "ABC1234567""#),
            .developerID
        )
        XCTAssertTrue(CodeSigningMode.developerID.supportsSilentAutoUpdate)

        XCTAssertEqual(CodeSignatureInspector.classify(designatedRequirement: nil), .unsigned)
        XCTAssertFalse(CodeSigningMode.unsigned.supportsSilentAutoUpdate)
    }

    func testAdHocUpdateNeverReportsPermissionsPreserved() throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("pd-sig-test-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let bin1 = dir.appendingPathComponent("v1")
        let bin2 = dir.appendingPathComponent("v2")
        try FileManager.default.copyItem(at: URL(fileURLWithPath: "/usr/bin/true"), to: bin1)
        try FileManager.default.copyItem(at: URL(fileURLWithPath: "/usr/bin/false"), to: bin2)

        XCTAssertEqual(runTool("/usr/bin/codesign", ["--force", "--sign", "-", "--identifier", "com.phonedeck.test", bin1.path]), 0)
        XCTAssertEqual(runTool("/usr/bin/codesign", ["--force", "--sign", "-", "--identifier", "com.phonedeck.test", bin2.path]), 0)

        XCTAssertEqual(CodeSignatureInspector.inspect(at: bin1).mode, .adHoc)
        XCTAssertFalse(CodeSignatureInspector.willPreservePermissions(currentAppURL: bin1, incomingAppURL: bin2))
    }

    private func runTool(_ path: String, _ args: [String]) -> Int32 {
        let proc = Process()
        proc.executableURL = URL(fileURLWithPath: path)
        proc.arguments = args
        proc.standardOutput = FileHandle.nullDevice
        proc.standardError = FileHandle.nullDevice
        do {
            try proc.run()
            proc.waitUntilExit()
            return proc.terminationStatus
        } catch {
            return -1
        }
    }
}
