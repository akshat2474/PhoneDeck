import AppKit
import ApplicationServices
import CoreAudio
import Foundation

/// Live Now Playing snapshot cached off-MainActor for instant (<0.1ms) reads by SystemControlState.
public struct MediaSnapshot: Sendable, Equatable {
    public let title: String
    public let artist: String
    public let source: String
    public let isPlaying: Bool
    public let sources: [MediaSourceItem]
    public let artworkBase64: String?

    public static let empty = MediaSnapshot(
        title: "",
        artist: "",
        source: "",
        isPlaying: false,
        sources: [],
        artworkBase64: nil
    )
}

private struct ScannedMediaEntry: Sendable {
    let item: MediaSourceItem
    let isPlaying: Bool
    let isFrontTab: Bool
    let artworkUrl: String?
}

/// Bridges native players (Spotify, Apple Music) and Chromium browser media tabs (Brave, Chrome)
/// using 100% public macOS APIs:
/// - Pruned AXUIElement tab-strip inspection for exact per-tab "Audio playing" detection (~20ms)
/// - CoreAudio kAudioHardwarePropertyProcessObjectList output activity fallback (<0.2ms)
/// - Single-flight serialized refreshes to prevent Playing/Paused race oscillation
/// - Cached YouTube thumbnails and Spotify album artwork
public final class MacMediaBridge: @unchecked Sendable {
    public static let shared = MacMediaBridge()

    private let lock = NSLock()
    private var cachedSnapshot: MediaSnapshot = .empty
    private var lastRefreshDate = Date.distantPast
    private var refreshInFlight = false
    private var preferredSourceId: String?
    private var lastObservedFrontTabId: String?
    private var artworkCache: [String: String] = [:]
    private var sourceThumbCache: [String: String] = [:]

    private init() {}

    public func currentSnapshot() -> MediaSnapshot {
        lock.lock()
        defer { lock.unlock() }
        return cachedSnapshot
    }

    /// Refreshes live Now Playing, active media sources, and cached artwork.
    /// Single-flight guarded so overlapping telemetry ticks and button taps can never race or oscillate.
    public func refresh(forceSources: Bool = false) async -> MediaSnapshot {
        if forceSources {
            await waitForInFlightIfNeeded()
        }

        let shouldRun: Bool = lock.withLock {
            if refreshInFlight { return false }
            let elapsed = Date().timeIntervalSince(lastRefreshDate)
            if !forceSources && elapsed < 1.0 { return false }
            refreshInFlight = true
            return true
        }
        guard shouldRun else {
            return currentSnapshot()
        }
        defer {
            lock.withLock {
                refreshInFlight = false
                lastRefreshDate = Date()
            }
        }

        let entries = await scanRunningMediaAppsAndBrowsers()
        let matchedIdx = resolveActiveIndex(entries: entries)
        let activeEntry = matchedIdx.flatMap { idx in idx < entries.count ? entries[idx] : nil }

        async let heroArtTask = resolveHeroArtworkBase64(artworkUrl: activeEntry?.artworkUrl)
        async let rowThumbsTask = resolveRowThumbnails(entries: entries)
        let (artworkBase64, rowThumbs) = await (heroArtTask, rowThumbsTask)

        let taggedSources: [MediaSourceItem] = entries.enumerated().map { idx, entry in
            MediaSourceItem(
                id: entry.item.id,
                app: entry.item.app,
                title: entry.item.title,
                subtitle: entry.item.subtitle,
                kind: entry.item.kind,
                isActive: idx == matchedIdx,
                artworkBase64: rowThumbs[idx]
            )
        }

        let finalTitle = activeEntry?.item.title ?? ""
        let finalArtist = activeEntry?.item.subtitle ?? ""
        let finalSource = activeEntry?.item.app ?? ""
        let finalPlaying = activeEntry?.isPlaying ?? false

        let snap = MediaSnapshot(
            title: finalTitle,
            artist: finalArtist,
            source: finalSource,
            isPlaying: finalPlaying,
            sources: taggedSources,
            artworkBase64: artworkBase64
        )
        lock.withLock {
            cachedSnapshot = snap
        }
        return snap
    }

