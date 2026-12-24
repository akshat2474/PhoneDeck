package com.phonedeck.app.data.transport

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.phonedeck.app.data.protocol.ActionInvokePayload
import com.phonedeck.app.data.protocol.ActionResultPayload
import com.phonedeck.app.data.protocol.AuthRequestPayload
import com.phonedeck.app.data.protocol.BrowserTabItem
import com.phonedeck.app.data.protocol.BrowserTabOpPayload
import com.phonedeck.app.data.protocol.DeckAction
import com.phonedeck.app.data.protocol.DeckProfile
import com.phonedeck.app.data.protocol.IncomingMessage
import com.phonedeck.app.data.protocol.KillPortPayload
import com.phonedeck.app.data.protocol.LaunchAppPayload
import com.phonedeck.app.data.protocol.ListeningPort
import com.phonedeck.app.data.protocol.MacAppItem
import com.phonedeck.app.data.protocol.PermissionStatus
import com.phonedeck.app.data.protocol.PingPongPayload
import com.phonedeck.app.data.protocol.ProtocolCodec
import com.phonedeck.app.data.protocol.QueryAppsPayload
import com.phonedeck.app.data.protocol.QueryBrowserTabsPayload
import com.phonedeck.app.data.protocol.QueryPortsPayload
import com.phonedeck.app.data.protocol.RemoteInputPayload
import com.phonedeck.app.data.protocol.ScreenStreamStartPayload
import com.phonedeck.app.data.protocol.ScreenStreamStatusPayload
import com.phonedeck.app.data.protocol.ScreenStreamStopPayload
import com.phonedeck.app.data.protocol.TelemetryPayload
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

enum class ConnectionPhase {
    DISCONNECTED,
    CONNECTING,
    AWAITING_PIN,
    CONNECTED
}

enum class ActionVisualState {
    IDLE,
    PENDING,
    SUCCESS,
    ERROR
}

enum class DeckWorkspaceMode {
    DECK,
    TABS,
    SCREEN,
    APPS
}

data class ActionFeedback(
    val state: ActionVisualState = ActionVisualState.IDLE,
    val toggleActive: Boolean = false
)

data class ScreenVideoFrame(
    val bitmap: ImageBitmap,
    val width: Int,
    val height: Int,
    val fps: Int,
    val seq: Long
)

/**
 * High-level deck UI state (changes only on focus switch, action ACK, tab/app refresh, or connection events).
 */
data class DeckSessionState(
    val phase: ConnectionPhase = ConnectionPhase.DISCONNECTED,
    val workspaceMode: DeckWorkspaceMode = DeckWorkspaceMode.DECK,
    val transportLabel: String = "USB",
    val host: String = "127.0.0.1",
    val port: Int = 7742,
    val rttMs: Int? = null,
    val hostName: String = "MacBook Pro",
    val chipName: String = "Apple M3 Pro",
    val activeBundleId: String = "",
    val activeAppName: String = "Not Connected",
    val macAwake: Boolean = true,
    val activeProfile: DeckProfile = DefaultDemoProfiles.ideProfile,
    val availableProfiles: List<DeckProfile> = DefaultDemoProfiles.all,
    val permissions: PermissionStatus = PermissionStatus(true, true, true),
    val actionFeedback: Map<String, ActionFeedback> = emptyMap(),
    val listeningPorts: List<ListeningPort> = emptyList(),
    val showPortSheet: Boolean = false,
    val browserName: String = "Brave Browser",
    val browserTabs: List<BrowserTabItem> = emptyList(),
    val macApps: List<MacAppItem> = emptyList(),
    val screenStatus: ScreenStreamStatusPayload = ScreenStreamStatusPayload(streaming = false),
    val toastMessage: String? = null,
    val authError: String? = null,
    val discoveredMacs: List<DiscoveredMac> = emptyList(),
    val demoMode: Boolean = false
)

/**
 * High-frequency telemetry snapshot isolated into its own StateFlow so Compose reads
 * happen strictly in the Draw phase with zero deck-grid recompositions.
 */
