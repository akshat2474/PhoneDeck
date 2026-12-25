import SwiftUI

/// Main OLED Control Deck mirroring PhoneDeck Android's layout:
/// Header telemetry -> Top Remote Screen card -> Live Media card ->
/// Vertical Volume & Brightness faders + 2x2 Audio/Mic/Awake/More ->
/// Dual Clipboard + Files bar -> Bottom Auto-Morphing Profile Rail (System vs App Keys).
struct ControlDeckView: View {
    let client: DeckTransportClient
    @State private var selectedProfileId: String = "system"
    @State private var showAudioSheet = false
    @State private var showMoreSheet = false
    @State private var showFilesSheet = false
    @State private var showClipboardSheet = false
    @State private var showAppsSheet = false
    @State private var showMediaSheet = false
    @State private var showPortsSheet = false

    var body: some View {
        ZStack {
            DotMatrixBackdrop()

            VStack(spacing: 12) {
                headerRow
                remoteScreenBanner

                if selectedProfileId == "system" {
                    systemDeckBody
                        .frame(maxHeight: .infinity)
                } else {
                    appKeysGridBody
                        .frame(maxHeight: .infinity)
                }

                profileRail
            }
            .padding(.horizontal, 14)
            .padding(.top, 8)
            .padding(.bottom, 10)
        }
        .onChange(of: client.activeProfile?.id) { _, newId in
            if selectedProfileId != "system", let newId {
                selectedProfileId = newId
            }
        }
        .sheet(isPresented: $showAudioSheet) {
            AudioOutputSheetView(client: client)
                .presentationDetents([.medium])
                .presentationBackground(DeckPalette.surface)
        }
        .sheet(isPresented: $showMoreSheet) {
            MoreToolsSheetView(
                client: client,
                onOpenFiles: {
                    showMoreSheet = false
                    client.queryMacFiles()
                    showFilesSheet = true
                },
                onOpenPorts: {
                    showMoreSheet = false
                    client.queryPorts()
                    showPortsSheet = true
                }
            )
            .presentationDetents([.medium])
            .presentationBackground(DeckPalette.surface)
        }
        .sheet(isPresented: $showMediaSheet) {
            MediaSourceSwitcherSheetView(client: client)
                .presentationDetents([.medium])
                .presentationBackground(DeckPalette.surface)
        }
        .sheet(isPresented: $showPortsSheet) {
            KillPortSheetView(client: client)
                .presentationDetents([.medium, .large])
                .presentationBackground(DeckPalette.surface)
        }
        .fullScreenCover(isPresented: $showFilesSheet) {
            FilesBrowserView(client: client)
        }
        .sheet(isPresented: $showClipboardSheet) {
            DualClipboardSheetView(client: client)
                .presentationDetents([.medium])
                .presentationBackground(DeckPalette.surface)
        }
        .sheet(isPresented: $showAppsSheet) {
            MacAppsSheetView(client: client)
                .presentationDetents([.medium, .large])
                .presentationBackground(DeckPalette.surface)
        }
    }

