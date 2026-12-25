import Foundation
import Network
import Observation
import Security
import UIKit

public enum ConnectionPhase: String, Sendable, Equatable {
    case disconnected
    case connecting
    case awaitingPin
    case connected
}

public enum DeckWorkspace: String, Sendable, Equatable {
    case deck
    case screen
}

/// Native Swift 6 `Network.framework` TLS 1.3 (`wss://`) client with leaf-cert SHA-256 pinning,
/// mutual HMAC-SHA256 challenge-response authentication, 120Hz H.264 routing, and 2-way files.
@Observable
@MainActor
public final class DeckTransportClient {
    public private(set) var phase: ConnectionPhase = .disconnected
    public private(set) var workspace: DeckWorkspace = .deck
    public private(set) var showLauncher: Bool = true
    public private(set) var hostName: String = "MacBook Pro"
    public private(set) var chipName: String = "Apple Silicon"
    public private(set) var targetHost: String = "127.0.0.1"
    public private(set) var targetPort: UInt16 = 7742
    public private(set) var rttMs: Int?
    public private(set) var authError: String?
    public private(set) var statusDetail: String?
    public private(set) var toastMessage: String?

    public private(set) var savedDevices: [SavedMacDevice] = []
    public private(set) var activeBundleId: String = ""
    public private(set) var activeAppName: String = "Finder"
    public private(set) var macAwake: Bool = true
    public private(set) var activeProfile: DeckProfile?
    public private(set) var availableProfiles: [DeckProfile] = []
    public private(set) var permissions: PermissionStatus = .allGranted
    public private(set) var telemetry: TelemetryPayload?
    public private(set) var systemControl: SystemControlStatePayload = .empty
    public private(set) var screenStatus: ScreenStreamStatusPayload = .stopped
    public private(set) var streamFps: Int = 0
    public private(set) var preferredStreamFps: Int = 120
    public private(set) var macWindows: [MacWindowItem] = []
    public private(set) var macApps: [MacAppItem] = []
    public private(set) var listeningPorts: [ListeningPort] = []
    public private(set) var macFilesFolder: String = "downloads"
    public private(set) var macFilesPath: String = ""
    public private(set) var macFilesDisplayPath: String = "~/Downloads"
    public private(set) var macFilesParentPath: String?
    public private(set) var macFiles: [MacFileItem] = []
    public private(set) var fileTransfers: [IOSFileTransferRecord] = []
    public private(set) var textInputFocusSeq: Int = 0
    public private(set) var textInputHint: String?
    public private(set) var observedShortFingerprint: String?

    public let bonjour = BonjourDiscovery()
    public let tokenStore = KeychainTokenStore()
    public let videoRenderer = H264VideoRenderer()

    private var fileTransferClient: FileTransferClient?
    private var connection: NWConnection?
    private let networkQueue = DispatchQueue(label: "com.phonedeck.ios.ws", qos: .userInteractive)
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()

    private var pendingPin: String?
    private var pendingCertFingerprint: String?
    private var observedCertFingerprint: String?
    private var pendingServerNonce: String?
    private var pendingClientNonce: String?
    private var pendingReconnectSecret: String?
    private var pendingEndpoint: NWEndpoint?
    private var pingTask: Task<Void, Never>?
    private var toastTask: Task<Void, Never>?
    private var reconnectTask: Task<Void, Never>?
    private var reconnectAttempt: Int = 0
    private var manualDisconnect: Bool = false
    private var lastConnectedSecret: String?
    private var lastConnectedFingerprint: String?
    private var activeDisplayIndex = 0
    private var activeWindowId: UInt32?

    private var deviceName: String { UIDevice.current.name }