    /// Switches active playback to a selected native player or browser media tab.
    public func switchToSource(id: String) async -> (ok: Bool, message: String) {
        lock.withLock { preferredSourceId = id }
        if id.hasPrefix("app:") {
            return await switchToNativeApp(String(id.dropFirst(4)))
        }
        if id.hasPrefix("tab:") {
            let parts = id.split(separator: ":", maxSplits: 3).map(String.init)
            if parts.count == 4, let winIdx = Int(parts[2]), let tabIdx = Int(parts[3]) {
                return await switchToBrowserTab(browser: parts[1], windowIndex: winIdx, tabIndex: tabIdx)
            }
        }
        return (false, "Unknown media source")
    }

    private func waitForInFlightIfNeeded() async {
        for _ in 0..<25 {
            let busy = lock.withLock { refreshInFlight }
            if !busy { return }
            try? await Task.sleep(for: .milliseconds(30))
        }
    }

    // MARK: - Active Source Resolution (Auto-follows newly playing & focused media)

    private func resolveActiveIndex(entries: [ScannedMediaEntry]) -> Int? {
        guard !entries.isEmpty else { return nil }

        // 1. Any actively playing source ALWAYS wins immediately and replaces stale preferredSourceId.
        if let playingIdx = entries.firstIndex(where: \.isPlaying) {
            let playingId = entries[playingIdx].item.id
            lock.withLock {
                preferredSourceId = playingId
                if entries[playingIdx].isFrontTab {
                    lastObservedFrontTabId = playingId
                }
            }
            return playingIdx
        }

        // 2. If the user switched to a different media tab directly on Mac, follow that tab.
        let currentFrontTabId = entries.first(where: \.isFrontTab)?.item.id
        let frontChanged: Bool = lock.withLock {
            let changed = currentFrontTabId != nil && currentFrontTabId != lastObservedFrontTabId
            if let currentFrontTabId {
                lastObservedFrontTabId = currentFrontTabId
            }
            if changed {
                preferredSourceId = currentFrontTabId
            }
            return changed
        }
        if frontChanged, let frontId = currentFrontTabId,
           let idx = entries.firstIndex(where: { $0.item.id == frontId }) {
            return idx
        }

        // 3. Otherwise stay steadily on the last active/selected source so paused media never jumps.
        let pref = lock.withLock { preferredSourceId }
        if let pref, let idx = entries.firstIndex(where: { $0.item.id == pref }) {
            return idx
        }
        if let frontIdx = entries.firstIndex(where: \.isFrontTab) {
            return frontIdx
        }
        return 0
    }

    // MARK: - Artwork Resolution & Caching

    private func resolveHeroArtworkBase64(artworkUrl: String?) async -> String? {
        guard let urlStr = artworkUrl, !urlStr.isEmpty else { return nil }
        if let cached = lock.withLock({ artworkCache[urlStr] }) {
            return cached
        }
        guard let encoded = await downloadAndCompressImage(urlStr: urlStr, maxDimension: 320, quality: 0.78) else {
            return nil
        }
        lock.withLock {
            if artworkCache.count >= 24 {
                artworkCache.removeAll(keepingCapacity: true)
            }
            artworkCache[urlStr] = encoded
        }
        return encoded
    }

    private func resolveRowThumbnails(entries: [ScannedMediaEntry]) async -> [Int: String] {
        await withTaskGroup(of: (Int, String?).self, returning: [Int: String].self) { group in
            for (idx, entry) in entries.enumerated() {
                guard let urlStr = entry.artworkUrl, !urlStr.isEmpty else { continue }
                group.addTask { [self] in
                    let thumb = await self.fetchCachedRowThumb(urlStr: urlStr)
                    return (idx, thumb)
                }
            }
            var result: [Int: String] = [:]
            for await (idx, thumb) in group {
                if let thumb { result[idx] = thumb }
            }
            return result
        }
    }

    private func fetchCachedRowThumb(urlStr: String) async -> String? {
        if let cached = lock.withLock({ sourceThumbCache[urlStr] }) {
            return cached
        }
        guard let encoded = await downloadAndCompressImage(urlStr: urlStr, maxDimension: 180, quality: 0.72) else {
            return nil
        }
        lock.withLock {
            if sourceThumbCache.count >= 48 {
                sourceThumbCache.removeAll(keepingCapacity: true)
            }
            sourceThumbCache[urlStr] = encoded
        }
        return encoded
    }

