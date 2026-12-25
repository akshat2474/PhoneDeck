import Foundation

/// Wire protocol version shared with the Android client.
public let phoneDeckProtocolVersion = 1

/// Discriminator for all JSON-over-WebSocket messages.
public enum MessageType: String, Codable, Sendable {
    case authChallenge = "auth_challenge"
    case authRequest = "auth_request"
    case authOk = "auth_ok"
    case authError = "auth_error"
    case stateSnapshot = "state_snapshot"
    case focusChanged = "focus_changed"
    case telemetry = "telemetry"
    case actionInvoke = "action_invoke"
    case actionResult = "action_result"
    case queryPorts = "query_ports"
    case portList = "port_list"
    case killPort = "kill_port"
    case queryBrowserTabs = "query_browser_tabs"
    case browserTabs = "browser_tabs"
    case browserTabOp = "browser_tab_op"
    case screenStreamStart = "screen_stream_start"
    case screenStreamStop = "screen_stream_stop"
    case screenStreamStatus = "screen_stream_status"
    case remoteInput = "remote_input"
    case textInputFocus = "text_input_focus"
    case queryWindows = "query_windows"
    case windowList = "window_list"
    case queryApps = "query_apps"
    case appList = "app_list"
    case launchApp = "launch_app"
    case systemControl = "system_control"
    case systemControlState = "system_control_state"
    case runShell = "run_shell"
    case shellOutput = "shell_output"
    case hostThumbnail = "host_thumbnail"
    case fileOffer = "file_offer"
    case fileChunkAck = "file_chunk_ack"
    case fileComplete = "file_complete"
    case fileCancel = "file_cancel"
    case queryMacFiles = "query_mac_files"
    case macFilesList = "mac_files_list"
    case requestMacFile = "request_mac_file"
    case ping = "ping"
    case pong = "pong"
}

/// Lightweight header decoded first to dispatch by message type.
public struct WireHeader: Codable, Sendable {
    public let v: Int
    public let type: MessageType
}

/// Typed wire envelope matching protocol/schema.json.
public struct WireEnvelope<Payload: Codable & Sendable>: Codable, Sendable {
    public let v: Int
    public let type: MessageType
    public let payload: Payload

    public init(type: MessageType, payload: Payload, v: Int = phoneDeckProtocolVersion) {
        self.v = v
        self.type = type
        self.payload = payload
    }
}

public struct AuthChallengePayload: Codable, Sendable, Equatable {
    public let serverNonce: String
    public let certFingerprint: String

    public init(serverNonce: String, certFingerprint: String) {
        self.serverNonce = serverNonce
        self.certFingerprint = certFingerprint
    }
}

public struct AuthRequestPayload: Codable, Sendable, Equatable {
    public let deviceId: String
    public let deviceName: String
    public let pin: String?
    public let token: String?
    public let clientNonce: String?
    public let clientProof: String?

    public init(
        deviceId: String,
        deviceName: String,
        pin: String? = nil,
        token: String? = nil,
        clientNonce: String? = nil,
        clientProof: String? = nil
    ) {
        self.deviceId = deviceId
        self.deviceName = deviceName
        self.pin = pin
        self.token = token
        self.clientNonce = clientNonce
        self.clientProof = clientProof
    }
}

public struct AuthOkPayload: Codable, Sendable, Equatable {
    public let token: String
    public let hostName: String
    public let chipName: String
    public let pCoreCount: Int
    public let eCoreCount: Int
    public let totalRamBytes: UInt64
    public let lanHost: String?
    public let serverProof: String?
    public let certFingerprint: String?
    public let expiresAtMs: Int64?

    public init(
        token: String,
        hostName: String,
        chipName: String,
        pCoreCount: Int,
        eCoreCount: Int,
        totalRamBytes: UInt64,
        lanHost: String? = nil,
        serverProof: String? = nil,
        certFingerprint: String? = nil,
        expiresAtMs: Int64? = nil
    ) {
        self.token = token
        self.hostName = hostName
        self.chipName = chipName
        self.pCoreCount = pCoreCount
        self.eCoreCount = eCoreCount
        self.totalRamBytes = totalRamBytes
        self.lanHost = lanHost
        self.serverProof = serverProof
        self.certFingerprint = certFingerprint
        self.expiresAtMs = expiresAtMs
    }
}

