import AppKit
import Darwin
import Foundation
import Observation
import PhoneDeckCore

/// Coordinates the WebSocket server, FocusObserver, TelemetrySampler, and MenuBar UI state.
@Observable
@MainActor
public final class DaemonCoordinator: DeckServerDelegate {
    public private(set) var pin: String = "000000"
    public private(set) var localIP: String = "127.0.0.1"
    public private(set) var port: UInt16
    public private(set) var activeAppName: String = "Finder"
    public private(set) var activeBundleId: String = ""
    public private(set) var activeProfileName: String = "Mac Deck"
    public private(set) var connectedClients: [ConnectedClientInfo] = []
    public private(set) var permissions: PermissionStatus = PermissionChecker.currentStatus()
    public private(set) var lastTelemetry: TelemetryPayload?
    public private(set) var serverError: String?

    public let hardware: HostHardwareInfo
    private let authManager: AuthManager
    private let profileStore: ProfileStore
    private let telemetrySampler: TelemetrySampler
    private let actionExecutor: ActionExecutor
    private let server: WebSocketServer
    private var focusObserver: FocusObserver?
    private var telemetryTask: Task<Void, Never>?
    private let telemetryHz: Double
    private var macAwake: Bool = true

    public init(port: UInt16 = 7742, telemetryHz: Double = 4.0, fixedPin: String? = nil) {
        let hw = HostHardwareInfo.current()
        let auth = AuthManager(fixedPin: fixedPin)
        let profiles = ProfileStore()
        let sampler = TelemetrySampler(hardware: hw)
        let executor = ActionExecutor(profileStore: profiles)
        let ws = WebSocketServer(port: port, authManager: auth, hardware: hw, actionExecutor: executor)

        self.port = port
        self.telemetryHz = max(1.0, min(20.0, telemetryHz))
        self.hardware = hw
        self.authManager = auth
        self.profileStore = profiles
        self.telemetrySampler = sampler
        self.actionExecutor = executor
        self.server = ws
        self.localIP = Self.detectLocalIPv4() ?? "127.0.0.1"
    }

    public func start() {
        Task { [weak self] in
            guard let self else { return }
            self.pin = await authManager.currentPin
            await server.setDelegate(self)
            do {
                try await server.start()
                self.serverError = nil
            } catch {
                self.serverError = error.localizedDescription
            }

            let observer = FocusObserver { [weak self] snapshot in
                Task { @MainActor [weak self] in
                    await self?.handleFocusSnapshot(snapshot)
                }
            }
            self.focusObserver = observer
            observer.start()
            await handleFocusSnapshot(observer.currentSnapshot)

            await profileStore.startWatching { [weak self] in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    let snapshot = await self.currentSnapshot()
                    self.activeProfileName = snapshot.profile.name
                    await self.server.broadcastStateSnapshot(snapshot)
                }
            }

            startTelemetryLoop()
        }
    }

    public func rotatePin() {
        Task {
            self.pin = await authManager.rotatePin()
        }
    }

    public func refreshPermissions() {
        permissions = PermissionChecker.currentStatus()
    }

    public func requestAccessibilityPrompt() {
        _ = PermissionChecker.promptAccessibilityIfNeeded()
        refreshPermissions()
    }

    public func requestScreenRecordingPrompt() {
        CGRequestScreenCaptureAccess()
        if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture") {
            NSWorkspace.shared.open(url)
        }
        refreshPermissions()
    }

    public func restartDaemon() {
        // Exit cleanly; LaunchAgent KeepAlive=true restarts the process immediately with fresh TCC state.
        NSApplication.shared.terminate(nil)
    }

    public func openProfilesConfig() {
        Task {
            let url = profileStore.configURL
            NSWorkspace.shared.open(url)
        }
    }

    public var pairingURI: String {
        "phonedeck://\(localIP):\(port)?pin=\(pin)"
    }

    // MARK: - DeckServerDelegate

    public func currentSnapshot() async -> StateSnapshotPayload {
        let profile = await profileStore.matchProfile(forBundleId: activeBundleId)
        let allProfiles = await profileStore.allWireProfiles()
        return StateSnapshotPayload(
            activeBundleId: activeBundleId,
            activeAppName: activeAppName,
            macAwake: macAwake,
            profile: profile,
            permissions: PermissionChecker.currentStatus(),
            availableProfiles: allProfiles
        )
    }

    public func currentFrontBundleId() async -> String {
        activeBundleId
    }

    public func clientListDidChange(_ clients: [ConnectedClientInfo]) async {
        self.connectedClients = clients
    }

    // MARK: - Private

    private func handleFocusSnapshot(_ snapshot: FocusSnapshot) async {
        activeBundleId = snapshot.bundleId
        activeAppName = snapshot.appName
        macAwake = snapshot.macAwake
        let profile = await profileStore.matchProfile(forBundleId: snapshot.bundleId)
        activeProfileName = profile.name
        let payload = FocusChangedPayload(
            bundleId: snapshot.bundleId,
            appName: snapshot.appName,
            macAwake: snapshot.macAwake,
            profile: profile
        )
        await server.broadcastFocusChanged(payload)
    }

    private func startTelemetryLoop() {
        telemetryTask?.cancel()
        let intervalMs = Int((1000.0 / telemetryHz).rounded())
        telemetryTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { break }
                let sample = await self.telemetrySampler.sample()
                self.lastTelemetry = sample
                if await self.server.authenticatedClientCount() > 0 {
                    await self.server.broadcastTelemetry(sample)
                }
                try? await Task.sleep(for: .milliseconds(intervalMs))
            }
        }
    }

    private static func detectLocalIPv4() -> String? {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }

        var fallback: String?
        var ptr: UnsafeMutablePointer<ifaddrs>? = first
        while let current = ptr {
            defer { ptr = current.pointee.ifa_next }
            guard let addr = current.pointee.ifa_addr, addr.pointee.sa_family == UInt8(AF_INET) else { continue }
            let name = String(cString: current.pointee.ifa_name)
            var hostname = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            let ok = getnameinfo(addr, socklen_t(addr.pointee.sa_len), &hostname, socklen_t(hostname.count), nil, 0, NI_NUMERICHOST)
            guard ok == 0 else { continue }
            let ip = String(decoding: hostname.prefix { $0 != 0 }.map { UInt8(bitPattern: $0) }, as: UTF8.self)
            guard !ip.hasPrefix("127."), !ip.hasPrefix("169.254.") else { continue }
            if name == "en0" { return ip }
            if fallback == nil { fallback = ip }
        }
        return fallback
    }
}
