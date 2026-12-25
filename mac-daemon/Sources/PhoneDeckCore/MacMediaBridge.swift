import AppKit
import Darwin
import Foundation

/// Live Now Playing snapshot cached off-MainActor for instant (<0.1ms) reads by SystemControlState.
public struct MediaSnapshot: Sendable, Equatable {
    public let title: String
    public let artist: String
    public let source: String
    public let isPlaying: Bool
    public let sources: [MediaSourceItem]

    public static let empty = MediaSnapshot(
        title: "",
        artist: "",
        source: "",
        isPlaying: false,
        sources: []
    )
}

/// Bridges macOS MediaRemote.framework + native players (Spotify, Apple Music) + browser media tabs
/// (Brave, Chrome) without touching System Events TCC, enabling real Now Playing previews & 1-tap switching.
public final class MacMediaBridge: @unchecked Sendable {
    public static let shared = MacMediaBridge()

    private typealias MRGetNowPlayingInfoFn = @convention(c) (DispatchQueue, @escaping @convention(block) (CFDictionary?) -> Void) -> Void
    private typealias MRGetIsPlayingFn = @convention(c) (DispatchQueue, @escaping @convention(block) (Bool) -> Void) -> Void

    private let getInfoFn: MRGetNowPlayingInfoFn?
    private let getIsPlayingFn: MRGetIsPlayingFn?

    private let lock = NSLock()
    private var cachedSnapshot: MediaSnapshot = .empty
    private var lastNowPlayingRefresh = Date.distantPast
    private var lastSourcesRefresh = Date.distantPast
    private var cachedSources: [MediaSourceItem] = []
    private var preferredSourceId: String?

    private init() {
        let handle = dlopen("/System/Library/PrivateFrameworks/MediaRemote.framework/MediaRemote", RTLD_LAZY)
        getInfoFn = handle
            .flatMap { dlsym($0, "MRMediaRemoteGetNowPlayingInfo") }
            .map { unsafeBitCast($0, to: MRGetNowPlayingInfoFn.self) }
        getIsPlayingFn = handle
            .flatMap { dlsym($0, "MRMediaRemoteGetNowPlayingApplicationIsPlaying") }
            .map { unsafeBitCast($0, to: MRGetIsPlayingFn.self) }
    }

    public func currentSnapshot() -> MediaSnapshot {
        lock.lock()
        defer { lock.unlock() }
        return cachedSnapshot
    }

