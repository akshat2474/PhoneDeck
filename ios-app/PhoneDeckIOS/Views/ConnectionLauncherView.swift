@preconcurrency import AVFoundation
import SwiftUI

/// PhoneDeck OLED Connection Launcher matching the Android Mac-wallpaper poster design.
struct ConnectionLauncherView: View {
    let client: DeckTransportClient
    @State private var showPairSheet = false
    @State private var showQRScanner = false
    @State private var manualHost = "127.0.0.1"
    @State private var manualPort = "7742"
    @State private var manualPin = ""

    var body: some View {
        ZStack {
            DotMatrixBackdrop()

            VStack(alignment: .leading, spacing: 0) {
                headerBar
                    .padding(.top, 18)
                    .padding(.bottom, 20)

                if let err = client.authError, !err.isEmpty {
                    errorBanner(err)
                        .padding(.bottom, 14)
                }

                if client.savedDevices.isEmpty {
                    emptyHostsSection
                } else {
                    savedHostsCarousel
                }

                Spacer(minLength: 16)

                bottomPairBar
                    .padding(.bottom, 8)
            }
            .padding(.horizontal, 16)
        }
        .sheet(isPresented: $showPairSheet) {
            ManualPairSheet(
                host: $manualHost,
                port: $manualPort,
                pin: $manualPin,
                shortFingerprint: client.observedShortFingerprint,
                authError: client.authError,
                onConnect: {
                    let portNum = UInt16(manualPort) ?? 7742
                    let cleanPin = manualPin.filter(\.isNumber)
                    if cleanPin.count == 6 {
                        client.connect(host: manualHost, port: portNum, pin: cleanPin)
                    } else {
                        client.connect(host: manualHost, port: portNum, pin: nil)
                    }
                    showPairSheet = false
                }
            )
            .presentationDetents([.medium])
            .presentationBackground(DeckPalette.surface)
        }
        .sheet(isPresented: $showQRScanner) {
            QRPairingScannerSheet { scannedURI in
                showQRScanner = false
                if !client.connectFromPairingURI(scannedURI) {
                    client.showToast("Invalid PhoneDeck QR code")
                }
            }
        }
        .onChange(of: client.phase) { _, next in
            if next == .awaitingPin {
                manualHost = client.targetHost
                manualPort = String(client.targetPort)
                showPairSheet = true
            }
        }
    }

    private var headerBar: some View {
        HStack(alignment: .center) {
            VStack(alignment: .leading, spacing: 4) {
                Text("PHONEDECK")
                    .font(DeckFont.mono(22, weight: .medium))
                    .tracking(3.2)
                    .foregroundStyle(DeckPalette.inkPrimary)
                Text("TLS 1.3 · HARDWARE CONSOLE")
                    .font(DeckFont.mono(10))
                    .tracking(1.4)
                    .foregroundStyle(DeckPalette.inkMuted)
            }
            Spacer()
            Button {
                DeckHaptics.softTick()
                showQRScanner = true
            } label: {
                Image(systemName: "qrcode.viewfinder")
                    .font(.system(size: 18, weight: .medium))
                    .foregroundStyle(DeckPalette.inkPrimary)
                    .frame(width: 40, height: 40)
                    .background(DeckPalette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(DeckPalette.hairlineStrong, lineWidth: 1))
            }
            .accessibilityLabel("Scan pairing QR code")
        }
    }

    private func errorBanner(_ message: String) -> some View {
        HStack(spacing: 8) {
            Circle().fill(DeckPalette.signalRed).frame(width: 7, height: 7)
            Text(message)
                .font(DeckFont.sans(12, weight: .medium))
                .foregroundStyle(DeckPalette.inkPrimary)
            Spacer()
        }
        .padding(12)
        .background(DeckPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(DeckPalette.signalRed.opacity(0.6), lineWidth: 1))
    }

