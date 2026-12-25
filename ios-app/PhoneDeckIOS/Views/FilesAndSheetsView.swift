import SwiftUI
import UniformTypeIdentifiers

struct FilesBrowserView: View {
    let client: DeckTransportClient
    @Environment(\.dismiss) private var dismiss
    @State private var showActivity = false
    @State private var showImporter = false
    @State private var shareFileURL: URL?

    private let roots = [
        ("Home", "home"),
        ("Desktop", "desktop"),
        ("Documents", "documents"),
        ("Downloads", "downloads")
    ]

    var body: some View {
        ZStack {
            DeckPalette.canvas.ignoresSafeArea()
            VStack(spacing: 12) {
                HStack {
                    Button { dismiss() } label: {
                        Image(systemName: "arrow.left")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(DeckPalette.inkPrimary)
                            .frame(width: 36, height: 36)
                    }
                    Text(showActivity ? "Transfers" : "Files")
                        .font(DeckFont.sans(20, weight: .semibold))
                        .foregroundStyle(DeckPalette.inkPrimary)
                    Spacer()
                    Button(showActivity ? "Browse" : "Activity (\(client.fileTransfers.count))") {
                        showActivity.toggle()
                    }
                    .font(DeckFont.mono(12, weight: .medium))
                    .foregroundStyle(DeckPalette.inkSecondary)
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)

                if showActivity {
                    transfersList
                } else {
                    folderTabs
                    breadcrumbBar
                    macFilesList
                }

                Button {
                    showImporter = true
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: "arrow.up.doc.fill")
                        Text("Send files to Mac")
                    }
                    .font(DeckFont.sans(15, weight: .semibold))
                    .foregroundStyle(DeckPalette.canvas)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                    .background(DeckPalette.inkPrimary)
                    .clipShape(RoundedRectangle(cornerRadius: 14))
                }
                .buttonStyle(.plain)
                .padding(.horizontal, 16)
                .padding(.bottom, 12)
            }
        }
        .fileImporter(
            isPresented: $showImporter,
            allowedContentTypes: [.item],
            allowsMultipleSelection: true
        ) { result in
            if case .success(let urls) = result {
                for url in urls {
                    client.sendFileToMac(url: url)
                }
                showActivity = true
            }
        }
        .sheet(item: Binding(
            get: { shareFileURL.map(ShareableURL.init) },
            set: { shareFileURL = $0?.url }
        )) { item in
            ActivityShareSheet(url: item.url)
        }
    }

    private var folderTabs: some View {
        HStack(spacing: 8) {
            ForEach(roots, id: \.1) { title, key in
                let active = client.macFilesFolder.lowercased() == key
                Button(title) {
                    client.queryMacFiles(folder: key, path: nil)
                }
                .font(DeckFont.sans(13, weight: active ? .semibold : .regular))
                .foregroundStyle(active ? DeckPalette.inkPrimary : DeckPalette.inkMuted)
                .padding(.vertical, 6)
                .frame(maxWidth: .infinity)
                .background(active ? DeckPalette.surfaceRaised : Color.clear)
                .clipShape(RoundedRectangle(cornerRadius: 8))
            }
        }
        .padding(.horizontal, 16)
    }

    private var breadcrumbBar: some View {
        HStack {
            if let parent = client.macFilesParentPath {
                Button {
                    client.queryMacFiles(folder: client.macFilesFolder, path: parent)
                } label: {
                    Label("Up", systemImage: "arrow.up")
                        .font(DeckFont.mono(11, weight: .medium))
                        .foregroundStyle(DeckPalette.inkPrimary)
                }
                .buttonStyle(.plain)
            }
            Text(client.macFilesDisplayPath)
                .font(DeckFont.mono(11.5))
                .foregroundStyle(DeckPalette.inkSecondary)
                .lineLimit(1)
            Spacer()
            Text("\(client.macFiles.count) items")
                .font(DeckFont.mono(11))
                .foregroundStyle(DeckPalette.inkMuted)
        }
        .padding(.horizontal, 16)
    }

    private var macFilesList: some View {
        ScrollView {
            LazyVStack(spacing: 8) {
                ForEach(client.macFiles) { item in
                    Button {
                        if item.isDirectory {
                            client.queryMacFiles(folder: client.macFilesFolder, path: item.path)
                        } else {
                            DeckHaptics.keyPress()
                            client.pullMacFile(path: item.path)
                            showActivity = true
                        }
                    } label: {
                        HStack(spacing: 12) {
                            Image(systemName: item.isDirectory ? "folder.fill" : "doc.fill")
                                .foregroundStyle(item.isDirectory ? DeckPalette.inkPrimary : DeckPalette.inkSecondary)
                            Text(item.name)
                                .font(DeckFont.sans(14, weight: .medium))
                                .foregroundStyle(DeckPalette.inkPrimary)
                                .lineLimit(1)
                            Spacer()
                            if !item.isDirectory {
                                Text(ByteCountFormatter.string(fromByteCount: item.sizeBytes, countStyle: .file))
                                    .font(DeckFont.mono(11))
                                    .foregroundStyle(DeckPalette.inkMuted)
                                Image(systemName: "arrow.down.to.line")
                                    .font(.system(size: 13))
                                    .foregroundStyle(DeckPalette.inkSecondary)
                            } else {
                                Image(systemName: "chevron.right")
                                    .font(.system(size: 12))
                                    .foregroundStyle(DeckPalette.inkMuted)
                            }
                        }
                        .padding(14)
                        .background(DeckPalette.surface)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(DeckPalette.hairline, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 16)
        }
    }

    private var transfersList: some View {
        ScrollView {
            LazyVStack(spacing: 8) {
                if client.fileTransfers.isEmpty {
                    Text("No transfers yet")
                        .font(DeckFont.mono(12))
                        .foregroundStyle(DeckPalette.inkMuted)
                        .padding(.top, 48)
                }
                ForEach(client.fileTransfers) { rec in
                    HStack(spacing: 12) {
                        Image(systemName: rec.direction == .macToPhone ? "arrow.down.circle.fill" : "arrow.up.circle.fill")
                            .foregroundStyle(rec.state == .failed ? DeckPalette.signalRed : DeckPalette.positive)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(rec.fileName)
                                .font(DeckFont.sans(14, weight: .medium))
                                .foregroundStyle(DeckPalette.inkPrimary)
                                .lineLimit(1)
                            Text(rec.error ?? (rec.sha256Verified ? "SHA-256 Verified · \(ByteCountFormatter.string(fromByteCount: rec.sizeBytes, countStyle: .file))" : "\(Int(rec.progress * 100))%"))
                                .font(DeckFont.mono(11))
                                .foregroundStyle(rec.error != nullStr ? DeckPalette.signalRed : DeckPalette.inkSecondary)
                        }
                        Spacer()
                        if rec.state == .completed, let localURL = rec.localURL, rec.direction == .macToPhone {
                            Button("Open") { shareFileURL = localURL }
                                .font(DeckFont.sans(12, weight: .semibold))
                                .foregroundStyle(DeckPalette.inkPrimary)
                        }
                    }
                    .padding(14)
                    .background(DeckPalette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(DeckPalette.hairline, lineWidth: 1))
                }
            }
            .padding(.horizontal, 16)
        }
    }
}

private let nullStr: String? = nil

private struct ShareableURL: Identifiable {
    var id: String { url.path }
    let url: URL
}

private struct ActivityShareSheet: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }
    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