    /// Refreshes live Now Playing + active media sources (throttled for background telemetry ticks).
    public func refresh(forceSources: Bool = false) async -> MediaSnapshot {
        let now = Date()
        let (shouldRefresh, needSources): (Bool, Bool) = lock.withLock {
            let npDue = forceSources || now.timeIntervalSince(lastNowPlayingRefresh) >= 1.2
            let srcDue = forceSources || now.timeIntervalSince(lastSourcesRefresh) >= 2.5
            return (npDue, srcDue)
        }
        if !shouldRefresh && !needSources {
            return currentSnapshot()
        }

        async let mrInfo = queryMediaRemote()
        let scanned: (sources: [MediaSourceItem], playingIdx: Int?, playingTitle: String, playingArtist: String)
        if needSources {
            let res = await scanRunningMediaAppsAndBrowsers()
            lock.withLock {
                cachedSources = res.sources
                lastSourcesRefresh = Date()
            }
            scanned = res
        } else {
            let existing = lock.withLock { cachedSources }
            scanned = (existing, existing.firstIndex(where: \.isActive), "", "")
        }

        let (mrRawTitle, mrRawArtist, mrPlaying) = await mrInfo
        let mrTitle = cleanMediaTitle(mrRawTitle)
        let mrArtist = mrRawArtist.trimmingCharacters(in: .whitespacesAndNewlines)

        let preferredId = lock.withLock { preferredSourceId }
        let sources = scanned.sources

        let matchedIdx: Int? = {
            if !mrTitle.isEmpty,
               let idx = sources.firstIndex(where: {
                   $0.title.localizedCaseInsensitiveContains(mrTitle) ||
                   mrTitle.localizedCaseInsensitiveContains($0.title)
               }) {
                return idx
            }
            if let playIdx = scanned.playingIdx {
                return playIdx
            }
            if let pref = preferredId, let idx = sources.firstIndex(where: { $0.id == pref }) {
                return idx
            }
            return sources.isEmpty ? nil : 0
        }()

        let taggedSources: [MediaSourceItem] = sources.enumerated().map { idx, item in
            MediaSourceItem(
                id: item.id,
                app: item.app,
                title: item.title,
                subtitle: item.subtitle,
                kind: item.kind,
                isActive: idx == matchedIdx
            )
        }

        let activeItem = matchedIdx.flatMap { idx in
            idx < taggedSources.count ? taggedSources[idx] : nil
        }

        let finalTitle = !mrTitle.isEmpty ? mrTitle : (
            !scanned.playingTitle.isEmpty ? scanned.playingTitle : (activeItem?.title ?? "")
        )
        let finalArtist = !mrArtist.isEmpty ? mrArtist : (
            !scanned.playingArtist.isEmpty ? scanned.playingArtist : (activeItem?.subtitle ?? "")
        )
        let finalSource = activeItem?.app ?? (finalTitle.isEmpty ? "" : "Mac Media")
        let finalPlaying = mrPlaying || (scanned.playingIdx != nil)

        let snap = MediaSnapshot(
            title: finalTitle,
            artist: finalArtist,
            source: finalSource,
            isPlaying: finalPlaying,
            sources: taggedSources
        )
        lock.withLock {
            cachedSnapshot = snap
            cachedSources = taggedSources
            lastNowPlayingRefresh = Date()
        }
        return snap
    }

    /// Switches active playback to a selected native player or browser media tab.
    public func switchToSource(id: String) async -> (ok: Bool, message: String) {
        lock.withLock { preferredSourceId = id }
        if id.hasPrefix("app:") {
            let appName = String(id.dropFirst(4))
            return await switchToNativeApp(appName)
        }
        if id.hasPrefix("tab:") {
            let parts = id.split(separator: ":", maxSplits: 3).map(String.init)
            if parts.count == 4, let winIdx = Int(parts[2]), let tabIdx = Int(parts[3]) {
                return await switchToBrowserTab(browser: parts[1], windowIndex: winIdx, tabIndex: tabIdx)
            }
        }
        return (false, "Unknown media source")
    }

    // MARK: - MediaRemote (best-effort; works when permitted)

    private func queryMediaRemote() async -> (title: String, artist: String, isPlaying: Bool) {
        guard let getInfoFn else { return ("", "", false) }

        let infoTuple: (String, String, Bool?) = await withCheckedContinuation { cont in
            let resumed = LockedFlag()
            let q = DispatchQueue.global(qos: .userInitiated)
            q.asyncAfter(deadline: .now() + 0.45) {
                if resumed.trySet() { cont.resume(returning: ("", "", nil)) }
            }
            getInfoFn(q) { dict in
                guard resumed.trySet() else { return }
                let map = dict as? [String: Any] ?? [:]
                let title = (map["kMRMediaRemoteNowPlayingInfoTitle"] as? String) ?? ""
                let artist = (map["kMRMediaRemoteNowPlayingInfoArtist"] as? String) ?? ""
                let rate = (map["kMRMediaRemoteNowPlayingInfoPlaybackRate"] as? NSNumber)?.doubleValue
                cont.resume(returning: (title, artist, rate.map { $0 > 0.01 }))
            }
        }

        var isPlaying = infoTuple.2 ?? false
        if !infoTuple.0.isEmpty, let getIsPlayingFn {
            let mrPlaying: Bool? = await withCheckedContinuation { cont in
                let resumed = LockedFlag()
                let q = DispatchQueue.global(qos: .userInitiated)
                q.asyncAfter(deadline: .now() + 0.35) {
                    if resumed.trySet() { cont.resume(returning: nil) }
                }
                getIsPlayingFn(q) { playing in
                    guard resumed.trySet() else { return }
                    cont.resume(returning: playing)
                }
            }
            if let mrPlaying { isPlaying = mrPlaying }
        }
        return (infoTuple.0, infoTuple.1, isPlaying)
    }