    private var savedHostsCarousel: some View {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(spacing: 14) {
                ForEach(client.savedDevices) { device in
                    SavedMacPosterCard(
                        device: device,
                        thumbnailURL: client.tokenStore.thumbnailURL(for: device),
                        isConnecting: client.phase == .connecting && client.targetHost == (device.lanHost ?? device.hostName),
                        statusDetail: client.statusDetail,
                        onConnectDeck: {
                            DeckHaptics.keyPress()
                            client.connectToSavedDevice(device, initialWorkspace: .deck)
                        },
                        onConnectScreen: {
                            DeckHaptics.keyPress()
                            client.connectToSavedDevice(device, initialWorkspace: .screen)
                        },
                        onRemove: {
                            DeckHaptics.warning()
                            client.removeSavedDevice(device.id)
                        }
                    )
                }

                if !nearbyUnsaved.isEmpty {
                    nearbySection
                }
            }
        }
    }

    private var nearbyUnsaved: [DiscoveredMacEndpoint] {
        client.bonjour.discovered.filter { mac in
            !client.savedDevices.contains { $0.hostName.caseInsensitiveCompare(mac.name) == .orderedSame }
        }
    }

    private var emptyHostsSection: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 8) {
                    Circle().fill(DeckPalette.signalRed).frame(width: 7, height: 7)
                    Text("READY TO LINK")
                        .font(DeckFont.mono(11, weight: .medium))
                        .tracking(1.4)
                        .foregroundStyle(DeckPalette.inkSecondary)
                }
                Text("Pair your Mac")
                    .font(DeckFont.sans(26, weight: .semibold))
                    .foregroundStyle(DeckPalette.inkPrimary)
                Text("Open PhoneDeck in your Mac Menu Bar and scan the QR code, tap a nearby Bonjour Mac below, or connect directly to a host.")
                    .font(DeckFont.sans(14))
                    .foregroundStyle(DeckPalette.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(DeckPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 20))
            .overlay(RoundedRectangle(cornerRadius: 20).stroke(DeckPalette.hairline, lineWidth: 1))

            if !client.bonjour.discovered.isEmpty {
                nearbySection
            }
        }
    }

    private var nearbySection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("NEARBY ON LOCAL NETWORK")
                .font(DeckFont.mono(10.5))
                .tracking(1.2)
                .foregroundStyle(DeckPalette.inkMuted)
            ForEach(nearbyUnsaved) { mac in
                Button {
                    DeckHaptics.keyPress()
                    client.connectToBonjour(mac)
                } label: {
                    HStack {
                        Image(systemName: "laptopcomputer")
                            .foregroundStyle(DeckPalette.inkPrimary)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(mac.name)
                                .font(DeckFont.sans(15, weight: .medium))
                                .foregroundStyle(DeckPalette.inkPrimary)
                            Text("Bonjour · TLS 1.3")
                                .font(DeckFont.mono(11))
                                .foregroundStyle(DeckPalette.inkMuted)
                        }
                        Spacer()
                        Text("Pair")
                            .font(DeckFont.sans(13, weight: .semibold))
                            .foregroundStyle(DeckPalette.canvas)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(DeckPalette.inkPrimary)
                            .clipShape(RoundedRectangle(cornerRadius: 8))
                    }
                    .padding(14)
                    .background(DeckPalette.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 14))
                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(DeckPalette.hairline, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }
        }
    }

    private var bottomPairBar: some View {
        Button {
            DeckHaptics.softTick()
            showPairSheet = true
        } label: {
            HStack(spacing: 8) {
                Image(systemName: "plus")
                    .font(.system(size: 14, weight: .semibold))
                Text("Pair another Mac")
                    .font(DeckFont.sans(15, weight: .semibold))
            }
            .foregroundStyle(DeckPalette.inkPrimary)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 15)
            .background(DeckPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(DeckPalette.hairlineStrong, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

private struct SavedMacPosterCard: View {
    let device: SavedMacDevice
    let thumbnailURL: URL?
    let isConnecting: Bool
    let statusDetail: String?
    let onConnectDeck: () -> Void
    let onConnectScreen: () -> Void
    let onRemove: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            ZStack(alignment: .bottomLeading) {
                if let url = thumbnailURL, let uiImg = UIImage(contentsOfFile: url.path) {
                    Image(uiImage: uiImg)
                        .resizable()
                        .aspectRatio(16 / 10, contentMode: .fill)
                        .frame(maxWidth: .infinity)
                        .frame(height: 176)
                        .clipped()
                } else {
                    ZStack {
                        DeckPalette.surfaceRecessed
                        Image(systemName: "macbook")
                            .font(.system(size: 46, weight: .light))
                            .foregroundStyle(DeckPalette.inkMuted)
                    }
                    .frame(maxWidth: .infinity)
                    .frame(height: 176)
                }

                LinearGradient(
                    colors: [.clear, Color.black.opacity(0.86)],
                    startPoint: .top,
                    endPoint: .bottom
                )

                HStack(alignment: .bottom) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(device.hostName)
                            .font(DeckFont.sans(20, weight: .semibold))
                            .foregroundStyle(DeckPalette.inkPrimary)
                        HStack(spacing: 6) {
                            Text(device.chipName.replacingOccurrences(of: "Apple ", with: ""))
                            if let fp = device.certFingerprint, fp.count >= 8 {
                                Text("· TLS \(MutualAuthCrypto.shortFingerprint(fp))")
                                    .foregroundStyle(DeckPalette.positive)
                            }
                        }
                        .font(DeckFont.mono(11))
                        .foregroundStyle(DeckPalette.inkSecondary)
                    }
                    Spacer()
                    Button(role: .destructive, action: onRemove) {
                        Image(systemName: "trash")
                            .font(.system(size: 13))
                            .foregroundStyle(DeckPalette.inkSecondary)
                            .padding(8)
                            .background(Color.black.opacity(0.6))
                            .clipShape(Circle())
                    }
                }
                .padding(14)
            }
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(DeckPalette.hairline, lineWidth: 1))

            HStack(spacing: 10) {
                Button(action: onConnectDeck) {
                    HStack {
                        if isConnecting {
                            ProgressView().tint(DeckPalette.canvas).scaleEffect(0.8)
                        }
                        Text(isConnecting ? (statusDetail ?? "Linking…") : "Connect")
                            .font(DeckFont.sans(15, weight: .semibold))
                    }
                    .foregroundStyle(DeckPalette.canvas)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                    .background(DeckPalette.inkPrimary)
                    .clipShape(RoundedRectangle(cornerRadius: 14))
                }
                .buttonStyle(.plain)

                Button(action: onConnectScreen) {
                    HStack(spacing: 6) {
                        Image(systemName: "display")
                        Text("Screen")
                    }
                    .font(DeckFont.sans(14, weight: .medium))
                    .foregroundStyle(DeckPalette.inkPrimary)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 14)
                    .background(DeckPalette.surfaceRaised)
                    .clipShape(RoundedRectangle(cornerRadius: 14))
                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(DeckPalette.hairlineStrong, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(14)
        .background(DeckPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 22))
        .overlay(RoundedRectangle(cornerRadius: 22).stroke(DeckPalette.hairline, lineWidth: 1))
    }
}