struct AudioOutputSheetView: View {
    let client: DeckTransportClient
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("Audio Output")
                .font(DeckFont.sans(20, weight: .semibold))
                .foregroundStyle(DeckPalette.inkPrimary)
            ForEach(client.systemControl.audioOutputs) { output in
                Button {
                    client.sendSystemControl(op: "set_audio_output", arg: output.id)
                    dismiss()
                } label: {
                    HStack {
                        Text(output.name)
                            .font(DeckFont.sans(15, weight: .medium))
                            .foregroundStyle(DeckPalette.inkPrimary)
                        Spacer()
                        if output.isDefault {
                            Image(systemName: "checkmark")
                                .foregroundStyle(DeckPalette.positive)
                        }
                    }
                    .padding(14)
                    .background(DeckPalette.surfaceRaised)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                .buttonStyle(.plain)
            }
            Spacer()
        }
        .padding(20)
    }
}

struct MoreToolsSheetView: View {
    let client: DeckTransportClient
    let onOpenFiles: () -> Void
    let onOpenPorts: () -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("More tools")
                .font(DeckFont.sans(20, weight: .semibold))
                .foregroundStyle(DeckPalette.inkPrimary)

            HStack(spacing: 10) {
                toolChip("Files", icon: "folder") { onOpenFiles() }
                toolChip("Ports", icon: "network") { onOpenPorts() }
                toolChip("Shot", icon: "camera") {
                    client.sendSystemControl(op: "screenshot")
                    dismiss()
                }
                toolChip("Lock", icon: "lock.fill") {
                    client.sendSystemControl(op: "lock_mac")
                    dismiss()
                }
            }

            Text("WINDOW SNAP")
                .font(DeckFont.mono(10.5))
                .foregroundStyle(DeckPalette.inkMuted)