public struct AuthErrorPayload: Codable, Sendable, Equatable {
    public let reason: String
    public let message: String

    public init(reason: String, message: String) {
        self.reason = reason
        self.message = message
    }
}

public struct HostThumbnailPayload: Codable, Sendable, Equatable {
    public let hostName: String
    public let jpegBase64: String
    public let width: Int
    public let height: Int
    public let capturedAtMs: Int64

    public init(hostName: String, jpegBase64: String, width: Int, height: Int, capturedAtMs: Int64) {
        self.hostName = hostName
        self.jpegBase64 = jpegBase64
        self.width = width
        self.height = height
        self.capturedAtMs = capturedAtMs
    }
}

public enum ActionKind: String, Codable, Sendable, Equatable {
    case keystroke
    case applescript
    case shell
    case killPortPicker = "kill_port_picker"
    case toggleSimulator = "toggle_simulator"
    case screenshot
    case browserMuteTab = "browser_mute_tab"
    case browserCopyUrl = "browser_copy_url"
}

public struct DeckAction: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let label: String
    public let subtitle: String?
    public let icon: String
    public let accentHex: String?
    public let kind: ActionKind
    public let isToggle: Bool

    public init(
        id: String,
        label: String,
        subtitle: String? = nil,
        icon: String,
        accentHex: String? = nil,
        kind: ActionKind,
        isToggle: Bool = false
    ) {
        self.id = id
        self.label = label
        self.subtitle = subtitle
        self.icon = icon
        self.accentHex = accentHex
        self.kind = kind
        self.isToggle = isToggle
    }
}

public struct DeckProfile: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let name: String
    public let accentHex: String
    public let bundleIds: [String]
    public let columns: Int
    public let actions: [DeckAction]

    public init(
        id: String,
        name: String,
        accentHex: String,
        bundleIds: [String],
        columns: Int,
        actions: [DeckAction]
    ) {
        self.id = id
        self.name = name
        self.accentHex = accentHex
        self.bundleIds = bundleIds
        self.columns = columns
        self.actions = actions
    }
}

public struct PermissionStatus: Codable, Sendable, Equatable {
    public let accessibility: Bool
    public let automation: Bool
    public let screenRecording: Bool

    public init(accessibility: Bool, automation: Bool, screenRecording: Bool) {
        self.accessibility = accessibility
        self.automation = automation
        self.screenRecording = screenRecording
    }
}

public struct StateSnapshotPayload: Codable, Sendable, Equatable {
    public let activeBundleId: String
    public let activeAppName: String
    public let macAwake: Bool
    public let profile: DeckProfile
    public let permissions: PermissionStatus
    public let availableProfiles: [DeckProfile]

    public init(
        activeBundleId: String,
        activeAppName: String,
        macAwake: Bool,
        profile: DeckProfile,
        permissions: PermissionStatus,
        availableProfiles: [DeckProfile]
    ) {
        self.activeBundleId = activeBundleId
        self.activeAppName = activeAppName
        self.macAwake = macAwake
        self.profile = profile
        self.permissions = permissions
        self.availableProfiles = availableProfiles
    }
}

public struct FocusChangedPayload: Codable, Sendable, Equatable {
    public let bundleId: String
    public let appName: String
    public let macAwake: Bool
    public let profile: DeckProfile

    public init(bundleId: String, appName: String, macAwake: Bool, profile: DeckProfile) {
        self.bundleId = bundleId
        self.appName = appName
        self.macAwake = macAwake
        self.profile = profile
    }
}

public enum RamPressure: String, Codable, Sendable, Equatable {
    case normal
    case warn
    case critical
}

public enum ThermalLevel: String, Codable, Sendable, Equatable {
    case nominal
    case fair
    case serious
    case critical
}

public struct TelemetryPayload: Codable, Sendable, Equatable {
    public let cpuTotalPct: Double
    public let pCoreLoads: [Double]
    public let eCoreLoads: [Double]
    public let ramUsedBytes: UInt64
    public let ramTotalBytes: UInt64
    public let ramPressure: RamPressure
    public let gpuUtilPct: Double
    public let batteryPct: Int
    public let batteryCharging: Bool
    public let batteryWatts: Double
    public let batteryMinutesLeft: Int
    public let thermalState: ThermalLevel
    public let tsMs: Int64

