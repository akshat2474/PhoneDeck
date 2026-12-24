import Foundation

/// Execution spec for a trusted local action configured in profiles.json.
public struct KeystrokeSpec: Codable, Sendable, Equatable {
    public let key: String
    public let modifiers: [String] // "cmd", "shift", "opt", "ctrl"
    public let chord: KeystrokeChordStep?

    public init(key: String, modifiers: [String] = [], chord: KeystrokeChordStep? = nil) {
        self.key = key
        self.modifiers = modifiers
        self.chord = chord
    }
}

public struct KeystrokeChordStep: Codable, Sendable, Equatable {
    public let key: String
    public let modifiers: [String]

    public init(key: String, modifiers: [String] = []) {
        self.key = key
        self.modifiers = modifiers
    }
}

public struct ConfiguredAction: Codable, Sendable, Equatable {
    public let action: DeckAction
    public let keystroke: KeystrokeSpec?
    public let appleScript: String?
    public let shellCommand: String?

    public init(
        action: DeckAction,
        keystroke: KeystrokeSpec? = nil,
        appleScript: String? = nil,
        shellCommand: String? = nil
    ) {
        self.action = action
        self.keystroke = keystroke
        self.appleScript = appleScript
        self.shellCommand = shellCommand
    }
}

public struct ConfiguredProfile: Codable, Sendable, Equatable {
    public let id: String
    public let name: String
    public let accentHex: String
    public let bundleIds: [String]
    public let columns: Int
    public let actions: [ConfiguredAction]

    public var wireProfile: DeckProfile {
        DeckProfile(
            id: id,
            name: name,
            accentHex: accentHex,
            bundleIds: bundleIds,
            columns: columns,
            actions: actions.map(\.action)
        )
    }
}

public struct ProfilesFile: Codable, Sendable, Equatable {
    public let version: Int
    public let profiles: [ConfiguredProfile]
}

