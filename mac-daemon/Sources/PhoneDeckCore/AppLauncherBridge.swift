import AppKit
import Foundation

/// Lists installed macOS apps and launches/focuses them (or shared URLs) directly from the phone.
public enum AppLauncherBridge {
    private static let pinnedBundleIds: [String] = [
        "com.brave.Browser",
        "com.google.Chrome",
        "com.google.antigravity",
        "com.google.antigravity-ide",
        "com.apple.dt.Xcode",
        "com.microsoft.VSCode",
        "com.hnc.Discord",
        "com.apple.Terminal",
        "com.apple.iphonesimulator",
        "com.apple.finder"
    ]

    @MainActor
    public static func listApps() -> [MacAppItem] {
        let workspace = NSWorkspace.shared
        let runningApps = workspace.runningApplications
        let runningIds = Set(runningApps.compactMap(\.bundleIdentifier))
        let frontId = workspace.frontmostApplication?.bundleIdentifier ?? ""

        var seen = Set<String>()
        var items: [MacAppItem] = []

        for bundleId in pinnedBundleIds {
            if let url = workspace.urlForApplication(withBundleIdentifier: bundleId) {
                let name = displayName(for: url, fallback: bundleId)
                seen.insert(bundleId)
                items.append(MacAppItem(
                    name: name,
                    bundleId: bundleId,
                    isRunning: runningIds.contains(bundleId),
                    isFrontmost: frontId == bundleId
                ))
            }
        }

        for appURL in discoverApplicationsFolderApps() {
            guard let bundle = Bundle(url: appURL),
                  let bundleId = bundle.bundleIdentifier,
                  !seen.contains(bundleId) else { continue }
            seen.insert(bundleId)
            items.append(MacAppItem(
                name: displayName(for: appURL, fallback: bundleId),
                bundleId: bundleId,
                isRunning: runningIds.contains(bundleId),
                isFrontmost: frontId == bundleId
            ))
        }

        return items
    }

    @MainActor
    public static func launch(_ payload: LaunchAppPayload) -> (ok: Bool, message: String) {
        // Wake Mac display briefly if asleep when phone triggers an app/URL open
        Task.detached(priority: .utility) {
            _ = await ProcessRunner.run(executable: "/usr/bin/caffeinate", arguments: ["-u", "-t", "2"])
        }

        if let rawUrl = payload.url, !rawUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return openURLInBrowser(rawUrl)
        }

        guard let bundleId = payload.bundleId, !bundleId.isEmpty else {
            return (false, "Missing app bundleId")
        }

        if let running = NSRunningApplication.runningApplications(withBundleIdentifier: bundleId).first {
            running.unhide()
            running.activate(options: [.activateAllWindows])
            let title = running.localizedName ?? payload.name ?? bundleId
            return (true, "Focused \(title) on Mac")
        }

        guard let appURL = NSWorkspace.shared.urlForApplication(withBundleIdentifier: bundleId) else {
            return (false, "App not installed on Mac: \(bundleId)")
        }

        let config = NSWorkspace.OpenConfiguration()
        config.activates = true
        NSWorkspace.shared.openApplication(at: appURL, configuration: config)
        let title = displayName(for: appURL, fallback: payload.name ?? bundleId)
        return (true, "Opened \(title) on Mac")
    }

    @MainActor
    private static func openURLInBrowser(_ rawUrl: String) -> (ok: Bool, message: String) {
        let normalized = BrowserBridge.normalizeUserURL(rawUrl)
        guard let url = URL(string: normalized) else {
            return (false, "Invalid URL")
        }
        let workspace = NSWorkspace.shared
        if let braveURL = workspace.urlForApplication(withBundleIdentifier: "com.brave.Browser") {
            let config = NSWorkspace.OpenConfiguration()
            config.activates = true
            workspace.open([url], withApplicationAt: braveURL, configuration: config)
            return (true, "Opened link in Brave on Mac")
        }
        let ok = workspace.open(url)
        return (ok, ok ? "Opened link on Mac" : "Failed to open URL")
    }

    private static func discoverApplicationsFolderApps() -> [URL] {
        let fm = FileManager.default
        let appDir = URL(fileURLWithPath: "/Applications")
        guard let entries = try? fm.contentsOfDirectory(
            at: appDir,
            includingPropertiesForKeys: nil,
            options: [.skipsHiddenFiles]
        ) else { return [] }
        return entries
            .filter { $0.pathExtension == "app" }
            .sorted { $0.lastPathComponent.localizedCaseInsensitiveCompare($1.lastPathComponent) == .orderedAscending }
    }

    private static func displayName(for url: URL, fallback: String) -> String {
        let raw = url.deletingPathExtension().lastPathComponent
        return raw.isEmpty ? fallback : raw
    }
}