data class TelemetryFrame(
    val latest: TelemetryPayload = TelemetryPayload(
        cpuTotalPct = 18.0,
        pCoreLoads = listOf(22.0, 18.0, 14.0, 10.0, 8.0),
        eCoreLoads = listOf(28.0, 24.0, 19.0, 15.0, 12.0, 10.0),
        ramUsedBytes = 10_800_000_000L,
        ramTotalBytes = 19_327_352_832L,
        ramPressure = "normal",
        gpuUtilPct = 12.0,
        batteryPct = 86,
        batteryCharging = false,
        batteryWatts = 11.2,
        batteryMinutesLeft = 160,
        thermalState = "nominal"
    ),
    val cpuHistory: FloatArray = FloatArray(HISTORY_CAPACITY) { 18f },
    val gpuHistory: FloatArray = FloatArray(HISTORY_CAPACITY) { 12f },
    val writeIndex: Int = 0,
    val sampleCount: Long = 0L
) {
    fun append(sample: TelemetryPayload): TelemetryFrame {
        val nextCpu = cpuHistory.copyOf()
        val nextGpu = gpuHistory.copyOf()
        val idx = writeIndex % HISTORY_CAPACITY
        nextCpu[idx] = sample.cpuTotalPct.toFloat().coerceIn(0f, 100f)
        nextGpu[idx] = sample.gpuUtilPct.toFloat().coerceIn(0f, 100f)
        return copy(
            latest = sample,
            cpuHistory = nextCpu,
            gpuHistory = nextGpu,
            writeIndex = (idx + 1) % HISTORY_CAPACITY,
            sampleCount = sampleCount + 1
        )
    }

    companion object {
        const val HISTORY_CAPACITY = 60
    }
}

class DeckTransportManager(context: Context) {
    private val prefs = context.getSharedPreferences("phonedeck_prefs", Context.MODE_PRIVATE)
    private val nsdDiscovery = NsdDiscovery(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val client = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private val _deckState = MutableStateFlow(DeckSessionState())
    val deckState: StateFlow<DeckSessionState> = _deckState.asStateFlow()

    private val _telemetryState = MutableStateFlow(TelemetryFrame())
    val telemetryState: StateFlow<TelemetryFrame> = _telemetryState.asStateFlow()

    private val _screenFrameState = MutableStateFlow<ScreenVideoFrame?>(null)
    val screenFrameState: StateFlow<ScreenVideoFrame?> = _screenFrameState.asStateFlow()

    private val isDecodingFrame = AtomicBoolean(false)
    private var frameSeq = 0L
    private var fpsWindowStart = System.currentTimeMillis()
    private var fpsWindowCount = 0
    private var measuredFps = 0

    private var socket: WebSocket? = null
    private var pingJob: Job? = null
    private var reconnectJob: Job? = null
    private var demoJob: Job? = null
    private var pendingSharedUrl: String? = null
    private var reconnectAttempt = 0
    private var targetHost: String = prefs.getString(KEY_HOST, USB_LOOPBACK_HOST) ?: USB_LOOPBACK_HOST
    private var targetPort: Int = prefs.getInt(KEY_PORT, DEFAULT_PORT)
    private var pendingPin: String? = null
    private val deviceId: String = prefs.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString(KEY_DEVICE_ID, it).apply()
    }
    private val deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    init {
        nsdDiscovery.start()
        scope.launch {
            nsdDiscovery.discovered.collect { macs ->
                _deckState.update { it.copy(discoveredMacs = macs) }
            }
        }
        autoConnectUsbFirst()
    }

    fun setWorkspaceMode(mode: DeckWorkspaceMode) {
        val prev = _deckState.value.workspaceMode
        if (prev == DeckWorkspaceMode.SCREEN && mode != DeckWorkspaceMode.SCREEN) {
            stopScreenStream()
        }
        _deckState.update { it.copy(workspaceMode = mode) }
        when (mode) {
            DeckWorkspaceMode.TABS -> queryBrowserTabs()
            DeckWorkspaceMode.APPS -> queryMacApps()
            DeckWorkspaceMode.SCREEN -> startScreenStream()
            DeckWorkspaceMode.DECK -> Unit
        }
    }