    public init(
        cpuTotalPct: Double,
        pCoreLoads: [Double],
        eCoreLoads: [Double],
        ramUsedBytes: UInt64,
        ramTotalBytes: UInt64,
        ramPressure: RamPressure,
        gpuUtilPct: Double,
        batteryPct: Int,
        batteryCharging: Bool,
        batteryWatts: Double,
        batteryMinutesLeft: Int,
        thermalState: ThermalLevel,
        tsMs: Int64
    ) {
        self.cpuTotalPct = cpuTotalPct
        self.pCoreLoads = pCoreLoads
        self.eCoreLoads = eCoreLoads
        self.ramUsedBytes = ramUsedBytes
        self.ramTotalBytes = ramTotalBytes
        self.ramPressure = ramPressure
        self.gpuUtilPct = gpuUtilPct
        self.batteryPct = batteryPct
        self.batteryCharging = batteryCharging
        self.batteryWatts = batteryWatts
        self.batteryMinutesLeft = batteryMinutesLeft
        self.thermalState = thermalState
        self.tsMs = tsMs
    }
}

public struct ActionInvokePayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let actionId: String
    public let profileId: String
    public let args: [String: String]?

    public init(requestId: String, actionId: String, profileId: String, args: [String: String]? = nil) {
        self.requestId = requestId
        self.actionId = actionId
        self.profileId = profileId
        self.args = args
    }
}

public struct ActionResultPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let actionId: String
    public let ok: Bool
    public let message: String
    public let durationMs: Int
    public let toggleState: Bool?

    public init(
        requestId: String,
        actionId: String,
        ok: Bool,
        message: String,
        durationMs: Int,
        toggleState: Bool? = nil
    ) {
        self.requestId = requestId
        self.actionId = actionId
        self.ok = ok
        self.message = message
        self.durationMs = durationMs
        self.toggleState = toggleState
    }
}

public struct QueryPortsPayload: Codable, Sendable, Equatable {
    public let requestId: String

    public init(requestId: String) {
        self.requestId = requestId
    }
}

public struct ListeningPort: Codable, Sendable, Equatable, Identifiable {
    public var id: String { "\(pid):\(port)" }
    public let pid: Int32
    public let process: String
    public let port: Int
    public let address: String

    public init(pid: Int32, process: String, port: Int, address: String) {
        self.pid = pid
        self.process = process
        self.port = port
        self.address = address
    }
}

public struct PortListPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let ports: [ListeningPort]

    public init(requestId: String, ports: [ListeningPort]) {
        self.requestId = requestId
        self.ports = ports
    }
}

public struct KillPortPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let pid: Int32
    public let port: Int
    public let force: Bool

    public init(requestId: String, pid: Int32, port: Int, force: Bool = false) {
        self.requestId = requestId
        self.pid = pid
        self.port = port
        self.force = force
    }
}

public struct PingPongPayload: Codable, Sendable, Equatable {
    public let tsMs: Int64

    public init(tsMs: Int64) {
        self.tsMs = tsMs
    }
}

// MARK: - Browser Tab Manager

public struct QueryBrowserTabsPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let browser: String?

    public init(requestId: String, browser: String? = nil) {
        self.requestId = requestId
        self.browser = browser
    }
}

public struct BrowserTabItem: Codable, Sendable, Equatable, Identifiable {
    public var id: String { "\(windowIndex):\(tabIndex)" }
    public let windowIndex: Int
    public let tabIndex: Int
    public let title: String
    public let url: String
    public let isActive: Bool

    public init(windowIndex: Int, tabIndex: Int, title: String, url: String, isActive: Bool) {
        self.windowIndex = windowIndex
        self.tabIndex = tabIndex
        self.title = title
        self.url = url
        self.isActive = isActive
    }
}

public struct BrowserTabsPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let browser: String
    public let tabs: [BrowserTabItem]

    public init(requestId: String, browser: String, tabs: [BrowserTabItem]) {
        self.requestId = requestId
        self.browser = browser
        self.tabs = tabs
    }
}