            HStack(spacing: 8) {
                snapButton("Left", op: "window_left")
                snapButton("Right", op: "window_right")
                snapButton("Center", op: "window_center")
                snapButton("Max", op: "window_max")
            }
            Spacer()
        }
        .padding(20)
    }

    private func toolChip(_ title: String, icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 6) {
                Image(systemName: icon)
                Text(title).font(DeckFont.sans(13, weight: .medium))
            }
            .foregroundStyle(DeckPalette.inkPrimary)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 14)
            .background(DeckPalette.surfaceRaised)
            .clipShape(RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.plain)
    }

    private func snapButton(_ title: String, op: String) -> some View {
        Button(title) {
            client.sendSystemControl(op: op)
        }
        .font(DeckFont.sans(13, weight: .semibold))
        .foregroundStyle(DeckPalette.inkPrimary)
        .frame(maxWidth: .infinity)
        .padding(.vertical, 12)
        .background(DeckPalette.surfaceRaised)
        .clipShape(RoundedRectangle(cornerRadius: 10))
        .buttonStyle(.plain)
    }
}

struct DualClipboardSheetView: View {
    let client: DeckTransportClient
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("Dual Clipboard")
                .font(DeckFont.sans(20, weight: .semibold))
                .foregroundStyle(DeckPalette.inkPrimary)