    fun openSharedUrlOnMac(rawUrl: String) {
        if (_deckState.value.phase == ConnectionPhase.CONNECTED) {
            launchMacApp(bundleId = null, name = null, url = rawUrl)
        } else {
            pendingSharedUrl = rawUrl
        }
    }

    fun autoConnectUsbFirst() {
        stopDemoMode()
        val savedToken = prefs.getString(KEY_TOKEN, null)
        connect(host = USB_LOOPBACK_HOST, port = DEFAULT_PORT, pin = null, allowFallback = true, tokenOverride = savedToken)
    }

    fun connect(
        host: String,
        port: Int = DEFAULT_PORT,
        pin: String? = null,
        allowFallback: Boolean = false,
        tokenOverride: String? = prefs.getString(KEY_TOKEN, null)
    ) {
        stopDemoMode()
        reconnectJob?.cancel()
        pingJob?.cancel()
        socket?.cancel()

        targetHost = host.trim()
        targetPort = port
        pendingPin = pin?.trim()?.takeIf { it.isNotEmpty() }

        val transport = if (targetHost == USB_LOOPBACK_HOST) "USB" else "Wi-Fi"
        _deckState.update {
            it.copy(
                phase = ConnectionPhase.CONNECTING,
                host = targetHost,
                port = targetPort,
                transportLabel = transport,
                authError = null,
                demoMode = false
            )
        }

        val req = Request.Builder().url("ws://$targetHost:$targetPort").build()
        socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempt = 0
                val authPayload = AuthRequestPayload(
                    deviceId = deviceId,
                    deviceName = deviceName,
                    pin = pendingPin,
                    token = if (pendingPin == null) tokenOverride else null
                )
                webSocket.send(ProtocolCodec.encode("auth_request", authPayload))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncoming(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleIncomingBinaryFrame(bytes)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                handleSocketClosed(allowFallback = allowFallback)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                handleSocketClosed(allowFallback = false)
            }
        })
    }

    fun submitPin(pin: String, host: String, port: Int) {
        connect(host = host, port = port, pin = pin, allowFallback = false, tokenOverride = null)
    }

    fun invokeAction(action: DeckAction) {
        val state = _deckState.value
        if (action.kind == "kill_port_picker") {
            _deckState.update { it.copy(showPortSheet = true) }
            queryListeningPorts()
            return
        }

        setActionState(action.id, ActionVisualState.PENDING)

        if (state.demoMode) {
            scope.launch {
                delay(45)
                val nextToggle = if (action.isToggle) {
                    !(state.actionFeedback[action.id]?.toggleActive ?: false)
                } else {
                    false
                }
                setActionState(action.id, ActionVisualState.SUCCESS, nextToggle)
                showToast("Demo: ${action.label} (${action.subtitle ?: "OK"})")
                delay(700)
                setActionState(action.id, ActionVisualState.IDLE, nextToggle)
            }
            return
        }

        val payload = ActionInvokePayload(
            requestId = UUID.randomUUID().toString(),
            actionId = action.id,
            profileId = state.activeProfile.id
        )
        socket?.send(ProtocolCodec.encode("action_invoke", payload))
    }

    // MARK: - Browser Tabs

    fun queryBrowserTabs(browser: String? = null) {
        val req = QueryBrowserTabsPayload(requestId = UUID.randomUUID().toString(), browser = browser)
        socket?.send(ProtocolCodec.encode("query_browser_tabs", req))
    }

    fun sendBrowserTabOp(
        op: String,
        windowIndex: Int = 1,
        tabIndex: Int = 1,
        url: String? = null,
        browser: String? = _deckState.value.browserName
    ) {
        val req = BrowserTabOpPayload(
            requestId = UUID.randomUUID().toString(),
            browser = browser,
            op = op,
            windowIndex = windowIndex,
            tabIndex = tabIndex,
            url = url
        )
        socket?.send(ProtocolCodec.encode("browser_tab_op", req))
    }

    // MARK: - Live Screen Stream & Remote Input

    fun startScreenStream(maxWidth: Int = 1280, fps: Int = 18, quality: Double = 0.62) {
        val req = ScreenStreamStartPayload(maxWidth = maxWidth, fps = fps, quality = quality)
        socket?.send(ProtocolCodec.encode("screen_stream_start", req))
    }

    fun stopScreenStream() {
        socket?.send(ProtocolCodec.encode("screen_stream_stop", ScreenStreamStopPayload()))
        _deckState.update { it.copy(screenStatus = ScreenStreamStatusPayload(streaming = false)) }
    }

    fun sendRemoteInput(payload: RemoteInputPayload) {
        socket?.send(ProtocolCodec.encode("remote_input", payload))
    }

    // MARK: - Mac App Launcher

    fun queryMacApps() {
        val req = QueryAppsPayload(requestId = UUID.randomUUID().toString())
        socket?.send(ProtocolCodec.encode("query_apps", req))
    }

    fun launchMacApp(bundleId: String?, name: String? = null, url: String? = null) {
        val req = LaunchAppPayload(
            requestId = UUID.randomUUID().toString(),
            bundleId = bundleId,
            name = name,
            url = url
        )
        socket?.send(ProtocolCodec.encode("launch_app", req))
    }

    // MARK: - Ports

    fun queryListeningPorts() {
        if (_deckState.value.demoMode) {
            _deckState.update {
                it.copy(
                    listeningPorts = listOf(
                        ListeningPort(41820, "node", 3000, "127.0.0.1"),
                        ListeningPort(42910, "vite", 5173, "::1"),
                        ListeningPort(44102, "python3", 8000, "127.0.0.1")
                    )
                )
            }
            return
        }
        val req = QueryPortsPayload(requestId = UUID.randomUUID().toString())
        socket?.send(ProtocolCodec.encode("query_ports", req))
    }

    fun killPort(port: ListeningPort, force: Boolean = false) {
        if (_deckState.value.demoMode) {
            _deckState.update {
                it.copy(
                    listeningPorts = it.listeningPorts.filterNot { p -> p.pid == port.pid && p.port == port.port },
                    toastMessage = "Demo: Killed :${port.port} (${port.process})"
                )
            }
            return
        }
        val req = KillPortPayload(
            requestId = UUID.randomUUID().toString(),
            pid = port.pid,
            port = port.port,
            force = force
        )
        socket?.send(ProtocolCodec.encode("kill_port", req))
    }

    fun dismissPortSheet() {
        _deckState.update { it.copy(showPortSheet = false) }
    }

    fun switchDemoProfile(profile: DeckProfile) {
        _deckState.update {
            it.copy(
                activeProfile = profile,
                activeAppName = profile.name,
                activeBundleId = profile.bundleIds.firstOrNull() ?: ""
            )
        }
    }

    fun startDemoMode() {
        reconnectJob?.cancel()
        pingJob?.cancel()
        socket?.cancel()
        _deckState.update {
            it.copy(
                phase = ConnectionPhase.CONNECTED,
                demoMode = true,
                transportLabel = "DEMO",
                rttMs = 1,
                hostName = "MacBook Pro",
                chipName = "Apple M3 Pro",
                activeAppName = "Antigravity",
                activeProfile = DefaultDemoProfiles.ideProfile,
                availableProfiles = DefaultDemoProfiles.all,
                macAwake = true,
                authError = null
            )
        }
        demoJob?.cancel()
        demoJob = scope.launch {
            var tick = 0
            while (isActive) {
                tick++
                val wave = kotlin.math.sin(tick * 0.25)
                val cpu = (26.0 + wave * 18.0).coerceIn(5.0, 95.0)
                val gpu = (18.0 + kotlin.math.cos(tick * 0.2) * 14.0).coerceIn(2.0, 92.0)
                val sample = TelemetryPayload(
                    cpuTotalPct = cpu,
                    pCoreLoads = List(5) { i -> (cpu + (i - 2) * 7.5).coerceIn(4.0, 98.0) },
                    eCoreLoads = List(6) { i -> (cpu * 0.75 + (i - 2) * 5.0).coerceIn(6.0, 90.0) },
                    ramUsedBytes = ((11.2 + wave * 0.4) * 1024 * 1024 * 1024).toLong(),
                    ramTotalBytes = 19_327_352_832L,
                    ramPressure = if (cpu > 75) "warn" else "normal",
                    gpuUtilPct = gpu,
                    batteryPct = 84,
                    batteryCharging = false,
                    batteryWatts = (12.4 + wave * 4.2).coerceAtLeast(5.0),
                    batteryMinutesLeft = 172,
                    thermalState = "nominal",
                    tsMs = System.currentTimeMillis()
                )
                _telemetryState.update { it.append(sample) }
                delay(250)
            }
        }
    }

    fun stopDemoMode() {
        demoJob?.cancel()
        demoJob = null
    }

    fun shutdown() {
        stopScreenStream()
        stopDemoMode()
        pingJob?.cancel()
        reconnectJob?.cancel()
        socket?.cancel()
        nsdDiscovery.stop()
    }

    private fun handleIncomingBinaryFrame(bytes: ByteString) {
        if (bytes.size <= 8) return
        if (bytes[0] != 0x50.toByte() || bytes[1] != 0x44.toByte() || bytes[2] != 0x01.toByte()) return
        if (!isDecodingFrame.compareAndSet(false, true)) return

        val width = ((bytes[4].toInt() and 0xFF) shl 8) or (bytes[5].toInt() and 0xFF)
        val height = ((bytes[6].toInt() and 0xFF) shl 8) or (bytes[7].toInt() and 0xFF)
        val raw = bytes.toByteArray()

        scope.launch(Dispatchers.Default) {
            try {
                val bmp = BitmapFactory.decodeByteArray(raw, 8, raw.size - 8) ?: return@launch
                val now = System.currentTimeMillis()
                fpsWindowCount++
                if (now - fpsWindowStart >= 1000L) {
                    measuredFps = fpsWindowCount
                    fpsWindowCount = 0
                    fpsWindowStart = now
                }
                frameSeq++
                _screenFrameState.value = ScreenVideoFrame(
                    bitmap = bmp.asImageBitmap(),
                    width = width,
                    height = height,
                    fps = measuredFps,
                    seq = frameSeq
                )
            } finally {
                isDecodingFrame.set(false)
            }
        }
    }

    private fun handleIncoming(text: String) {
        when (val msg = ProtocolCodec.decode(text)) {
            is IncomingMessage.AuthOk -> handleAuthOk(msg.payload)
            is IncomingMessage.AuthError -> _deckState.update {
                it.copy(phase = ConnectionPhase.AWAITING_PIN, authError = msg.payload.message)
            }
            is IncomingMessage.StateSnapshot -> _deckState.update {
                it.copy(
                    activeBundleId = msg.payload.activeBundleId,
                    activeAppName = msg.payload.activeAppName,
                    macAwake = msg.payload.macAwake,
                    activeProfile = msg.payload.profile,
                    availableProfiles = msg.payload.availableProfiles,
                    permissions = msg.payload.permissions
                )
            }
            is IncomingMessage.FocusChanged -> _deckState.update {
                it.copy(
                    activeBundleId = msg.payload.bundleId,
                    activeAppName = msg.payload.appName,
                    macAwake = msg.payload.macAwake,
                    activeProfile = msg.payload.profile
                )
            }
            is IncomingMessage.Telemetry -> _telemetryState.update { it.append(msg.payload) }
            is IncomingMessage.ActionResult -> handleActionResult(msg.payload)
            is IncomingMessage.PortList -> _deckState.update { it.copy(listeningPorts = msg.payload.ports) }
            is IncomingMessage.BrowserTabs -> _deckState.update {
                it.copy(browserName = msg.payload.browser, browserTabs = msg.payload.tabs)
            }
            is IncomingMessage.ScreenStreamStatus -> _deckState.update {
                it.copy(screenStatus = msg.payload)
            }
            is IncomingMessage.AppList -> _deckState.update { it.copy(macApps = msg.payload.apps) }
            is IncomingMessage.Pong -> {
                val rtt = (System.currentTimeMillis() - msg.payload.tsMs).toInt().coerceAtLeast(0)
                _deckState.update { it.copy(rttMs = rtt) }
            }
            else -> Unit
        }
    }

    private fun handleAuthOk(payload: com.phonedeck.app.data.protocol.AuthOkPayload) {
        prefs.edit()
            .putString(KEY_TOKEN, payload.token)
            .putString(KEY_HOST, targetHost)
            .putInt(KEY_PORT, targetPort)
            .apply()
        _deckState.update {
            it.copy(
                phase = ConnectionPhase.CONNECTED,
                hostName = payload.hostName,
                chipName = payload.chipName,
                authError = null
            )
        }
        startPingLoop()
        pendingSharedUrl?.let { shared ->
            pendingSharedUrl = null
            launchMacApp(bundleId = null, name = null, url = shared)
        }
    }

    private fun handleActionResult(result: ActionResultPayload) {
        val visual = if (result.ok) ActionVisualState.SUCCESS else ActionVisualState.ERROR
        setActionState(result.actionId, visual, result.toggleState)
        showToast(result.message)
        scope.launch {
            delay(850)
            setActionState(result.actionId, ActionVisualState.IDLE, result.toggleState)
        }
    }

    private fun setActionState(actionId: String, state: ActionVisualState, toggleOverride: Boolean? = null) {
        _deckState.update { current ->
            val prev = current.actionFeedback[actionId] ?: ActionFeedback()
            val updated = ActionFeedback(
                state = state,
                toggleActive = toggleOverride ?: prev.toggleActive
            )
            current.copy(actionFeedback = current.actionFeedback + (actionId to updated))
        }
    }

    private fun showToast(message: String) {
        _deckState.update { it.copy(toastMessage = message) }
        scope.launch {
            delay(2400)
            _deckState.update { current ->
                if (current.toastMessage == message) current.copy(toastMessage = null) else current
            }
        }
    }

    private fun startPingLoop() {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive) {
                val ping = ProtocolCodec.encode("ping", PingPongPayload(System.currentTimeMillis()))
                socket?.send(ping)
                delay(3000)
            }
        }
    }

    private fun handleSocketClosed(allowFallback: Boolean) {
        pingJob?.cancel()
        if (_deckState.value.demoMode) return

        if (allowFallback && targetHost == USB_LOOPBACK_HOST) {
            val savedWifi = prefs.getString(KEY_HOST, null)?.takeIf { it != USB_LOOPBACK_HOST }
            val bonjourMac = _deckState.value.discoveredMacs.firstOrNull()
            val fallbackHost = savedWifi ?: bonjourMac?.host
            val fallbackPort = bonjourMac?.port ?: DEFAULT_PORT
            if (fallbackHost != null) {
                connect(host = fallbackHost, port = fallbackPort, allowFallback = false)
                return
            }
        }

        if (_deckState.value.phase == ConnectionPhase.AWAITING_PIN) return

        _deckState.update { it.copy(phase = ConnectionPhase.DISCONNECTED, rttMs = null) }
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val backoffMs = min(8000L, 1000L * (1L shl min(reconnectAttempt, 3)))
            reconnectAttempt++
            delay(backoffMs)
            if (_deckState.value.phase == ConnectionPhase.DISCONNECTED && !_deckState.value.demoMode) {
                connect(host = targetHost, port = targetPort, allowFallback = targetHost == USB_LOOPBACK_HOST)
            }
        }
    }

    companion object {
        const val USB_LOOPBACK_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 7742
        private const val KEY_HOST = "last_host"
        private const val KEY_PORT = "last_port"
        private const val KEY_TOKEN = "hmac_token"
        private const val KEY_DEVICE_ID = "device_id"
    }
}