public struct BrowserTabOpPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let browser: String?
    public let op: String // "focus" | "close" | "reload" | "update_url" | "new_tab"
    public let windowIndex: Int
    public let tabIndex: Int
    public let url: String?

    public init(
        requestId: String,
        browser: String? = nil,
        op: String,
        windowIndex: Int = 1,
        tabIndex: Int = 1,
        url: String? = nil
    ) {
        self.requestId = requestId
        self.browser = browser
        self.op = op
        self.windowIndex = windowIndex
        self.tabIndex = tabIndex
        self.url = url
    }
}

// MARK: - Live Screen Stream & Remote Input

public struct ScreenStreamStartPayload: Codable, Sendable, Equatable {
    public let maxWidth: Int
    public let fps: Int
    public let quality: Double
    public let displayIndex: Int?
    public let windowId: UInt32?
    public let codec: String?

    public init(
        maxWidth: Int = 1440,
        fps: Int = 60,
        quality: Double = 0.65,
        displayIndex: Int? = nil,
        windowId: UInt32? = nil,
        codec: String? = "h264"
    ) {
        self.maxWidth = maxWidth
        self.fps = fps
        self.quality = quality
        self.displayIndex = displayIndex
        self.windowId = windowId
        self.codec = codec
    }
}

public struct ScreenStreamStopPayload: Codable, Sendable, Equatable {
    public init() {}
}

public struct ScreenStreamStatusPayload: Codable, Sendable, Equatable {
    public let streaming: Bool
    public let width: Int
    public let height: Int
    public let fps: Int
    public let displayIndex: Int?
    public let displayCount: Int?
    public let windowId: UInt32?
    public let windowTitle: String?
    public let codec: String?
    public let error: String?

    public init(
        streaming: Bool,
        width: Int,
        height: Int,
        fps: Int,
        displayIndex: Int? = nil,
        displayCount: Int? = nil,
        windowId: UInt32? = nil,
        windowTitle: String? = nil,
        codec: String? = nil,
        error: String? = nil
    ) {
        self.streaming = streaming
        self.width = width
        self.height = height
        self.fps = fps
        self.displayIndex = displayIndex
        self.displayCount = displayCount
        self.windowId = windowId
        self.windowTitle = windowTitle
        self.codec = codec
        self.error = error
    }
}

public struct QueryWindowsPayload: Codable, Sendable, Equatable {
    public let requestId: String

    public init(requestId: String) {
        self.requestId = requestId
    }
}

public struct MacWindowItem: Codable, Sendable, Equatable, Identifiable {
    public var id: UInt32 { windowId }
    public let windowId: UInt32
    public let appName: String
    public let bundleId: String
    public let title: String
    public let width: Int
    public let height: Int
    public let isFrontmost: Bool
    public let iconBase64: String?

    public init(
        windowId: UInt32,
        appName: String,
        bundleId: String,
        title: String,
        width: Int,
        height: Int,
        isFrontmost: Bool,
        iconBase64: String? = nil
    ) {
        self.windowId = windowId
        self.appName = appName
        self.bundleId = bundleId
        self.title = title
        self.width = width
        self.height = height
        self.isFrontmost = isFrontmost
        self.iconBase64 = iconBase64
    }
}

public struct WindowListPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let windows: [MacWindowItem]

    public init(requestId: String, windows: [MacWindowItem]) {
        self.requestId = requestId
        self.windows = windows
    }
}

public struct RemoteInputPayload: Codable, Sendable, Equatable {
    public let kind: String // "move" | "click" | "double_click" | "right_click" | "mouse_down" | "mouse_drag" | "mouse_up" | "scroll" | "text" | "key"
    public let xNorm: Double?
    public let yNorm: Double?
    public let dx: Double?
    public let dy: Double?
    public let text: String?
    public let key: String?
    public let modifiers: [String]?

    public init(
        kind: String,
        xNorm: Double? = nil,
        yNorm: Double? = nil,
        dx: Double? = nil,
        dy: Double? = nil,
        text: String? = nil,
        key: String? = nil,
        modifiers: [String]? = nil
    ) {
        self.kind = kind
        self.xNorm = xNorm
        self.yNorm = yNorm
        self.dx = dx
        self.dy = dy
        self.text = text
        self.key = key
        self.modifiers = modifiers
    }
}

public struct TextInputFocusPayload: Codable, Sendable, Equatable {
    public let isTextInput: Bool
    public let role: String?
    public let hint: String?

