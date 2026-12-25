import SwiftUI

enum RemotePointerMode: String, CaseIterable {
    case click = "Click"
    case scroll = "Scroll"
    case drag = "Drag"
}

/// Full-screen 120Hz Hardware H.264 Mac Remote Screen with touch/scroll/drag/right-click,
/// remote keyboard bar, window switcher, and explicit Accessibility-missing banner.
struct RemoteScreenView: View {
    let client: DeckTransportClient
    @State private var pointerMode: RemotePointerMode = .click
    @State private var showKeyboardBar = false
    @State private var showWindowPicker = false
    @State private var inputText = ""
    @State private var lastPointerNorm = CGPoint(x: 0.5, y: 0.5)
    @State private var lastDragLocation: CGPoint?

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            VStack(spacing: 0) {
                topBar

                if !client.permissions.accessibility {
                    accessibilityBanner
                }

                GeometryReader { geo in
                    ZStack {
                        H264DisplayLayerView(renderer: client.videoRenderer)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)

                        if !client.screenStatus.streaming {
                            VStack(spacing: 12) {
                                Text(client.screenStatus.error ?? "Waiting for Mac display…")
                                    .font(DeckFont.sans(13))
                                    .foregroundStyle(DeckPalette.inkSecondary)
                                    .multilineTextAlignment(.center)
                                Button("Start stream") {
                                    client.startScreenStream()
                                }
                                .font(DeckFont.sans(13, weight: .semibold))
                                .foregroundStyle(DeckPalette.canvas)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 9)
                                .background(DeckPalette.inkPrimary)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                            }
                            .padding(24)
                        }
                    }
                    .contentShape(Rectangle())
                    .gesture(makePointerGesture(size: geo.size))
                }

                if showKeyboardBar {
                    keyboardInputBar
                }
            }
        }
        .onChange(of: client.textInputFocusSeq) { _, _ in
            showKeyboardBar = true
        }
        .sheet(isPresented: $showWindowPicker) {
            WindowPickerSheet(client: client)
                .presentationDetents([.medium])
                .presentationBackground(DeckPalette.surface)
        }
    }

    private var topBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                pillButton("Deck", icon: "chevron.left") {
                    client.setWorkspace(.deck)
                }
                pillButton(client.screenStatus.windowTitle?.prefix(14).description ?? "Full Display", icon: "macwindow") {
                    client.queryWindows()
                    showWindowPicker = true
                }
                pillButton("\(client.streamFps > 0 ? client.streamFps : client.preferredStreamFps)Hz", icon: "bolt.fill") {
                    client.toggleStreamFps()
                }
                pillButton(pointerMode.rawValue, icon: pointerMode == .scroll ? "arrow.up.and.down" : "cursorarrow.click") {
                    let all = RemotePointerMode.allCases
                    let idx = (all.firstIndex(of: pointerMode) ?? 0) + 1
                    pointerMode = all[idx % all.count]
                    DeckHaptics.softTick()
                }
                pillButton("R-Click", icon: "computermouse") {
                    DeckHaptics.keyPress()
                    client.sendRemoteInput(RemoteInputPayload(kind: "right_click", xNorm: lastPointerNorm.x, yNorm: lastPointerNorm.y))
                }
                pillButton("Keys", icon: "keyboard") {
                    showKeyboardBar.toggle()
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
        }
        .background(DeckPalette.surfaceRecessed)
    }

    private var accessibilityBanner: some View {
        HStack(spacing: 8) {
            Circle().fill(DeckPalette.signalRed).frame(width: 7, height: 7)
            Text("Grant Accessibility on Mac to enable remote clicks & typing")
                .font(DeckFont.sans(12, weight: .medium))
                .foregroundStyle(DeckPalette.inkPrimary)
            Spacer()
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(DeckPalette.surfaceRaised)
        .overlay(Rectangle().stroke(DeckPalette.signalRed.opacity(0.6), lineWidth: 1))
    }

    private var keyboardInputBar: some View {
        HStack(spacing: 8) {
            TextField(client.textInputHint ?? "Type to Mac…", text: $inputText)
                .font(DeckFont.sans(14))
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .background(DeckPalette.surface)
                .clipShape(RoundedRectangle(cornerRadius: 10))
                .overlay(RoundedRectangle(cornerRadius: 10).stroke(DeckPalette.hairlineStrong, lineWidth: 1))
                .onSubmit { sendTypedText(pressReturn: true) }

            Button("Send") {
                sendTypedText(pressReturn: false)
            }
            .font(DeckFont.sans(13, weight: .semibold))
            .foregroundStyle(DeckPalette.canvas)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(DeckPalette.inkPrimary)
            .clipShape(RoundedRectangle(cornerRadius: 10))

            Button {
                client.sendRemoteInput(RemoteInputPayload(kind: "key", key: "return"))
            } label: {
                Image(systemName: "return")
                    .foregroundStyle(DeckPalette.inkPrimary)
                    .padding(10)
                    .background(DeckPalette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
            }
        }
        .padding(10)
        .background(DeckPalette.surfaceRecessed)
    }

    private func sendTypedText(pressReturn: Bool) {
        let txt = inputText
        inputText = ""
        if !txt.isEmpty {
            client.sendRemoteInput(RemoteInputPayload(kind: "text", text: txt))
        }
        if pressReturn {
            client.sendRemoteInput(RemoteInputPayload(kind: "key", key: "return"))
        }
    }

    private func pillButton(_ title: String, icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 5) {
                Image(systemName: icon)
                    .font(.system(size: 11, weight: .semibold))
                Text(title)
                    .font(DeckFont.mono(11, weight: .medium))
            }
            .foregroundStyle(DeckPalette.inkPrimary)
            .padding(.horizontal, 10)
            .padding(.vertical, 7)
            .background(DeckPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(DeckPalette.hairlineStrong, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func makePointerGesture(size: CGSize) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { value in
                let nx = max(0, min(1, value.location.x / max(1, size.width)))
                let ny = max(0, min(1, value.location.y / max(1, size.height)))
                lastPointerNorm = CGPoint(x: nx, y: ny)

                switch pointerMode {
                case .scroll:
                    if let prev = lastDragLocation {
                        let dx = (value.location.x - prev.x) * 0.65
                        let dy = (value.location.y - prev.y) * 0.65
                        client.sendRemoteInput(RemoteInputPayload(kind: "scroll", xNorm: nx, yNorm: ny, deltaX: dx, deltaY: dy))
                    }
                    lastDragLocation = value.location
                case .drag:
                    if lastDragLocation == nil {
                        client.sendRemoteInput(RemoteInputPayload(kind: "mouse_down", xNorm: nx, yNorm: ny))
                    } else {
                        client.sendRemoteInput(RemoteInputPayload(kind: "mouse_drag", xNorm: nx, yNorm: ny))
                    }
                    lastDragLocation = value.location
                case .click:
                    break
                }
            }
            .onEnded { value in
                let nx = max(0, min(1, value.location.x / max(1, size.width)))
                let ny = max(0, min(1, value.location.y / max(1, size.height)))
                switch pointerMode {
                case .click:
                    DeckHaptics.softTick()
                    client.sendRemoteInput(RemoteInputPayload(kind: "click", xNorm: nx, yNorm: ny))
                case .drag:
                    client.sendRemoteInput(RemoteInputPayload(kind: "mouse_up", xNorm: nx, yNorm: ny))
                case .scroll:
                    break
                }
                lastDragLocation = nil
            }
    }
}

private struct WindowPickerSheet: View {
    let client: DeckTransportClient
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Button("Full Mac Display") {
                    client.selectStreamWindow(nil)
                    dismiss()
                }
                ForEach(client.macWindows) { win in
                    Button {
                        client.selectStreamWindow(win.windowId)
                        dismiss()
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(win.appName)
                                .font(DeckFont.sans(14, weight: .semibold))
                                .foregroundStyle(DeckPalette.inkPrimary)
                            Text(win.title.isEmpty ? "\(win.width)×\(win.height)" : win.title)
                                .font(DeckFont.mono(11))
                                .foregroundStyle(DeckPalette.inkSecondary)
                                .lineLimit(1)
                        }
                    }
                }
            }
            .navigationTitle("Stream Source")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}