object DefaultDemoProfiles {
    val ideProfile = DeckProfile(
        id = "ide_code",
        name = "Antigravity / Code",
        accentHex = "#38BDF8",
        bundleIds = listOf("com.google.antigravity", "com.apple.dt.Xcode", "com.microsoft.VSCode"),
        columns = 4,
        actions = listOf(
            DeckAction("code.run", "Run", "⌘R / F5", "play", "#22C55E", "keystroke"),
            DeckAction("code.test", "Test", "⌘U", "flask", "#A855F7", "keystroke"),
            DeckAction("code.git_diff", "Git Diff", "⌃⇧G", "git_diff", "#F59E0B", "keystroke"),
            DeckAction("dev.kill_port", "Kill Port", "lsof", "skull", "#EF4444", "kill_port_picker"),
            DeckAction("dev.toggle_sim", "Simulator", "iOS", "smartphone", "#06B6D4", "toggle_simulator", isToggle = true),
            DeckAction("code.terminal", "Terminal", "⌃`", "terminal", "#10B981", "keystroke"),
            DeckAction("code.palette", "Commands", "⌘⇧P", "command", "#818CF8", "keystroke"),
            DeckAction("code.format", "Format", "⌥⇧F", "sparkles", "#38BDF8", "keystroke")
        )
    )