/// Manages context-aware profiles loaded from ~/.config/phonedeck/profiles.json with hot-reload.
public actor ProfileStore {
    public nonisolated let configURL: URL
    private var profiles: [ConfiguredProfile]
    private var lastLoadedData: Data?
    private var dirSource: DispatchSourceFileSystemObject?
    private var fileSource: DispatchSourceFileSystemObject?
    private var debounceTask: Task<Void, Never>?
    private var onChangeHandler: (@Sendable () -> Void)?

    public init(configURL: URL? = nil, useDefaultsOnly: Bool = false) {
        let defaultURL = FileManager.default.homeDirectoryForCurrentUser
            .appendingPathComponent(".config/phonedeck/profiles.json")
        self.configURL = configURL ?? defaultURL
        if useDefaultsOnly {
            self.profiles = Self.defaultProfiles()
            self.lastLoadedData = nil
        } else {
            self.profiles = Self.loadOrSeed(at: self.configURL)
            self.lastLoadedData = try? Data(contentsOf: self.configURL)
        }
    }

    public func allWireProfiles() -> [DeckProfile] {
        profiles.map(\.wireProfile)
    }

    public func matchProfile(forBundleId bundleId: String) -> DeckProfile {
        let lower = bundleId.lowercased()
        if let exact = profiles.first(where: { profile in
            profile.bundleIds.contains { $0.lowercased() == lower }
        }) {
            return exact.wireProfile
        }
        return (profiles.first(where: { $0.id == "global" }) ?? Self.defaultProfiles().last!).wireProfile
    }

    public func lookupAction(profileId: String, actionId: String) -> ConfiguredAction? {
        if let profile = profiles.first(where: { $0.id == profileId }),
           let found = profile.actions.first(where: { $0.action.id == actionId }) {
            return found
        }
        for profile in profiles {
            if let found = profile.actions.first(where: { $0.action.id == actionId }) {
                return found
            }
        }
        return nil
    }

    public func reload() {
        profiles = Self.loadOrSeed(at: configURL)
    }

    public func startWatching(onChange: @escaping @Sendable () -> Void) {
        stopWatching()
        onChangeHandler = onChange
        armDirectoryWatcher()
        armFileWatcher()
    }

    public func stopWatching() {
        debounceTask?.cancel()
        debounceTask = nil
        fileSource?.cancel()
        fileSource = nil
        dirSource?.cancel()
        dirSource = nil
    }

    private func armDirectoryWatcher() {
        let dirPath = configURL.deletingLastPathComponent().path
        let dirFd = open(dirPath, O_EVTONLY)
        guard dirFd >= 0 else { return }

        let source = DispatchSource.makeFileSystemObjectSource(
            fileDescriptor: dirFd,
            eventMask: [.write, .rename, .delete, .extend],
            queue: DispatchQueue.global(qos: .utility)
        )
        source.setEventHandler { [weak self] in
            Task { await self?.scheduleReload(rearmFile: true) }
        }
        source.setCancelHandler {
            close(dirFd)
        }
        source.resume()
        dirSource = source
    }

    private func armFileWatcher() {
        fileSource?.cancel()
        fileSource = nil

        let fd = open(configURL.path, O_EVTONLY)
        guard fd >= 0 else { return }

        let source = DispatchSource.makeFileSystemObjectSource(
            fileDescriptor: fd,
            eventMask: [.write, .rename, .delete, .attrib, .revoke],
            queue: DispatchQueue.global(qos: .utility)
        )
        source.setEventHandler { [weak self] in
            Task { await self?.scheduleReload(rearmFile: true) }
        }
        source.setCancelHandler {
            close(fd)
        }
        source.resume()
        fileSource = source
    }

    private func scheduleReload(rearmFile: Bool) {
        debounceTask?.cancel()
        debounceTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(60))
            guard !Task.isCancelled else { return }
            await self?.handleFileChanged(rearmFile: rearmFile)
        }
    }

    private func handleFileChanged(rearmFile: Bool) {
        if rearmFile {
            armFileWatcher()
        }
        let currentData = try? Data(contentsOf: configURL)
        guard let currentData, currentData != lastLoadedData else { return }
        lastLoadedData = currentData
        reload()
        onChangeHandler?()
    }

    private static func loadOrSeed(at url: URL) -> [ConfiguredProfile] {
        if let data = try? Data(contentsOf: url),
           let decoded = try? JSONDecoder().decode(ProfilesFile.self, from: data),
           !decoded.profiles.isEmpty {
            return decoded.profiles
        }
        let defaults = defaultProfiles()
        let file = ProfilesFile(version: 1, profiles: defaults)
        let fm = FileManager.default
        try? fm.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        if let data = try? encoder.encode(file) {
            try? data.write(to: url, options: .atomic)
        }
        return defaults
    }

    public static func defaultProfiles() -> [ConfiguredProfile] {
        [
            xcodeProfile(),
            codeIdeProfile(),
            browserProfile(),
            discordProfile(),
            globalProfile()
        ]
    }

    private static func xcodeProfile() -> ConfiguredProfile {
        ConfiguredProfile(
            id: "xcode",
            name: "Xcode",
            accentHex: "#38BDF8",
            bundleIds: ["com.apple.dt.Xcode"],
            columns: 4,
            actions: [
                ConfiguredAction(
                    action: DeckAction(id: "xcode.run", label: "Run", subtitle: "⌘R", icon: "play", accentHex: "#22C55E", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "r", modifiers: ["cmd"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "xcode.test", label: "Test", subtitle: "⌘U", icon: "flask", accentHex: "#A855F7", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "u", modifiers: ["cmd"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "xcode.git_diff", label: "Git Diff", subtitle: "⌘2", icon: "git_diff", accentHex: "#F59E0B", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "2", modifiers: ["cmd"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "dev.kill_port", label: "Kill Port", subtitle: "lsof", icon: "skull", accentHex: "#EF4444", kind: .killPortPicker)
                ),
                ConfiguredAction(
                    action: DeckAction(id: "dev.toggle_sim", label: "Simulator", subtitle: "iOS", icon: "smartphone", accentHex: "#06B6D4", kind: .toggleSimulator, isToggle: true)
                ),
                ConfiguredAction(
                    action: DeckAction(id: "xcode.stop", label: "Stop", subtitle: "⌘.", icon: "stop", accentHex: "#F43F5E", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: ".", modifiers: ["cmd"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "xcode.clean", label: "Clean", subtitle: "⌘⇧K", icon: "broom", accentHex: "#FB923C", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "k", modifiers: ["cmd", "shift"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "xcode.build", label: "Build", subtitle: "⌘B", icon: "hammer", accentHex: "#38BDF8", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "b", modifiers: ["cmd"])
                )
            ]
        )
    }

    private static func codeIdeProfile() -> ConfiguredProfile {
        ConfiguredProfile(
            id: "ide_code",
            name: "Antigravity / Code",
            accentHex: "#60A5FA",
            bundleIds: ["com.google.antigravity", "com.google.antigravity-ide", "com.microsoft.VSCode"],
            columns: 4,
            actions: [
                ConfiguredAction(
                    action: DeckAction(id: "code.run", label: "Run", subtitle: "F5", icon: "play", accentHex: "#22C55E", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "f5", modifiers: [])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "code.test", label: "Test", subtitle: "⌘; A", icon: "flask", accentHex: "#A855F7", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: ";", modifiers: ["cmd"], chord: KeystrokeChordStep(key: "a", modifiers: []))
                ),
                ConfiguredAction(
                    action: DeckAction(id: "code.git_diff", label: "Git Diff", subtitle: "⌃⇧G", icon: "git_diff", accentHex: "#F59E0B", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "g", modifiers: ["ctrl", "shift"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "dev.kill_port", label: "Kill Port", subtitle: "lsof", icon: "skull", accentHex: "#EF4444", kind: .killPortPicker)
                ),
                ConfiguredAction(
                    action: DeckAction(id: "dev.toggle_sim", label: "Simulator", subtitle: "iOS", icon: "smartphone", accentHex: "#06B6D4", kind: .toggleSimulator, isToggle: true)
                ),
                ConfiguredAction(
                    action: DeckAction(id: "code.terminal", label: "Terminal", subtitle: "⌃`", icon: "terminal", accentHex: "#10B981", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "`", modifiers: ["ctrl"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "code.palette", label: "Commands", subtitle: "⌘⇧P", icon: "command", accentHex: "#818CF8", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "p", modifiers: ["cmd", "shift"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "code.format", label: "Format", subtitle: "⌥⇧F", icon: "sparkles", accentHex: "#38BDF8", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "f", modifiers: ["opt", "shift"])
                )
            ]
        )
    }

    private static func browserProfile() -> ConfiguredProfile {
        ConfiguredProfile(
            id: "browser",
            name: "Brave / Chrome",
            accentHex: "#FB923C",
            bundleIds: ["com.brave.Browser", "com.google.Chrome"],
            columns: 4,
            actions: [
                ConfiguredAction(
                    action: DeckAction(id: "browser.mute_tab", label: "Mute Tab", subtitle: "Tab Audio", icon: "volume_off", accentHex: "#F59E0B", kind: .browserMuteTab, isToggle: true)
                ),
                ConfiguredAction(
                    action: DeckAction(id: "browser.devtools", label: "DevTools", subtitle: "⌘⌥I", icon: "code", accentHex: "#38BDF8", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "i", modifiers: ["cmd", "opt"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "browser.screenshot", label: "Screenshot", subtitle: "Clip+Desk", icon: "camera", accentHex: "#A855F7", kind: .screenshot)
                ),
                ConfiguredAction(
                    action: DeckAction(id: "browser.copy_url", label: "Copy URL", subtitle: "Active Tab", icon: "link", accentHex: "#22C55E", kind: .browserCopyUrl)
                ),
                ConfiguredAction(
                    action: DeckAction(id: "browser.reopen_tab", label: "Reopen", subtitle: "⌘⇧T", icon: "undo", accentHex: "#60A5FA", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "t", modifiers: ["cmd", "shift"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "browser.hard_reload", label: "Hard Reload", subtitle: "⌘⇧R", icon: "refresh", accentHex: "#10B981", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "r", modifiers: ["cmd", "shift"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "browser.new_tab", label: "New Tab", subtitle: "⌘T", icon: "plus", accentHex: "#E2E8F0", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "t", modifiers: ["cmd"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "browser.close_tab", label: "Close Tab", subtitle: "⌘W", icon: "close", accentHex: "#EF4444", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "w", modifiers: ["cmd"])
                )
            ]
        )
    }

    private static func discordProfile() -> ConfiguredProfile {
        ConfiguredProfile(
            id: "discord",
            name: "Discord",
            accentHex: "#818CF8",
            bundleIds: ["com.hnc.Discord"],
            columns: 4,
            actions: [
                ConfiguredAction(
                    action: DeckAction(id: "discord.mute", label: "Mute", subtitle: "⌘⇧M", icon: "mic_off", accentHex: "#EF4444", kind: .keystroke, isToggle: true),
                    keystroke: KeystrokeSpec(key: "m", modifiers: ["cmd", "shift"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "discord.deafen", label: "Deafen", subtitle: "⌘⇧D", icon: "headphones_off", accentHex: "#F59E0B", kind: .keystroke, isToggle: true),
                    keystroke: KeystrokeSpec(key: "d", modifiers: ["cmd", "shift"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "discord.soundboard", label: "Soundboard", subtitle: "⌘⇧S", icon: "music", accentHex: "#A855F7", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "s", modifiers: ["cmd", "shift"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "discord.quick_switch", label: "Switcher", subtitle: "⌘K", icon: "search", accentHex: "#818CF8", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "k", modifiers: ["cmd"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "discord.mark_read", label: "Mark Read", subtitle: "⇧Esc", icon: "check", accentHex: "#22C55E", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "escape", modifiers: ["shift"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "discord.answer", label: "Answer", subtitle: "⌘↵", icon: "phone", accentHex: "#10B981", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "return", modifiers: ["cmd"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "sys.screenshot", label: "Screenshot", subtitle: "Clip+Desk", icon: "camera", accentHex: "#38BDF8", kind: .screenshot)
                ),
                ConfiguredAction(
                    action: DeckAction(id: "dev.kill_port", label: "Kill Port", subtitle: "lsof", icon: "skull", accentHex: "#F43F5E", kind: .killPortPicker)
                )
            ]
        )
    }

    private static func globalProfile() -> ConfiguredProfile {
        ConfiguredProfile(
            id: "global",
            name: "Mac Deck",
            accentHex: "#10B981",
            bundleIds: [],
            columns: 4,
            actions: [
                ConfiguredAction(
                    action: DeckAction(id: "sys.screenshot", label: "Screenshot", subtitle: "Clip+Desk", icon: "camera", accentHex: "#38BDF8", kind: .screenshot)
                ),
                ConfiguredAction(
                    action: DeckAction(id: "dev.kill_port", label: "Kill Port", subtitle: "lsof", icon: "skull", accentHex: "#EF4444", kind: .killPortPicker)
                ),
                ConfiguredAction(
                    action: DeckAction(id: "dev.toggle_sim", label: "Simulator", subtitle: "iOS", icon: "smartphone", accentHex: "#06B6D4", kind: .toggleSimulator, isToggle: true)
                ),
                ConfiguredAction(
                    action: DeckAction(id: "sys.spotlight", label: "Spotlight", subtitle: "⌘Space", icon: "search", accentHex: "#A855F7", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "space", modifiers: ["cmd"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "sys.mission_ctrl", label: "Spaces", subtitle: "⌃↑", icon: "grid", accentHex: "#60A5FA", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "up", modifiers: ["ctrl"])
                ),
                ConfiguredAction(
                    action: DeckAction(id: "sys.terminal", label: "Terminal", subtitle: "Open", icon: "terminal", accentHex: "#22C55E", kind: .shell),
                    shellCommand: "open -a Terminal"
                ),
                ConfiguredAction(
                    action: DeckAction(id: "sys.copy_url", label: "Copy URL", subtitle: "Browser", icon: "link", accentHex: "#F59E0B", kind: .browserCopyUrl)
                ),
                ConfiguredAction(
                    action: DeckAction(id: "sys.lock", label: "Lock Mac", subtitle: "⌃⌘Q", icon: "lock", accentHex: "#F43F5E", kind: .keystroke),
                    keystroke: KeystrokeSpec(key: "q", modifiers: ["ctrl", "cmd"])
                )
            ]
        )
    }
}
