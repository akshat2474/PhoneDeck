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
    let artworkUrl: String?
}

/// Bridges macOS MediaRemote.framework + native players (Spotify, Apple Music) + browser media tabs
/// (Brave, Chrome) without touching System Events TCC, including cached YouTube thumbnails & album art.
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
    private var cachedEntries: [ScannedMediaEntry] = []
    private var preferredSourceId: String?
    private var artworkCache: [String: String] = [:]
    private var sourceThumbCache: [String: String] = [:]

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

    /// Refreshes live Now Playing + active media sources + cached cover/thumbnail artwork.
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
        let entries: [ScannedMediaEntry]
        if needSources {
            let found = await scanRunningMediaAppsAndBrowsers()
            lock.withLock {
                cachedEntries = found
                lastSourcesRefresh = Date()
            }
            entries = found
        } else {
            entries = lock.withLock { cachedEntries }
        }

        let (mrRawTitle, mrRawArtist, mrPlaying, mrArtData) = await mrInfo
        let mrTitle = cleanMediaTitle(mrRawTitle)
        let mrArtist = mrRawArtist.trimmingCharacters(in: .whitespacesAndNewlines)

        let preferredId = lock.withLock { preferredSourceId }
        let matchedIdx = resolveActiveIndex(entries: entries, mrTitle: mrTitle, preferredId: preferredId)
        let activeEntry = matchedIdx.flatMap { idx in idx < entries.count ? entries[idx] : nil }

        async let heroArtTask = resolveArtworkBase64(
            mrArtData: mrArtData,
            artworkUrl: activeEntry?.artworkUrl
        )
        async let rowThumbsTask = resolveRowThumbnails(entries: entries, activeIndex: matchedIdx, mrArtData: mrArtData)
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

        let finalTitle = !mrTitle.isEmpty ? mrTitle : (activeEntry?.item.title ?? "")
        let finalArtist = !mrArtist.isEmpty ? mrArtist : (activeEntry?.item.subtitle ?? "")
        let finalSource = activeEntry?.item.app ?? (finalTitle.isEmpty ? "" : "Mac Media")
        let finalPlaying = mrPlaying || (activeEntry?.isPlaying ?? false)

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
            lastNowPlayingRefresh = Date()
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

    // MARK: - Artwork Resolution & Caching

    private func resolveArtworkBase64(mrArtData: Data?, artworkUrl: String?) async -> String? {
        if let rawData = mrArtData, !rawData.isEmpty,
           let compressed = compressImageDataToJpegBase64(rawData, maxDimension: 320) {
            return compressed
        }
        guard let urlStr = artworkUrl, !urlStr.isEmpty else { return nil }
        if let cached = lock.withLock({ artworkCache[urlStr] }) {
            return cached
        }
        guard let url = URL(string: urlStr) else { return nil }
        var req = URLRequest(url: url, timeoutInterval: 2.5)
        req.cachePolicy = .returnCacheDataElseLoad
        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              (resp as? HTTPURLResponse)?.statusCode == 200,
              !data.isEmpty else {
            return nil
        }
        let encoded = compressImageDataToJpegBase64(data, maxDimension: 320) ?? data.base64EncodedString()
        lock.withLock {
            if artworkCache.count >= 24 {
                artworkCache.removeAll(keepingCapacity: true)
            }
            artworkCache[urlStr] = encoded
        }
        return encoded
    }

    private func resolveRowThumbnails(
        entries: [ScannedMediaEntry],
        activeIndex: Int?,
        mrArtData: Data?
    ) async -> [Int: String] {
        let activeFallbackThumb: String? = mrArtData.flatMap { data in
            data.isEmpty ? nil : compressImageDataToJpegBase64(data, maxDimension: 180, quality: 0.72)
        }
        return await withTaskGroup(of: (Int, String?).self, returning: [Int: String].self) { group in
            for (idx, entry) in entries.enumerated() {
                group.addTask { [self] in
                    if let urlStr = entry.artworkUrl, !urlStr.isEmpty {
                        let thumb = await self.fetchThumbnailBase64(urlStr: urlStr, maxDimension: 180, quality: 0.72)
                        return (idx, thumb)
                    }
                    if idx == activeIndex, let activeFallbackThumb {
                        return (idx, activeFallbackThumb)
                    }
                    return (idx, nil)
                }
            }
            var result: [Int: String] = [:]
            for await (idx, thumb) in group {
                if let thumb { result[idx] = thumb }
            }
            return result
        }
    }

    private func fetchThumbnailBase64(urlStr: String, maxDimension: Int, quality: Double) async -> String? {
        if let cached = lock.withLock({ sourceThumbCache[urlStr] }) {
            return cached
        }
        guard let url = URL(string: urlStr) else { return nil }
        var req = URLRequest(url: url, timeoutInterval: 2.0)
        req.cachePolicy = .returnCacheDataElseLoad
        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              (resp as? HTTPURLResponse)?.statusCode == 200,
              !data.isEmpty else {
            return nil
        }
        guard let encoded = compressImageDataToJpegBase64(data, maxDimension: maxDimension, quality: quality) else {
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

    private func compressImageDataToJpegBase64(_ data: Data, maxDimension: Int, quality: Double = 0.78) -> String? {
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

    private func resolveActiveIndex(entries: [ScannedMediaEntry], mrTitle: String, preferredId: String?) -> Int? {
        if !mrTitle.isEmpty,
           let idx = entries.firstIndex(where: {
               $0.item.title.localizedCaseInsensitiveContains(mrTitle) ||
               mrTitle.localizedCaseInsensitiveContains($0.item.title)
           }) {
            return idx
        }
        if let idx = entries.firstIndex(where: \.isPlaying) {
            return idx
        }
        if let pref = preferredId, let idx = entries.firstIndex(where: { $0.item.id == pref }) {
            return idx
        }
        if let idx = entries.firstIndex(where: { $0.item.isActive }) {
            return idx
        }
        return entries.isEmpty ? nil : 0
    }

    // MARK: - MediaRemote

    private func queryMediaRemote() async -> (title: String, artist: String, isPlaying: Bool, artworkData: Data?) {
        guard let getInfoFn else { return ("", "", false, nil) }

        let infoTuple: (String, String, Bool?, Data?) = await withCheckedContinuation { cont in
            let resumed = LockedFlag()
            let q = DispatchQueue.global(qos: .userInitiated)
            q.asyncAfter(deadline: .now() + 0.45) {
                if resumed.trySet() { cont.resume(returning: ("", "", nil, nil)) }
            }
            getInfoFn(q) { dict in
                guard resumed.trySet() else { return }
                let map = dict as? [String: Any] ?? [:]
                let title = (map["kMRMediaRemoteNowPlayingInfoTitle"] as? String) ?? ""
                let artist = (map["kMRMediaRemoteNowPlayingInfoArtist"] as? String) ?? ""
                let rate = (map["kMRMediaRemoteNowPlayingInfoPlaybackRate"] as? NSNumber)?.doubleValue
                let artData = map["kMRMediaRemoteNowPlayingInfoArtworkData"] as? Data
                cont.resume(returning: (title, artist, rate.map { $0 > 0.01 }, artData))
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
        return (infoTuple.0, infoTuple.1, isPlaying, infoTuple.3)
    }

    // MARK: - Direct Native & Browser Media Scanner

    private func runningBundleIds() async -> Set<String> {
        await MainActor.run {
            Set(NSWorkspace.shared.runningApplications.compactMap(\.bundleIdentifier))
        }
    }

    private func scanRunningMediaAppsAndBrowsers() async -> [ScannedMediaEntry] {
        let running = await runningBundleIds()
        var entries: [ScannedMediaEntry] = []

        if running.contains("com.spotify.client"), let spotify = await querySpotify() {
            entries.append(spotify)
        }
        if running.contains("com.apple.Music"), let music = await queryAppleMusic() {
            entries.append(music)
        }

        let browsers: [(bundleId: String, appName: String)] = [
            ("com.brave.Browser", "Brave Browser"),
            ("com.google.Chrome", "Google Chrome")
        ]
        for b in browsers where running.contains(b.bundleId) {
            entries.append(contentsOf: await queryChromiumMediaTabs(browserAppName: b.appName))
        }
        return Array(entries.prefix(10))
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
            artworkUrl: nil
        )
    }

    private func queryChromiumMediaTabs(browserAppName: String) async -> [ScannedMediaEntry] {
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
                    if u contains "youtube.com/watch" or u contains "youtube.com/shorts/" or u contains "music.youtube.com" or u contains "open.spotify.com" or u contains "soundcloud.com" or u contains "twitch.tv/" or u contains "netflix.com/watch" then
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
            list.append(ScannedMediaEntry(
                item: MediaSourceItem(
                    id: "tab:\(browserAppName):\(winIdx):\(tabIdx)",
                    app: "\(shortBrowser) · \(site)",
                    title: title.isEmpty ? site : title,
                    subtitle: site,
                    kind: "browser_tab",
                    isActive: isFrontTab
                ),
                isPlaying: false,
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
