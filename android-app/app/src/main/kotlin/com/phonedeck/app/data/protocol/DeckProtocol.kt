package com.phonedeck.app.data.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

const val PROTOCOL_VERSION = 1

@Serializable
data class WireHeader(
    val v: Int,
    val type: String,
    val payload: JsonObject
)

@Serializable
data class WireEnvelope<T>(
    val v: Int = PROTOCOL_VERSION,
    val type: String,
    val payload: T
)

@Serializable
data class AuthChallengePayload(
    val serverNonce: String,
    val certFingerprint: String = ""
)

@Serializable
data class AuthRequestPayload(
    val deviceId: String,
    val deviceName: String,
    val pin: String? = null,
    val token: String? = null,
    val clientNonce: String? = null,
    val clientProof: String? = null
)

@Serializable
data class AuthOkPayload(
    val token: String = "",
    val hostName: String,
    val chipName: String,
    val pCoreCount: Int,
    val eCoreCount: Int,
    val totalRamBytes: Long,
    val lanHost: String? = null,
    val serverProof: String? = null,
    val certFingerprint: String? = null,
    val expiresAtMs: Long? = null
)

@Serializable
data class AuthErrorPayload(
    val reason: String,
    val message: String
)

@Serializable
data class DeckAction(
    val id: String,
    val label: String,
    val subtitle: String? = null,
    val icon: String,
    val accentHex: String? = null,
    val kind: String,
    val isToggle: Boolean = false
)

@Serializable
data class DeckProfile(
    val id: String,
    val name: String,
    val accentHex: String,
    val bundleIds: List<String>,
    val columns: Int,
    val actions: List<DeckAction>
)

@Serializable
data class PermissionStatus(
    val accessibility: Boolean,
    val automation: Boolean,
    val screenRecording: Boolean
)

@Serializable
data class StateSnapshotPayload(
    val activeBundleId: String,
    val activeAppName: String,
    val macAwake: Boolean,
    val profile: DeckProfile,
    val permissions: PermissionStatus,
    val availableProfiles: List<DeckProfile>
)

@Serializable
data class FocusChangedPayload(
    val bundleId: String,
    val appName: String,
    val macAwake: Boolean,
    val profile: DeckProfile
)

@Serializable
data class TelemetryPayload(
    val cpuTotalPct: Double = 0.0,
    val pCoreLoads: List<Double> = emptyList(),
    val eCoreLoads: List<Double> = emptyList(),
    val ramUsedBytes: Long = 0L,
    val ramTotalBytes: Long = 1L,
    val ramPressure: String = "normal",
    val gpuUtilPct: Double = 0.0,
    val batteryPct: Int = 100,
    val batteryCharging: Boolean = false,
    val batteryWatts: Double = 0.0,
    val batteryMinutesLeft: Int = -1,
    val thermalState: String = "nominal",
    val tsMs: Long = 0L
)

@Serializable
data class ActionInvokePayload(
    val requestId: String,
    val actionId: String,
    val profileId: String,
    val args: Map<String, String> = emptyMap()
)

@Serializable
data class ActionResultPayload(
    val requestId: String,
    val actionId: String,
    val ok: Boolean,
    val message: String,
    val durationMs: Int,
    val toggleState: Boolean? = null
)

@Serializable
data class QueryPortsPayload(
    val requestId: String
)

@Serializable
data class ListeningPort(
    val pid: Int,
    val process: String,
    val port: Int,
    val address: String
)

@Serializable
data class PortListPayload(
    val requestId: String,
    val ports: List<ListeningPort>
)

@Serializable
data class KillPortPayload(
    val requestId: String,
    val pid: Int,
    val port: Int,
    val force: Boolean = false
)

@Serializable
data class PingPongPayload(
    val tsMs: Long
)

@Serializable
data class QueryBrowserTabsPayload(
    val requestId: String,
    val browser: String? = null
)

@Serializable
data class BrowserTabItem(
    val windowIndex: Int,
    val tabIndex: Int,
    val title: String,
    val url: String,
    val isActive: Boolean
)

@Serializable
data class BrowserTabsPayload(
    val requestId: String,
    val browser: String,
    val tabs: List<BrowserTabItem>
)

@Serializable
data class BrowserTabOpPayload(
    val requestId: String,
    val browser: String? = null,
    val op: String,
    val windowIndex: Int = 1,
    val tabIndex: Int = 1,
    val url: String? = null
)

@Serializable
data class ScreenStreamStartPayload(
    val maxWidth: Int = 1440,
    val fps: Int = 60,
    val quality: Double = 0.65,
    val displayIndex: Int? = null,
    val windowId: Long? = null,
    val codec: String? = "h264"
)

@Serializable
class ScreenStreamStopPayload

