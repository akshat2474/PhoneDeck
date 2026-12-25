import CoreImage.CIFilterBuiltins
import PhoneDeckCore
import SwiftUI

private enum MenuPalette {
    static let canvas = Color(red: 0.035, green: 0.035, blue: 0.043)
    static let surface = Color(red: 0.067, green: 0.067, blue: 0.078)
    static let hairline = Color.white.opacity(0.09)
    static let inkPrimary = Color(red: 0.957, green: 0.957, blue: 0.965)
    static let inkSecondary = Color(red: 0.612, green: 0.612, blue: 0.651)
    static let inkMuted = Color(red: 0.365, green: 0.365, blue: 0.400)
    static let signalRed = Color(red: 0.843, green: 0.098, blue: 0.129)
    static let positive = Color(red: 0.176, green: 0.831, blue: 0.514)
    static let warning = Color(red: 0.898, green: 0.627, blue: 0.141)
}

struct MenuBarView: View {
    let coordinator: DaemonCoordinator

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            headerSection
            if shouldShowUpdateBanner {
                updateBanner
            }
            pairingCard
            fileTransferSection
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
        .frame(width: 312)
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
            HStack(spacing: 8) {
                Circle()
                    .fill(MenuPalette.signalRed)
                    .frame(width: 7, height: 7)
                VStack(alignment: .leading, spacing: 1) {
                    Text("PhoneDeck")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(MenuPalette.inkPrimary)
                    Text("\(coordinator.hardware.chipName.replacingOccurrences(of: "Apple ", with: "")) · :\(coordinator.port)")
                        .font(.system(size: 10.5, design: .monospaced))
                        .foregroundStyle(MenuPalette.inkMuted)
                }
            }
            Spacer()
            HStack(spacing: 6) {
                Circle()
                    .fill(coordinator.connectedClients.isEmpty ? MenuPalette.inkMuted : MenuPalette.positive)
                    .frame(width: 6, height: 6)
                Text(connectionLabel)
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundStyle(coordinator.connectedClients.isEmpty ? MenuPalette.inkSecondary : MenuPalette.inkPrimary)
            }
        }
    }

    private var connectionLabel: String {
        let count = coordinator.connectedClients.count
        if count == 0 { return coordinator.usbOnly ? "USB only" : "Listening" }
        return count == 1 ? "Connected" : "\(count) connected"
    }

    private var pairingCard: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 14) {
                if let qr = makeQRCodeImage(from: coordinator.pairingURI) {
                    Image(nsImage: qr)
                        .interpolation(.none)
                        .resizable()
                        .scaledToFit()
                        .frame(width: 76, height: 76)
                        .padding(5)
                        .background(Color.white)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                VStack(alignment: .leading, spacing: 4) {
                    Text("Pairing PIN")
                        .font(.system(size: 11))
                        .foregroundStyle(MenuPalette.inkMuted)
                    Text(coordinator.pin)
                        .font(.system(size: 22, weight: .medium, design: .monospaced))
                        .foregroundStyle(MenuPalette.inkPrimary)
                        .textSelection(.enabled)
                    Text("\(coordinator.pairingHost):\(coordinator.port)")
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundStyle(MenuPalette.inkSecondary)
                    Text("TLS 1.3 · \(coordinator.tlsShortFingerprint)")
                        .font(.system(size: 10.5, design: .monospaced))
                        .foregroundStyle(MenuPalette.positive)
                }
            }

            Rectangle()
                .fill(MenuPalette.hairline)
                .frame(height: 1)

            VStack(spacing: 6) {
                HStack {
                    Text("USB-only loopback")
                        .font(.system(size: 11.5))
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
                HStack {
                    Text("Live clipboard sync")
                        .font(.system(size: 11.5))
                        .foregroundStyle(MenuPalette.inkSecondary)
                    Spacer()
                    Toggle("", isOn: Binding(
                        get: { coordinator.liveClipboardSync },
                        set: { coordinator.setLiveClipboardSync($0) }
                    ))
                    .toggleStyle(.switch)
                    .controlSize(.mini)
                    .labelsHidden()
                }
                HStack {
                    Text("Allow remote shell")
                        .font(.system(size: 11.5))
                        .foregroundStyle(MenuPalette.inkSecondary)
                    Spacer()
                    Toggle("", isOn: Binding(
                        get: { coordinator.allowRemoteShell },
                        set: { coordinator.setAllowRemoteShell($0) }
                    ))
                    .toggleStyle(.switch)
                    .controlSize(.mini)
                    .labelsHidden()
                }
            }
        }
        .padding(12)
        .background(MenuPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .stroke(MenuPalette.hairline, lineWidth: 1)
        )
    }

    private var fileTransferSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Button(action: { coordinator.pickAndSendFilesToPhone() }) {
                    HStack(spacing: 6) {
                        Image(systemName: "arrow.up.doc")
                            .font(.system(size: 11, weight: .semibold))
                        Text("Send file to phone")
                            .font(.system(size: 11.5, weight: .semibold))
                    }
                    .foregroundStyle(coordinator.connectedClients.isEmpty ? MenuPalette.inkMuted : MenuPalette.canvas)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 7)
                    .background(coordinator.connectedClients.isEmpty ? MenuPalette.surface : MenuPalette.inkPrimary)
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                    .overlay(
                        RoundedRectangle(cornerRadius: 8)
                            .stroke(MenuPalette.hairline, lineWidth: 1)
                    )
                }
                .buttonStyle(.plain)
                .disabled(coordinator.connectedClients.isEmpty)

                Button(action: { coordinator.openDownloadsFolder() }) {
                    Image(systemName: "folder")
                        .font(.system(size: 12, weight: .medium))
                        .foregroundStyle(MenuPalette.inkPrimary)
                        .frame(width: 32, height: 30)
                        .background(MenuPalette.surface)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                        .overlay(
                            RoundedRectangle(cornerRadius: 8)
                                .stroke(MenuPalette.hairline, lineWidth: 1)
                        )
                }
                .buttonStyle(.plain)
                .help("Open ~/Downloads/PhoneDeck")
            }

            if let notice = coordinator.transferNotice, !notice.isEmpty {
                Text(notice)
                    .font(.system(size: 10.5, design: .monospaced))
                    .foregroundStyle(MenuPalette.inkSecondary)
                    .lineLimit(1)
            }

            if let latest = coordinator.recentTransfers.first, let saved = latest.savedPath {
                HStack {
                    Text("Saved: \(latest.fileName)")
                        .font(.system(size: 11))
                        .foregroundStyle(MenuPalette.inkSecondary)
                        .lineLimit(1)
                    Spacer()
                    Button("Reveal") { coordinator.revealTransferFile(saved) }
                        .buttonStyle(.plain)
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(MenuPalette.inkPrimary)
                }
            }
        }
    }

    private var contextSection: some View {
        VStack(alignment: .leading, spacing: 6) {
            metricRow(label: "Active app", value: coordinator.activeAppName, emphasize: true)
            metricRow(label: "Deck", value: coordinator.activeProfileName, emphasize: false)
            if let t = coordinator.lastTelemetry {
                let ramGb = Double(t.ramUsedBytes) / 1_073_741_824.0
                metricRow(
                    label: "System",
                    value: String(format: "%d%% CPU · %.1f GB · %d%%", Int(t.cpuTotalPct), ramGb, t.batteryPct),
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
                        .foregroundStyle(MenuPalette.inkPrimary)
                        .lineLimit(1)
                    Spacer()
                    Button("Revoke") {
                        coordinator.revokeDevice(device.deviceId)
                    }
                    .buttonStyle(.plain)
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(MenuPalette.signalRed)
                }
            }
        }
    }

    private func metricRow(label: String, value: String, emphasize: Bool) -> some View {
        HStack {
            Text(label)
                .font(.system(size: 11.5))
                .foregroundStyle(MenuPalette.inkMuted)
            Spacer()
            Text(value)
                .font(.system(size: 11.5, weight: emphasize ? .medium : .regular, design: emphasize ? .default : .monospaced))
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
                    Text("Toggle off/on in System Settings, then restart")
                        .font(.system(size: 10))
                        .foregroundStyle(MenuPalette.inkMuted)
                    Spacer()
                    quietLinkButton("Reveal") { coordinator.revealAppInFinder() }
                }
            }
            if let err = coordinator.serverError, !err.isEmpty {
                Text(err)
                    .font(.system(size: 10.5))
                    .foregroundStyle(MenuPalette.signalRed)
            }
        }
    }

    private func permissionRow(title: String, granted: Bool, onGrant: @escaping () -> Void) -> some View {
        HStack {
            Circle()
                .fill(granted ? MenuPalette.positive : MenuPalette.signalRed)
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
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(MenuPalette.canvas)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 3)
                    .background(MenuPalette.inkPrimary)
                    .clipShape(RoundedRectangle(cornerRadius: 6))
            }
        }
    }

    private var shouldShowUpdateBanner: Bool {
        if case .idle = coordinator.updateState { return false }
        return true
    }

    @ViewBuilder
    private var updateBanner: some View {
        switch coordinator.updateState {
        case .idle:
            EmptyView()
        case .checking:
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("Checking for updates…")
                    .font(.system(size: 11.5))
                    .foregroundStyle(MenuPalette.inkSecondary)
                Spacer()
            }
            .padding(10)
            .background(MenuPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(MenuPalette.hairline, lineWidth: 1))
        case .upToDate(let current):
            HStack {
                Circle().fill(MenuPalette.positive).frame(width: 6, height: 6)
                Text("Up to date · v\(current)")
                    .font(.system(size: 11.5, design: .monospaced))
                    .foregroundStyle(MenuPalette.inkSecondary)
                Spacer()
            }
            .padding(10)
            .background(MenuPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(MenuPalette.hairline, lineWidth: 1))
        case .available(let release, let willResetPermissions):
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Circle().fill(MenuPalette.signalRed).frame(width: 6, height: 6)
                    Text("Update available · v\(release.version.description)")
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(MenuPalette.inkPrimary)
                    Spacer()
                }
                if willResetPermissions {
                    Text("Ad-hoc / changed signature: macOS will clear stale entries so you can re-enable Accessibility & Screen Recording once after restart.")
                        .font(.system(size: 10.5))
                        .foregroundStyle(MenuPalette.warning)
                        .fixedSize(horizontal: false, vertical: true)
                }
                HStack(spacing: 8) {
                    Button(willResetPermissions ? "Update & Re-grant" : "Install & Restart") {
                        coordinator.installAvailableUpdate()
                    }
                        .buttonStyle(.plain)
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(MenuPalette.canvas)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(MenuPalette.inkPrimary)
                        .clipShape(RoundedRectangle(cornerRadius: 7))
                    Button("Notes") { coordinator.openReleasePage(release.releaseURL) }
                        .buttonStyle(.plain)
                        .font(.system(size: 11))
                        .foregroundStyle(MenuPalette.inkSecondary)
                    Spacer()
                }
            }
            .padding(10)
            .background(MenuPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(MenuPalette.hairline, lineWidth: 1))
        case .downloading(let version, let progress):
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text("Downloading v\(version)…")
                        .font(.system(size: 11.5, weight: .medium))
                        .foregroundStyle(MenuPalette.inkPrimary)
                    Spacer()
                    Text("\(Int((progress * 100).rounded()))%")
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundStyle(MenuPalette.inkSecondary)
                }
                ProgressView(value: progress)
                    .tint(MenuPalette.inkPrimary)
            }
            .padding(10)
            .background(MenuPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(MenuPalette.hairline, lineWidth: 1))
        case .installing(let version):
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("Verifying & installing v\(version)…")
                    .font(.system(size: 11.5))
                    .foregroundStyle(MenuPalette.inkPrimary)
                Spacer()
            }
            .padding(10)
            .background(MenuPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(MenuPalette.hairline, lineWidth: 1))
        case .failed(let message):
            HStack(spacing: 8) {
                Text(message)
                    .font(.system(size: 10.5))
                    .foregroundStyle(MenuPalette.signalRed)
                    .lineLimit(2)
                Spacer()
                Button("Retry") { coordinator.checkForUpdates(manual: true) }
                    .buttonStyle(.plain)
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(MenuPalette.inkPrimary)
            }
            .padding(10)
            .background(MenuPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(MenuPalette.hairline, lineWidth: 1))
        }
    }

    private var footerActions: some View {
        HStack(spacing: 6) {
            quietLinkButton("Profiles") { coordinator.openProfilesConfig() }
            quietLinkButton("Updates") { coordinator.checkForUpdates(manual: true) }
            Spacer()
            quietLinkButton("Restart") { coordinator.restartDaemon() }
            quietLinkButton("Quit") { coordinator.quitDaemon() }
        }
    }

    private func quietLinkButton(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 11.5))
                .foregroundStyle(MenuPalette.inkSecondary)
                .padding(.horizontal, 5)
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
