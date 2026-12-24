import AppKit
import Foundation

/// Lists installed macOS apps (with mtime-cached /Applications discovery + cached 64x64 PNG icons)
/// and launches/focuses them reliably on macOS 14+ directly from the phone.
public enum AppLauncherBridge {
    private struct CachedAppMeta {
        let name: String
        let bundleId: String
        let appPath: String
        let iconBase64: String?
    }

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
    private static var cachedAppsDirMtime: Date?
    @MainActor
    private static var cachedCatalog: [CachedAppMeta] = []
    @MainActor
    private static var iconCache: [String: String] = [:]

    @MainActor
    public static func listApps() -> [MacAppItem] {
        let workspace = NSWorkspace.shared
        let runningApps = workspace.runningApplications
        let runningIds = Set(runningApps.compactMap(\.bundleIdentifier))
        let frontId = workspace.frontmostApplication?.bundleIdentifier ?? ""

        let catalog = loadOrRefreshCatalog(workspace: workspace)
        return catalog.map { meta in
            MacAppItem(
                name: meta.name,
                bundleId: meta.bundleId,
                isRunning: runningIds.contains(meta.bundleId),
                isFrontmost: frontId == meta.bundleId,
                iconBase64: meta.iconBase64
            )
        }
    }

    @MainActor
    public static func iconBase64(forBundleId bundleId: String) -> String? {
        if let cached = iconCache[bundleId] {
            return cached
        }
        let workspace = NSWorkspace.shared
        guard let url = workspace.urlForApplication(withBundleIdentifier: bundleId) else {
            return nil
        }
        guard let encoded = renderIconPngBase64(forFilePath: url.path, workspace: workspace) else {
            return nil
        }
        iconCache[bundleId] = encoded
        return encoded
    }

    @MainActor
    public static func activateApp(bundleId: String?, processId: pid_t? = nil) {
        let workspace = NSWorkspace.shared
        if let bundleId, !bundleId.isEmpty,
           let appURL = workspace.urlForApplication(withBundleIdentifier: bundleId) {
            let config = NSWorkspace.OpenConfiguration()
            config.activates = true
            workspace.openApplication(at: appURL, configuration: config)
        }
        if let pid = processId, let running = NSRunningApplication(processIdentifier: pid) {
            running.unhide()
            running.activate()
        } else if let bundleId, !bundleId.isEmpty,
                  let running = NSRunningApplication.runningApplications(withBundleIdentifier: bundleId).first {
            running.unhide()
            running.activate()
        }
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

        let workspace = NSWorkspace.shared
        let running = NSRunningApplication.runningApplications(withBundleIdentifier: bundleId).first

        if let appURL = workspace.urlForApplication(withBundleIdentifier: bundleId) {
            let config = NSWorkspace.OpenConfiguration()
            config.activates = true
            workspace.openApplication(at: appURL, configuration: config)
            if let running {
                running.unhide()
                running.activate()
                let title = running.localizedName ?? payload.name ?? displayName(for: appURL, fallback: bundleId)
                return (true, "Focused \(title) on Mac")
            }
            let title = displayName(for: appURL, fallback: payload.name ?? bundleId)
            return (true, "Opened \(title) on Mac")
        }

        if let running {
            running.unhide()
            running.activate()
            let title = running.localizedName ?? payload.name ?? bundleId
            return (true, "Focused \(title) on Mac")
        }

        return (false, "App not installed on Mac: \(bundleId)")
    }

    @MainActor
    private static func loadOrRefreshCatalog(workspace: NSWorkspace) -> [CachedAppMeta] {
        let appDir = URL(fileURLWithPath: "/Applications")
        let currentMtime = (try? FileManager.default.attributesOfItem(atPath: appDir.path)[.modificationDate]) as? Date
        if !cachedCatalog.isEmpty, currentMtime == cachedAppsDirMtime {
            return cachedCatalog
        }

        var seen = Set<String>()
        var result: [CachedAppMeta] = []

        for bundleId in pinnedBundleIds {
            if let url = workspace.urlForApplication(withBundleIdentifier: bundleId) {
                seen.insert(bundleId)
                let icon = iconCache[bundleId] ?? renderIconPngBase64(forFilePath: url.path, workspace: workspace)
                if let icon { iconCache[bundleId] = icon }
                result.append(CachedAppMeta(
                    name: displayName(for: url, fallback: bundleId),
                    bundleId: bundleId,
                    appPath: url.path,
                    iconBase64: icon
                ))
            }
        }

        for appURL in discoverApplicationsFolderApps() {
            guard let bundle = Bundle(url: appURL),
                  let bundleId = bundle.bundleIdentifier,
                  !seen.contains(bundleId) else { continue }
            seen.insert(bundleId)
            let icon = iconCache[bundleId] ?? renderIconPngBase64(forFilePath: appURL.path, workspace: workspace)
            if let icon { iconCache[bundleId] = icon }
            result.append(CachedAppMeta(
                name: displayName(for: appURL, fallback: bundleId),
                bundleId: bundleId,
                appPath: appURL.path,
                iconBase64: icon
            ))
        }

        cachedAppsDirMtime = currentMtime
        cachedCatalog = result
        return result
    }

    @MainActor
    private static func renderIconPngBase64(forFilePath path: String, workspace: NSWorkspace) -> String? {
        let icon = workspace.icon(forFile: path)
        let sizePx = 64
        guard let rep = NSBitmapImageRep(
            bitmapDataPlanes: nil,
            pixelsWide: sizePx,
            pixelsHigh: sizePx,
            bitsPerSample: 8,
            samplesPerPixel: 4,
            hasAlpha: true,
            isPlanar: false,
            colorSpaceName: .deviceRGB,
            bytesPerRow: 0,
            bitsPerPixel: 0
        ) else {
            return nil
        }
        rep.size = NSSize(width: sizePx, height: sizePx)

        NSGraphicsContext.saveGraphicsState()
        defer { NSGraphicsContext.restoreGraphicsState() }
        guard let ctx = NSGraphicsContext(bitmapImageRep: rep) else { return nil }
        NSGraphicsContext.current = ctx
        ctx.imageInterpolation = .high
        icon.draw(
            in: NSRect(x: 0, y: 0, width: sizePx, height: sizePx),
            from: .zero,
            operation: .copy,
            fraction: 1.0
        )
        guard let pngData = rep.representation(using: .png, properties: [:]) else {
            return nil
        }
        return pngData.base64EncodedString()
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