    // MARK: - Direct Native & Browser Media Scanner (uses NSWorkspace, zero System Events TCC)

    private func runningBundleIds() async -> Set<String> {
        await MainActor.run {
            Set(NSWorkspace.shared.runningApplications.compactMap(\.bundleIdentifier))
        }
    }

    private func scanRunningMediaAppsAndBrowsers() async -> (
        sources: [MediaSourceItem],
        playingIdx: Int?,
        playingTitle: String,
        playingArtist: String
    ) {
        let running = await runningBundleIds()
        var items: [MediaSourceItem] = []
        var playingIdx: Int?
        var playingTitle = ""
        var playingArtist = ""

        if running.contains("com.spotify.client") {
            let res = await queryNativePlayer(appName: "Spotify")
            if let item = res.item {
                if res.isPlaying && playingIdx == nil {
                    playingIdx = items.count
                    playingTitle = item.title
                    playingArtist = item.subtitle ?? ""
                }
                items.append(item)
            }
        }

        if running.contains("com.apple.Music") {
            let res = await queryNativePlayer(appName: "Music")
            if let item = res.item {
                if res.isPlaying && playingIdx == nil {
                    playingIdx = items.count
                    playingTitle = item.title
                    playingArtist = item.subtitle ?? ""
                }
                items.append(item)
            }
        }

        let browsers: [(bundleId: String, appName: String)] = [
            ("com.brave.Browser", "Brave Browser"),
            ("com.google.Chrome", "Google Chrome")
        ]
        for b in browsers where running.contains(b.bundleId) {
            let tabs = await queryChromiumMediaTabs(browserAppName: b.appName)
            for tab in tabs {
                if tab.isPlaying && playingIdx == nil {
                    playingIdx = items.count
                    playingTitle = tab.item.title
                    playingArtist = tab.item.subtitle ?? ""
                }
                items.append(tab.item)
            }
        }

        return (Array(items.prefix(10)), playingIdx, playingTitle, playingArtist)
    }

    private func queryNativePlayer(appName: String) async -> (item: MediaSourceItem?, isPlaying: Bool) {
        let script = """
        tell application "\(appName)"
            set st to (player state as string)
            if st is "stopped" then return ""
            set tName to name of current track
            set aName to artist of current track
            return st & "\t" & tName & "\t" & aName
        end tell
        """
        let raw = await runOsascript(script).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else { return (nil, false) }
        let cols = raw.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
        guard cols.count >= 2 else { return (nil, false) }
        let playing = cols[0].lowercased().contains("playing")
        let title = cleanMediaTitle(cols[1])
        let artist = cols.count >= 3 ? cols[2].trimmingCharacters(in: .whitespacesAndNewlines) : ""
        let item = MediaSourceItem(
            id: "app:\(appName)",
            app: appName,
            title: title.isEmpty ? appName : title,
            subtitle: artist.isEmpty ? nil : artist,
            kind: "app",
            isActive: playing
        )
        return (item, playing)
    }