    val browserProfile = DeckProfile(
        id = "browser",
        name = "Brave / Chrome",
        accentHex = "#FB923C",
        bundleIds = listOf("com.brave.Browser", "com.google.Chrome"),
        columns = 4,
        actions = listOf(
            DeckAction("browser.mute_tab", "Mute Tab", "Tab Audio", "volume_off", "#F59E0B", "browser_mute_tab", isToggle = true),
            DeckAction("browser.devtools", "DevTools", "⌘⌥I", "code", "#38BDF8", "keystroke"),
            DeckAction("browser.screenshot", "Screenshot", "Clip+Desk", "camera", "#A855F7", "screenshot"),
            DeckAction("browser.copy_url", "Copy URL", "Active Tab", "link", "#22C55E", "browser_copy_url"),
            DeckAction("browser.reopen_tab", "Reopen", "⌘⇧T", "undo", "#60A5FA", "keystroke"),
            DeckAction("browser.hard_reload", "Hard Reload", "⌘⇧R", "refresh", "#10B981", "keystroke"),
            DeckAction("browser.new_tab", "New Tab", "⌘T", "plus", "#E2E8F0", "keystroke"),
            DeckAction("browser.close_tab", "Close Tab", "⌘W", "close", "#EF4444", "keystroke")
        )
    )