    public init(isTextInput: Bool, role: String? = nil, hint: String? = nil) {
        self.isTextInput = isTextInput
        self.role = role
        self.hint = hint
    }
}

// MARK: - Mac App Launcher & Companion Sync

public struct QueryAppsPayload: Codable, Sendable, Equatable {
    public let requestId: String

    public init(requestId: String) {
        self.requestId = requestId
    }
}

public struct MacAppItem: Codable, Sendable, Equatable, Identifiable {
    public var id: String { bundleId }
    public let name: String
    public let bundleId: String
    public let isRunning: Bool
    public let isFrontmost: Bool
    public let iconBase64: String?

    public init(
        name: String,
        bundleId: String,
        isRunning: Bool,
        isFrontmost: Bool,
        iconBase64: String? = nil
    ) {
        self.name = name
        self.bundleId = bundleId
        self.isRunning = isRunning
        self.isFrontmost = isFrontmost
        self.iconBase64 = iconBase64
    }
}

public struct AppListPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let apps: [MacAppItem]

    public init(requestId: String, apps: [MacAppItem]) {
        self.requestId = requestId
        self.apps = apps
    }
}

public struct LaunchAppPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let bundleId: String?
    public let name: String?
    public let url: String?

    public init(requestId: String, bundleId: String? = nil, name: String? = nil, url: String? = nil) {
        self.requestId = requestId
        self.bundleId = bundleId
        self.name = name
        self.url = url
    }
}

// MARK: - Mac System Control (Volume, Brightness, Media, Window Snap, 2-Way Clipboard)

public struct SystemControlPayload: Codable, Sendable, Equatable {
    public let op: String
    public let value: Double?
    public let arg: String?

    public init(op: String, value: Double? = nil, arg: String? = nil) {
        self.op = op
        self.value = value
        self.arg = arg
    }
}

public struct MediaSourceItem: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let app: String
    public let title: String
    public let subtitle: String?
    public let kind: String
    public let isActive: Bool
    public let artworkBase64: String?

    public init(
        id: String,
        app: String,
        title: String,
        subtitle: String? = nil,
        kind: String = "browser_tab",
        isActive: Bool = false,
        artworkBase64: String? = nil
    ) {
        self.id = id
        self.app = app
        self.title = title
        self.subtitle = subtitle
        self.kind = kind
        self.isActive = isActive
        self.artworkBase64 = artworkBase64
    }
}

public struct AudioOutputDevice: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let name: String
    public let isDefault: Bool

    public init(id: String, name: String, isDefault: Bool) {
        self.id = id
        self.name = name
        self.isDefault = isDefault
    }
}

public struct SystemControlStatePayload: Codable, Sendable, Equatable {
    public let volume: Double
    public let muted: Bool
    public let micMuted: Bool
    public let brightness: Double
    public let clipboardText: String
    public let clipboardChangeCount: Int
    public let mediaTitle: String
    public let mediaArtist: String
    public let mediaSource: String
    public let mediaPlaying: Bool
    public let mediaSources: [MediaSourceItem]
    public let mediaArtworkBase64: String?
    public let nightShiftEnabled: Bool
    public let keepAwakeEnabled: Bool
    public let audioOutputName: String
    public let audioOutputs: [AudioOutputDevice]

    public init(
        volume: Double,
        muted: Bool,
        micMuted: Bool,
        brightness: Double,
        clipboardText: String,
        clipboardChangeCount: Int,
        mediaTitle: String = "",
        mediaArtist: String = "",
        mediaSource: String = "",
        mediaPlaying: Bool = false,
        mediaSources: [MediaSourceItem] = [],
        mediaArtworkBase64: String? = nil,
        nightShiftEnabled: Bool = false,
        keepAwakeEnabled: Bool = false,
        audioOutputName: String = "",
        audioOutputs: [AudioOutputDevice] = []
    ) {
        self.volume = volume
        self.muted = muted
        self.micMuted = micMuted
        self.brightness = brightness
        self.clipboardText = clipboardText
        self.clipboardChangeCount = clipboardChangeCount
        self.mediaTitle = mediaTitle
        self.mediaArtist = mediaArtist
        self.mediaSource = mediaSource
        self.mediaPlaying = mediaPlaying
        self.mediaSources = mediaSources
        self.mediaArtworkBase64 = mediaArtworkBase64
        self.nightShiftEnabled = nightShiftEnabled
        self.keepAwakeEnabled = keepAwakeEnabled
        self.audioOutputName = audioOutputName
        self.audioOutputs = audioOutputs
    }
}

