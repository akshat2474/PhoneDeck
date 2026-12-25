import Foundation

/// Wire protocol version shared with `mac-daemon/Sources/PhoneDeckCore/Protocol.swift`.
public let phoneDeckProtocolVersion = 1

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

public struct WireHeader: Codable, Sendable {
    public let v: Int
    public let type: MessageType
}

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
}

public struct AuthErrorPayload: Codable, Sendable, Equatable {
    public let reason: String
    public let message: String
}

public struct HostThumbnailPayload: Codable, Sendable, Equatable {
    public let hostName: String
    public let jpegBase64: String
    public let width: Int
    public let height: Int
    public let capturedAtMs: Int64
}

public struct DeckAction: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let label: String
    public let subtitle: String?
    public let icon: String
    public let accentHex: String?
    public let kind: String
    public let isToggle: Bool
}

public struct DeckProfile: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let name: String
    public let accentHex: String
    public let bundleIds: [String]
    public let columns: Int
    public let actions: [DeckAction]
}

public struct PermissionStatus: Codable, Sendable, Equatable {
    public let accessibility: Bool
    public let automation: Bool
    public let screenRecording: Bool

    public static let allGranted = PermissionStatus(accessibility: true, automation: true, screenRecording: true)
}

public struct StateSnapshotPayload: Codable, Sendable, Equatable {
    public let activeBundleId: String
    public let activeAppName: String
    public let macAwake: Bool
    public let profile: DeckProfile
    public let permissions: PermissionStatus
    public let availableProfiles: [DeckProfile]
}

public struct FocusChangedPayload: Codable, Sendable, Equatable {
    public let bundleId: String
    public let appName: String
    public let macAwake: Bool
    public let profile: DeckProfile
}

public struct TelemetryPayload: Codable, Sendable, Equatable {
    public let cpuTotalPct: Double
    public let pCoreLoads: [Double]
    public let eCoreLoads: [Double]
    public let ramUsedBytes: UInt64
    public let ramTotalBytes: UInt64
    public let ramPressure: String
    public let gpuUtilPct: Double
    public let batteryPct: Int
    public let batteryCharging: Bool
    public let batteryWatts: Double
    public let batteryMinutesLeft: Int
    public let thermalState: String
    public let tsMs: Int64
}

public struct ActionInvokePayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let actionId: String
    public let profileId: String
    public let args: [String: String]?
}

public struct ActionResultPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let actionId: String
    public let ok: Bool
    public let message: String
    public let durationMs: Int
    public let toggleState: Bool?
}

public struct QueryPortsPayload: Codable, Sendable, Equatable {
    public let requestId: String
}

public struct ListeningPort: Codable, Sendable, Equatable, Identifiable {
    public var id: String { "\(pid):\(port)" }
    public let pid: Int32
    public let process: String
    public let port: Int
    public let address: String
}

public struct PortListPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let ports: [ListeningPort]
}

public struct KillPortPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let pid: Int32
    public let port: Int
    public let force: Bool
}

public struct PingPongPayload: Codable, Sendable, Equatable {
    public let tsMs: Int64
}

public struct ScreenStreamStartPayload: Codable, Sendable, Equatable {
    public let maxWidth: Int
    public let fps: Int
    public let quality: Double
    public let displayIndex: Int?
    public let windowId: UInt32?
    public let codec: String?

    public init(maxWidth: Int = 1920, fps: Int = 120, quality: Double = 0.82, displayIndex: Int? = nil, windowId: UInt32? = nil, codec: String? = "h264") {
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

    public static let stopped = ScreenStreamStatusPayload(
        streaming: false, width: 0, height: 0, fps: 0,
        displayIndex: nil, displayCount: nil, windowId: nil, windowTitle: nil, codec: nil, error: nil
    )
}

public struct QueryWindowsPayload: Codable, Sendable, Equatable {
    public let requestId: String
}

public struct MacWindowItem: Codable, Sendable, Equatable, Identifiable {
    public var id: UInt32 { windowId }
    public let windowId: UInt32
    public let appName: String
    public let bundleId: String
    public let title: String
    public let width: Int
    public let height: Int
    public let isOnScreen: Bool
}

public struct WindowListPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let windows: [MacWindowItem]
}