    private var headerRow: some View {
        HStack {
            Button {
                DeckHaptics.softTick()
                client.disconnectToLauncher()
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Circle()
                            .fill(client.phase == .connected ? DeckPalette.positive : DeckPalette.caution)
                            .frame(width: 7, height: 7)
                        Text(client.hostName)
                            .font(DeckFont.sans(16, weight: .semibold))
                            .foregroundStyle(DeckPalette.inkPrimary)
                        Image(systemName: "chevron.down")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(DeckPalette.inkMuted)
                    }
                    Text(client.phase == .connected ? telemetrySummary : (client.statusDetail ?? "Reconnecting…"))
                        .font(DeckFont.mono(10.5))
                        .foregroundStyle(client.phase == .connected ? DeckPalette.inkMuted : DeckPalette.caution)
                }
            }
            .buttonStyle(.plain)
            Spacer()
        }
    }

    private var telemetrySummary: String {
        guard let t = client.telemetry else {
            return "TLS 1.3 · \(client.chipName.replacingOccurrences(of: "Apple ", with: ""))"
        }
        let ramGb = Double(t.ramUsedBytes) / 1_073_741_824.0
        return String(format: "CPU %d%% · MEM %.1fG · GPU %d%% · BAT %d%%", Int(t.cpuTotalPct), ramGb, Int(t.gpuUtilPct), t.batteryPct)
    }

    private var remoteScreenBanner: some View {
        HStack(spacing: 12) {
            Image(systemName: "display")
                .font(.system(size: 19, weight: .medium))
                .foregroundStyle(DeckPalette.inkPrimary)
            VStack(alignment: .leading, spacing: 2) {
                Text("Remote Screen")
                    .font(DeckFont.sans(15, weight: .semibold))
                    .foregroundStyle(DeckPalette.inkPrimary)
                Text("120HZ · TOUCH & KEYBOARD")
                    .font(DeckFont.mono(10))
                    .foregroundStyle(DeckPalette.inkMuted)
            }
            Spacer()
            Button {
                DeckHaptics.keyPress()
                client.setWorkspace(.screen)
            } label: {
                HStack(spacing: 4) {
                    Text("Open")
                    Image(systemName: "arrow.up.right")
                        .font(.system(size: 11, weight: .semibold))
                }
                .font(DeckFont.sans(13, weight: .semibold))
                .foregroundStyle(DeckPalette.canvas)
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(DeckPalette.inkPrimary)
                .clipShape(RoundedRectangle(cornerRadius: 11))
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(DeckPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 16))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(DeckPalette.hairline, lineWidth: 1))
    }

    private var systemDeckBody: some View {
        VStack(spacing: 12) {
            mediaCard
            fadersAndTilesRow
            clipboardCard
        }
    }

    private var mediaCard: some View {
        let sys = client.systemControl
        let hasMedia = !sys.mediaTitle.isEmpty
        return HStack(spacing: 12) {
            Button {
                DeckHaptics.softTick()
                showMediaSheet = true
            } label: {
                HStack(spacing: 12) {
                    if let b64 = sys.mediaArtworkBase64,
                       let data = Data(base64Encoded: b64),
                       let img = UIImage(data: data) {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFill()
                            .frame(width: 56, height: 56)
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                    } else {
                        ZStack {
                            DeckPalette.surfaceRaised
                            Image(systemName: hasMedia ? "music.note" : "play.slash")
                                .foregroundStyle(DeckPalette.inkSecondary)
                        }
                        .frame(width: 56, height: 56)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                    }

                    VStack(alignment: .leading, spacing: 3) {
                        Text(hasMedia ? (sys.mediaPlaying ? "PLAYING · \(sys.mediaSource.uppercased())" : "PAUSED · \(sys.mediaSource.uppercased())") : "IDLE · MAC MEDIA")
                            .font(DeckFont.mono(10))
                            .foregroundStyle(DeckPalette.inkMuted)
                            .lineLimit(1)
                        Text(hasMedia ? sys.mediaTitle : "Nothing playing on Mac")
                            .font(DeckFont.sans(15, weight: .semibold))
                            .foregroundStyle(DeckPalette.inkPrimary)
                            .lineLimit(1)
                        if !sys.mediaArtist.isEmpty {
                            Text(sys.mediaArtist)
                                .font(DeckFont.sans(12))
                                .foregroundStyle(DeckPalette.inkSecondary)
                                .lineLimit(1)
                        }
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Spacer(minLength: 4)

            HStack(spacing: 6) {
                mediaIconButton("backward.end.fill") { client.sendSystemControl(op: "media_prev") }
                Button {
                    client.sendSystemControl(op: "media_play_pause")
                } label: {
                    Image(systemName: sys.mediaPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(DeckPalette.canvas)
                        .frame(width: 36, height: 36)
                        .background(DeckPalette.inkPrimary)
                        .clipShape(Circle())
                }
                .buttonStyle(.plain)
                mediaIconButton("forward.end.fill") { client.sendSystemControl(op: "media_next") }
            }
        }
        .padding(14)
        .background(DeckPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 18))
        .overlay(RoundedRectangle(cornerRadius: 18).stroke(DeckPalette.hairline, lineWidth: 1))
    }

    private func mediaIconButton(_ symbol: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(DeckPalette.inkPrimary)
                .frame(width: 30, height: 30)
                .background(DeckPalette.surfaceRaised)
                .clipShape(Circle())
        }
        .buttonStyle(.plain)
    }

    private var fadersAndTilesRow: some View {
        let sys = client.systemControl
        return HStack(spacing: 10) {
            HardwareVerticalFader(
                label: "VOL",
                value: sys.muted ? 0 : sys.volume,
                fillColor: DeckPalette.signalRed,
                icon: sys.muted ? "speaker.slash.fill" : "speaker.wave.2.fill",
                onChanged: { v in client.sendSystemControl(op: "set_volume", value: v) },
                onIconTap: { client.sendSystemControl(op: "toggle_mute") }
            )

            HardwareVerticalFader(
                label: "BRI",
                value: sys.brightness,
                fillColor: DeckPalette.inkPrimary,
                icon: sys.nightShiftEnabled ? "moon.fill" : "sun.max.fill",
                iconInverted: sys.nightShiftEnabled,
                onChanged: { v in client.sendSystemControl(op: "set_brightness", value: v) },
                onIconTap: { client.sendSystemControl(op: "toggle_night_shift") }
            )

            VStack(spacing: 10) {
                HStack(spacing: 10) {
                    HardwareTileButton(
                        icon: "headphones",
                        title: "Audio",
                        subtitle: sys.audioOutputName.isEmpty ? "SPEAKERS" : sys.audioOutputName.uppercased(),
                        style: .normal
                    ) {
                        showAudioSheet = true
                    }

                    HardwareTileButton(
                        icon: sys.micMuted ? "mic.slash.fill" : "mic.fill",
                        title: "Mic",
                        subtitle: sys.micMuted ? "MUTED" : "LIVE",
                        style: sys.micMuted ? .danger : .normal
                    ) {
                        client.sendSystemControl(op: "toggle_mic_mute")
                    }
                }
                HStack(spacing: 10) {
                    HardwareTileButton(
                        icon: "cup.and.saucer.fill",
                        title: "Awake",
                        subtitle: sys.keepAwakeEnabled ? "ACTIVE" : "SLEEP OK",
                        style: sys.keepAwakeEnabled ? .active : .normal
                    ) {
                        client.sendSystemControl(op: "toggle_keep_awake")
                    }

                    HardwareTileButton(
                        icon: "square.grid.2x2.fill",
                        title: "More",
                        subtitle: "SNAP · SHOT",
                        style: .normal
                    ) {
                        showMoreSheet = true
                    }
                }
            }
        }
        .frame(minHeight: 232, maxHeight: .infinity)
    }

    private var clipboardCard: some View {
        let clip = client.systemControl.clipboardText
        return VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("Clipboard")
                    .font(DeckFont.sans(14, weight: .semibold))
                    .foregroundStyle(DeckPalette.inkPrimary)
                Spacer()
                Button {
                    DeckHaptics.keyPress()
                    client.queryMacFiles()
                    showFilesSheet = true
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "arrow.left.arrow.right")
                            .font(.system(size: 11, weight: .semibold))
                        Text("Files")
                            .font(DeckFont.sans(12, weight: .semibold))
                    }
                    .foregroundStyle(DeckPalette.inkPrimary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(DeckPalette.surfaceRaised)
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                    .overlay(RoundedRectangle(cornerRadius: 8).stroke(DeckPalette.hairlineStrong, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }

            HStack(spacing: 8) {
                Button {
                    showClipboardSheet = true
                } label: {
                    Text(clip.isEmpty ? "Tap to copy/paste Mac ⇄ iPhone" : clip)
                        .font(DeckFont.mono(11.5))
                        .foregroundStyle(clip.isEmpty ? DeckPalette.inkMuted : DeckPalette.inkSecondary)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .buttonStyle(.plain)

                Button {
                    client.copyMacClipboardToPhone()
                } label: {
                    Image(systemName: "doc.on.doc")
                        .font(.system(size: 13))
                        .foregroundStyle(DeckPalette.inkPrimary)
                        .frame(width: 32, height: 32)
                        .background(DeckPalette.surfaceRaised)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                .buttonStyle(.plain)

                Button {
                    client.sendPhoneClipboardToMac(paste: true)
                } label: {
                    Image(systemName: "paperplane.fill")
                        .font(.system(size: 12))
                        .foregroundStyle(DeckPalette.canvas)
                        .frame(width: 32, height: 32)
                        .background(DeckPalette.inkPrimary)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(14)
        .background(DeckPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 18))
        .overlay(RoundedRectangle(cornerRadius: 18).stroke(DeckPalette.hairline, lineWidth: 1))
    }

    private var appKeysGridBody: some View {
        let profile = client.availableProfiles.first(where: { $0.id == selectedProfileId }) ?? client.activeProfile
        return VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(profile?.name ?? client.activeAppName)
                    .font(DeckFont.sans(16, weight: .semibold))
                    .foregroundStyle(DeckPalette.inkPrimary)
                Spacer()
                Text("APP PROFILE")
                    .font(DeckFont.mono(10))
                    .foregroundStyle(DeckPalette.inkMuted)
            }
            .padding(.horizontal, 4)

            if let actions = profile?.actions {
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                    ForEach(actions) { action in
                        Button {
                            client.invokeAction(action, profileId: profile?.id ?? "global")
                        } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                Image(systemName: sfSymbol(for: action.icon))
                                    .font(.system(size: 16, weight: .medium))
                                    .foregroundStyle(DeckPalette.inkPrimary)
                                Spacer(minLength: 4)
                                Text(action.label)
                                    .font(DeckFont.sans(14, weight: .semibold))
                                    .foregroundStyle(DeckPalette.inkPrimary)
                                    .lineLimit(1)
                                if let sub = action.subtitle, !sub.isEmpty {
                                    Text(sub)
                                        .font(DeckFont.mono(10))
                                        .foregroundStyle(DeckPalette.inkMuted)
                                        .lineLimit(1)
                                }
                            }
                            .frame(maxWidth: .infinity, minHeight: 74, alignment: .leading)
                            .padding(12)
                            .background(DeckPalette.surface)
                            .clipShape(RoundedRectangle(cornerRadius: 14))
                            .overlay(RoundedRectangle(cornerRadius: 14).stroke(DeckPalette.hairline, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    private var profileRail: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                railPill(title: "System", id: "system", active: selectedProfileId == "system")
                ForEach(client.availableProfiles.prefix(5)) { profile in
                    railPill(title: profile.name, id: profile.id, active: selectedProfileId == profile.id)
                }
                Button {
                    client.queryMacApps()
                    showAppsSheet = true
                } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(DeckPalette.inkPrimary)
                        .frame(width: 38, height: 38)
                        .background(DeckPalette.surface)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(DeckPalette.hairline, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }
        }
    }

    private func railPill(title: String, id: String, active: Bool) -> some View {
        Button {
            DeckHaptics.morph()
            selectedProfileId = id
            if id != "system", let prof = client.availableProfiles.first(where: { $0.id == id }), let bundle = prof.bundleIds.first {
                client.launchApp(bundleId: bundle, name: prof.name)
            }
        } label: {
            Text(title)
                .font(DeckFont.sans(13, weight: .semibold))
                .foregroundStyle(active ? DeckPalette.canvas : DeckPalette.inkSecondary)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(active ? DeckPalette.inkPrimary : DeckPalette.surface)
                .clipShape(RoundedRectangle(cornerRadius: 12))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(active ? DeckPalette.inkPrimary : DeckPalette.hairline, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func sfSymbol(for name: String) -> String {
        switch name.lowercased() {
        case let s where s.contains("tab"): return "plus.square.on.square"
        case let s where s.contains("close"): return "xmark.square"
        case let s where s.contains("mute"): return "speaker.slash"
        case let s where s.contains("camera"), let s where s.contains("shot"): return "camera"
        case let s where s.contains("term"), let s where s.contains("code"): return "terminal"
        case let s where s.contains("lock"): return "lock.fill"
        case let s where s.contains("search"): return "magnifyingglass"
        default: return "command"
        }
    }
}

private struct HardwareVerticalFader: View {
    let label: String
    let value: Double
    let fillColor: Color
    let icon: String
    var iconInverted: Bool = false
    let onChanged: (Double) -> Void
    let onIconTap: () -> Void

    @State private var dragValue: Double?

    var body: some View {
        let current = dragValue ?? value
        VStack(spacing: 6) {
            Text("\(Int((current * 100).rounded()))%")
                .font(DeckFont.mono(11, weight: .medium))
                .foregroundStyle(DeckPalette.inkPrimary)
            Text(label)
                .font(DeckFont.mono(9.5))
                .foregroundStyle(DeckPalette.inkMuted)

            GeometryReader { geo in
                ZStack(alignment: .bottom) {
                    RoundedRectangle(cornerRadius: 10)
                        .fill(DeckPalette.surfaceRecessed)
                    RoundedRectangle(cornerRadius: 10)
                        .fill(fillColor)
                        .frame(height: max(8, geo.size.height * CGFloat(max(0, min(1, current)))))
                }
                .clipShape(RoundedRectangle(cornerRadius: 10))
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { g in
                            let ratio = 1.0 - Double(g.location.y / max(1, geo.size.height))
                            let clamped = max(0, min(1, ratio))
                            dragValue = clamped
                            onChanged(clamped)
                        }
                        .onEnded { _ in
                            dragValue = nil
                        }
                )
            }

            Button(action: onIconTap) {
                Image(systemName: icon)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(iconInverted ? DeckPalette.canvas : DeckPalette.inkPrimary)
                    .frame(width: 30, height: 30)
                    .background(iconInverted ? DeckPalette.inkPrimary : DeckPalette.surfaceRaised)
                    .clipShape(Circle())
            }
            .buttonStyle(.plain)
        }
        .padding(.vertical, 10)
        .padding(.horizontal, 8)
        .frame(width: 68)
        .background(DeckPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 18))
        .overlay(RoundedRectangle(cornerRadius: 18).stroke(DeckPalette.hairline, lineWidth: 1))
    }
}

private enum HardwareTileStyle { case normal, active, danger }

private struct HardwareTileButton: View {
    let icon: String
    let title: String
    let subtitle: String
    let style: HardwareTileStyle
    let action: () -> Void

    var body: some View {
        let bg: Color = switch style {
        case .normal: DeckPalette.surface
        case .active: DeckPalette.inkPrimary
        case .danger: DeckPalette.signalRed
        }
        let fg: Color = style == .active ? DeckPalette.canvas : DeckPalette.inkPrimary
        let subFg: Color = style == .active ? DeckPalette.canvas.opacity(0.65) : DeckPalette.inkMuted

        Button(action: action) {
            VStack(alignment: .leading, spacing: 4) {
                Image(systemName: icon)
                    .font(.system(size: 16, weight: .medium))
                    .foregroundStyle(fg)
                Spacer(minLength: 4)
                Text(title)
                    .font(DeckFont.sans(14, weight: .semibold))
                    .foregroundStyle(fg)
                    .lineLimit(1)
                Text(subtitle)
                    .font(DeckFont.mono(9.5))
                    .foregroundStyle(subFg)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            .padding(12)
            .background(bg)
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(style == .normal ? DeckPalette.hairline : bg, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}
