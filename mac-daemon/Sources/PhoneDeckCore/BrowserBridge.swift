import AppKit
import Foundation

/// Serial thread-safe in-process NSAppleScript runner (avoids ~160ms `/usr/bin/osascript` spawn overhead per call).
private final class AppleScriptEngine: @unchecked Sendable {
    static let shared = AppleScriptEngine()
    private let queue = DispatchQueue(label: "com.phonedeck.applescript", qos: .userInteractive)
    private var compiledCache: [String: NSAppleScript] = [:]

    func run(_ source: String, cacheKey: String? = nil) async -> (ok: Bool, output: String, error: String) {
        await withCheckedContinuation { continuation in
            queue.async { [weak self] in
                guard let self else {
                    continuation.resume(returning: (false, "", "Engine unavailable"))
                    return
                }
                let script: NSAppleScript?
                if let key = cacheKey, let cached = self.compiledCache[key] {
                    script = cached
                } else {
                    let created = NSAppleScript(source: source)
                    var compileErr: NSDictionary?
                    if let created, created.compileAndReturnError(&compileErr) {
                        if let key = cacheKey {
                            self.compiledCache[key] = created
                        }
                        script = created
                    } else {
                        let msg = (compileErr?[NSAppleScript.errorMessage] as? String) ?? "AppleScript compile error"
                        continuation.resume(returning: (false, "", msg))
                        return
                    }
                }

                guard let compiled = script else {
                    continuation.resume(returning: (false, "", "Invalid AppleScript"))
                    return
                }

                var execErr: NSDictionary?
                let result = compiled.executeAndReturnError(&execErr)
                if let execErr {
                    let msg = (execErr[NSAppleScript.errorMessage] as? String) ?? "AppleScript execution failed"
                    continuation.resume(returning: (false, "", msg))
                } else {
                    continuation.resume(returning: (true, result.stringValue ?? "", ""))
                }
            }
        }
    }
}

/// Executes targeted browser actions and fast single-call tab management for Brave and Google Chrome.
public enum BrowserBridge {
    private static let browserAppNames: [String: String] = [
        "com.brave.browser": "Brave Browser",
        "brave": "Brave Browser",
        "brave browser": "Brave Browser",
        "com.google.chrome": "Google Chrome",
        "chrome": "Google Chrome",
        "google chrome": "Google Chrome"
    ]

    private static let browserBundleIds: [String: String] = [
        "Brave Browser": "com.brave.Browser",
        "Google Chrome": "com.google.Chrome"
    ]

    public static func listTabs(browser: String?, frontBundleId: String) async -> (browser: String, tabs: [BrowserTabItem]) {
        let targetApp = resolveBrowserAppName(explicit: browser, frontBundleId: frontBundleId)
        guard isBrowserRunning(appName: targetApp) else {
            return (targetApp, [])
        }
        let script = """
        tell application "\(targetApp)"
        \(tabListBlock())
        end tell
        """
        let res = await runAppleScript(script, cacheKey: "list:\(targetApp)")
        guard res.ok else { return (targetApp, []) }
        return (targetApp, parseTabLines(res.output))
    }

    public static func parseTabLines(_ raw: String) -> [BrowserTabItem] {
        raw.split(whereSeparator: \.isNewline).compactMap { line in
            let parts = line.split(separator: "\t", maxSplits: 4, omittingEmptySubsequences: false)
            guard parts.count >= 5,
                  let wIdx = Int(parts[0]),
                  let tIdx = Int(parts[1]) else { return nil }
            let isActive = parts[2].lowercased() == "true"
            return BrowserTabItem(
                windowIndex: wIdx,
                tabIndex: tIdx,
                title: String(parts[3]),
                url: String(parts[4]),
                isActive: isActive
            )
        }
    }