@Serializable
data class ScreenStreamStatusPayload(
    val streaming: Boolean,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val displayIndex: Int? = null,
    val displayCount: Int? = null,
    val windowId: Long? = null,
    val windowTitle: String? = null,
    val codec: String? = null,
    val error: String? = null
)

@Serializable
data class QueryWindowsPayload(
    val requestId: String
)

@Serializable
data class MacWindowItem(
    val windowId: Long,
    val appName: String,
    val bundleId: String,
    val title: String,
    val width: Int,
    val height: Int,
    val isFrontmost: Boolean,
    val iconBase64: String? = null
)

@Serializable
data class WindowListPayload(
    val requestId: String,
    val windows: List<MacWindowItem>
)

@Serializable
data class RemoteInputPayload(
    val kind: String,
    val xNorm: Double? = null,
    val yNorm: Double? = null,
    val dx: Double? = null,
    val dy: Double? = null,
    val text: String? = null,
    val key: String? = null,
    val modifiers: List<String>? = null
)

@Serializable
data class TextInputFocusPayload(
    val isTextInput: Boolean,
    val role: String? = null,
    val hint: String? = null
)

@Serializable
data class QueryAppsPayload(
    val requestId: String
)

@Serializable
data class MacAppItem(
    val name: String,
    val bundleId: String,
    val isRunning: Boolean,
    val isFrontmost: Boolean,
    val iconBase64: String? = null
)

@Serializable
data class AppListPayload(
    val requestId: String,
    val apps: List<MacAppItem>
)

@Serializable
data class LaunchAppPayload(
    val requestId: String,
    val bundleId: String? = null,
    val name: String? = null,
    val url: String? = null
)

@Serializable
data class SystemControlPayload(
    val op: String,
    val value: Double? = null,
    val arg: String? = null
)

@Serializable
data class MediaSourceItem(
    val id: String,
    val app: String,
    val title: String,
    val subtitle: String? = null,
    val kind: String = "browser_tab",
    val isActive: Boolean = false,
    val artworkBase64: String? = null
)

@Serializable
data class AudioOutputDevice(
    val id: String,
    val name: String,
    val isDefault: Boolean = false
)

@Serializable
data class SystemControlStatePayload(
    val volume: Double = 0.5,
    val muted: Boolean = false,
    val micMuted: Boolean = false,
    val brightness: Double = 0.7,
    val clipboardText: String = "",
    val clipboardChangeCount: Int = 0,
    val mediaTitle: String = "",
    val mediaArtist: String = "",
    val mediaSource: String = "",
    val mediaPlaying: Boolean = false,
    val mediaSources: List<MediaSourceItem> = emptyList(),
    val mediaArtworkBase64: String? = null,
    val nightShiftEnabled: Boolean = false,
    val keepAwakeEnabled: Boolean = false,
    val audioOutputName: String = "",
    val audioOutputs: List<AudioOutputDevice> = emptyList()
)

@Serializable
data class RunShellPayload(
    val requestId: String,
    val command: String,
    val openInTerminal: Boolean = false
)

@Serializable
data class ShellOutputPayload(
    val requestId: String = "",
    val command: String = "",
    val exitCode: Int = 0,
    val output: String = "",
    val durationMs: Int = 0
)

@Serializable
data class HostThumbnailPayload(
    val hostName: String = "",
    val jpegBase64: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val capturedAtMs: Long = 0L
)

@Serializable
data class FileOfferPayload(
    val transferId: String,
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String = "application/octet-stream",
    val sha256: String = "",
    val direction: String,
    val destinationDir: String? = null
)

@Serializable
data class FileChunkAckPayload(
    val transferId: String,
    val receivedBytes: Long,
    val nextSeq: Long
)

@Serializable
data class FileCompletePayload(
    val transferId: String,
    val ok: Boolean,
    val savedPath: String? = null,
    val sha256Verified: Boolean = false,
    val error: String? = null
)

@Serializable
data class FileCancelPayload(
    val transferId: String,
    val reason: String
)

@Serializable
data class QueryMacFilesPayload(
    val requestId: String,
    val folder: String = "downloads",
    val path: String? = null
)

@Serializable
data class MacFileItem(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val mimeType: String = "application/octet-stream",
    val isDirectory: Boolean = false
)

@Serializable
data class MacFilesListPayload(
    val requestId: String,
    val folder: String,
    val currentPath: String = "",
    val displayPath: String = "",
    val parentPath: String? = null,
    val files: List<MacFileItem> = emptyList()
)

@Serializable
data class RequestMacFilePayload(
    val path: String
)