private struct ManualPairSheet: View {
    @Binding var host: String
    @Binding var port: String
    @Binding var pin: String
    let shortFingerprint: String?
    let authError: String?
    let onConnect: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("Pair with Mac")
                .font(DeckFont.sans(22, weight: .semibold))
                .foregroundStyle(DeckPalette.inkPrimary)
            Text("Enter your Mac's local IP (or 127.0.0.1 in Simulator) and the 6-digit PIN from the Mac Menu Bar.")
                .font(DeckFont.sans(13))
                .foregroundStyle(DeckPalette.inkSecondary)

            if let fp = shortFingerprint {
                Text("Observed Mac TLS fingerprint: \(fp)")
                    .font(DeckFont.mono(11.5))
                    .foregroundStyle(DeckPalette.positive)
            }
            if let err = authError, !err.isEmpty {
                Text(err)
                    .font(DeckFont.sans(12))
                    .foregroundStyle(DeckPalette.signalRed)
            }

            HStack(spacing: 10) {
                TextField("Host / IP", text: $host)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .font(DeckFont.mono(14))
                    .padding(12)
                    .background(DeckPalette.surfaceRecessed)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(DeckPalette.hairlineStrong, lineWidth: 1))

                TextField("Port", text: $port)
                    .keyboardType(.numberPad)
                    .font(DeckFont.mono(14))
                    .frame(width: 82)
                    .padding(12)
                    .background(DeckPalette.surfaceRecessed)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(DeckPalette.hairlineStrong, lineWidth: 1))
            }

            TextField("6-digit Pairing PIN", text: $pin)
                .keyboardType(.numberPad)
                .font(DeckFont.mono(18, weight: .medium))
                .padding(12)
                .background(DeckPalette.surfaceRecessed)
                .clipShape(RoundedRectangle(cornerRadius: 12))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(DeckPalette.hairlineStrong, lineWidth: 1))

            Spacer()

            Button(action: onConnect) {
                Text("Connect securely (TLS 1.3)")
                    .font(DeckFont.sans(15, weight: .semibold))
                    .foregroundStyle(DeckPalette.canvas)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                    .background(DeckPalette.inkPrimary)
                    .clipShape(RoundedRectangle(cornerRadius: 14))
            }
            .buttonStyle(.plain)
        }
        .padding(20)
        .background(DeckPalette.surface)
    }
}