    private func queryChromiumMediaTabs(browserAppName: String) async -> [(item: MediaSourceItem, isPlaying: Bool)] {
        let script = """
        tell application "\(browserAppName)"
            set outText to ""
            set wIdx to 0
            repeat with w in windows
                set wIdx to wIdx + 1
                set activeIdx to active tab index of w
                set tIdx to 0
                repeat with t in tabs of w
                    set tIdx to tIdx + 1
                    set u to URL of t
                    if u contains "youtube.com/watch" or u contains "music.youtube.com" or u contains "open.spotify.com" or u contains "soundcloud.com" or u contains "twitch.tv/" or u contains "netflix.com/watch" then
                        set isAct to "0"
                        if wIdx is 1 and tIdx is activeIdx then set isAct to "1"
                        set outText to outText & wIdx & "\t" & tIdx & "\t" & isAct & "\t" & (title of t) & "\t" & u & linefeed
                    end if
                end repeat
            end repeat
            return outText
        end tell
        """
        let raw = await runOsascript(script)
        let shortBrowser = browserAppName.replacingOccurrences(of: " Browser", with: "")
        var list: [(MediaSourceItem, Bool)] = []
        for line in raw.split(separator: "\n") {
            let cols = line.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
            guard cols.count >= 5 else { continue }
            let winIdx = cols[0]
            let tabIdx = cols[1]
            let isFrontTab = cols[2] == "1"
            let title = cleanMediaTitle(cols[3])
            let url = cols[4]
            let site = siteLabelForUrl(url)
            let item = MediaSourceItem(
                id: "tab:\(browserAppName):\(winIdx):\(tabIdx)",
                app: "\(shortBrowser) · \(site)",
                title: title.isEmpty ? site : title,
                subtitle: site,
                kind: "browser_tab",
                isActive: isFrontTab
            )
            list.append((item, false))
        }
        return list
    }

    private func switchToNativeApp(_ appName: String) async -> (ok: Bool, message: String) {
        let escaped = appName.replacingOccurrences(of: "\"", with: "\\\"")
        let script = """
        tell application "\(escaped)"
            activate
            try
                play
            end try
        end tell
        """
        _ = await runOsascript(script)
        return (true, "Switched to \(appName)")
    }

    private func switchToBrowserTab(browser: String, windowIndex: Int, tabIndex: Int) async -> (ok: Bool, message: String) {
        let escaped = browser.replacingOccurrences(of: "\"", with: "\\\"")
        let script = """
        tell application "\(escaped)"
            activate
            if (count of windows) >= \(windowIndex) then
                set index of window \(windowIndex) to 1
                set active tab index of window 1 to \(tabIndex)
                try
                    tell active tab of window 1
                        execute javascript "var v = document.querySelector('video,audio'); if (v && v.paused) { v.play(); }"
                    end tell
                end try
            end if
        end tell
        """
        _ = await runOsascript(script)
        return (true, "Switched media tab")
    }

    private func runOsascript(_ script: String) async -> String {
        await withCheckedContinuation { cont in
            DispatchQueue.global(qos: .userInitiated).async {
                let proc = Process()
                proc.executableURL = URL(fileURLWithPath: "/usr/bin/osascript")
                proc.arguments = ["-e", script]
                let pipe = Pipe()
                proc.standardOutput = pipe
                proc.standardError = FileHandle.nullDevice
                do {
                    try proc.run()
                    let data = pipe.fileHandleForReading.readDataToEndOfFile()
                    proc.waitUntilExit()
                    cont.resume(returning: String(data: data, encoding: .utf8) ?? "")
                } catch {
                    cont.resume(returning: "")
                }
            }
        }
    }

    private func cleanMediaTitle(_ raw: String) -> String {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        for suffix in [" - YouTube", " - YouTube Music", " | Spotify", " - SoundCloud", " - Twitch"] {
            if text.hasSuffix(suffix) {
                text = String(text.dropLast(suffix.count)).trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }
        return text
    }

    private func siteLabelForUrl(_ url: String) -> String {
        let lower = url.lowercased()
        if lower.contains("music.youtube.com") { return "YT Music" }
        if lower.contains("youtube.com") { return "YouTube" }
        if lower.contains("spotify.com") { return "Spotify" }
        if lower.contains("soundcloud.com") { return "SoundCloud" }
        if lower.contains("twitch.tv") { return "Twitch" }
        if lower.contains("netflix.com") { return "Netflix" }
        return "Web"
    }
}

private final class LockedFlag: @unchecked Sendable {
    private let lock = NSLock()
    private var set = false

    func trySet() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if set { return false }
        set = true
        return true
    }
}