public struct RunShellPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let command: String
    public let openInTerminal: Bool

    public init(requestId: String, command: String, openInTerminal: Bool = false) {
        self.requestId = requestId
        self.command = command
        self.openInTerminal = openInTerminal
    }
}

public struct ShellOutputPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let command: String
    public let exitCode: Int32
    public let output: String
    public let durationMs: Int

    public init(requestId: String, command: String, exitCode: Int32, output: String, durationMs: Int) {
        self.requestId = requestId
        self.command = command
        self.exitCode = exitCode
        self.output = output
        self.durationMs = durationMs
    }
}

// MARK: - Two-Way Mac <-> Phone Binary File Transfer

public struct FileOfferPayload: Codable, Sendable, Equatable {
    public let transferId: String
    public let fileName: String
    public let sizeBytes: Int64
    public let mimeType: String
    public let sha256: String
    public let direction: String // "mac_to_phone" | "phone_to_mac"
    public let destinationDir: String?

    public init(
        transferId: String,
        fileName: String,
        sizeBytes: Int64,
        mimeType: String = "application/octet-stream",
        sha256: String = "",
        direction: String,
        destinationDir: String? = nil
    ) {
        self.transferId = transferId
        self.fileName = fileName
        self.sizeBytes = sizeBytes
        self.mimeType = mimeType
        self.sha256 = sha256
        self.direction = direction
        self.destinationDir = destinationDir
    }
}

public struct FileChunkAckPayload: Codable, Sendable, Equatable {
    public let transferId: String
    public let receivedBytes: Int64
    public let nextSeq: UInt32

    public init(transferId: String, receivedBytes: Int64, nextSeq: UInt32) {
        self.transferId = transferId
        self.receivedBytes = receivedBytes
        self.nextSeq = nextSeq
    }
}

public struct FileCompletePayload: Codable, Sendable, Equatable {
    public let transferId: String
    public let ok: Bool
    public let savedPath: String?
    public let sha256Verified: Bool
    public let error: String?

    public init(
        transferId: String,
        ok: Bool,
        savedPath: String? = nil,
        sha256Verified: Bool = false,
        error: String? = nil
    ) {
        self.transferId = transferId
        self.ok = ok
        self.savedPath = savedPath
        self.sha256Verified = sha256Verified
        self.error = error
    }
}

public struct FileCancelPayload: Codable, Sendable, Equatable {
    public let transferId: String
    public let reason: String

    public init(transferId: String, reason: String) {
        self.transferId = transferId
        self.reason = reason
    }
}

public struct QueryMacFilesPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let folder: String // "home" | "downloads" | "desktop" | "documents"
    public let path: String?

    public init(requestId: String, folder: String = "downloads", path: String? = nil) {
        self.requestId = requestId
        self.folder = folder
        self.path = path
    }
}

public struct MacFileItem: Codable, Sendable, Equatable, Identifiable {
    public var id: String { path }
    public let name: String
    public let path: String
    public let sizeBytes: Int64
    public let modifiedMs: Int64
    public let mimeType: String
    public let isDirectory: Bool

    public init(
        name: String,
        path: String,
        sizeBytes: Int64,
        modifiedMs: Int64,
        mimeType: String,
        isDirectory: Bool = false
    ) {
        self.name = name
        self.path = path
        self.sizeBytes = sizeBytes
        self.modifiedMs = modifiedMs
        self.mimeType = mimeType
        self.isDirectory = isDirectory
    }
}

public struct MacFilesListPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let folder: String
    public let currentPath: String
    public let displayPath: String
    public let parentPath: String?
    public let files: [MacFileItem]

    public init(
        requestId: String,
        folder: String,
        currentPath: String = "",
        displayPath: String = "",
        parentPath: String? = nil,
        files: [MacFileItem]
    ) {
        self.requestId = requestId
        self.folder = folder
        self.currentPath = currentPath
        self.displayPath = displayPath
        self.parentPath = parentPath
        self.files = files
    }
}

public struct RequestMacFilePayload: Codable, Sendable, Equatable {
    public let path: String

    public init(path: String) {
        self.path = path
    }
}