    /// Runs the requested tab operation AND returns the refreshed tab list in ONE single in-process AppleScript call.
    public static func performTabOpAndList(
        _ op: BrowserTabOpPayload,
        frontBundleId: String
    ) async -> (ok: Bool, message: String, browser: String, tabs: [BrowserTabItem]) {
        let targetApp = resolveBrowserAppName(explicit: op.browser, frontBundleId: frontBundleId)
        guard let opBody = buildTabOpBody(op: op) else {
            return (false, "Unsupported tab op: \(op.op)", targetApp, [])
        }
        let combinedScript = """
        tell application "\(targetApp)"
        \(opBody)
        \(tabListBlock())
        end tell
        """
        let res = await runAppleScript(combinedScript)
        if res.ok {
            return (true, describeTabOpSuccess(op: op, targetApp: targetApp), targetApp, parseTabLines(res.output))
        }
        let fallbackTabs = (await listTabs(browser: targetApp, frontBundleId: frontBundleId)).tabs
        return (false, truncate(res.error.isEmpty ? "Tab action failed" : res.error, maxLen: 64), targetApp, fallbackTabs)
    }

    public static func performTabOp(_ op: BrowserTabOpPayload, frontBundleId: String) async -> (ok: Bool, message: String, browser: String) {
        let res = await performTabOpAndList(op, frontBundleId: frontBundleId)
        return (res.ok, res.message, res.browser)
    }

    public static func copyActiveTabURL(frontBundleId: String) async -> (ok: Bool, message: String) {
        let targetApp = resolveBrowserAppName(explicit: nil, frontBundleId: frontBundleId)
        let script = """
        tell application "\(targetApp)"
            if (count of windows) > 0 then
                return URL of active tab of front window
            end if
        end tell
        """
        let result = await runAppleScript(script, cacheKey: "copyUrl:\(targetApp)")
        let url = result.output.trimmingCharacters(in: .whitespacesAndNewlines)
        guard result.ok, !url.isEmpty else {
            return (false, result.error.isEmpty ? "No active tab in \(targetApp)" : result.error)
        }
        await MainActor.run {
            let pb = NSPasteboard.general
            pb.clearContents()
            pb.setString(url, forType: .string)
        }
        return (true, "Copied \(truncate(url, maxLen: 42))")
    }

    public static func toggleMuteActiveTab(frontBundleId: String) async -> (ok: Bool, message: String, toggleState: Bool?) {
        let targetApp = resolveBrowserAppName(explicit: nil, frontBundleId: frontBundleId)
        let script = """
        tell application "System Events"
            tell process "\(targetApp)"
                if exists menu bar item "Tab" of menu bar 1 then
                    tell menu "Tab" of menu bar item "Tab" of menu bar 1
                        repeat with itemName in {"Mute Site", "Unmute Site", "Mute Tab", "Unmute Tab"}
                            if exists menu item itemName then
                                click menu item itemName
                                return itemName as text
                            end if
                        end repeat
                    end tell
                end if
            end tell
        end tell
        return "NOT_FOUND"
        """
        let result = await runAppleScript(script, cacheKey: "mute:\(targetApp)")
        let label = result.output.trimmingCharacters(in: .whitespacesAndNewlines)
        if result.ok, label != "NOT_FOUND", !label.isEmpty {
            let nowMuted = label.hasPrefix("Mute")
            return (true, nowMuted ? "Tab muted" : "Tab unmuted", nowMuted)
        }
        if !PermissionChecker.isAccessibilityTrusted() {
            return (false, "Grant Accessibility to mute browser tabs", nil)
        }
        return (false, "Could not locate Mute menu in \(targetApp)", nil)
    }

    public static func runRawAppleScript(_ source: String) async -> (ok: Bool, message: String) {
        let result = await runAppleScript(source)
        if result.ok {
            let msg = result.output.trimmingCharacters(in: .whitespacesAndNewlines)
            return (true, msg.isEmpty ? "Executed AppleScript" : truncate(msg, maxLen: 48))
        }
        return (false, truncate(result.error, maxLen: 64))
    }