public struct RemoteInputPayload: Codable, Sendable, Equatable {
    public let kind: String
    public let xNorm: Double
    public let yNorm: Double
    public let deltaX: Double
    public let deltaY: Double
    public let text: String?
    public let key: String?
    public let modifiers: [String]?

    public init(
        kind: String,
        xNorm: Double = 0,
        yNorm: Double = 0,
        deltaX: Double = 0,
        deltaY: Double = 0,
        text: String? = nil,
        key: String? = nil,
        modifiers: [String]? = nil
    ) {
        self.kind = kind
        self.xNorm = xNorm
        self.yNorm = yNorm
        self.deltaX = deltaX
        self.deltaY = deltaY
        self.text = text
        self.key = key
        self.modifiers = modifiers
    }
}

public struct TextInputFocusPayload: Codable, Sendable, Equatable {
    public let isTextInput: Bool
    public let hint: String?
}

public struct QueryAppsPayload: Codable, Sendable, Equatable {
    public let requestId: String
}

public struct MacAppItem: Codable, Sendable, Equatable, Identifiable {
    public var id: String { bundleId.isEmpty ? name : bundleId }
    public let name: String
    public let bundleId: String
    public let isRunning: Bool
}

public struct AppListPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let apps: [MacAppItem]
}

public struct LaunchAppPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let bundleId: String?
    public let name: String?
    public let url: String?
}

public struct AudioOutputItem: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let name: String
    public let isDefault: Bool
}

public struct MediaSourceItem: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let appName: String
    public let title: String
    public let artist: String
    public let playing: Bool
    public let isCurrent: Bool
    public let artworkBase64: String?
}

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
    public let audioOutputs: [AudioOutputItem]

    public static let empty = SystemControlStatePayload(
        volume: 0.5, muted: false, micMuted: false, brightness: 0.75,
        clipboardText: "", clipboardChangeCount: 0,
        mediaTitle: "", mediaArtist: "", mediaSource: "", mediaPlaying: false,
        mediaSources: [], mediaArtworkBase64: nil,
        nightShiftEnabled: false, keepAwakeEnabled: false,
        audioOutputName: "", audioOutputs: []
    )
}

public struct FileOfferPayload: Codable, Sendable, Equatable {
    public let transferId: String
    public let fileName: String
    public let sizeBytes: Int64
    public let mimeType: String
    public let sha256: String
    public let direction: String
    public let destinationDir: String?
}

public struct FileChunkAckPayload: Codable, Sendable, Equatable {
    public let transferId: String
    public let receivedBytes: Int64
    public let nextSeq: UInt32
}

public struct FileCompletePayload: Codable, Sendable, Equatable {
    public let transferId: String
    public let ok: Bool
    public let savedPath: String?
    public let sha256Verified: Bool
    public let error: String?
}

public struct FileCancelPayload: Codable, Sendable, Equatable {
    public let transferId: String
    public let reason: String?
}

public struct QueryMacFilesPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let folder: String
    public let path: String?
}

public struct MacFileItem: Codable, Sendable, Equatable, Identifiable {
    public var id: String { path }
    public let name: String
    public let path: String
    public let sizeBytes: Int64
    public let modifiedMs: Int64
    public let mimeType: String
    public let isDirectory: Bool
}

public struct MacFilesListPayload: Codable, Sendable, Equatable {
    public let requestId: String
    public let folder: String
    public let currentPath: String
    public let displayPath: String
    public let parentPath: String?
    public let items: [MacFileItem]
}

public struct RequestMacFilePayload: Codable, Sendable, Equatable {
    public let path: String
}

// MARK: - Binary Wire Frame Codecs (0x01 JPEG, 0x02 H.264, 0x03 File Chunk)

