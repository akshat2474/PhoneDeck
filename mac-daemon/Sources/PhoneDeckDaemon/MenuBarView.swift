import CoreImage.CIFilterBuiltins
import PhoneDeckCore
import SwiftUI

private enum MenuPalette {
    static let canvas = Color(red: 0.055, green: 0.055, blue: 0.063)
    static let surface = Color(red: 0.086, green: 0.086, blue: 0.098)
    static let hairline = Color(red: 0.937, green: 0.914, blue: 0.871).opacity(0.10)
    static let inkPrimary = Color(red: 0.937, green: 0.914, blue: 0.871)
    static let inkSecondary = Color(red: 0.624, green: 0.600, blue: 0.565)
    static let inkMuted = Color(red: 0.435, green: 0.416, blue: 0.388)
    static let ember = Color(red: 1.0, green: 0.353, blue: 0.122)
    static let positive = Color(red: 0.298, green: 0.765, blue: 0.541)
}

struct MenuBarView: View {
    let coordinator: DaemonCoordinator

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            headerSection
            hairlineDivider
            pairingSection
            hairlineDivider
            contextSection
            if !coordinator.pairedDevices.isEmpty {
                hairlineDivider
                pairedDevicesSection
            }
            hairlineDivider
            permissionsSection
            hairlineDivider
            footerActions
        }
        .padding(16)
        .frame(width: 320)
        .background(MenuPalette.canvas)
        .preferredColorScheme(.dark)
        .onAppear { coordinator.setMenuBarVisible(true) }
        .onDisappear { coordinator.setMenuBarVisible(false) }
    }

    private var hairlineDivider: some View {
        Rectangle()
            .fill(MenuPalette.hairline)
            .frame(height: 1)
    }

    private var headerSection: some View {
        HStack(alignment: .center) {
            VStack(alignment: .leading, spacing: 2) {
                Text("PhoneDeck")
                    .font(.system(size: 16, weight: .medium, design: .serif))
                    .foregroundStyle(MenuPalette.inkPrimary)
                Text("\(coordinator.hardware.chipName.replacingOccurrences(of: "Apple ", with: "")) · :\(coordinator.port)")
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundStyle(MenuPalette.inkMuted)
            }
            Spacer()
            HStack(spacing: 6) {
                Circle()
                    .fill(coordinator.connectedClients.isEmpty ? MenuPalette.inkMuted : MenuPalette.positive)
                    .frame(width: 6, height: 6)
                Text(connectionLabel)
                    .font(.system(size: 11, weight: .regular, design: .monospaced))
                    .foregroundStyle(MenuPalette.inkSecondary)
            }
        }
    }

    private var connectionLabel: String {
        let count = coordinator.connectedClients.count
        if count == 0 { return coordinator.usbOnly ? "USB only" : "Listening" }
        return count == 1 ? "1 connected" : "\(count) connected"
    }

    private var pairingSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 14) {
                if let qr = makeQRCodeImage(from: coordinator.pairingURI) {
                    Image(nsImage: qr)
                        .interpolation(.none)
                        .resizable()
                        .scaledToFit()
                        .frame(width: 80, height: 80)
                        .padding(4)
                        .background(MenuPalette.inkPrimary)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                VStack(alignment: .leading, spacing: 4) {
                    Text("Pairing PIN (auto-rotates)")
                        .font(.system(size: 11))
                        .foregroundStyle(MenuPalette.inkMuted)
                    Text(coordinator.pin)
                        .font(.system(size: 22, weight: .medium, design: .monospaced))
                        .foregroundStyle(MenuPalette.inkPrimary)
                        .textSelection(.enabled)
                    Text("\(coordinator.pairingHost):\(coordinator.port)")
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundStyle(MenuPalette.inkSecondary)
                    Text("USB · adb reverse tcp:\(coordinator.port)")
                        .font(.system(size: 10, design: .monospaced))
                        .foregroundStyle(MenuPalette.inkMuted)
                }
            }

            HStack {
                Text("USB-only loopback (disable LAN)")
                    .font(.system(size: 11))
                    .foregroundStyle(MenuPalette.inkSecondary)
                Spacer()
                Toggle("", isOn: Binding(
                    get: { coordinator.usbOnly },
                    set: { coordinator.setUsbOnly($0) }
                ))
                .toggleStyle(.switch)
                .controlSize(.mini)
                .labelsHidden()
            }
        }
    }

    private var contextSection: some View {
        VStack(alignment: .leading, spacing: 6) {
            metricRow(label: "Focused app", value: coordinator.activeAppName, emphasize: true)
            metricRow(label: "Deck", value: coordinator.activeProfileName, emphasize: false)
            if let t = coordinator.lastTelemetry {
                let ramGb = Double(t.ramUsedBytes) / 1_073_741_824.0
                metricRow(
                    label: "System",
                    value: String(format: "CPU %d%% · %.1f GB · %d%%", Int(t.cpuTotalPct), ramGb, t.batteryPct),
                    emphasize: false
                )
            }
        }
    }

    private var pairedDevicesSection: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Paired devices")
                .font(.system(size: 11))
                .foregroundStyle(MenuPalette.inkMuted)
            ForEach(coordinator.pairedDevices) { device in
                HStack {
                    Text(device.deviceName)
                        .font(.system(size: 12))
                        .foregroundStyle(MenuPalette.inkSecondary)
                        .lineLimit(1)
                    Spacer()
                    Button("Revoke") {
                        coordinator.revokeDevice(device.deviceId)
                    }
                    .buttonStyle(.plain)
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(MenuPalette.ember)
                }
            }
        }
    }

    private func metricRow(label: String, value: String, emphasize: Bool) -> some View {
        HStack {
            Text(label)
                .font(.system(size: 12))
                .foregroundStyle(MenuPalette.inkMuted)
            Spacer()
            Text(value)
                .font(.system(size: 12, weight: emphasize ? .medium : .regular, design: emphasize ? .default : .monospaced))
                .foregroundStyle(emphasize ? MenuPalette.inkPrimary : MenuPalette.inkSecondary)
        }
    }

    private var permissionsSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            permissionRow(
                title: "Accessibility",
                granted: coordinator.permissions.accessibility,
                onGrant: { coordinator.requestAccessibilityPrompt() }
            )
            permissionRow(
                title: "Screen recording",
                granted: coordinator.permissions.screenRecording,
                onGrant: { coordinator.requestScreenRecordingPrompt() }
            )
            if !coordinator.permissions.accessibility || !coordinator.permissions.screenRecording {
                HStack {
                    Text("After rebuild, remove (-) & re-add app, then Restart")
                        .font(.system(size: 10))
                        .foregroundStyle(MenuPalette.inkMuted)
                    Spacer()
                    quietLinkButton("Reveal") { coordinator.revealAppInFinder() }
                }
            }
            if let err = coordinator.serverError, !err.isEmpty {
                Text(err)
                    .font(.system(size: 10))
                    .foregroundStyle(MenuPalette.ember)
            }
        }
    }

    private func permissionRow(title: String, granted: Bool, onGrant: @escaping () -> Void) -> some View {
        HStack {
            Circle()
                .fill(granted ? MenuPalette.positive : MenuPalette.ember)
                .frame(width: 6, height: 6)
            Text(title)
                .font(.system(size: 12))
                .foregroundStyle(MenuPalette.inkSecondary)
            Spacer()
            if granted {
                Text("Granted")
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundStyle(MenuPalette.inkMuted)
            } else {
                Button("Grant", action: onGrant)
                    .buttonStyle(.plain)
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(MenuPalette.canvas)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 3)
                    .background(MenuPalette.inkPrimary)
                    .clipShape(RoundedRectangle(cornerRadius: 6))
            }
        }
    }

    private var footerActions: some View {
        HStack(spacing: 8) {
            quietLinkButton("Profiles") { coordinator.openProfilesConfig() }
            quietLinkButton("New PIN") { coordinator.rotatePin() }
            Spacer()
            quietLinkButton("Restart") { coordinator.restartDaemon() }
            quietLinkButton("Quit") { coordinator.quitDaemon() }
        }
    }

    private func quietLinkButton(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 12))
                .foregroundStyle(MenuPalette.inkSecondary)
                .padding(.horizontal, 6)
                .padding(.vertical, 4)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func makeQRCodeImage(from text: String) -> NSImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 6, y: 6))
        let rep = NSCIImageRep(ciImage: scaled)
        let image = NSImage(size: rep.size)
        image.addRepresentation(rep)
        return image
    }
}
