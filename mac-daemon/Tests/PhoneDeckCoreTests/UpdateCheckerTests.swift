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
}
