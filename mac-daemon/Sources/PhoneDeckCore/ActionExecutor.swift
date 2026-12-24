import Foundation

/// Dispatches verified action invocations from authenticated clients to native macOS bridges.
public actor ActionExecutor {
    private let profileStore: ProfileStore

    public init(profileStore: ProfileStore) {
        self.profileStore = profileStore
    }

    public func execute(_ invoke: ActionInvokePayload, frontBundleId: String) async -> ActionResultPayload {
        let start = ContinuousClock.now
        guard let configured = await profileStore.lookupAction(profileId: invoke.profileId, actionId: invoke.actionId) else {
            return ActionResultPayload(
                requestId: invoke.requestId,
                actionId: invoke.actionId,
                ok: false,
                message: "Unknown action: \(invoke.actionId)",
                durationMs: elapsedMs(since: start)
            )
        }

        let outcome = await runConfiguredAction(configured, frontBundleId: frontBundleId)
        return ActionResultPayload(
            requestId: invoke.requestId,
            actionId: invoke.actionId,
            ok: outcome.ok,
            message: outcome.message,
            durationMs: elapsedMs(since: start),
            toggleState: outcome.toggleState
        )
    }

    public func queryPorts(requestId: String) async -> PortListPayload {
        let ports = await DevToolsBridge.listListeningPorts()
        return PortListPayload(requestId: requestId, ports: ports)
    }

    public func killPort(_ request: KillPortPayload) -> ActionResultPayload {
        let start = ContinuousClock.now
        let outcome = DevToolsBridge.killPort(pid: request.pid, port: request.port, force: request.force)
        return ActionResultPayload(
            requestId: request.requestId,
            actionId: "dev.kill_port",
            ok: outcome.ok,
            message: outcome.message,
            durationMs: elapsedMs(since: start)
        )
    }

    private typealias ActionOutcome = (ok: Bool, message: String, toggleState: Bool?)
    private typealias ActionHandler = @Sendable (ConfiguredAction, String) async -> ActionOutcome

    private static let handlers: [ActionKind: ActionHandler] = [
        .keystroke: executeKeystroke,
        .applescript: executeAppleScript,
        .shell: executeShell,
        .killPortPicker: { _, _ in (true, "Opened port picker", nil) },
        .toggleSimulator: executeToggleSimulator,
        .screenshot: executeScreenshot,
        .browserMuteTab: { _, frontBundleId in await BrowserBridge.toggleMuteActiveTab(frontBundleId: frontBundleId) },
        .browserCopyUrl: executeBrowserCopyUrl
    ]

    private func runConfiguredAction(_ configured: ConfiguredAction, frontBundleId: String) async -> ActionOutcome {
        guard let handler = Self.handlers[configured.action.kind] else {
            return (false, "Unsupported action kind", nil)
        }
        return await handler(configured, frontBundleId)
    }

    private static func executeKeystroke(_ configured: ConfiguredAction, _ frontBundleId: String) async -> ActionOutcome {
        guard let spec = configured.keystroke else { return (false, "Missing keystroke config", nil) }
        let res = await KeystrokeInjector.send(spec)
        return (res.ok, res.message, nil)
    }

    private static func executeAppleScript(_ configured: ConfiguredAction, _ frontBundleId: String) async -> ActionOutcome {
        guard let source = configured.appleScript else { return (false, "Missing AppleScript", nil) }
        let res = await BrowserBridge.runRawAppleScript(source)
        return (res.ok, res.message, nil)
    }

    private static func executeShell(_ configured: ConfiguredAction, _ frontBundleId: String) async -> ActionOutcome {
        guard let cmd = configured.shellCommand else { return (false, "Missing shell command", nil) }
        let res = await DevToolsBridge.runShellCommand(cmd)
        return (res.ok, res.message, nil)
    }

    private static func executeToggleSimulator(_ configured: ConfiguredAction, _ frontBundleId: String) async -> ActionOutcome {
        let res = await DevToolsBridge.toggleSimulator()
        return (res.ok, res.message, res.isActive)
    }

    private static func executeScreenshot(_ configured: ConfiguredAction, _ frontBundleId: String) async -> ActionOutcome {
        let res = await DevToolsBridge.takeScreenshot()
        return (res.ok, res.message, nil)
    }

    private static func executeBrowserCopyUrl(_ configured: ConfiguredAction, _ frontBundleId: String) async -> ActionOutcome {
        let res = await BrowserBridge.copyActiveTabURL(frontBundleId: frontBundleId)
        return (res.ok, res.message, nil)
    }

    private func elapsedMs(since start: ContinuousClock.Instant) -> Int {
        let duration = ContinuousClock.now - start
        let millis = Double(duration.components.seconds) * 1000.0
            + Double(duration.components.attoseconds) / 1e15
        return max(0, Int(millis.rounded()))
    }
}
