// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "PhoneDeckDaemon",
    platforms: [
        .macOS(.v15)
    ],
    products: [
        .library(name: "PhoneDeckCore", targets: ["PhoneDeckCore"]),
        .executable(name: "PhoneDeckDaemon", targets: ["PhoneDeckDaemon"])
    ],
    targets: [
        .target(
            name: "PhoneDeckCore",
            linkerSettings: [
                .linkedFramework("AppKit"),
                .linkedFramework("ApplicationServices"),
                .linkedFramework("CoreGraphics"),
                .linkedFramework("CoreImage"),
                .linkedFramework("CoreMedia"),
                .linkedFramework("CoreVideo"),
                .linkedFramework("CryptoKit"),
                .linkedFramework("IOKit"),
                .linkedFramework("Network"),
                .linkedFramework("ScreenCaptureKit"),
                .linkedFramework("VideoToolbox")
            ]
        ),
        .executableTarget(
            name: "PhoneDeckDaemon",
            dependencies: ["PhoneDeckCore"],
            linkerSettings: [
                .linkedFramework("AppKit"),
                .linkedFramework("CoreImage"),
                .linkedFramework("ScreenCaptureKit"),
                .linkedFramework("SwiftUI")
            ]
        ),
        .testTarget(
            name: "PhoneDeckCoreTests",
            dependencies: ["PhoneDeckCore"]
        )
    ]
)