public enum BinaryScreenFrameCodec {
    public static let frameTypeJPEG: UInt8 = 0x01
    public static let frameTypeH264: UInt8 = 0x02
    public static let flagKeyframe: UInt8 = 0x01
    public static let headerSize = 8

    public struct DecodedFrame: Sendable {
        public let frameType: UInt8
        public let flags: UInt8
        public let width: Int
        public let height: Int
        public let payload: Data
        public var isKeyframe: Bool { (flags & flagKeyframe) != 0 }
    }

    public static func decode(_ data: Data) -> DecodedFrame? {
        guard data.count > headerSize else { return nil }
        let frameType = data[data.startIndex]
        guard frameType == frameTypeJPEG || frameType == frameTypeH264 else { return nil }
        let flags = data[data.startIndex + 1]
        let w = (Int(data[data.startIndex + 2]) << 8) | Int(data[data.startIndex + 3])
        let h = (Int(data[data.startIndex + 4]) << 8) | Int(data[data.startIndex + 5])
        return DecodedFrame(
            frameType: frameType,
            flags: flags,
            width: w,
            height: h,
            payload: data.subdata(in: (data.startIndex + headerSize)..<data.endIndex)
        )
    }
}

public enum BinaryFileChunkCodec {
    public static let frameTypeFileChunk: UInt8 = 0x03
    public static let flagFinal: UInt8 = 0x01
    public static let headerSize = 24

    public struct DecodedChunk: Sendable, Equatable {
        public let transferId: UUID
        public let seq: UInt32
        public let isFinal: Bool
        public let payload: Data
    }

    public static func isFileChunkPacket(_ data: Data) -> Bool {
        data.count >= headerSize && data[data.startIndex] == frameTypeFileChunk
    }

    public static func encode(transferId: UUID, seq: UInt32, isFinal: Bool, payload: Data) -> Data {
        var out = Data(capacity: headerSize + payload.count)
        out.append(frameTypeFileChunk)
        out.append(isFinal ? flagFinal : 0x00)
        var uuid = transferId.uuid
        withUnsafeBytes(of: &uuid) { out.append(contentsOf: $0) }
        var beSeq = seq.bigEndian
        withUnsafeBytes(of: &beSeq) { out.append(contentsOf: $0) }
        var beLen = UInt16(min(payload.count, Int(UInt16.max))).bigEndian
        withUnsafeBytes(of: &beLen) { out.append(contentsOf: $0) }
        out.append(payload)
        return out
    }

    public static func decode(_ data: Data) -> DecodedChunk? {
        guard isFileChunkPacket(data) else { return nil }
        let flags = data[data.startIndex + 1]
        let uuidSlice = data.subdata(in: (data.startIndex + 2)..<(data.startIndex + 18))
        let uuidBytes = [UInt8](uuidSlice)
        let tuple: uuid_t = (
            uuidBytes[0], uuidBytes[1], uuidBytes[2], uuidBytes[3],
            uuidBytes[4], uuidBytes[5], uuidBytes[6], uuidBytes[7],
            uuidBytes[8], uuidBytes[9], uuidBytes[10], uuidBytes[11],
            uuidBytes[12], uuidBytes[13], uuidBytes[14], uuidBytes[15]
        )
        let seq = (UInt32(data[data.startIndex + 18]) << 24)
            | (UInt32(data[data.startIndex + 19]) << 16)
            | (UInt32(data[data.startIndex + 20]) << 8)
            | UInt32(data[data.startIndex + 21])
        let len = (Int(data[data.startIndex + 22]) << 8) | Int(data[data.startIndex + 23])
        guard data.count >= headerSize + len else { return nil }
        let body = data.subdata(in: (data.startIndex + headerSize)..<(data.startIndex + headerSize + len))
        return DecodedChunk(
            transferId: UUID(uuid: tuple),
            seq: seq,
            isFinal: (flags & flagFinal) != 0,
            payload: body
        )
    }
}