    public init() {
        savedDevices = tokenStore.listSavedDevices()
        bonjour.start()
        videoRenderer.onStatsUpdate = { [weak self] fps, _, _ in
            Task { @MainActor [weak self] in
                self?.streamFps = fps
            }
        }
        fileTransferClient = FileTransferClient(
            onRecordsChanged: { [weak self] updated in
                Task { @MainActor [weak self] in
                    self?.fileTransfers = updated
                }
            },
            sendControl: { [weak self] data in
                Task { @MainActor [weak self] in
                    self?.sendRawText(data)
                }
            },
            sendBinary: { [weak self] data in
                Task { @MainActor [weak self] in
                    self?.sendRawBinary(data)
                }
            }
        )
    }

    // MARK: - Connection & Pairing

    public func connectFromPairingURI(_ raw: String) -> Bool {
        guard let parsed = PairingURIParser.parse(raw) else { return false }
        connect(
            host: parsed.host,
            port: parsed.port,
            pin: parsed.pin,
            certFingerprint: parsed.certFingerprint,
            secretOverride: nil
        )
        return true
    }

    public func connectToSavedDevice(_ device: SavedMacDevice, initialWorkspace: DeckWorkspace = .deck) {
        let secret = tokenStore.readSecret(forDeviceId: device.id)
        let host = device.lanHost ?? "127.0.0.1"
        workspace = initialWorkspace
        if let bonjourMatch = bonjour.discovered.first(where: { $0.name.caseInsensitiveCompare(device.hostName) == .orderedSame }),
           let resolvedHost = bonjourMatch.resolvedHost {
            connect(
                host: resolvedHost,
                port: bonjourMatch.resolvedPort ?? device.port,
                pin: nil,
                certFingerprint: device.certFingerprint,
                secretOverride: secret
            )
            return
        }
        connect(
            host: host,
            port: device.port,
            pin: nil,
            certFingerprint: device.certFingerprint,
            secretOverride: secret
        )
    }

    public func connectToBonjour(_ mac: DiscoveredMacEndpoint, pin: String? = nil) {
        let saved = savedDevices.first { $0.hostName.caseInsensitiveCompare(mac.name) == .orderedSame }
        let secret = saved.flatMap { tokenStore.readSecret(forDeviceId: $0.id) }
        if let resolvedHost = mac.resolvedHost {
            connect(
                host: resolvedHost,
                port: mac.resolvedPort ?? 7742,
                pin: pin,
                certFingerprint: saved?.certFingerprint,
                secretOverride: pin == nil ? secret : nil
            )
            return
        }
        let fallbackHost = saved?.lanHost ?? "\(mac.name.replacingOccurrences(of: " ", with: "-")).local"
        connect(
            host: fallbackHost,
            port: mac.resolvedPort ?? 7742,
            pin: pin,
            certFingerprint: saved?.certFingerprint,
            secretOverride: pin == nil ? secret : nil
        )
    }

    public func connect(
        host: String,
        port: UInt16 = 7742,
        pin: String? = nil,
        certFingerprint: String? = nil,
        secretOverride: String? = nil
    ) {
        let cleanHost = host.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanHost.isEmpty, let wsURL = Self.makeWebSocketURL(host: cleanHost, port: port) else { return }
        let endpoint = NWEndpoint.url(wsURL)
        let existingSaved = savedDevices.first {
            SavedMacRegistry.sanitizeLanHost($0.lanHost) == cleanHost
                || (cleanHost == "127.0.0.1" && $0.lanHost == nil)
        }
        let resolvedFp = certFingerprint ?? existingSaved?.certFingerprint
        let resolvedSecret = pin == nil ? (secretOverride ?? existingSaved.flatMap { tokenStore.readSecret(forDeviceId: $0.id) }) : nil
        connectToEndpoint(
            endpoint,
            displayHost: cleanHost,
            port: port,
            pin: pin,
            certFingerprint: resolvedFp,
            secretOverride: resolvedSecret
        )
    }

