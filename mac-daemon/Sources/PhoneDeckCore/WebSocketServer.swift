import AppKit
import Foundation
import Network

/// Snapshot of currently connected authenticated clients for UI reporting.
public struct ConnectedClientInfo: Sendable, Equatable, Identifiable {
    public let id: UUID
    public let deviceId: String
    public let deviceName: String
    public let endpointDescription: String
}

/// Callback interface from WebSocketServer to the host coordinator.
public protocol DeckServerDelegate: AnyObject, Sendable {
    func currentSnapshot() async -> StateSnapshotPayload
    func currentFrontBundleId() async -> String
    func clientListDidChange(_ clients: [ConnectedClientInfo]) async
    func authStateDidChange() async
    func fileTransferDidUpdate(_ records: [MacTransferRecord]) async
}

public extension DeckServerDelegate {
    func fileTransferDidUpdate(_ records: [MacTransferRecord]) async {}
}

private final class ClientSession: @unchecked Sendable {
    let id = UUID()
    let connection: NWConnection
    let endpointDescription: String
    var authenticated = false
    var wantsScreenStream = false
    var deviceId = ""
    var deviceName = ""
    var serverNonce: String? = AuthManager.generateNonce()
    var challengeSent = false
    var lastAccessibilityNoticeNs: UInt64 = 0

    init(connection: NWConnection) {
        self.connection = connection
        self.endpointDescription = connection.endpoint.debugDescription
    }
}

/// Strictly ordered, lock-synchronized binary video broadcaster that avoids per-frame Swift Task
/// creation and actor contention at 120fps, preventing out-of-order H.264 frames and keyframe storms.
private final class VideoFrameBroadcaster: @unchecked Sendable {
    private final class Target {
        let connection: NWConnection
        var inFlight = 0
        var needsKeyframe = true
        var lastKeyframeRequestNs: UInt64 = 0

        init(connection: NWConnection) {
            self.connection = connection
        }
    }

    private let lock = NSLock()
    private let sendQueue = DispatchQueue(label: "com.phonedeck.ws.video", qos: .userInteractive)
    private var targets: [UUID: Target] = [:]

    func register(sessionId: UUID, connection: NWConnection) {
        lock.lock()
        targets[sessionId] = Target(connection: connection)
        lock.unlock()
    }

    func unregister(sessionId: UUID) {
        lock.lock()
        targets.removeValue(forKey: sessionId)
        lock.unlock()
    }

    func unregisterAll() {
        lock.lock()
        targets.removeAll()
        lock.unlock()
    }

    func broadcast(
        _ data: Data,
        onRequestKeyframe: @escaping @Sendable () -> Void,
        onCongestion: @escaping @Sendable (_ dropped: Bool, _ inFlight: Int, _ maxInFlight: Int) -> Void
    ) {
        sendQueue.async { [weak self] in
            self?.sendOrdered(data, onRequestKeyframe: onRequestKeyframe, onCongestion: onCongestion)
        }
    }

    private func sendOrdered(
        _ data: Data,
        onRequestKeyframe: @escaping @Sendable () -> Void,
        onCongestion: @escaping @Sendable (_ dropped: Bool, _ inFlight: Int, _ maxInFlight: Int) -> Void
    ) {
        let isH264 = BinaryFrameCodec.isH264Packet(data)
        let isKeyframe = BinaryFrameCodec.isKeyframePacket(data)
        let maxInFlight = isH264 ? 8 : 2
        let nowNs = DispatchTime.now().uptimeNanoseconds
        var shouldRequestKey = false
        var droppedAny = false
        var peakInFlight = 0
        var sends: [(UUID, NWConnection)] = []

        lock.lock()
        for (sessionId, target) in targets {
            peakInFlight = max(peakInFlight, target.inFlight)
            if isH264 {
                if target.needsKeyframe && !isKeyframe {
                    droppedAny = true
                    continue
                }
                if target.inFlight >= maxInFlight {
                    if !isKeyframe {
                        droppedAny = true
                        target.needsKeyframe = true
                        if nowNs - target.lastKeyframeRequestNs >= 500_000_000 {
                            target.lastKeyframeRequestNs = nowNs
                            shouldRequestKey = true
                        }
                        continue
                    }
                }
                if isKeyframe {
                    target.needsKeyframe = false
                }
            } else if target.inFlight >= maxInFlight {
                droppedAny = true
                continue
            }

            target.inFlight += 1
            peakInFlight = max(peakInFlight, target.inFlight)
            sends.append((sessionId, target.connection))
        }
        lock.unlock()

        let metadata = NWProtocolWebSocket.Metadata(opcode: .binary)
        let context = NWConnection.ContentContext(identifier: "binFrame", metadata: [metadata])
        for (sessionId, connection) in sends {
            connection.send(
                content: data,
                contentContext: context,
                isComplete: true,
                completion: .contentProcessed { [weak self] _ in
                    self?.decrementInFlight(sessionId: sessionId)
                }
            )
        }

        if isH264 {
            onCongestion(droppedAny, peakInFlight, maxInFlight)
        }

        if shouldRequestKey {
            onRequestKeyframe()
        }
    }