    val discordProfile = DeckProfile(
        id = "discord",
        name = "Discord",
        accentHex = "#818CF8",
        bundleIds = listOf("com.hnc.Discord"),
        columns = 4,
        actions = listOf(
            DeckAction("discord.mute", "Mute", "⌘⇧M", "mic_off", "#EF4444", "keystroke", isToggle = true),
            DeckAction("discord.deafen", "Deafen", "⌘⇧D", "headphones_off", "#F59E0B", "keystroke", isToggle = true),
            DeckAction("discord.soundboard", "Soundboard", "⌘⇧S", "music", "#A855F7", "keystroke"),
            DeckAction("discord.quick_switch", "Switcher", "⌘K", "search", "#818CF8", "keystroke"),
            DeckAction("discord.mark_read", "Mark Read", "⇧Esc", "check", "#22C55E", "keystroke"),
            DeckAction("discord.answer", "Answer", "⌘↵", "phone", "#10B981", "keystroke"),
            DeckAction("sys.screenshot", "Screenshot", "Clip+Desk", "camera", "#38BDF8", "screenshot"),
            DeckAction("dev.kill_port", "Kill Port", "lsof", "skull", "#F43F5E", "kill_port_picker")
        )
    )

    val all = listOf(ideProfile, browserProfile, discordProfile)
}
