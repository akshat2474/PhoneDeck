import AppKit
import Darwin
import Foundation
import Observation
import PhoneDeckCore
import ScreenCaptureKit

/// Coordinates the WebSocket server, FocusObserver, TelemetrySampler, and MenuBar UI state.
@Observable
@MainActor
public final class DaemonCoordinator: DeckServerDelegate {
    public private(set) var pin: String = "000000"
    public private(set) var localIP: String = "127.0.0.1"
    public private(set) var port: UInt16
    public private(set) var usbOnly: Bool
    public private(set) var liveClipboardSync: Bool
    public private(set) var allowRemoteShell: Bool
    public private(set) var tlsFingerprintHex: String = ""
    public private(set) var tlsShortFingerprint: String = "TLS"
    public private(set) var activeAppName: String = "Finder"
    public private(set) var activeBundleId: String = ""
    public private(set) var activeProfileName: String = "Mac Deck"
    public private(set) var connectedClients: [ConnectedClientInfo] = []
    public private(set) var pairedDevices: [PairedDeviceInfo] = []
    public private(set) var permissions: PermissionStatus = PermissionChecker.currentStatus()
    public private(set) var lastTelemetry: TelemetryPayload?
    public private(set) var recentTransfers: [MacTransferRecord] = []
    public private(set) var transferNotice: String?
    private var lastSystemControlState: SystemControlStatePayload?
    public private(set) var serverError: String?
    public private(set) var updateState: UpdateState = .idle
    public private(set) var autoInstallUpdates: Bool = UserDefaults.standard.object(forKey: "phonedeck.autoInstallUpdates") as? Bool ?? true
    public let signingInfo: CodeSignatureInfo = CodeSignatureInspector.inspect(at: Bundle.main.bundleURL)

    public let hardware: HostHardwareInfo
    private let updateChecker = UpdateChecker()
    private var updateTask: Task<Void, Never>?
    private let authManager: AuthManager
    private let profileStore: ProfileStore
    private let telemetrySampler: TelemetrySampler
    private let actionExecutor: ActionExecutor
    private let server: WebSocketServer
    private var focusObserver: FocusObserver?
    private var telemetryTask: Task<Void, Never>?
    private let telemetryHz: Double
    private var macAwake: Bool = true
    private var menuBarVisible: Bool = false
    private var hasPromptedAccessibility: Bool = false
    private var hasPromptedScreenRecording: Bool = false