    private func decrementInFlight(sessionId: UUID) {
        lock.lock()
        if let target = targets[sessionId] {
            target.inFlight = max(0, target.inFlight - 1)
        }
        lock.unlock()
    }
}

/// Caps concurrent whole-file SHA-256 work so hashing stays off the server actor
/// without unbounded CPU/disk fan-out when several phones pull files at once.
private actor FileHashGate {
    private let limit: Int
    private var inFlight = 0
    private var waiters: [CheckedContinuation<Void, Never>] = []

    init(limit: Int) {
        self.limit = max(1, limit)
    }

    func withPermit<T: Sendable>(_ work: @Sendable () async throws -> T) async rethrows -> T {
        await acquire()
        do {
            let value = try await work()
            release()
            return value
        } catch {
            release()
            throw error
        }
    }

    private func acquire() async {
        while inFlight >= limit {
            await withCheckedContinuation { waiters.append($0) }
        }
        inFlight += 1
    }

    private func release() {
        inFlight -= 1
        if !waiters.isEmpty {
            waiters.removeFirst().resume()
        }
    }
}

/// Native Network.framework WebSocket server with Bonjour (_phonedeck._tcp) advertisement.
public actor WebSocketServer {
    public let port: UInt16
    public private(set) var usbOnly: Bool
    public private(set) var liveClipboardSync: Bool
    public private(set) var allowRemoteShell: Bool
    private let tlsIdentity: TLSIdentityBundle?
    private let authManager: AuthManager
    private let hardware: HostHardwareInfo
    private let actionExecutor: ActionExecutor
    private let screenStreamer = ScreenStreamer()
    private let videoBroadcaster = VideoFrameBroadcaster()
    private let fileBridge = FileTransferBridge()
    private let fileHashGate = FileHashGate(limit: 2)
    private weak var delegate: DeckServerDelegate?

    private let networkQueue = DispatchQueue(label: "com.phonedeck.ws", qos: .userInteractive)
    private var listener: NWListener?
    private var sessions: [UUID: ClientSession] = [:]
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()

    public init(
        port: UInt16 = 7742,
        usbOnly: Bool = false,
        liveClipboardSync: Bool = false,
        allowRemoteShell: Bool = false,
        tlsConfigDirectory: URL? = nil,
        authManager: AuthManager,
        hardware: HostHardwareInfo,
        actionExecutor: ActionExecutor
    ) {
        self.port = port
        self.usbOnly = usbOnly
        self.liveClipboardSync = liveClipboardSync
        self.allowRemoteShell = allowRemoteShell
        self.authManager = authManager
        self.hardware = hardware
        self.actionExecutor = actionExecutor
        self.tlsIdentity = try? TLSIdentityManager.loadOrCreate(
            configDirectory: tlsConfigDirectory,
            hostName: hardware.hostName
        )
    }

    public var tlsFingerprintHex: String {
        tlsIdentity?.fingerprintHex ?? ""
    }

    public var tlsShortFingerprint: String {
        tlsIdentity?.shortFingerprint ?? "NO-TLS"
    }

    public func setLiveClipboardSync(_ enabled: Bool) {
        liveClipboardSync = enabled
    }

    public func setAllowRemoteShell(_ enabled: Bool) {
        allowRemoteShell = enabled
    }

    public func setDelegate(_ delegate: DeckServerDelegate) {
        self.delegate = delegate
    }

    public func start() throws {
        listener?.cancel()
        listener = nil

        guard let tlsIdentity else {
            throw TLSIdentityError.missingIdentity
        }

        let wsOptions = NWProtocolWebSocket.Options()
        wsOptions.autoReplyPing = true
        wsOptions.maximumMessageSize = 4 * 1024 * 1024
        let tcpOptions = NWProtocolTCP.Options()
        tcpOptions.noDelay = true
        let params = NWParameters(tls: tlsIdentity.makeServerTLSOptions(), tcp: tcpOptions)
        params.allowLocalEndpointReuse = true
        params.defaultProtocolStack.applicationProtocols.insert(wsOptions, at: 0)

        guard let nwPort = NWEndpoint.Port(rawValue: port) else {
            throw NSError(domain: "PhoneDeck", code: 1, userInfo: [NSLocalizedDescriptionKey: "Invalid port"])
        }

        let listener: NWListener
        if usbOnly {
            params.requiredLocalEndpoint = .hostPort(host: .ipv4(.loopback), port: nwPort)
            listener = try NWListener(using: params)
        } else {
            listener = try NWListener(using: params, on: nwPort)
            listener.service = NWListener.Service(name: hardware.hostName, type: "_phonedeck._tcp")
        }

        listener.newConnectionHandler = { [weak self] connection in
            Task { await self?.acceptConnection(connection) }
        }
        listener.stateUpdateHandler = { state in
            if case .failed(let error) = state {
                fputs("[PhoneDeck] Listener failed: \(error)\n", stderr)
            }
        }
        listener.start(queue: networkQueue)
        self.listener = listener
    }

    public func setUsbOnly(_ enabled: Bool) async throws {
        guard usbOnly != enabled else { return }
        usbOnly = enabled
        try start()
    }

    public func disconnectDevice(deviceId: String) async {
        let matchingIds = sessions.values.filter { $0.deviceId == deviceId }.map(\.id)
        for sessionId in matchingIds {
            await removeSession(id: sessionId)
        }
    }

    public func stop() async {
        videoBroadcaster.unregisterAll()
        await screenStreamer.stop()
        listener?.cancel()
        listener = nil
        for session in sessions.values {
            session.connection.cancel()
        }
        sessions.removeAll()
    }

    public func broadcastFocusChanged(_ payload: FocusChangedPayload) {
        broadcast(WireEnvelope(type: .focusChanged, payload: payload))
    }

    public func broadcastTelemetry(_ payload: TelemetryPayload) {
        broadcast(WireEnvelope(type: .telemetry, payload: payload))
    }

    public func broadcastStateSnapshot(_ payload: StateSnapshotPayload) {
        broadcast(WireEnvelope(type: .stateSnapshot, payload: payload))
    }

    public func broadcastSystemControlState(_ payload: SystemControlStatePayload) {
        broadcast(WireEnvelope(type: .systemControlState, payload: payload))
    }

    public func authenticatedClientCount() -> Int {
        sessions.values.filter(\.authenticated).count
    }

    public func fileTransferDownloadsURL() -> URL {
        fileBridge.downloadsDirectory
    }

    public func recentFileTransfers() async -> [MacTransferRecord] {
        await fileBridge.recentTransfers()
    }

    /// Streams a local Mac file to all currently connected authenticated phones.
    public func sendFileToConnectedClients(url: URL) async -> (ok: Bool, message: String) {
        let targets = sessions.values.filter(\.authenticated).map(\.id)
        guard !targets.isEmpty else {
            return (false, "No connected phone")
        }
        for sessionId in targets {
            Task { [weak self] in
                await self?.streamFile(at: url, toSessionId: sessionId)
            }
        }
        return (true, "Sending \(url.lastPathComponent)")
    }

    private func acceptConnection(_ connection: NWConnection) {
        let session = ClientSession(connection: connection)
        sessions[session.id] = session

        connection.stateUpdateHandler = { [weak self] state in
            switch state {
            case .ready:
                Task { await self?.sendAuthChallengeIfNeeded(for: session.id) }
            case .failed, .cancelled:
                Task { await self?.removeSession(id: session.id) }
            default:
                break
            }
        }
        connection.start(queue: networkQueue)
        scheduleReceive(for: session)
    }

    private func sendAuthChallengeIfNeeded(for sessionId: UUID) {
        guard let session = sessions[sessionId],
              !session.challengeSent,
              let nonce = session.serverNonce else {
            return
        }
        session.challengeSent = true
        send(
            WireEnvelope(
                type: .authChallenge,
                payload: AuthChallengePayload(
                    serverNonce: nonce,
                    certFingerprint: tlsFingerprintHex
                )
            ),
            to: session
        )
    }

    private func scheduleReceive(for session: ClientSession) {
        session.connection.receiveMessage { [weak self] content, context, _, error in
            guard let self else { return }
            if error != nil {
                Task { await self.removeSession(id: session.id) }
                return
            }
            if let data = content, !data.isEmpty, self.isWebSocketDataFrame(context) {
                let isBinary = self.isBinaryWebSocketFrame(context) || BinaryFileChunkCodec.isFileChunkPacket(data)
                if isBinary {
                    Task { await self.handleIncomingBinaryFrame(data, from: session) }
                } else {
                    Task { await self.handleIncomingFrame(data, from: session) }
                }
            }
            Task { await self.continueReceiving(for: session.id) }
        }
    }

    private func continueReceiving(for sessionId: UUID) {
        guard let session = sessions[sessionId] else { return }
        scheduleReceive(for: session)
    }

    private nonisolated func isWebSocketDataFrame(_ context: NWConnection.ContentContext?) -> Bool {
        guard let meta = context?.protocolMetadata(definition: NWProtocolWebSocket.definition) as? NWProtocolWebSocket.Metadata else {
            return true
        }
        return meta.opcode == .text || meta.opcode == .binary
    }

    private nonisolated func isBinaryWebSocketFrame(_ context: NWConnection.ContentContext?) -> Bool {
        guard let meta = context?.protocolMetadata(definition: NWProtocolWebSocket.definition) as? NWProtocolWebSocket.Metadata else {
            return false
        }
        return meta.opcode == .binary
    }

    private func handleIncomingBinaryFrame(_ data: Data, from session: ClientSession) async {
        guard session.authenticated,
              let chunk = BinaryFileChunkCodec.decode(data) else {
            return
        }
        let outcome = await fileBridge.appendIncomingChunk(chunk)
        switch outcome {
        case .ack(let ack):
            send(WireEnvelope(type: .fileChunkAck, payload: ack), to: session)
        case .completed(let done, _):
            send(WireEnvelope(type: .fileComplete, payload: done), to: session)
            let records = await fileBridge.recentTransfers()
            await delegate?.fileTransferDidUpdate(records)
        case .failed(let fail):
            send(WireEnvelope(type: .fileComplete, payload: fail), to: session)
        case .none:
            break
        }
    }

    private func handleIncomingFrame(_ data: Data, from session: ClientSession) async {
        guard let header = try? decoder.decode(WireHeader.self, from: data),
              header.v == phoneDeckProtocolVersion else {
            send(WireEnvelope(type: .authError, payload: AuthErrorPayload(reason: "bad_frame", message: "Unsupported frame")), to: session)
            return
        }

        if header.type == .ping {
            await handlePing(data, from: session)
            return
        }

        if header.type == .authRequest {
            await handleAuthRequest(data, from: session)
            return
        }

        guard session.authenticated else {
            send(WireEnvelope(type: .authError, payload: AuthErrorPayload(reason: "unauthenticated", message: "Authenticate first")), to: session)
            return
        }

        await dispatchAuthenticated(type: header.type, data: data, from: session)
    }

    private func dispatchAuthenticated(type: MessageType, data: Data, from session: ClientSession) async {
        if await dispatchDeckAndPorts(type: type, data: data, from: session) { return }
        if await dispatchBrowserAndApps(type: type, data: data, from: session) { return }
        if await dispatchFileTransfer(type: type, data: data, from: session) { return }
        await dispatchScreenAndInput(type: type, data: data, from: session)
    }

    private func dispatchFileTransfer(type: MessageType, data: Data, from session: ClientSession) async -> Bool {
        switch type {
        case .fileOffer:
            await handleFileOffer(data, from: session)
        case .fileChunkAck:
            await handleFileChunkAck(data)
        case .fileComplete:
            await handleFileComplete(data)
        case .fileCancel:
            await handleFileCancel(data)
        case .queryMacFiles:
            await handleQueryMacFiles(data, from: session)
        case .requestMacFile:
            await handleRequestMacFile(data, from: session)
        default:
            return false
        }
        return true
    }

    private func dispatchDeckAndPorts(type: MessageType, data: Data, from session: ClientSession) async -> Bool {
        switch type {
        case .actionInvoke:
            await handleActionInvoke(data, from: session)
        case .queryPorts:
            await handleQueryPorts(data, from: session)
        case .killPort:
            await handleKillPort(data, from: session)
        default:
            return false
        }
        return true
    }

    private func dispatchBrowserAndApps(type: MessageType, data: Data, from session: ClientSession) async -> Bool {
        switch type {
        case .queryBrowserTabs:
            await handleQueryBrowserTabs(data, from: session)
        case .browserTabOp:
            await handleBrowserTabOp(data, from: session)
        case .queryApps:
            await handleQueryApps(data, from: session)
        case .launchApp:
            await handleLaunchApp(data, from: session)
        case .systemControl:
            await handleSystemControl(data, from: session)
        case .runShell:
            await handleRunShell(data, from: session)
        default:
            return false
        }
        return true
    }

    private func dispatchScreenAndInput(type: MessageType, data: Data, from session: ClientSession) async {
        switch type {
        case .screenStreamStart:
            await handleScreenStreamStart(data, from: session)
        case .screenStreamStop:
            await handleScreenStreamStop(from: session)
        case .queryWindows:
            await handleQueryWindows(data, from: session)
        case .remoteInput:
            await handleRemoteInput(data, from: session)
        default:
            break
        }
    }

    private func handlePing(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<PingPongPayload>.self, from: data) else { return }
        send(WireEnvelope(type: .pong, payload: PingPongPayload(tsMs: env.payload.tsMs)), to: session)
    }

    private func handleAuthRequest(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<AuthRequestPayload>.self, from: data) else {
            send(WireEnvelope(type: .authError, payload: AuthErrorPayload(reason: "invalid_payload", message: "Malformed auth_request")), to: session)
            return
        }
        guard let activeNonce = session.serverNonce else {
            send(WireEnvelope(type: .authError, payload: AuthErrorPayload(reason: "challenge_expired", message: "Challenge already used; reconnect")), to: session)
            return
        }
        // Single-use nonce: rotate immediately if auth fails so replaying an auth_request never succeeds.
        session.serverNonce = nil
        switch await authManager.authenticate(env.payload, serverNonce: activeNonce) {
        case .authorized(let token, let serverProof, let expiresAtMs, let pinRotated):
            session.authenticated = true
            session.deviceId = env.payload.deviceId
            session.deviceName = env.payload.deviceName
            let okPayload = AuthOkPayload(
                token: token,
                hostName: hardware.hostName,
                chipName: hardware.chipName,
                pCoreCount: hardware.pCoreCount,
                eCoreCount: hardware.eCoreCount,
                totalRamBytes: hardware.totalRamBytes,
                lanHost: usbOnly ? nil : HostHardwareInfo.detectLocalIPv4(),
                serverProof: serverProof,
                certFingerprint: tlsFingerprintHex,
                expiresAtMs: expiresAtMs
            )
            send(WireEnvelope(type: .authOk, payload: okPayload), to: session)
            if let snapshot = await delegate?.currentSnapshot() {
                send(WireEnvelope(type: .stateSnapshot, payload: snapshot), to: session)
            }
            _ = await MacMediaBridge.shared.refresh(forceSources: true)
            let includeClip = liveClipboardSync
            let sysState = await MainActor.run { MacSystemControlBridge.currentState(includeClipboard: includeClip) }
            send(WireEnvelope(type: .systemControlState, payload: sysState), to: session)
            let sessionId = session.id
            let hostName = hardware.hostName
            Task { [weak self] in
                await self?.sendHostThumbnail(toSessionId: sessionId, hostName: hostName)
            }
            await notifyClientsChanged()
            if pinRotated {
                await delegate?.authStateDidChange()
            }

        case .rejected(let reason, let message):
            let nextNonce = AuthManager.generateNonce()
            session.serverNonce = nextNonce
            send(WireEnvelope(type: .authError, payload: AuthErrorPayload(reason: reason, message: message)), to: session)
            send(WireEnvelope(type: .authChallenge, payload: AuthChallengePayload(serverNonce: nextNonce, certFingerprint: tlsFingerprintHex)), to: session)
        }
    }

    private func sendHostThumbnail(toSessionId sessionId: UUID, hostName: String) async {
        guard let thumb = await screenStreamer.captureHostThumbnail(hostName: hostName),
              let session = sessions[sessionId],
              session.authenticated else {
            return
        }
        send(WireEnvelope(type: .hostThumbnail, payload: thumb), to: session)
    }

    private func handleActionInvoke(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<ActionInvokePayload>.self, from: data) else { return }
        let frontBundle = await delegate?.currentFrontBundleId() ?? ""
        let result = await actionExecutor.execute(env.payload, frontBundleId: frontBundle)
        send(WireEnvelope(type: .actionResult, payload: result), to: session)
    }

    private func handleQueryPorts(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<QueryPortsPayload>.self, from: data) else { return }
        let list = await actionExecutor.queryPorts(requestId: env.payload.requestId)
        send(WireEnvelope(type: .portList, payload: list), to: session)
    }

    private func handleKillPort(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<KillPortPayload>.self, from: data) else { return }
        let result = await actionExecutor.killPort(env.payload)
        send(WireEnvelope(type: .actionResult, payload: result), to: session)
        let updated = await actionExecutor.queryPorts(requestId: env.payload.requestId)
        send(WireEnvelope(type: .portList, payload: updated), to: session)
    }

    private func handleQueryBrowserTabs(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<QueryBrowserTabsPayload>.self, from: data) else { return }
        let sessionId = session.id
        let requestId = env.payload.requestId
        let browser = env.payload.browser
        let frontBundle = await delegate?.currentFrontBundleId() ?? ""
        Task { [weak self] in
            let (resolvedBrowser, tabs) = await BrowserBridge.listTabs(browser: browser, frontBundleId: frontBundle)
            await self?.sendToSession(
                sessionId,
                envelope: WireEnvelope(type: .browserTabs, payload: BrowserTabsPayload(requestId: requestId, browser: resolvedBrowser, tabs: tabs))
            )
        }
    }

    private func handleBrowserTabOp(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<BrowserTabOpPayload>.self, from: data) else { return }
        let frontBundle = await delegate?.currentFrontBundleId() ?? ""
        let res = await BrowserBridge.performTabOpAndList(env.payload, frontBundleId: frontBundle)
        send(WireEnvelope(type: .browserTabs, payload: BrowserTabsPayload(requestId: env.payload.requestId, browser: res.browser, tabs: res.tabs)), to: session)
        send(
            WireEnvelope(
                type: .actionResult,
                payload: ActionResultPayload(
                    requestId: env.payload.requestId,
                    actionId: "browser.tab.\(env.payload.op)",
                    ok: res.ok,
                    message: res.message,
                    durationMs: 0
                )
            ),
            to: session
        )
    }

    private func handleScreenStreamStart(_ data: Data, from session: ClientSession) async {
        let config = (try? decoder.decode(WireEnvelope<ScreenStreamStartPayload>.self, from: data))?.payload
            ?? ScreenStreamStartPayload()
        session.wantsScreenStream = true
        videoBroadcaster.register(sessionId: session.id, connection: session.connection)
        let broadcaster = videoBroadcaster
        let streamer = screenStreamer
        let status = await screenStreamer.start(config: config) { framePacket in
            broadcaster.broadcast(
                framePacket,
                onRequestKeyframe: {
                    Task { await streamer.requestKeyframe() }
                },
                onCongestion: { dropped, inFlight, maxInFlight in
                    Task { await streamer.reportCongestion(dropped: dropped, inFlight: inFlight, maxInFlight: maxInFlight) }
                }
            )
        }
        send(WireEnvelope(type: .screenStreamStatus, payload: status), to: session)
    }

    private func handleScreenStreamStop(from session: ClientSession) async {
        session.wantsScreenStream = false
        videoBroadcaster.unregister(sessionId: session.id)
        let anyStreaming = sessions.values.contains { $0.authenticated && $0.wantsScreenStream }
        if !anyStreaming {
            await screenStreamer.stop()
        }
        send(WireEnvelope(type: .screenStreamStatus, payload: ScreenStreamStatusPayload(streaming: false, width: 0, height: 0, fps: 0)), to: session)
    }

    private func handleQueryWindows(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<QueryWindowsPayload>.self, from: data) else { return }
        let sessionId = session.id
        let requestId = env.payload.requestId
        let streamer = screenStreamer
        Task { [weak self] in
            let windows = await streamer.listShareableWindows()
            await self?.sendToSession(
                sessionId,
                envelope: WireEnvelope(type: .windowList, payload: WindowListPayload(requestId: requestId, windows: windows))
            )
        }
    }

    private func handleRemoteInput(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<RemoteInputPayload>.self, from: data) else { return }
        let ok = await RemoteInputInjector.inject(env.payload)
        if !ok {
            if !PermissionChecker.isAccessibilityTrusted() {
                let nowNs = DispatchTime.now().uptimeNanoseconds
                if nowNs - session.lastAccessibilityNoticeNs >= 3_000_000_000 {
                    session.lastAccessibilityNoticeNs = nowNs
                    send(
                        WireEnvelope(
                            type: .actionResult,
                            payload: ActionResultPayload(
                                requestId: UUID().uuidString,
                                actionId: "permission.accessibility",
                                ok: false,
                                message: "Grant Accessibility permission on Mac for remote clicks & typing",
                                durationMs: 0
                            )
                        ),
                        to: session
                    )
                    if let snapshot = await delegate?.currentSnapshot() {
                        send(WireEnvelope(type: .stateSnapshot, payload: snapshot), to: session)
                    }
                }
            }
            return
        }
        guard env.payload.kind == "click" || env.payload.kind == "double_click" else { return }
        let sessionId = session.id
        let payload = env.payload
        Task { [weak self] in
            guard let focus = await RemoteInputInjector.inspectTextInputAfterClick(payload) else { return }
            await self?.sendTextInputFocus(focus, toSessionId: sessionId)
        }
    }

    private func sendTextInputFocus(_ payload: TextInputFocusPayload, toSessionId sessionId: UUID) {
        guard let session = sessions[sessionId], session.authenticated else { return }
        send(WireEnvelope(type: .textInputFocus, payload: payload), to: session)
    }

    private func handleQueryApps(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<QueryAppsPayload>.self, from: data) else { return }
        let sessionId = session.id
        let requestId = env.payload.requestId
        Task { [weak self] in
            let apps = await AppLauncherBridge.listApps()
            await self?.sendToSession(
                sessionId,
                envelope: WireEnvelope(type: .appList, payload: AppListPayload(requestId: requestId, apps: apps))
            )
        }
    }

    private func handleLaunchApp(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<LaunchAppPayload>.self, from: data) else { return }
        let sessionId = session.id
        let requestId = env.payload.requestId
        let res = await AppLauncherBridge.launch(env.payload)
        send(
            WireEnvelope(
                type: .actionResult,
                payload: ActionResultPayload(
                    requestId: requestId,
                    actionId: "mac.launch_app",
                    ok: res.ok,
                    message: res.message,
                    durationMs: 0
                )
            ),
            to: session
        )
        Task { [weak self] in
            let apps = await AppLauncherBridge.listApps()
            await self?.sendToSession(
                sessionId,
                envelope: WireEnvelope(type: .appList, payload: AppListPayload(requestId: requestId, apps: apps))
            )
        }
    }

    private func handleSystemControl(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<SystemControlPayload>.self, from: data) else { return }
        let sessionId = session.id
        let req = env.payload
        let includeClip = liveClipboardSync
        Task { [weak self] in
            let res = await MacSystemControlBridge.execute(req, includeClipboard: includeClip)
            await self?.broadcastSystemControlState(res.state)
            if req.op != "set_volume" && req.op != "set_brightness" && req.op != "query" {
                await self?.sendToSession(
                    sessionId,
                    envelope: WireEnvelope(
                        type: .actionResult,
                        payload: ActionResultPayload(
                            requestId: UUID().uuidString,
                            actionId: "sys.\(req.op)",
                            ok: res.ok,
                            message: res.message,
                            durationMs: 0
                        )
                    )
                )
            }
        }
    }

    private func handleRunShell(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<RunShellPayload>.self, from: data) else { return }
        let sessionId = session.id
        let req = env.payload
        guard allowRemoteShell else {
            send(
                WireEnvelope(
                    type: .shellOutput,
                    payload: ShellOutputPayload(
                        requestId: req.requestId,
                        command: req.command,
                        exitCode: 126,
                        output: "Remote shell is disabled. Enable 'Allow remote shell' in the Mac Menu Bar.",
                        durationMs: 0
                    )
                ),
                to: session
            )
            return
        }
        let deviceName = session.deviceName.isEmpty ? "Paired phone" : session.deviceName
        Task { [weak self] in
            let approved = await MainActor.run { () -> Bool in
                NSApp.activate(ignoringOtherApps: true)
                let alert = NSAlert()
                alert.alertStyle = .warning
                alert.messageText = "Allow shell command from \(deviceName)?"
                alert.informativeText = req.command
                alert.addButton(withTitle: "Run")
                alert.addButton(withTitle: "Deny")
                return alert.runModal() == .alertFirstButtonReturn
            }
            guard approved else {
                await self?.sendToSession(
                    sessionId,
                    envelope: WireEnvelope(
                        type: .shellOutput,
                        payload: ShellOutputPayload(
                            requestId: req.requestId,
                            command: req.command,
                            exitCode: 126,
                            output: "Command denied on Mac.",
                            durationMs: 0
                        )
                    )
                )
                return
            }
            let output = await DevToolsBridge.runInteractiveShell(
                requestId: req.requestId,
                command: req.command,
                openInTerminal: req.openInTerminal
            )
            await self?.sendToSession(
                sessionId,
                envelope: WireEnvelope(type: .shellOutput, payload: output)
            )
        }
    }

    private func handleFileOffer(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<FileOfferPayload>.self, from: data) else { return }
        let offer = env.payload
        let started = await fileBridge.beginIncomingTransfer(offer)
        if !started.ok {
            send(
                WireEnvelope(
                    type: .fileComplete,
                    payload: FileCompletePayload(
                        transferId: offer.transferId,
                        ok: false,
                        error: started.error ?? "Could not start receive"
                    )
                ),
                to: session
            )
            return
        }
        if offer.sizeBytes == 0, let uuid = UUID(uuidString: offer.transferId) {
            let emptyChunk = BinaryFileChunkCodec.DecodedChunk(transferId: uuid, seq: 0, isFinal: true, payload: Data())
            if case .completed(let done, _) = await fileBridge.appendIncomingChunk(emptyChunk) {
                send(WireEnvelope(type: .fileComplete, payload: done), to: session)
                let records = await fileBridge.recentTransfers()
                await delegate?.fileTransferDidUpdate(records)
            }
            return
        }
        send(
            WireEnvelope(
                type: .fileChunkAck,
                payload: FileChunkAckPayload(transferId: offer.transferId, receivedBytes: 0, nextSeq: 0)
            ),
            to: session
        )
    }

    private func handleFileChunkAck(_ data: Data) async {
        guard let env = try? decoder.decode(WireEnvelope<FileChunkAckPayload>.self, from: data) else { return }
        await fileBridge.noteAck(env.payload)
    }

    private func handleFileComplete(_ data: Data) async {
        guard let env = try? decoder.decode(WireEnvelope<FileCompletePayload>.self, from: data) else { return }
        await fileBridge.clearTransferFlags(env.payload.transferId)
        let records = await fileBridge.recentTransfers()
        await delegate?.fileTransferDidUpdate(records)
    }

    private func handleFileCancel(_ data: Data) async {
        guard let env = try? decoder.decode(WireEnvelope<FileCancelPayload>.self, from: data) else { return }
        await fileBridge.noteCancel(env.payload.transferId)
    }

    private func handleQueryMacFiles(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<QueryMacFilesPayload>.self, from: data) else { return }
        let sessionId = session.id
        let req = env.payload
        Task { [weak self] in
            guard let self else { return }
            let listing = await self.fileBridge.listMacDirectory(folder: req.folder, path: req.path)
            await self.sendToSession(
                sessionId,
                envelope: WireEnvelope(
                    type: .macFilesList,
                    payload: MacFilesListPayload(
                        requestId: req.requestId,
                        folder: listing.folderKey,
                        currentPath: listing.currentPath,
                        displayPath: listing.displayPath,
                        parentPath: listing.parentPath,
                        files: listing.items
                    )
                )
            )
        }
    }

    private func handleRequestMacFile(_ data: Data, from session: ClientSession) async {
        guard let env = try? decoder.decode(WireEnvelope<RequestMacFilePayload>.self, from: data) else { return }
        let sessionId = session.id
        guard let authorizedURL = FileTransferBridge.isAuthorizedPullPath(env.payload.path) else {
            send(
                WireEnvelope(
                    type: .actionResult,
                    payload: ActionResultPayload(
                        requestId: UUID().uuidString,
                        actionId: "file.pull",
                        ok: false,
                        message: "File not accessible inside Home directory",
                        durationMs: 0
                    )
                ),
                to: session
            )
            return
        }
        Task { [weak self] in
            await self?.streamFile(at: authorizedURL, toSessionId: sessionId)
        }
    }

    private func streamFile(at url: URL, toSessionId sessionId: UUID) async {
        guard sessions[sessionId]?.authenticated == true else { return }

        let transferUUID = UUID()
        let transferId = transferUUID.uuidString
        let fileName = url.lastPathComponent
        let attrs = try? FileManager.default.attributesOfItem(atPath: url.path)
        let sizeBytes = (attrs?[.size] as? NSNumber)?.int64Value ?? 0
        let mimeType = FileTransferBridge.mimeType(for: url)

        let sha256: String
        do {
            sha256 = try await hashFileOffActor(url)
        } catch {
            return
        }

        guard sessions[sessionId]?.authenticated == true else { return }

        await fileBridge.beginOutgoingTransfer(transferId)

        let offer = FileOfferPayload(
            transferId: transferId,
            fileName: fileName,
            sizeBytes: sizeBytes,
            mimeType: mimeType,
            sha256: sha256,
            direction: "mac_to_phone"
        )
        sendToSession(sessionId, envelope: WireEnvelope(type: .fileOffer, payload: offer))

        guard let handle = try? FileHandle(forReadingFrom: url) else {
            await fileBridge.clearTransferFlags(transferId)
            return
        }
        defer {
            try? handle.close()
        }

        var seq: UInt32 = 0
        var sentBytes: Int64 = 0
        var chunksSinceWindow = 0

        if sizeBytes == 0 {
            let packet = BinaryFileChunkCodec.encode(transferId: transferUUID, seq: 0, isFinal: true, payload: Data())
            _ = await sendBinaryToSession(sessionId, data: packet)
            await fileBridge.recordOutgoingCompletion(transferId: transferId, fileName: fileName, sizeBytes: 0, ok: true)
            await fileBridge.clearTransferFlags(transferId)
            let records = await fileBridge.recentTransfers()
            await delegate?.fileTransferDidUpdate(records)
            return
        }

        while true {
            if await fileBridge.isCancelled(transferId) {
                await fileBridge.clearTransferFlags(transferId)
                return
            }
            guard let chunk = try? handle.read(upToCount: BinaryFileChunkCodec.defaultChunkSize),
                  !chunk.isEmpty else {
                break
            }
            sentBytes += Int64(chunk.count)
            let isFinal = sentBytes >= sizeBytes
            let packet = BinaryFileChunkCodec.encode(
                transferId: transferUUID,
                seq: seq,
                isFinal: isFinal,
                payload: chunk
            )
            let ok = await sendBinaryToSession(sessionId, data: packet)
            if !ok {
                await fileBridge.clearTransferFlags(transferId)
                return
            }
            seq += 1
            chunksSinceWindow += 1
            if !isFinal && chunksSinceWindow >= 8 {
                chunksSinceWindow = 0
                await fileBridge.waitForAck(
                    transferId: transferId,
                    minNextSeq: seq,
                    minReceivedBytes: sentBytes,
                    timeoutMs: 2500
                )
            }
            if isFinal { break }
        }

        await fileBridge.recordOutgoingCompletion(transferId: transferId, fileName: fileName, sizeBytes: sizeBytes, ok: true)
        await fileBridge.clearTransferFlags(transferId)
        let records = await fileBridge.recentTransfers()
        await delegate?.fileTransferDidUpdate(records)
    }

    private func hashFileOffActor(_ url: URL) async throws -> String {
        try await fileHashGate.withPermit {
            try await Task.detached(priority: .utility) {
                try FileTransferBridge.computeSha256(of: url)
            }.value
        }
    }

    private func sendBinaryToSession(_ sessionId: UUID, data: Data) async -> Bool {
        guard let session = sessions[sessionId], session.authenticated else { return false }
        let metadata = NWProtocolWebSocket.Metadata(opcode: .binary)
        let context = NWConnection.ContentContext(identifier: "fileChunk", metadata: [metadata])
        return await withCheckedContinuation { cont in
            session.connection.send(content: data, contentContext: context, isComplete: true, completion: .contentProcessed { error in
                cont.resume(returning: error == nil)
            })
        }
    }

    private func sendToSession<T: Codable & Sendable>(_ sessionId: UUID, envelope: WireEnvelope<T>) {
        guard let session = sessions[sessionId], session.authenticated else { return }
        send(envelope, to: session)
    }

    private func removeSession(id: UUID) async {
        videoBroadcaster.unregister(sessionId: id)
        guard let removed = sessions.removeValue(forKey: id) else { return }
        removed.connection.cancel()
        let anyStreaming = sessions.values.contains { $0.authenticated && $0.wantsScreenStream }
        if !anyStreaming {
            await screenStreamer.stop()
        }
        if removed.authenticated {
            await notifyClientsChanged()
        }
    }

    private func notifyClientsChanged() async {
        let list = sessions.values.filter(\.authenticated).map {
            ConnectedClientInfo(
                id: $0.id,
                deviceId: $0.deviceId,
                deviceName: $0.deviceName,
                endpointDescription: $0.endpointDescription
            )
        }
        await delegate?.clientListDidChange(list)
    }

    private func broadcast<T: Codable & Sendable>(_ envelope: WireEnvelope<T>) {
        guard let data = try? encoder.encode(envelope) else { return }
        for session in sessions.values where session.authenticated {
            sendRawText(data, to: session)
        }
    }

    private func send<T: Codable & Sendable>(_ envelope: WireEnvelope<T>, to session: ClientSession) {
        guard let data = try? encoder.encode(envelope) else { return }
        sendRawText(data, to: session)
    }

    private func sendRawText(_ data: Data, to session: ClientSession) {
        let metadata = NWProtocolWebSocket.Metadata(opcode: .text)
        let context = NWConnection.ContentContext(identifier: "textFrame", metadata: [metadata])
        session.connection.send(content: data, contentContext: context, isComplete: true, completion: .idempotent)
    }
}