    public static func makeWebSocketURL(host: String, port: UInt16) -> URL? {
        let trimmed = host.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "."))
        guard !trimmed.isEmpty else { return nil }
        let formattedHost = (trimmed.contains(":") && !trimmed.hasPrefix("[")) ? "[\(trimmed)]" : trimmed
        return URL(string: "wss://\(formattedHost):\(port)/")
    }

    public func submitPin(_ pin: String) {
        let cleanPin = pin.filter(\.isNumber)
        guard cleanPin.count == 6 else { return }
        if let ep = pendingEndpoint {
            connectToEndpoint(
                ep,
                displayHost: targetHost,
                port: targetPort,
                pin: cleanPin,
                certFingerprint: pendingCertFingerprint ?? observedCertFingerprint,
                secretOverride: nil
            )
        } else {
            connect(
                host: targetHost,
                port: targetPort,
                pin: cleanPin,
                certFingerprint: pendingCertFingerprint ?? observedCertFingerprint,
                secretOverride: nil
            )
        }
    }

    public func disconnectToLauncher() {
        manualDisconnect = true
        reconnectTask?.cancel()
        reconnectTask = nil
        reconnectAttempt = 0
        stopScreenStream()
        pingTask?.cancel()
        connection?.cancel()
        connection = nil
        phase = .disconnected
        showLauncher = true
        workspace = .deck
        rttMs = nil
        statusDetail = nil
        savedDevices = tokenStore.listSavedDevices()
    }

    public func removeSavedDevice(_ id: String) {
        savedDevices = tokenStore.removeSavedDevice(id: id)
    }

    private func connectToEndpoint(
        _ endpoint: NWEndpoint,
        displayHost: String,
        port: UInt16,
        pin: String?,
        certFingerprint: String?,
        secretOverride: String?
    ) {
        pingTask?.cancel()
        reconnectTask?.cancel()
        connection?.cancel()
        connection = nil
        manualDisconnect = false

        pendingEndpoint = endpoint
        targetHost = displayHost
        targetPort = port
        pendingPin = pin?.trimmingCharacters(in: .whitespacesAndNewlines)
        pendingCertFingerprint = certFingerprint?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        observedCertFingerprint = nil
        observedShortFingerprint = nil
        pendingServerNonce = nil
        pendingClientNonce = nil
        pendingReconnectSecret = (pendingPin == nil) ? secretOverride : nil

        phase = .connecting
        authError = nil
        statusDetail = "TLS 1.3 handshake to \(displayHost)…"

        let expectedFp = pendingCertFingerprint
        let params = Self.makePinnedTLSParameters(
            expectedFingerprint: expectedFp,
            displayHost: displayHost,
            queue: networkQueue,
            onVerified: { [weak self] observed, shortFp in
                Task { @MainActor [weak self] in
                    self?.observedCertFingerprint = observed
                    self?.observedShortFingerprint = shortFp
                }
            },
            onMismatch: { [weak self] message in
                Task { @MainActor [weak self] in
                    self?.authError = message
                }
            }
        )

        let conn = NWConnection(to: endpoint, using: params)
        self.connection = conn

        Self.installHandlersAndStart(
            conn: conn,
            queue: networkQueue,
            onState: { [weak self] state in
                Task { @MainActor [weak self] in
                    guard let self, self.connection === conn else { return }
                    switch state {
                    case .ready:
                        self.statusDetail = "Authenticating…"
                    case .failed(let err):
                        self.handleUnexpectedDrop(message: "Connection failed: \(err.localizedDescription)")
                    case .cancelled:
                        if self.phase == .connecting {
                            self.phase = .disconnected
                        }
                    default:
                        break
                    }
                }
            },
            onText: { [weak self] data in
                Task { @MainActor [weak self] in
                    guard let self, self.connection === conn else { return }
                    self.handleIncomingText(data)
                }
            },
            onBinary: { [weak self] data in
                self?.handleIncomingBinaryOffMain(data)
            },
            onReceiveError: { [weak self] error in
                Task { @MainActor [weak self] in
                    guard let self, self.connection === conn else { return }
                    self.handleUnexpectedDrop(message: error.localizedDescription)
                }
            }
        )
    }

    private nonisolated static func makePinnedTLSParameters(
        expectedFingerprint: String?,
        displayHost: String,
        queue: DispatchQueue,
        onVerified: @escaping @Sendable (String, String) -> Void,
        onMismatch: @escaping @Sendable (String) -> Void
    ) -> NWParameters {
        let tlsOptions = NWProtocolTLS.Options()
        let secOptions = tlsOptions.securityProtocolOptions
        sec_protocol_options_set_min_tls_protocol_version(secOptions, .TLSv13)
        sec_protocol_options_set_verify_block(secOptions, { _, trust, completion in
            let secTrust = sec_trust_copy_ref(trust).takeRetainedValue()
            guard let chain = SecTrustCopyCertificateChain(secTrust) as? [SecCertificate],
                  let leaf = chain.first else {
                completion(false)
                return
            }
            let der = SecCertificateCopyData(leaf) as Data
            let observed = MutualAuthCrypto.sha256Hex(of: der)
            let ok = MutualAuthCrypto.verifyLeafFingerprint(observedHex: observed, expectedHex: expectedFingerprint)
            if ok {
                onVerified(observed, MutualAuthCrypto.shortFingerprint(observed))
            } else {
                onMismatch("TLS certificate mismatch on \(displayHost) (possible MITM). Remove and re-pair if Mac was reset.")
            }
            completion(ok)
        }, queue)

        let wsOptions = NWProtocolWebSocket.Options()
        wsOptions.autoReplyPing = true
        wsOptions.maximumMessageSize = 4 * 1024 * 1024

        let tcpOptions = NWProtocolTCP.Options()
        tcpOptions.noDelay = true

        let params = NWParameters(tls: tlsOptions, tcp: tcpOptions)
        params.defaultProtocolStack.applicationProtocols.insert(wsOptions, at: 0)
        return params
    }

    private nonisolated static func installHandlersAndStart(
        conn: NWConnection,
        queue: DispatchQueue,
        onState: @escaping @Sendable (NWConnection.State) -> Void,
        onText: @escaping @Sendable (Data) -> Void,
        onBinary: @escaping @Sendable (Data) -> Void,
        onReceiveError: @escaping @Sendable (NWError) -> Void
    ) {
        conn.stateUpdateHandler = { state in
            onState(state)
        }
        conn.start(queue: queue)
        receiveLoop(conn: conn, onText: onText, onBinary: onBinary, onReceiveError: onReceiveError)
    }

    private nonisolated static func receiveLoop(
        conn: NWConnection,
        onText: @escaping @Sendable (Data) -> Void,
        onBinary: @escaping @Sendable (Data) -> Void,
        onReceiveError: @escaping @Sendable (NWError) -> Void
    ) {
        conn.receiveMessage { content, context, _, error in
            if let error {
                onReceiveError(error)
                return
            }
            if let data = content, !data.isEmpty {
                let isBinary: Bool = if let meta = context?.protocolMetadata(definition: NWProtocolWebSocket.definition) as? NWProtocolWebSocket.Metadata {
                    meta.opcode == .binary
                } else {
                    false
                }
                if isBinary {
                    onBinary(data)
                } else {
                    onText(data)
                }
            }
            receiveLoop(conn: conn, onText: onText, onBinary: onBinary, onReceiveError: onReceiveError)
        }
    }

    private nonisolated func handleIncomingBinaryOffMain(_ data: Data) {
        if BinaryFileChunkCodec.isFileChunkPacket(data),
           let chunk = BinaryFileChunkCodec.decode(data) {
            Task { @MainActor [weak self] in
                guard let ftc = self?.fileTransferClient else { return }
                await ftc.handleIncomingChunk(chunk)
            }
            return
        }
        if let frame = BinaryScreenFrameCodec.decode(data),
           frame.frameType == BinaryScreenFrameCodec.frameTypeH264 {
            videoRenderer.enqueue(annexB: frame.payload, width: frame.width, height: frame.height)
        }
    }

    private func handleIncomingText(_ data: Data) {
        guard let header = try? decoder.decode(WireHeader.self, from: data),
              header.v == phoneDeckProtocolVersion else { return }

        switch header.type {
        case .authChallenge:
            if let env = try? decoder.decode(WireEnvelope<AuthChallengePayload>.self, from: data) {
                handleAuthChallenge(env.payload)
            }
        case .authOk:
            if let env = try? decoder.decode(WireEnvelope<AuthOkPayload>.self, from: data) {
                handleAuthOk(env.payload)
            }
        case .authError:
            if let env = try? decoder.decode(WireEnvelope<AuthErrorPayload>.self, from: data) {
                phase = .awaitingPin
                statusDetail = nil
                authError = env.payload.reason == "pin_required" ? nil : env.payload.message
            }
        case .stateSnapshot:
            if let env = try? decoder.decode(WireEnvelope<StateSnapshotPayload>.self, from: data) {
                let snap = env.payload
                activeBundleId = snap.activeBundleId
                activeAppName = snap.activeAppName
                macAwake = snap.macAwake
                activeProfile = snap.profile
                availableProfiles = snap.availableProfiles
                permissions = snap.permissions
            }
        case .focusChanged:
            if let env = try? decoder.decode(WireEnvelope<FocusChangedPayload>.self, from: data) {
                activeBundleId = env.payload.bundleId
                activeAppName = env.payload.appName
                macAwake = env.payload.macAwake
                activeProfile = env.payload.profile
                DeckHaptics.morph()
            }
        case .telemetry:
            if let env = try? decoder.decode(WireEnvelope<TelemetryPayload>.self, from: data) {
                telemetry = env.payload
            }
        case .systemControlState:
            if let env = try? decoder.decode(WireEnvelope<SystemControlStatePayload>.self, from: data) {
                systemControl = env.payload
            }
        case .actionResult:
            if let env = try? decoder.decode(WireEnvelope<ActionResultPayload>.self, from: data) {
                if env.payload.actionId == "permission.accessibility" && !env.payload.ok {
                    permissions = PermissionStatus(
                        accessibility: false,
                        automation: permissions.automation,
                        screenRecording: permissions.screenRecording
                    )
                }
                showToast(env.payload.message)
                if env.payload.ok { DeckHaptics.softTick() } else { DeckHaptics.warning() }
            }
        case .screenStreamStatus:
            if let env = try? decoder.decode(WireEnvelope<ScreenStreamStatusPayload>.self, from: data) {
                screenStatus = env.payload
                if let idx = env.payload.displayIndex { activeDisplayIndex = idx }
                if !env.payload.streaming { videoRenderer.reset() }
            }
        case .textInputFocus:
            if let env = try? decoder.decode(WireEnvelope<TextInputFocusPayload>.self, from: data), env.payload.isTextInput {
                textInputHint = env.payload.hint
                textInputFocusSeq += 1
            }
        case .windowList:
            if let env = try? decoder.decode(WireEnvelope<WindowListPayload>.self, from: data) {
                macWindows = env.payload.windows
            }
        case .appList:
            if let env = try? decoder.decode(WireEnvelope<AppListPayload>.self, from: data) {
                macApps = env.payload.apps
            }
        case .portList:
            if let env = try? decoder.decode(WireEnvelope<PortListPayload>.self, from: data) {
                listeningPorts = env.payload.ports
            }
        case .hostThumbnail:
            if let env = try? decoder.decode(WireEnvelope<HostThumbnailPayload>.self, from: data) {
                savedDevices = tokenStore.saveThumbnail(hostName: env.payload.hostName, jpegBase64: env.payload.jpegBase64)
            }
        case .macFilesList:
            if let env = try? decoder.decode(WireEnvelope<MacFilesListPayload>.self, from: data) {
                macFilesFolder = env.payload.folder
                macFilesPath = env.payload.currentPath
                macFilesDisplayPath = env.payload.displayPath
                macFilesParentPath = env.payload.parentPath
                macFiles = env.payload.items
            }
        case .fileOffer:
            if let env = try? decoder.decode(WireEnvelope<FileOfferPayload>.self, from: data), let ftc = fileTransferClient {
                Task { await ftc.handleIncomingOffer(env.payload) }
            }
        case .fileComplete:
            if let env = try? decoder.decode(WireEnvelope<FileCompletePayload>.self, from: data), let ftc = fileTransferClient {
                Task { await ftc.handleComplete(env.payload) }
                showToast(env.payload.ok ? "File verified (SHA-256)" : (env.payload.error ?? "Transfer failed"))
            }
        case .pong:
            if let env = try? decoder.decode(WireEnvelope<PingPongPayload>.self, from: data) {
                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                rttMs = max(0, Int(nowMs - env.payload.tsMs))
            }
        default:
            break
        }
    }

    private func handleAuthChallenge(_ payload: AuthChallengePayload) {
        if let observed = observedCertFingerprint,
           !payload.certFingerprint.isEmpty,
           !MutualAuthCrypto.constantTimeEquals(observed, payload.certFingerprint.lowercased()) {
            connection?.cancel()
            phase = .disconnected
            authError = "Mac TLS fingerprint mismatch during handshake"
            return
        }

        let sNonce = payload.serverNonce
        let cNonce = MutualAuthCrypto.generateNonce()
        pendingServerNonce = sNonce
        pendingClientNonce = cNonce

        let req: AuthRequestPayload
        if let pin = pendingPin, !pin.isEmpty {
            req = AuthRequestPayload(
                deviceId: tokenStore.deviceId,
                deviceName: deviceName,
                pin: pin,
                clientNonce: cNonce
            )
        } else if let secret = pendingReconnectSecret, !secret.isEmpty {
            let proof = MutualAuthCrypto.computeClientProof(
                secret: secret,
                serverNonce: sNonce,
                clientNonce: cNonce,
                deviceId: tokenStore.deviceId
            )
            req = AuthRequestPayload(
                deviceId: tokenStore.deviceId,
                deviceName: deviceName,
                clientNonce: cNonce,
                clientProof: proof
            )
        } else {
            req = AuthRequestPayload(
                deviceId: tokenStore.deviceId,
                deviceName: deviceName,
                clientNonce: cNonce
            )
        }
        send(WireEnvelope(type: .authRequest, payload: req))
    }

    private func handleAuthOk(_ payload: AuthOkPayload) {
        let effectiveSecret = payload.token.isEmpty ? (pendingReconnectSecret ?? "") : payload.token
        if let sNonce = pendingServerNonce, let cNonce = pendingClientNonce, !effectiveSecret.isEmpty {
            let expectedServer = MutualAuthCrypto.computeServerProof(
                secret: effectiveSecret,
                serverNonce: sNonce,
                clientNonce: cNonce,
                deviceId: tokenStore.deviceId
            )
            let actual = (payload.serverProof ?? "").lowercased()
            guard !actual.isEmpty && MutualAuthCrypto.constantTimeEquals(actual, expectedServer) else {
                connection?.cancel()
                phase = .disconnected
                authError = "Mac identity verification failed (invalid server proof)"
                return
            }
        }

        hostName = payload.hostName
        chipName = payload.chipName
        phase = .connected
        showLauncher = false
        statusDetail = nil
        authError = nil
        pendingPin = nil
        reconnectAttempt = 0
        reconnectTask?.cancel()
        DeckHaptics.success()

        let pinnedFp = observedCertFingerprint ?? payload.certFingerprint ?? pendingCertFingerprint
        lastConnectedSecret = effectiveSecret.isEmpty ? lastConnectedSecret : effectiveSecret
        lastConnectedFingerprint = pinnedFp ?? lastConnectedFingerprint
        savedDevices = tokenStore.upsertSavedDevice(
            hostName: payload.hostName,
            chipName: payload.chipName,
            lanHost: payload.lanHost ?? SavedMacRegistry.sanitizeLanHost(targetHost),
            port: targetPort,
            lastTransport: targetHost == "127.0.0.1" ? "Local" : "Wi-Fi",
            secret: effectiveSecret.isEmpty ? nil : effectiveSecret,
            certFingerprint: pinnedFp
        )

        startPingLoop()
        queryMacApps()
        if workspace == .screen {
            startScreenStream()
        }
    }

    public static func reconnectBackoffSeconds(attempt: Int) -> TimeInterval {
        let schedule: [TimeInterval] = [1, 2, 4, 8, 15]
        let clamped = max(0, min(attempt, schedule.count - 1))
        return schedule[clamped]
    }

    private func handleUnexpectedDrop(message: String) {
        let wasInActiveDeck = !showLauncher
        pingTask?.cancel()
        connection = nil
        phase = .disconnected
        statusDetail = nil

        guard wasInActiveDeck,
              !manualDisconnect,
              authError == nil,
              let secret = lastConnectedSecret,
              !secret.isEmpty,
              reconnectAttempt < 5 else {
            if authError == nil {
                authError = message
            }
            return
        }

        let delay = Self.reconnectBackoffSeconds(attempt: reconnectAttempt)
        reconnectAttempt += 1
        statusDetail = "Reconnecting (\(reconnectAttempt)/5)…"
        reconnectTask?.cancel()
        reconnectTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(delay))
            guard !Task.isCancelled, let self, !self.manualDisconnect else { return }
            self.connect(
                host: self.targetHost,
                port: self.targetPort,
                pin: nil,
                certFingerprint: self.lastConnectedFingerprint,
                secretOverride: secret
            )
        }
    }

    public func switchMediaSource(id: String) {
        sendSystemControl(op: "switch_media_source", arg: id)
    }

    private func startPingLoop() {
        pingTask?.cancel()
        pingTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self, self.phase == .connected else { break }
                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                self.send(WireEnvelope(type: .ping, payload: PingPongPayload(tsMs: nowMs)))
                try? await Task.sleep(for: .seconds(5))
            }
        }
    }

    // MARK: - Actions & Commands

    public func setWorkspace(_ next: DeckWorkspace) {
        if workspace == .screen && next != .screen {
            stopScreenStream()
        }
        workspace = next
        if next == .screen {
            startScreenStream()
            queryWindows()
        }
    }

    public func invokeAction(_ action: DeckAction, profileId: String) {
        DeckHaptics.keyPress()
        send(WireEnvelope(
            type: .actionInvoke,
            payload: ActionInvokePayload(requestId: UUID().uuidString, actionId: action.id, profileId: profileId, args: nil)
        ))
    }

    public func sendSystemControl(op: String, value: Double? = nil, arg: String? = nil) {
        if op != "set_volume" && op != "set_brightness" {
            DeckHaptics.softTick()
        }
        send(WireEnvelope(type: .systemControl, payload: SystemControlPayload(op: op, value: value, arg: arg)))
    }

    public func startScreenStream() {
        send(WireEnvelope(
            type: .screenStreamStart,
            payload: ScreenStreamStartPayload(
                maxWidth: 1920,
                fps: preferredStreamFps,
                quality: 0.84,
                displayIndex: activeWindowId == nil ? activeDisplayIndex : nil,
                windowId: activeWindowId,
                codec: "h264"
            )
        ))
    }

    public func stopScreenStream() {
        send(WireEnvelope(type: .screenStreamStop, payload: ScreenStreamStopPayload()))
        videoRenderer.reset()
    }

    public func toggleStreamFps() {
        preferredStreamFps = preferredStreamFps >= 90 ? 60 : 120
        if workspace == .screen {
            startScreenStream()
        }
    }

    public func selectStreamWindow(_ windowId: UInt32?) {
        activeWindowId = windowId
        if workspace == .screen {
            startScreenStream()
        }
    }

    public func sendRemoteInput(_ payload: RemoteInputPayload) {
        send(WireEnvelope(type: .remoteInput, payload: payload))
    }

    public func queryWindows() {
        send(WireEnvelope(type: .queryWindows, payload: QueryWindowsPayload(requestId: UUID().uuidString)))
    }

    public func queryMacApps() {
        send(WireEnvelope(type: .queryApps, payload: QueryAppsPayload(requestId: UUID().uuidString)))
    }

    public func launchApp(bundleId: String? = nil, name: String? = nil) {
        send(WireEnvelope(type: .launchApp, payload: LaunchAppPayload(requestId: UUID().uuidString, bundleId: bundleId, name: name, url: nil)))
    }

    public func queryPorts() {
        send(WireEnvelope(type: .queryPorts, payload: QueryPortsPayload(requestId: UUID().uuidString)))
    }

    public func killPort(_ port: ListeningPort) {
        send(WireEnvelope(type: .killPort, payload: KillPortPayload(requestId: UUID().uuidString, pid: port.pid, port: port.port, force: false)))
    }

    public func queryMacFiles(folder: String = "downloads", path: String? = nil) {
        send(WireEnvelope(type: .queryMacFiles, payload: QueryMacFilesPayload(requestId: UUID().uuidString, folder: folder, path: path)))
    }

    public func pullMacFile(path: String) {
        send(WireEnvelope(type: .requestMacFile, payload: RequestMacFilePayload(path: path)))
    }

    public func sendFileToMac(url: URL) {
        guard let ftc = fileTransferClient else { return }
        let dest = macFilesPath.isEmpty ? nil : macFilesPath
        Task { await ftc.sendFile(at: url, destinationDir: dest) }
    }

    public func copyMacClipboardToPhone() {
        sendSystemControl(op: "copy_mac_to_phone")
        if !systemControl.clipboardText.isEmpty {
            UIPasteboard.general.string = systemControl.clipboardText
            showToast("Copied Mac clipboard to iPhone")
        }
    }

    public func sendPhoneClipboardToMac(paste: Bool) {
        let text = UIPasteboard.general.string?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !text.isEmpty else {
            showToast("iPhone clipboard is empty")
            return
        }
        sendSystemControl(op: paste ? "paste_text_to_mac" : "set_clipboard", arg: text)
    }

    public func showToast(_ message: String) {
        toastTask?.cancel()
        toastMessage = message
        toastTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(2.2))
            if !Task.isCancelled {
                self?.toastMessage = nil
            }
        }
    }

    // MARK: - Wire Send

    private func send<T: Encodable>(_ envelope: WireEnvelope<T>) {
        guard let data = try? encoder.encode(envelope) else { return }
        sendRawText(data)
    }

    private func sendRawText(_ data: Data) {
        guard let conn = connection else { return }
        let meta = NWProtocolWebSocket.Metadata(opcode: .text)
        let ctx = NWConnection.ContentContext(identifier: "txt", metadata: [meta])
        conn.send(content: data, contentContext: ctx, isComplete: true, completion: .idempotent)
    }

    private func sendRawBinary(_ data: Data) {
        guard let conn = connection else { return }
        let meta = NWProtocolWebSocket.Metadata(opcode: .binary)
        let ctx = NWConnection.ContentContext(identifier: "bin", metadata: [meta])
        conn.send(content: data, contentContext: ctx, isComplete: true, completion: .idempotent)
    }
}