    public static func normalizeUserURL(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return "https://www.google.com" }
        if trimmed.contains("://") { return trimmed }
        if !trimmed.contains(" ") && trimmed.contains(".") {
            return "https://\(trimmed)"
        }
        let encoded = trimmed.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? trimmed
        return "https://search.brave.com/search?q=\(encoded)"
    }

    private static func tabListBlock() -> String {
        """
            set outLines to {}
            set winCount to count of windows
            repeat with wIdx from 1 to winCount
                set w to window wIdx
                set actIdx to active tab index of w
                set titles to title of every tab of w
                set urls to URL of every tab of w
                set tabCount to count of titles
                repeat with tIdx from 1 to tabCount
                    set end of outLines to (wIdx as text) & "\t" & (tIdx as text) & "\t" & ((tIdx = actIdx) as text) & "\t" & (item tIdx of titles) & "\t" & (item tIdx of urls)
                end repeat
            end repeat
            set AppleScript's text item delimiters to linefeed
            set joined to outLines as text
            set AppleScript's text item delimiters to ""
            return joined
        """
    }

    private static func buildTabOpBody(op: BrowserTabOpPayload) -> String? {
        let w = max(1, op.windowIndex)
        let t = max(1, op.tabIndex)
        switch op.op {
        case "focus":
            return """
                activate
                set active tab index of window \(w) to \(t)
                set index of window \(w) to 1
            """
        case "close":
            return """
                close tab \(t) of window \(w)
            """
        case "reload":
            return """
                reload tab \(t) of window \(w)
            """
        case "update_url":
            let safeUrl = escapeAppleScriptString(normalizeUserURL(op.url ?? ""))
            return """
                activate
                set URL of tab \(t) of window \(w) to "\(safeUrl)"
                set active tab index of window \(w) to \(t)
            """
        case "new_tab":
            let safeUrl = escapeAppleScriptString(normalizeUserURL(op.url ?? ""))
            return """
                activate
                if (count of windows) = 0 then make new window
                tell front window
                    make new tab with properties {URL:"\(safeUrl)"}
                end tell
            """
        default:
            return nil
        }
    }

    private static func describeTabOpSuccess(op: BrowserTabOpPayload, targetApp: String) -> String {
        switch op.op {
        case "focus": return "Switched to tab #\(op.tabIndex)"
        case "close": return "Closed tab #\(op.tabIndex)"
        case "reload": return "Reloaded tab #\(op.tabIndex)"
        case "update_url": return "Updated tab #\(op.tabIndex)"
        case "new_tab": return "Opened tab in \(targetApp)"
        default: return "Done"
        }
    }

    private static func isBrowserRunning(appName: String) -> Bool {
        guard let expectedBundleId = browserBundleIds[appName] else { return false }
        return NSWorkspace.shared.runningApplications.contains {
            $0.bundleIdentifier?.caseInsensitiveCompare(expectedBundleId) == .orderedSame
        }
    }

    private static func resolveBrowserAppName(explicit: String?, frontBundleId: String) -> String {
        if let explicit, !explicit.isEmpty, let mapped = browserAppNames[explicit.lowercased()] {
            return mapped
        }
        if let mapped = browserAppNames[frontBundleId.lowercased()] {
            return mapped
        }
        let running = NSWorkspace.shared.runningApplications.compactMap { $0.bundleIdentifier?.lowercased() }
        if running.contains("com.brave.browser") { return "Brave Browser" }
        return "Google Chrome"
    }

    private static func escapeAppleScriptString(_ input: String) -> String {
        input
            .replacingOccurrences(of: "\\", with: "\\\\")
            .replacingOccurrences(of: "\"", with: "\\\"")
    }

    private static func runAppleScript(_ script: String, cacheKey: String? = nil) async -> (ok: Bool, output: String, error: String) {
        await AppleScriptEngine.shared.run(script, cacheKey: cacheKey)
    }

    private static func truncate(_ value: String, maxLen: Int) -> String {
        guard value.count > maxLen else { return value }
        return String(value.prefix(maxLen - 1)) + "…"
    }
}