    private func downloadAndCompressImage(urlStr: String, maxDimension: Int, quality: Double) async -> String? {
        guard let url = URL(string: urlStr) else { return nil }
        var req = URLRequest(url: url, timeoutInterval: 2.0)
        req.cachePolicy = .returnCacheDataElseLoad
        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              (resp as? HTTPURLResponse)?.statusCode == 200,
              !data.isEmpty else {
            return nil
        }
        return compressImageDataToJpegBase64(data, maxDimension: maxDimension, quality: quality)
    }

    private func compressImageDataToJpegBase64(_ data: Data, maxDimension: Int, quality: Double) -> String? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let cgImage = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
            return nil
        }
        let srcW = cgImage.width
        let srcH = cgImage.height
        guard srcW > 0, srcH > 0 else { return nil }

        let scale = min(1.0, Double(maxDimension) / Double(max(srcW, srcH)))
        let dstW = max(1, Int((Double(srcW) * scale).rounded()))
        let dstH = max(1, Int((Double(srcH) * scale).rounded()))
        let cs = CGColorSpace(name: CGColorSpace.sRGB)!
        guard let ctx = CGContext(
            data: nil,
            width: dstW,
            height: dstH,
            bitsPerComponent: 8,
            bytesPerRow: 0,
            space: cs,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else {
            return nil
        }
        ctx.interpolationQuality = .high
        ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: dstW, height: dstH))
        guard let scaled = ctx.makeImage() else { return nil }
        let rep = NSBitmapImageRep(cgImage: scaled)
        guard let jpeg = rep.representation(using: .jpeg, properties: [.compressionFactor: quality]) else {
            return nil
        }
        return jpeg.base64EncodedString()
    }

    // MARK: - Native & Browser Media Scanner (Public APIs only)

    private func runningAppPids() async -> [String: pid_t] {
        await MainActor.run {
            var map: [String: pid_t] = [:]
            for app in NSWorkspace.shared.runningApplications {
                if let bid = app.bundleIdentifier {
                    map[bid] = app.processIdentifier
                }
            }
            return map
        }
    }

    private func scanRunningMediaAppsAndBrowsers() async -> [ScannedMediaEntry] {
        let running = await runningAppPids()
        let axTrusted = PermissionChecker.isAccessibilityTrusted()
        let activeAudioBundles = axTrusted ? Set<String>() : queryCoreAudioRunningBundleIds()
        var entries: [ScannedMediaEntry] = []

        if running["com.spotify.client"] != nil, let spotify = await querySpotify() {
            entries.append(spotify)
        }
        if running["com.apple.Music"] != nil, let music = await queryAppleMusic() {
            entries.append(music)
        }

        let browsers: [(bundleId: String, appName: String)] = [
            ("com.brave.Browser", "Brave Browser"),
            ("com.google.Chrome", "Google Chrome")
        ]
        for b in browsers {
            guard let pid = running[b.bundleId] else { continue }
            let axPlayingTitles = axTrusted ? await findChromiumPlayingTabTitles(pid: pid) : []
            let coreAudioActive = activeAudioBundles.contains { $0.lowercased().hasPrefix(b.bundleId.lowercased()) }
            let browserEntries = await queryChromiumMediaTabs(
                browserAppName: b.appName,
                axTrusted: axTrusted,
                axPlayingTitles: axPlayingTitles,
                coreAudioActive: coreAudioActive
            )
            entries.append(contentsOf: browserEntries)
        }
        return Array(entries.prefix(10))
    }

    /// Uses macOS 14.2+ public CoreAudio Process Object List to identify bundles currently outputting audio.
    private func queryCoreAudioRunningBundleIds() -> Set<String> {
        var propSize: UInt32 = 0
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyProcessObjectList,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        guard AudioObjectGetPropertyDataSize(AudioObjectID(kAudioObjectSystemObject), &addr, 0, nil, &propSize) == noErr,
              propSize > 0 else {
            return []
        }
        let count = Int(propSize) / MemoryLayout<AudioObjectID>.size
        var objs = [AudioObjectID](repeating: 0, count: count)
        guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &addr, 0, nil, &propSize, &objs) == noErr else {
            return []
        }

        var active: Set<String> = []
        for obj in objs {
            var runningOut: UInt32 = 0
            var runSize = UInt32(MemoryLayout<UInt32>.size)
            var runAddr = AudioObjectPropertyAddress(
                mSelector: kAudioProcessPropertyIsRunningOutput,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            guard AudioObjectGetPropertyData(obj, &runAddr, 0, nil, &runSize, &runningOut) == noErr,
                  runningOut != 0 else {
                continue
            }
            var bidRef: Unmanaged<CFString>?
            var bidSize = UInt32(MemoryLayout<Unmanaged<CFString>?>.size)
            var bidAddr = AudioObjectPropertyAddress(
                mSelector: kAudioProcessPropertyBundleID,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            if AudioObjectGetPropertyData(obj, &bidAddr, 0, nil, &bidSize, &bidRef) == noErr,
               let bid = bidRef?.takeRetainedValue() as String?, !bid.isEmpty {
                active.insert(bid)
            }
        }
        return active
    }

    /// Pruned AXUIElement walk over Chromium's tab strip (skips web DOM & toolbars) to find exact tabs
    /// currently displaying Chromium's "Audio playing" state.
    private func findChromiumPlayingTabTitles(pid: pid_t) async -> [String] {
        await withCheckedContinuation { cont in
            DispatchQueue.global(qos: .userInitiated).async {
                let axApp = AXUIElementCreateApplication(pid)
                var playingTitles: [String] = []
                var winsRef: CFTypeRef?
                if AXUIElementCopyAttributeValue(axApp, kAXWindowsAttribute as CFString, &winsRef) == .success,
                   let windows = winsRef as? [AXUIElement] {
                    for win in windows {
                        Self.collectPlayingTabs(in: win, depth: 0, into: &playingTitles)
                    }
                }
                cont.resume(returning: playingTitles)
            }
        }
    }

    private static func collectPlayingTabs(in element: AXUIElement, depth: Int, into results: inout [String]) {
        if depth > 9 { return }
        var roleRef: CFTypeRef?
        guard AXUIElementCopyAttributeValue(element, kAXRoleAttribute as CFString, &roleRef) == .success,
              let role = roleRef as? String else {
            return
        }
        if role == "AXWebArea" || role == "AXScrollArea" || role == "AXToolbar" || role == "AXMenuBar" {
            return
        }
        if role == "AXRadioButton" {
            var titleRef: CFTypeRef?
            if AXUIElementCopyAttributeValue(element, kAXTitleAttribute as CFString, &titleRef) == .success,
               let title = titleRef as? String,
               title.localizedCaseInsensitiveContains("Audio playing") {
                results.append(title)
            }
            return
        }
        var childrenRef: CFTypeRef?
        if AXUIElementCopyAttributeValue(element, kAXChildrenAttribute as CFString, &childrenRef) == .success,
           let children = childrenRef as? [AXUIElement] {
            for child in children {
                collectPlayingTabs(in: child, depth: depth + 1, into: &results)
            }
        }
    }

    private func normalizeAxTabTitle(_ raw: String) -> String {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        for marker in [" – Audio playing", " - Audio playing", " – Audio muted", " - Audio muted", " - Memory usage", " - Inactive tab"] {
            if let range = text.range(of: marker, options: .caseInsensitive) {
                text = String(text[..<range.lowerBound])
            }
        }
        return cleanMediaTitle(text)
    }

    private func querySpotify() async -> ScannedMediaEntry? {
        let script = """
        tell application "Spotify"
            set st to (player state as string)
            if st is "stopped" then return ""
            set tName to name of current track
            set aName to artist of current track
            set artUrl to artwork url of current track
            return st & "\t" & tName & "\t" & aName & "\t" & artUrl
        end tell
        """
        let raw = await runOsascript(script).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else { return nil }
        let cols = raw.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
        guard cols.count >= 2 else { return nil }
        let playing = cols[0].lowercased().contains("playing")
        let title = cleanMediaTitle(cols[1])
        let artist = cols.count >= 3 ? cols[2].trimmingCharacters(in: .whitespacesAndNewlines) : ""
        let artUrl = cols.count >= 4 ? cols[3].trimmingCharacters(in: .whitespacesAndNewlines) : nil
        return ScannedMediaEntry(
            item: MediaSourceItem(
                id: "app:Spotify",
                app: "Spotify",
                title: title.isEmpty ? "Spotify" : title,
                subtitle: artist.isEmpty ? nil : artist,
                kind: "app",
                isActive: playing
            ),
            isPlaying: playing,
            isFrontTab: false,
            artworkUrl: artUrl?.isEmpty == true ? nil : artUrl
        )
    }

    private func queryAppleMusic() async -> ScannedMediaEntry? {
        let script = """
        tell application "Music"
            set st to (player state as string)
            if st is "stopped" then return ""
            set tName to name of current track
            set aName to artist of current track
            return st & "\t" & tName & "\t" & aName
        end tell
        """
        let raw = await runOsascript(script).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else { return nil }
        let cols = raw.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
        guard cols.count >= 2 else { return nil }
        let playing = cols[0].lowercased().contains("playing")
        let title = cleanMediaTitle(cols[1])
        let artist = cols.count >= 3 ? cols[2].trimmingCharacters(in: .whitespacesAndNewlines) : ""
        return ScannedMediaEntry(
            item: MediaSourceItem(
                id: "app:Music",
                app: "Music",
                title: title.isEmpty ? "Music" : title,
                subtitle: artist.isEmpty ? nil : artist,
                kind: "app",
                isActive: playing
            ),
            isPlaying: playing,
            isFrontTab: false,
            artworkUrl: nil
        )
    }

    private func queryChromiumMediaTabs(
        browserAppName: String,
        axTrusted: Bool,
        axPlayingTitles: [String],
        coreAudioActive: Bool
    ) async -> [ScannedMediaEntry] {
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
                    if u contains "youtube.com/watch" or u contains "youtube.com/shorts/" or u contains "music.youtube.com" or u contains "open.spotify.com" or u contains "soundcloud.com" or u contains "twitch.tv/" or u contains "netflix.com/watch" or u contains "vimeo.com/" then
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
        let normalizedPlaying = axPlayingTitles.map { normalizeAxTabTitle($0).lowercased() }

        var list: [ScannedMediaEntry] = []
        for line in raw.split(separator: "\n") {
            let cols = line.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
            guard cols.count >= 5 else { continue }
            let winIdx = cols[0]
            let tabIdx = cols[1]
            let isFrontTab = cols[2] == "1"
            let title = cleanMediaTitle(cols[3])
            let url = cols[4]
            let site = siteLabelForUrl(url)
            let thumbUrl = youtubeThumbnailUrl(from: url)

            let lowerTitle = title.lowercased()
            let tabPlaying: Bool
            if axTrusted {
                tabPlaying = !lowerTitle.isEmpty && normalizedPlaying.contains { playing in
                    playing == lowerTitle || playing.contains(lowerTitle) || lowerTitle.contains(playing)
                }
            } else {
                tabPlaying = isFrontTab && coreAudioActive
            }

            list.append(ScannedMediaEntry(
                item: MediaSourceItem(
                    id: "tab:\(browserAppName):\(winIdx):\(tabIdx)",
                    app: "\(shortBrowser) · \(site)",
                    title: title.isEmpty ? site : title,
                    subtitle: site,
                    kind: "browser_tab",
                    isActive: tabPlaying || isFrontTab
                ),
                isPlaying: tabPlaying,
                isFrontTab: isFrontTab,
                artworkUrl: thumbUrl
            ))
        }
        return list
    }

    private func youtubeThumbnailUrl(from rawUrl: String) -> String? {
        guard let comps = URLComponents(string: rawUrl),
              let host = comps.host?.lowercased() else { return nil }
        if host.contains("youtube.com") {
            if let v = comps.queryItems?.first(where: { $0.name == "v" })?.value, !v.isEmpty {
                return "https://i.ytimg.com/vi/\(v)/mqdefault.jpg"
            }
            if comps.path.hasPrefix("/shorts/") {
                let id = String(comps.path.dropFirst("/shorts/".count)).split(separator: "/").first.map(String.init)
                if let id, !id.isEmpty {
                    return "https://i.ytimg.com/vi/\(id)/mqdefault.jpg"
                }
            }
        } else if host == "youtu.be" {
            let id = comps.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            if !id.isEmpty {
                return "https://i.ytimg.com/vi/\(id)/mqdefault.jpg"
            }
        }
        return nil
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
        for suffix in [" - YouTube", " - YouTube Music", " | Spotify", " - SoundCloud", " - Twitch", " - Vimeo"] {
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
        if lower.contains("vimeo.com") { return "Vimeo" }
        return "Web"
    }
}
