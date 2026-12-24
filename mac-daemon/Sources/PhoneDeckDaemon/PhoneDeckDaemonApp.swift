import AppKit
import Foundation
import PhoneDeckCore
import SwiftUI

struct CLIOptions {
    var headless = false
    var usbOnly = false
    var port: UInt16 = 7742
    var telemetryHz: Double = 4.0
    var fixedPin: String? = nil

    static func parse(_ args: [String]) -> CLIOptions {
        var opts = CLIOptions()
        var index = 1
        while index < args.count {
            switch args[index] {
            case "--headless":
                opts.headless = true
            case "--usb-only":
                opts.usbOnly = true
            case "--port" where index + 1 < args.count:
                index += 1
                opts.port = UInt16(args[index]) ?? 7742
            case "--hz" where index + 1 < args.count:
                index += 1
                opts.telemetryHz = Double(args[index]) ?? 4.0
            case "--pin" where index + 1 < args.count:
                index += 1
                opts.fixedPin = args[index]
            default:
                break
            }
            index += 1
        }
        return opts
    }
}

@main
enum PhoneDeckEntry {
    @MainActor
    static func main() {
        let options = CLIOptions.parse(CommandLine.arguments)
        if options.headless {
            runHeadless(options)
        } else {
            PhoneDeckMenuBarApp.bootstrapOptions = options
            PhoneDeckMenuBarApp.main()
        }
    }

    @MainActor
    private static func runHeadless(_ options: CLIOptions) {
        let app = NSApplication.shared
        app.setActivationPolicy(.accessory)
        let coordinator = DaemonCoordinator(
            port: options.port,
            telemetryHz: options.telemetryHz,
            fixedPin: options.fixedPin,
            usbOnly: options.usbOnly
        )
        coordinator.start()
        Task {
            try? await Task.sleep(for: .milliseconds(150))
            print("PHONEDECK_READY port=\(coordinator.port) ip=\(coordinator.pairingHost) pin=\(coordinator.pin) hz=\(options.telemetryHz) usbOnly=\(options.usbOnly)")
            fflush(stdout)
        }
        app.run()
    }
}

struct PhoneDeckMenuBarApp: App {
    @MainActor static var bootstrapOptions = CLIOptions()
    @State private var coordinator: DaemonCoordinator

    init() {
        let opts = Self.bootstrapOptions
        let coord = DaemonCoordinator(
            port: opts.port,
            telemetryHz: opts.telemetryHz,
            fixedPin: opts.fixedPin,
            usbOnly: opts.usbOnly
        )
        coord.start()
        _coordinator = State(initialValue: coord)
    }

    var body: some Scene {
        MenuBarExtra("PhoneDeck", systemImage: "rectangle.grid.2x2.fill") {
            MenuBarView(coordinator: coordinator)
        }
        .menuBarExtraStyle(.window)
    }
}