sealed interface IncomingMessage {
    data class AuthChallenge(val payload: AuthChallengePayload) : IncomingMessage
    data class AuthOk(val payload: AuthOkPayload) : IncomingMessage
    data class AuthError(val payload: AuthErrorPayload) : IncomingMessage
    data class StateSnapshot(val payload: StateSnapshotPayload) : IncomingMessage
    data class FocusChanged(val payload: FocusChangedPayload) : IncomingMessage
    data class Telemetry(val payload: TelemetryPayload) : IncomingMessage
    data class ActionResult(val payload: ActionResultPayload) : IncomingMessage
    data class PortList(val payload: PortListPayload) : IncomingMessage
    data class BrowserTabs(val payload: BrowserTabsPayload) : IncomingMessage
    data class ScreenStreamStatus(val payload: ScreenStreamStatusPayload) : IncomingMessage
    data class TextInputFocus(val payload: TextInputFocusPayload) : IncomingMessage
    data class WindowList(val payload: WindowListPayload) : IncomingMessage
    data class AppList(val payload: AppListPayload) : IncomingMessage
    data class SystemControlState(val payload: SystemControlStatePayload) : IncomingMessage
    data class ShellOutput(val payload: ShellOutputPayload) : IncomingMessage
    data class HostThumbnail(val payload: HostThumbnailPayload) : IncomingMessage
    data class FileOffer(val payload: FileOfferPayload) : IncomingMessage
    data class FileChunkAck(val payload: FileChunkAckPayload) : IncomingMessage
    data class FileComplete(val payload: FileCompletePayload) : IncomingMessage
    data class FileCancel(val payload: FileCancelPayload) : IncomingMessage
    data class MacFilesList(val payload: MacFilesListPayload) : IncomingMessage
    data class Pong(val payload: PingPongPayload) : IncomingMessage
    data class Unknown(val type: String) : IncomingMessage
}

object ProtocolCodec {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    inline fun <reified T> encode(type: String, payload: T): String {
        return json.encodeToString(WireEnvelope(v = PROTOCOL_VERSION, type = type, payload = payload))
    }

    fun decode(raw: String): IncomingMessage? {
        val header = runCatching { json.decodeFromString<WireHeader>(raw) }.getOrNull() ?: return null
        if (header.v != PROTOCOL_VERSION) return null
        return decodeByType(header.type, header.payload)
    }

    private fun decodeByType(type: String, payload: JsonObject): IncomingMessage = when (type) {
        "auth_challenge" -> IncomingMessage.AuthChallenge(json.decodeFromJsonElement(payload))
        "auth_ok" -> IncomingMessage.AuthOk(json.decodeFromJsonElement(payload))
        "auth_error" -> IncomingMessage.AuthError(json.decodeFromJsonElement(payload))
        "state_snapshot" -> IncomingMessage.StateSnapshot(json.decodeFromJsonElement(payload))
        "focus_changed" -> IncomingMessage.FocusChanged(json.decodeFromJsonElement(payload))
        "telemetry" -> IncomingMessage.Telemetry(json.decodeFromJsonElement(payload))
        "action_result" -> IncomingMessage.ActionResult(json.decodeFromJsonElement(payload))
        "port_list" -> IncomingMessage.PortList(json.decodeFromJsonElement(payload))
        "browser_tabs" -> IncomingMessage.BrowserTabs(json.decodeFromJsonElement(payload))
        "screen_stream_status" -> IncomingMessage.ScreenStreamStatus(json.decodeFromJsonElement(payload))
        "text_input_focus" -> IncomingMessage.TextInputFocus(json.decodeFromJsonElement(payload))
        "window_list" -> IncomingMessage.WindowList(json.decodeFromJsonElement(payload))
        "app_list" -> IncomingMessage.AppList(json.decodeFromJsonElement(payload))
        "system_control_state" -> IncomingMessage.SystemControlState(json.decodeFromJsonElement(payload))
        "shell_output" -> IncomingMessage.ShellOutput(json.decodeFromJsonElement(payload))
        "host_thumbnail" -> IncomingMessage.HostThumbnail(json.decodeFromJsonElement(payload))
        "file_offer" -> IncomingMessage.FileOffer(json.decodeFromJsonElement(payload))
        "file_chunk_ack" -> IncomingMessage.FileChunkAck(json.decodeFromJsonElement(payload))
        "file_complete" -> IncomingMessage.FileComplete(json.decodeFromJsonElement(payload))
        "file_cancel" -> IncomingMessage.FileCancel(json.decodeFromJsonElement(payload))
        "mac_files_list" -> IncomingMessage.MacFilesList(json.decodeFromJsonElement(payload))
        "pong" -> IncomingMessage.Pong(json.decodeFromJsonElement(payload))
        else -> IncomingMessage.Unknown(type)
    }
}