            VStack(alignment: .leading, spacing: 8) {
                Text("MAC CLIPBOARD")
                    .font(DeckFont.mono(10.5))
                    .foregroundStyle(DeckPalette.inkMuted)
                Text(client.systemControl.clipboardText.isEmpty ? "(Live sync off or empty — tap Copy to fetch)" : client.systemControl.clipboardText)
                    .font(DeckFont.mono(12))
                    .foregroundStyle(DeckPalette.inkPrimary)
                    .lineLimit(3)
                Button("Copy Mac → iPhone") {
                    client.copyMacClipboardToPhone()
                }
                .font(DeckFont.sans(13, weight: .semibold))
                .foregroundStyle(DeckPalette.inkPrimary)
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(DeckPalette.surfaceRaised)
                .clipShape(RoundedRectangle(cornerRadius: 10))
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(DeckPalette.surfaceRecessed)
            .clipShape(RoundedRectangle(cornerRadius: 14))

            VStack(alignment: .leading, spacing: 8) {
                Text("IPHONE CLIPBOARD")
                    .font(DeckFont.mono(10.5))
                    .foregroundStyle(DeckPalette.inkMuted)
                Text(UIPasteboard.general.string ?? "(Empty)")
                    .font(DeckFont.mono(12))
                    .foregroundStyle(DeckPalette.inkPrimary)
                    .lineLimit(3)
                HStack(spacing: 10) {
                    Button("Send to Mac") {
                        client.sendPhoneClipboardToMac(paste: false)
                    }
                    .font(DeckFont.sans(13, weight: .semibold))
                    .foregroundStyle(DeckPalette.inkPrimary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(DeckPalette.surfaceRaised)
                    .clipShape(RoundedRectangle(cornerRadius: 10))

                    Button("Paste on Mac") {
                        client.sendPhoneClipboardToMac(paste: true)
                        dismiss()
                    }
                    .font(DeckFont.sans(13, weight: .semibold))
                    .foregroundStyle(DeckPalette.canvas)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(DeckPalette.inkPrimary)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(DeckPalette.surfaceRecessed)
            .clipShape(RoundedRectangle(cornerRadius: 14))

            Spacer()
        }
        .padding(20)
    }
}

struct MacAppsSheetView: View {
    let client: DeckTransportClient
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List(client.macApps) { app in
                Button {
                    client.launchApp(bundleId: app.bundleId, name: app.name)
                    dismiss()
                } label: {
                    HStack {
                        Text(app.name)
                            .font(DeckFont.sans(15, weight: .medium))
                            .foregroundStyle(DeckPalette.inkPrimary)
                        Spacer()
                        if app.isRunning {
                            Circle().fill(DeckPalette.positive).frame(width: 7, height: 7)
                        }
                    }
                }
            }
            .navigationTitle("Mac Apps")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

struct MediaSourceSwitcherSheetView: View {
    let client: DeckTransportClient
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Switch Media Source")
                        .font(DeckFont.sans(20, weight: .semibold))
                        .foregroundStyle(DeckPalette.inkPrimary)
                    Text("Active players & browser tabs on Mac")
                        .font(DeckFont.sans(12))
                        .foregroundStyle(DeckPalette.inkMuted)
                }
                Spacer()
            }

            if client.systemControl.mediaSources.isEmpty {
                Text("No active media players detected on Mac.")
                    .font(DeckFont.sans(14))
                    .foregroundStyle(DeckPalette.inkMuted)
                    .padding(.vertical, 20)
            } else {
                ScrollView {
                    VStack(spacing: 8) {
                        ForEach(client.systemControl.mediaSources) { source in
                            Button {
                                DeckHaptics.keyPress()
                                client.switchMediaSource(id: source.id)
                                dismiss()
                            } label: {
                                HStack(spacing: 12) {
                                    mediaThumb(source.artworkBase64)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(source.title.isEmpty ? source.appName : source.title)
                                            .font(DeckFont.sans(14, weight: .semibold))
                                            .foregroundStyle(DeckPalette.inkPrimary)
                                            .lineLimit(1)
                                        Text(source.artist.isEmpty ? source.appName : "\(source.appName) · \(source.artist)")
                                            .font(DeckFont.mono(11))
                                            .foregroundStyle(DeckPalette.inkSecondary)
                                            .lineLimit(1)
                                    }
                                    Spacer()
                                    if source.isCurrent {
                                        Text("ACTIVE")
                                            .font(DeckFont.mono(10, weight: .semibold))
                                            .foregroundStyle(DeckPalette.signalRed)
                                    }
                                }
                                .padding(12)
                                .background(DeckPalette.surfaceRaised)
                                .clipShape(RoundedRectangle(cornerRadius: 12))
                                .overlay(
                                    RoundedRectangle(cornerRadius: 12)
                                        .stroke(source.isCurrent ? DeckPalette.signalRed : DeckPalette.hairline, lineWidth: 1)
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
            Spacer()
        }
        .padding(20)
    }

    @ViewBuilder
    private func mediaThumb(_ b64: String?) -> some View {
        if let b64, let data = Data(base64Encoded: b64), let img = UIImage(data: data) {
            Image(uiImage: img)
                .resizable()
                .scaledToFill()
                .frame(width: 40, height: 40)
                .clipShape(RoundedRectangle(cornerRadius: 8))
        } else {
            ZStack {
                DeckPalette.surfaceRecessed
                Image(systemName: "music.note")
                    .foregroundStyle(DeckPalette.inkSecondary)
            }
            .frame(width: 40, height: 40)
            .clipShape(RoundedRectangle(cornerRadius: 8))
        }
    }
}

struct KillPortSheetView: View {
    let client: DeckTransportClient
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Listening Ports")
                        .font(DeckFont.sans(20, weight: .semibold))
                        .foregroundStyle(DeckPalette.inkPrimary)
                    Text("Local TCP services running on Mac")
                        .font(DeckFont.sans(12))
                        .foregroundStyle(DeckPalette.inkMuted)
                }
                Spacer()
                Button {
                    DeckHaptics.softTick()
                    client.queryPorts()
                } label: {
                    Image(systemName: "arrow.clockwise")
                        .foregroundStyle(DeckPalette.inkPrimary)
                        .frame(width: 34, height: 34)
                        .background(DeckPalette.surfaceRaised)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                }
                .buttonStyle(.plain)
            }

            if client.listeningPorts.isEmpty {
                Text("No listening dev ports reported. Tap refresh to scan.")
                    .font(DeckFont.sans(14))
                    .foregroundStyle(DeckPalette.inkMuted)
                    .padding(.vertical, 20)
            } else {
                ScrollView {
                    VStack(spacing: 8) {
                        ForEach(client.listeningPorts) { port in
                            HStack(spacing: 12) {
                                Text(":\(port.port)")
                                    .font(DeckFont.mono(13, weight: .semibold))
                                    .foregroundStyle(DeckPalette.inkPrimary)
                                    .frame(width: 62, alignment: .leading)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(port.process)
                                        .font(DeckFont.sans(14, weight: .medium))
                                        .foregroundStyle(DeckPalette.inkPrimary)
                                        .lineLimit(1)
                                    Text("PID \(port.pid) · \(port.address)")
                                        .font(DeckFont.mono(10.5))
                                        .foregroundStyle(DeckPalette.inkMuted)
                                }
                                Spacer()
                                Button("Kill") {
                                    DeckHaptics.warning()
                                    client.killPort(port)
                                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) {
                                        client.queryPorts()
                                    }
                                }
                                .buttonStyle(.plain)
                                .font(DeckFont.sans(12, weight: .semibold))
                                .foregroundStyle(DeckPalette.inkPrimary)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(DeckPalette.signalRed)
                                .clipShape(RoundedRectangle(cornerRadius: 8))
                            }
                            .padding(12)
                            .background(DeckPalette.surfaceRaised)
                            .clipShape(RoundedRectangle(cornerRadius: 12))
                        }
                    }
                }
            }
            Spacer()
        }
        .padding(20)
    }
}
