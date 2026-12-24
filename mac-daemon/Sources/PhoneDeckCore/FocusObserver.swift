import AppKit
import Foundation

/// Immutable event emitted when macOS frontmost application or screen wake state changes.
public struct FocusSnapshot: Sendable, Equatable {
    public let bundleId: String
    public let appName: String
    public let macAwake: Bool

    public init(bundleId: String, appName: String, macAwake: Bool) {
        self.bundleId = bundleId
        self.appName = appName
        self.macAwake = macAwake
    }
}

/// Event-driven observer of NSWorkspace app activation & screen sleep/wake notifications.
@MainActor
public final class FocusObserver {
    private var tokens: [NSObjectProtocol] = []
    private var macAwake: Bool = true
    private var lastBundleId: String
    private var lastAppName: String
    private let onUpdate: @Sendable (FocusSnapshot) -> Void

    public init(onUpdate: @escaping @Sendable (FocusSnapshot) -> Void) {
        self.onUpdate = onUpdate
        let front = NSWorkspace.shared.frontmostApplication
        self.lastBundleId = front?.bundleIdentifier ?? ""
        self.lastAppName = front?.localizedName ?? "Finder"
    }

    public var currentSnapshot: FocusSnapshot {
        FocusSnapshot(bundleId: lastBundleId, appName: lastAppName, macAwake: macAwake)
    }

    public func start() {
        stop()
        let center = NSWorkspace.shared.notificationCenter

        let activateToken = center.addObserver(
            forName: NSWorkspace.didActivateApplicationNotification,
            object: nil,
            queue: .main
        ) { [weak self] notification in
            let app = notification.userInfo?[NSWorkspace.applicationUserInfoKey] as? NSRunningApplication
            let bundleId = app?.bundleIdentifier ?? ""
            let appName = app?.localizedName ?? "Unknown"
            Task { @MainActor [weak self] in
                self?.handleAppActivated(bundleId: bundleId, appName: appName)
            }
        }

        let sleepToken = center.addObserver(
            forName: NSWorkspace.screensDidSleepNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.handleScreenAwakeChange(false)
            }
        }

        let wakeToken = center.addObserver(
            forName: NSWorkspace.screensDidWakeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.handleScreenAwakeChange(true)
            }
        }

        tokens = [activateToken, sleepToken, wakeToken]
    }

    public func stop() {
        let center = NSWorkspace.shared.notificationCenter
        for token in tokens {
            center.removeObserver(token)
        }
        tokens.removeAll()
    }

    private func handleAppActivated(bundleId: String, appName: String) {
        // Keep the previously active target app if the user clicks our own menu bar extra.
        if bundleId == Bundle.main.bundleIdentifier {
            return
        }
        guard bundleId != lastBundleId || appName != lastAppName else { return }
        lastBundleId = bundleId
        lastAppName = appName
        onUpdate(currentSnapshot)
    }

    private func handleScreenAwakeChange(_ awake: Bool) {
        guard awake != macAwake else { return }
        macAwake = awake
        onUpdate(currentSnapshot)
    }
}