/// Native AVFoundation QR Scanner for `phonedeck://host:port?pin=XXXXXX&fp=<sha256>`.
private struct QRPairingScannerSheet: View {
    let onScanned: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ZStack(alignment: .topTrailing) {
            QRCodeCameraView(onCode: onScanned)
                .ignoresSafeArea()
            Button {
                dismiss()
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(DeckPalette.inkPrimary)
                    .padding(12)
                    .background(Color.black.opacity(0.7))
                    .clipShape(Circle())
            }
            .padding(20)
        }
        .background(Color.black)
    }
}

private struct QRCodeCameraView: UIViewControllerRepresentable {
    let onCode: (String) -> Void

    func makeUIViewController(context: Context) -> QRScannerController {
        QRScannerController(onCode: onCode)
    }

    func updateUIViewController(_ uiViewController: QRScannerController, context: Context) {}
}

private final class QRScannerController: UIViewController, @preconcurrency AVCaptureMetadataOutputObjectsDelegate {
    private let onCode: @MainActor (String) -> Void
    private let session = AVCaptureSession()
    private var didScan = false

    init(onCode: @escaping @MainActor (String) -> Void) {
        self.onCode = onCode
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else {
            let label = UILabel()
            label.text = "Camera unavailable in Simulator.\nUse 'Pair another Mac' with 127.0.0.1."
            label.textColor = .lightGray
            label.numberOfLines = 0
            label.textAlignment = .center
            label.translatesAutoresizingMaskIntoConstraints = false
            view.addSubview(label)
            NSLayoutConstraint.activate([
                label.centerXAnchor.constraint(equalTo: view.centerXAnchor),
                label.centerYAnchor.constraint(equalTo: view.centerYAnchor),
                label.leadingAnchor.constraint(greaterThanOrEqualTo: view.leadingAnchor, constant: 24)
            ])
            return
        }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        if session.canAddOutput(output) {
            session.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: .main)
            output.metadataObjectTypes = [.qr]
        }
        let preview = AVCaptureVideoPreviewLayer(session: session)
        preview.frame = view.layer.bounds
        preview.videoGravity = .resizeAspectFill
        view.layer.addSublayer(preview)
        let captureSession = session
        DispatchQueue.global(qos: .userInitiated).async {
            captureSession.startRunning()
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        if session.isRunning { session.stopRunning() }
    }

    nonisolated func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        let scanned = (metadataObjects.first as? AVMetadataMachineReadableCodeObject)?.stringValue
        guard let str = scanned, str.lowercased().hasPrefix("phonedeck://") else { return }
        Task { @MainActor [weak self] in
            guard let self, !self.didScan else { return }
            self.didScan = true
            self.session.stopRunning()
            self.onCode(str)
        }
    }
}
