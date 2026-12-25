import SwiftUI
import UIKit

/// PhoneDeck OLED Hardware Console design tokens matching `android-app/.../Theme.kt` exactly.
public enum DeckPalette {
    public static let canvas = Color(red: 0, green: 0, blue: 0)                        // #000000 true OLED black
    public static let surfaceRecessed = Color(red: 0.035, green: 0.035, blue: 0.043) // #09090B
    public static let surface = Color(red: 0.067, green: 0.067, blue: 0.082)         // #111115
    public static let surfaceRaised = Color(red: 0.094, green: 0.094, blue: 0.114)   // #18181D
    public static let surfaceInverted = Color(red: 0.957, green: 0.957, blue: 0.965) // #F4F4F6

    public static let hairline = Color(red: 0.102, green: 0.102, blue: 0.125)        // #1A1A20
    public static let hairlineStrong = Color(red: 0.157, green: 0.157, blue: 0.188)  // #282830
    public static let dotDim = Color(red: 0.082, green: 0.082, blue: 0.102)          // #15151A

    public static let inkPrimary = Color(red: 0.957, green: 0.957, blue: 0.965)      // #F4F4F6
    public static let inkSecondary = Color(red: 0.612, green: 0.612, blue: 0.651)    // #9C9CA6
    public static let inkMuted = Color(red: 0.365, green: 0.365, blue: 0.400)        // #5D5D66

    public static let signalRed = Color(red: 0.843, green: 0.098, blue: 0.129)       // #D71921
    public static let positive = Color(red: 0.176, green: 0.831, blue: 0.514)        // #2DD483
    public static let caution = Color(red: 0.898, green: 0.627, blue: 0.141)         // #E5A024
}

public enum DeckFont {
    public static func sans(_ size: CGFloat, weight: Font.Weight = .regular) -> Font {
        let name: String
        switch weight {
        case .semibold, .bold, .heavy, .black:
            name = "InstrumentSans-SemiBold"
        case .medium:
            name = "InstrumentSans-Medium"
        default:
            name = "InstrumentSans-Regular"
        }
        return .custom(name, size: size)
    }

    public static func mono(_ size: CGFloat, weight: Font.Weight = .regular) -> Font {
        let name = (weight == .medium || weight == .semibold || weight == .bold)
            ? "JetBrainsMono-Medium"
            : "JetBrainsMono-Regular"
        return .custom(name, size: size).monospacedDigit()
    }
}

public struct DotMatrixBackdrop: View {
    public let spacing: CGFloat
    public let radius: CGFloat

    public init(spacing: CGFloat = 14, radius: CGFloat = 0.8) {
        self.spacing = spacing
        self.radius = radius
    }

    public var body: some View {
        Canvas { ctx, size in
            var y: CGFloat = spacing / 2
            while y < size.height {
                var x: CGFloat = spacing / 2
                while x < size.width {
                    let rect = CGRect(x: x - radius, y: y - radius, width: radius * 2, height: radius * 2)
                    ctx.fill(Path(ellipseIn: rect), with: .color(DeckPalette.dotDim))
                    x += spacing
                }
                y += spacing
            }
        }
        .background(DeckPalette.canvas)
        .ignoresSafeArea()
    }
}

@MainActor
public enum DeckHaptics {
    public static func keyPress() {
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
    }

    public static func softTick() {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
    }

    public static func morph() {
        UISelectionFeedbackGenerator().selectionChanged()
    }

    public static func success() {
        UINotificationFeedbackGenerator().notificationOccurred(.success)
    }

    public static func warning() {
        UINotificationFeedbackGenerator().notificationOccurred(.warning)
    }
}