    public init(port: UInt16 = 7742, telemetryHz: Double = 4.0, fixedPin: String? = nil, usbOnly: Bool = false) {
        let hw = HostHardwareInfo.current()
        let auth = AuthManager(fixedPin: fixedPin)
        let profiles = ProfileStore()
        let sampler = TelemetrySampler(hardware: hw)
        let executor = ActionExecutor(profileStore: profiles)
        let liveClip = UserDefaults.standard.bool(forKey: "phonedeck.liveClipboardSync")
        let allowShell = UserDefaults.standard.bool(forKey: "phonedeck.allowRemoteShell")
        let ws = WebSocketServer(
            port: port,
            usbOnly: usbOnly,
            liveClipboardSync: liveClip,
            allowRemoteShell: allowShell,
            authManager: auth,
            hardware: hw,
            actionExecutor: executor
        )

        self.port = port
        self.usbOnly = usbOnly
        self.liveClipboardSync = liveClip
        self.allowRemoteShell = allowShell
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
            self.tlsFingerprintHex = await server.tlsFingerprintHex
            self.tlsShortFingerprint = await server.tlsShortFingerprint
            await refreshAuthState()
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
            startUpdateLoop()
        }
    }

    public func setMenuBarVisible(_ visible: Bool) {
        menuBarVisible = visible
        if visible {
            refreshPermissions()
            Task {
                await refreshAuthState()
                self.lastTelemetry = await self.telemetrySampler.sample()
            }
        }
    }

    public func setUsbOnly(_ enabled: Bool) {
        Task {
            do {
                try await server.setUsbOnly(enabled)
                self.usbOnly = enabled
                self.serverError = nil
            } catch {
                self.serverError = error.localizedDescription
            }
        }
    }

    public func setLiveClipboardSync(_ enabled: Bool) {
        liveClipboardSync = enabled
        UserDefaults.standard.set(enabled, forKey: "phonedeck.liveClipboardSync")
        Task {
            await server.setLiveClipboardSync(enabled)
            let state = MacSystemControlBridge.currentState(includeClipboard: enabled)
            self.lastSystemControlState = state
            await server.broadcastSystemControlState(state)
        }
    }

    public func setAllowRemoteShell(_ enabled: Bool) {
        allowRemoteShell = enabled
        UserDefaults.standard.set(enabled, forKey: "phonedeck.allowRemoteShell")
        Task {
            await server.setAllowRemoteShell(enabled)
        }
    }

    public func revokeDevice(_ deviceId: String) {
        Task {
            _ = await authManager.revokeDevice(deviceId: deviceId)
            await server.disconnectDevice(deviceId: deviceId)
            await refreshAuthState()
        }
    }

    public func rotatePin() {
        Task {
            self.pin = await authManager.rotatePin()
        }
    }

    public func refreshPermissions() {
        let updated = PermissionChecker.currentStatus()
        let changed = updated != permissions
        permissions = updated
        if changed {
            Task {
                let snapshot = await currentSnapshot()
                await server.broadcastStateSnapshot(snapshot)
            }
        }
    }

    public func requestAccessibilityPrompt() {
        if !hasPromptedAccessibility {
            hasPromptedAccessibility = true
            _ = PermissionChecker.promptAccessibilityIfNeeded()
        } else if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility") {
            NSWorkspace.shared.open(url)
        }
        refreshPermissions()
    }

    public func requestScreenRecordingPrompt() {
        if !hasPromptedScreenRecording {
            hasPromptedScreenRecording = true
            Task { [weak self] in
                _ = try? await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: true)
                await MainActor.run {
                    self?.refreshPermissions()
                }
            }
        } else if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture") {
            NSWorkspace.shared.open(url)
            refreshPermissions()
        }
    }

    public func revealAppInFinder() {
        let bundleURL = Bundle.main.bundleURL
        NSWorkspace.shared.activateFileViewerSelecting([bundleURL])
    }

    public func quitDaemon() {
        let ws = server
        Task.detached(priority: .userInitiated) {
            await ws.stop()
            Darwin.exit(0)
        }
        DispatchQueue.global(qos: .userInitiated).asyncAfter(deadline: .now() + 0.35) {
            Darwin.exit(0)
        }
    }

    public func restartDaemon() {
        let bundleURL = Bundle.main.bundleURL
        let isAppBundle = bundleURL.pathExtension == "app"
        let targetPath = isAppBundle ? bundleURL.path : ProcessInfo.processInfo.arguments[0]
        let oldPid = getpid()

        Self.spawnDetachedRelauncher(targetPath: targetPath, isAppBundle: isAppBundle, oldPid: oldPid)
        quitDaemon()
    }

    public nonisolated static func spawnDetachedRelauncher(
        targetPath: String,
        isAppBundle: Bool,
        oldPid: Int32
    ) {
        let proc = Process()
        proc.executableURL = URL(fileURLWithPath: "/bin/sh")
        let launchCmd = isAppBundle
            ? "/usr/bin/open -n \"$1\""
            : "\"$1\" >/dev/null 2>&1 &"
        let script = """
        i=0
        while kill -0 "$2" 2>/dev/null && [ "$i" -lt 30 ]; do
            sleep 0.1
            i=$((i + 1))
        done
        sleep 0.2
        \(launchCmd)
        """
        proc.arguments = ["-c", script, "--", targetPath, String(oldPid)]
        proc.standardInput = FileHandle.nullDevice
        proc.standardOutput = FileHandle.nullDevice
        proc.standardError = FileHandle.nullDevice
        try? proc.run()
    }

    public func openProfilesConfig() {
        let url = profileStore.configURL
        if !NSWorkspace.shared.open(url) {
            NSWorkspace.shared.activateFileViewerSelecting([url])
        }
    }

    public func pickAndSendFilesToPhone() {
        NSApp.activate(ignoringOtherApps: true)
        let panel = NSOpenPanel()
        panel.title = "Send files to PhoneDeck"
        panel.prompt = "Send to Phone"
        panel.allowsMultipleSelection = true
        panel.canChooseFiles = true
        panel.canChooseDirectories = false
        guard panel.runModal() == .OK, !panel.urls.isEmpty else { return }
        let urls = panel.urls
        transferNotice = urls.count == 1
            ? "Sending \(urls[0].lastPathComponent)…"
            : "Sending \(urls.count) files…"
        Task { [weak self] in
            guard let self else { return }
            for url in urls {
                let res = await self.server.sendFileToConnectedClients(url: url)
                self.transferNotice = res.message
            }
            self.recentTransfers = await self.server.recentFileTransfers()
        }
    }

    public func openDownloadsFolder() {
        Task { [weak self] in
            guard let self else { return }
            let dir = await self.server.fileTransferDownloadsURL()
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            NSWorkspace.shared.open(dir)
        }
    }

    public func revealTransferFile(_ path: String) {
        let url = URL(fileURLWithPath: path)
        NSWorkspace.shared.activateFileViewerSelecting([url])
    }

    public var pairingHost: String {
        usbOnly ? "127.0.0.1" : localIP
    }

    public var pairingURI: String {
        var uri = "phonedeck://\(pairingHost):\(port)?pin=\(pin)"
        if !tlsFingerprintHex.isEmpty {
            uri += "&fp=\(tlsFingerprintHex)"
        }
        return uri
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
        await refreshAuthState()
    }

    public func authStateDidChange() async {
        await refreshAuthState()
    }

    public func fileTransferDidUpdate(_ records: [MacTransferRecord]) async {
        self.recentTransfers = records
        if let latest = records.first {
            self.transferNotice = latest.direction == "phone_to_mac"
                ? "Received \(latest.fileName)"
                : "Sent \(latest.fileName)"
        }
    }

    // MARK: - Private

    public func setAutoInstallUpdates(_ enabled: Bool) {
        autoInstallUpdates = enabled
        UserDefaults.standard.set(enabled, forKey: "phonedeck.autoInstallUpdates")
    }

    public func checkForUpdates(manual: Bool = false) {
        if case .downloading = updateState { return }
        if case .installing = updateState { return }
        if manual {
            updateState = .checking
        }
        let checker = updateChecker
        let current = UpdateChecker.currentAppVersion()
        let isAdHocOrUnsigned = !signingInfo.mode.supportsSilentAutoUpdate
        Task { [weak self] in
            guard let self else { return }
            do {
                if let release = try await checker.checkLatest(currentVersion: current) {
                    self.updateState = .available(release, willResetPermissions: isAdHocOrUnsigned)
                    let canSilentInstall = !manual
                        && self.autoInstallUpdates
                        && !isAdHocOrUnsigned
                        && self.connectedClients.isEmpty
                        && Bundle.main.bundleURL.pathExtension == "app"
                    if canSilentInstall {
                        self.installAvailableUpdate(silent: true)
                    }
                } else if manual {
                    self.updateState = .upToDate(current: current.description)
                }
            } catch {
                if manual {
                    self.updateState = .failed(error.localizedDescription)
                }
            }
        }
    }

    public func installAvailableUpdate(silent: Bool = false) {
        guard case .available(let release, _) = updateState else { return }
        let checker = updateChecker
        let versionLabel = release.version.description
        updateState = .downloading(version: versionLabel, progress: 0.0)

        Task { [weak self] in
            guard let self else { return }
            do {
                let dmgURL = try await checker.downloadAndVerify(update: release) { [weak self] progress in
                    Task { @MainActor [weak self] in
                        self?.updateState = .downloading(version: versionLabel, progress: progress)
                    }
                }
                self.updateState = .installing(version: versionLabel)
                try checker.stageAndSpawnInstaller(
                    dmgURL: dmgURL,
                    targetAppBundle: Bundle.main.bundleURL,
                    currentPid: getpid(),
                    allowPermissionReset: !silent
                )
                self.quitDaemon()
            } catch UpdateCheckerError.permissionResetConfirmationRequired {
                // Incoming DMG changes code-signature DR: abort silent install and ask user explicitly.
                self.updateState = .available(release, willResetPermissions: true)
            } catch {
                self.updateState = .failed(error.localizedDescription)
            }
        }
    }

    public func openReleasePage(_ url: URL) {
        NSWorkspace.shared.open(url)
    }

    private func startUpdateLoop() {
        updateTask?.cancel()
        updateTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(4))
            while !Task.isCancelled {
                self?.checkForUpdates(manual: false)
                try? await Task.sleep(for: .seconds(6 * 3600))
            }
        }
    }

    private func refreshAuthState() async {
        self.pin = await authManager.currentPin
        self.pairedDevices = await authManager.pairedDevicesList()
    }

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
        let activeIntervalMs = Int((1000.0 / telemetryHz).rounded())
        telemetryTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { break }
                let clientCount = await self.server.authenticatedClientCount()
                if clientCount == 0 && !self.menuBarVisible {
                    try? await Task.sleep(for: .milliseconds(500))
                    continue
                }
                if self.menuBarVisible {
                    self.refreshPermissions()
                }
                let sample = await self.telemetrySampler.sample()
                self.lastTelemetry = sample
                if clientCount > 0 {
                    await self.server.broadcastTelemetry(sample)
                    _ = await MacMediaBridge.shared.refresh(forceSources: false)
                    let sysState = MacSystemControlBridge.currentState(includeClipboard: self.liveClipboardSync)
                    if sysState != self.lastSystemControlState {
                        self.lastSystemControlState = sysState
                        await self.server.broadcastSystemControlState(sysState)
                    }
                }
                let sleepMs = clientCount > 0 ? activeIntervalMs : 1000
                try? await Task.sleep(for: .milliseconds(sleepMs))
            }
        }
    }

    private static func detectLocalIPv4() -> String? {
        HostHardwareInfo.detectLocalIPv4()
    }
}
