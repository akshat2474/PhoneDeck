package com.phonedeck.app.data.transport

import android.content.Context
import android.net.Uri
import android.os.Build
import android.view.Surface
import androidx.compose.ui.graphics.ImageBitmap
import com.phonedeck.app.data.protocol.ActionInvokePayload
import com.phonedeck.app.data.protocol.ActionResultPayload
import com.phonedeck.app.data.protocol.AuthChallengePayload
import com.phonedeck.app.data.protocol.AuthOkPayload
import com.phonedeck.app.data.protocol.AuthRequestPayload
import com.phonedeck.app.data.protocol.BrowserTabItem
import com.phonedeck.app.data.protocol.BrowserTabOpPayload
import com.phonedeck.app.data.protocol.DeckAction
import com.phonedeck.app.data.protocol.DeckProfile
import com.phonedeck.app.data.protocol.FileCancelPayload
import com.phonedeck.app.data.protocol.FileChunkAckPayload
import com.phonedeck.app.data.protocol.FileCompletePayload
import com.phonedeck.app.data.protocol.FileOfferPayload
import com.phonedeck.app.data.protocol.IncomingMessage
import com.phonedeck.app.data.protocol.KillPortPayload
import com.phonedeck.app.data.protocol.LaunchAppPayload
import com.phonedeck.app.data.protocol.ListeningPort
import com.phonedeck.app.data.protocol.MacAppItem
import com.phonedeck.app.data.protocol.MacFileItem
import com.phonedeck.app.data.protocol.MacWindowItem
import com.phonedeck.app.data.protocol.PermissionStatus
import com.phonedeck.app.data.protocol.PingPongPayload
import com.phonedeck.app.data.protocol.ProtocolCodec
import com.phonedeck.app.data.protocol.QueryAppsPayload
import com.phonedeck.app.data.protocol.QueryBrowserTabsPayload
import com.phonedeck.app.data.protocol.QueryMacFilesPayload
import com.phonedeck.app.data.protocol.QueryPortsPayload
import com.phonedeck.app.data.protocol.QueryWindowsPayload
import com.phonedeck.app.data.protocol.RemoteInputPayload
import com.phonedeck.app.data.protocol.RequestMacFilePayload
import com.phonedeck.app.data.protocol.RunShellPayload
import com.phonedeck.app.data.protocol.ScreenStreamStartPayload
import com.phonedeck.app.data.protocol.ScreenStreamStatusPayload
import com.phonedeck.app.data.protocol.ScreenStreamStopPayload
import com.phonedeck.app.data.protocol.ShellOutputPayload
import com.phonedeck.app.data.protocol.SystemControlPayload
import com.phonedeck.app.data.protocol.SystemControlStatePayload
import com.phonedeck.app.data.protocol.TelemetryPayload
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

data class TextInputFocusEvent(
    val isTextInput: Boolean = false,
    val hint: String? = null,
    val seq: Long = 0L
)

/**
 * High-level deck UI state (changes only on focus switch, action ACK, tab/app refresh, or connection events).
 */
data class DeckSessionState(
    val phase: ConnectionPhase = ConnectionPhase.DISCONNECTED,
    val workspaceMode: DeckWorkspaceMode = DeckWorkspaceMode.DECK,
    val transportLabel: String = "USB",
    val host: String = TokenStore.USB_LOOPBACK_HOST,
    val port: Int = TokenStore.DEFAULT_PORT,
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
    val macWindows: List<MacWindowItem> = emptyList(),
    val systemControl: SystemControlStatePayload = SystemControlStatePayload(),
    val fileTransfers: List<FileTransferRecord> = emptyList(),
    val macFilesFolder: String = "downloads",
    val macFilesPath: String = "",
    val macFilesDisplayPath: String = "~/Downloads",
    val macFilesParentPath: String? = null,
    val macFiles: List<MacFileItem> = emptyList(),
    val phoneSaveFolderLabel: String = "Downloads/PhoneDeck",
    val hasCustomPhoneSaveFolder: Boolean = false,
    val shellHistory: List<ShellOutputPayload> = emptyList(),
    val shellRunning: Boolean = false,
    val screenStatus: ScreenStreamStatusPayload = ScreenStreamStatusPayload(streaming = false),
    val preferredStreamFps: Int = 60,
    val textInputFocus: TextInputFocusEvent = TextInputFocusEvent(),
    val toastMessage: String? = null,
    val authError: String? = null,
    val discoveredMacs: List<DiscoveredMac> = emptyList(),
    val savedDevices: List<SavedMacDevice> = emptyList(),
    val showDevicePicker: Boolean = true,
    val connectingDeviceId: String? = null,
    val connectionStatusDetail: String? = null,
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
    private val tokenStore = TokenStore(context)
    private val nsdDiscovery = NsdDiscovery(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val frameDecoder = ScreenFrameDecoder()
    private val h264Decoder = H264SurfaceDecoder(scope)
    private val demoController = DemoSessionController(scope)
    private val pendingSharedFileUris = mutableListOf<Uri>()
    private val fileTransferEngine = FileTransferEngine(
        context = context.applicationContext,
        scope = scope,
        sendJson = { type, payload -> sendTypedJson(type, payload) },
        sendBinary = { bytes -> socket?.send(bytes) == true },
        socketQueueSize = { socket?.queueSize() ?: 0L },
        onRecordsChanged = { updated -> _deckState.update { it.copy(fileTransfers = updated) } },
        onToast = { message -> showToast(message) }
    )

    private data class SavedDeviceConnectPlan(
        val device: SavedMacDevice,
        val token: String?,
        val attemptingUsb: Boolean,
        val targetMode: DeckWorkspaceMode = DeckWorkspaceMode.DECK
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(3000, TimeUnit.MILLISECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private val usbProbeClient = OkHttpClient.Builder()
        .connectTimeout(900, TimeUnit.MILLISECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private val _deckState = MutableStateFlow(DeckSessionState())
    val deckState: StateFlow<DeckSessionState> = _deckState.asStateFlow()

    private val _telemetryState = MutableStateFlow(TelemetryFrame())
    val telemetryState: StateFlow<TelemetryFrame> = _telemetryState.asStateFlow()

    private val _screenFrameState = MutableStateFlow<ScreenVideoFrame?>(null)
    val screenFrameState: StateFlow<ScreenVideoFrame?> = _screenFrameState.asStateFlow()

    val screenStatsState: StateFlow<ScreenStreamStats> = h264Decoder.stats

    private var socket: WebSocket? = null
    private var pingJob: Job? = null
    private var reconnectJob: Job? = null
    private var pendingLaunchFocusJob: Job? = null
    private var pendingSharedUrl: String? = null
    private var activePlan: SavedDeviceConnectPlan? = null
    private var reconnectAttempt = 0
    private var targetHost: String = tokenStore.lastHost
    private var targetPort: Int = tokenStore.lastPort
    private var pendingPin: String? = null
    private var pendingCertFingerprint: String? = null
    private var observedCertFingerprint: String? = null
    private var pendingServerNonce: String? = null
    private var pendingClientNonce: String? = null
    private var pendingReconnectSecret: String? = null
    private var activeDisplayIndex: Int = 0
    private var activeWindowId: Long? = null
    private var latestTabRequestId: String? = null
    private val deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    init {
        val initialSaved = tokenStore.listSavedDevices()
        _deckState.update {
            it.copy(
                savedDevices = initialSaved,
                showDevicePicker = true,
                phoneSaveFolderLabel = fileTransferEngine.phoneDestinationLabel(),
                hasCustomPhoneSaveFolder = fileTransferEngine.hasCustomPhoneDestination()
            )
        }
        nsdDiscovery.start()
        scope.launch {
            nsdDiscovery.discovered.collect { macs ->
                _deckState.update { it.copy(discoveredMacs = macs) }
            }
        }
    }

    fun setWorkspaceMode(mode: DeckWorkspaceMode) {
        if (_deckState.value.workspaceMode == DeckWorkspaceMode.SCREEN && mode != DeckWorkspaceMode.SCREEN) {
            stopScreenStream()
        }
        _deckState.update { it.copy(workspaceMode = mode) }
        requestWorkspaceData(mode)
    }

    fun openSharedUrlOnMac(rawUrl: String) {
        if (_deckState.value.phase == ConnectionPhase.CONNECTED) {
            launchMacApp(bundleId = null, name = null, url = rawUrl)
        } else {
            pendingSharedUrl = rawUrl
        }
    }

    fun connectFromPairingUri(rawUri: String): Boolean {
        val parsed = PairingUriParser.parse(rawUri) ?: return false
        connect(
            host = parsed.host,
            port = parsed.port,
            pin = parsed.pin,
            certFingerprint = parsed.certFingerprint,
            allowFallback = false,
            tokenOverride = if (parsed.pin == null) tokenStore.readToken() else null
        )
        return true
    }

    fun connectToSavedDevice(
        device: SavedMacDevice,
        initialMode: DeckWorkspaceMode = DeckWorkspaceMode.DECK
    ) {
        demoController.stop()
        reconnectJob?.cancel()
        pingJob?.cancel()
        socket?.cancel()
        socket = null

        val savedToken = tokenStore.readTokenForDevice(device)
        val plan = SavedDeviceConnectPlan(
            device = device,
            token = savedToken,
            attemptingUsb = true,
            targetMode = initialMode
        )
        activePlan = plan

        _deckState.update {
            it.copy(
                phase = ConnectionPhase.CONNECTING,
                host = USB_LOOPBACK_HOST,
                port = device.port,
                transportLabel = "USB",
                connectingDeviceId = device.id,
                connectionStatusDetail = "Trying USB…",
                authError = null,
                demoMode = false
            )
        }

        openSocket(
            host = USB_LOOPBACK_HOST,
            port = device.port,
            pin = null,
            certFingerprint = device.certFingerprint,
            allowFallback = false,
            tokenOverride = savedToken,
            useFastUsbProbe = true
        )
    }

    fun openDevicePicker() {
        stopScreenStream()
        demoController.stop()
        reconnectJob?.cancel()
        pingJob?.cancel()
        activePlan = null
        socket?.cancel()
        socket = null
        _deckState.update {
            it.copy(
                phase = ConnectionPhase.DISCONNECTED,
                workspaceMode = DeckWorkspaceMode.DECK,
                rttMs = null,
                demoMode = false,
                showDevicePicker = true,
                connectingDeviceId = null,
                connectionStatusDetail = null,
                authError = null,
                savedDevices = tokenStore.listSavedDevices()
            )
        }
    }

    fun removeSavedDevice(deviceId: String) {
        val updated = tokenStore.removeSavedDevice(deviceId)
        _deckState.update { it.copy(savedDevices = updated) }
    }

    fun autoConnectUsbFirst() {
        val firstSaved = tokenStore.listSavedDevices().firstOrNull()
        if (firstSaved != null) {
            connectToSavedDevice(firstSaved)
            return
        }
        demoController.stop()
        activePlan = null
        connect(
            host = USB_LOOPBACK_HOST,
            port = DEFAULT_PORT,
            pin = null,
            allowFallback = true,
            tokenOverride = tokenStore.readToken()
        )
    }

    fun connect(
        host: String,
        port: Int = DEFAULT_PORT,
        pin: String? = null,
        certFingerprint: String? = null,
        allowFallback: Boolean = false,
        tokenOverride: String? = tokenStore.readToken()
    ) {
        demoController.stop()
        reconnectJob?.cancel()
        pingJob?.cancel()
        activePlan = null
        socket?.cancel()
        socket = null

        val trimmedHost = host.trim()
        val transport = if (trimmedHost == USB_LOOPBACK_HOST) "USB" else "Wi-Fi"
        val resolvedFp = certFingerprint ?: tokenStore.listSavedDevices()
            .firstOrNull { SavedDeviceRegistry.sanitizeLanHost(it.lanHost) == trimmedHost }
            ?.certFingerprint
        _deckState.update {
            it.copy(
                phase = ConnectionPhase.CONNECTING,
                host = trimmedHost,
                port = port,
                transportLabel = transport,
                connectingDeviceId = null,
                connectionStatusDetail = "Connecting securely to $trimmedHost:$port...",
                authError = null,
                demoMode = false
            )
        }

        openSocket(
            host = trimmedHost,
            port = port,
            pin = pin,
            certFingerprint = resolvedFp,
            allowFallback = allowFallback,
            tokenOverride = tokenOverride,
            useFastUsbProbe = false
        )
    }

    private fun openSocket(
        host: String,
        port: Int,
        pin: String?,
        certFingerprint: String?,
        allowFallback: Boolean,
        tokenOverride: String?,
        useFastUsbProbe: Boolean
    ) {
        targetHost = host.trim()
        targetPort = port
        pendingPin = pin?.trim()?.takeIf { it.isNotEmpty() }
        pendingCertFingerprint = certFingerprint?.trim()?.lowercase()?.takeIf { it.length == 64 }
        observedCertFingerprint = null
        pendingServerNonce = null
        pendingClientNonce = null
        pendingReconnectSecret = if (pendingPin == null) tokenOverride?.takeIf { it.isNotBlank() } else null

        val req = Request.Builder().url("wss://$targetHost:$targetPort").build()
        val baseClient = if (useFastUsbProbe) usbProbeClient else client
        val pinnedClient = PinnedTlsConfig.buildPinnedClient(
            baseClient = baseClient,
            expectedFingerprintHex = pendingCertFingerprint
        ) { observed ->
            observedCertFingerprint = observed
        }
        socket = pinnedClient.newWebSocket(req, createSocketListener(allowFallback, tokenOverride))
    }

    fun submitPin(pin: String, host: String, port: Int) {
        connect(
            host = host,
            port = port,
            pin = pin,
            certFingerprint = pendingCertFingerprint ?: observedCertFingerprint,
            allowFallback = false,
            tokenOverride = null
        )
    }

    fun invokeAction(action: DeckAction) {
        if (action.kind == "kill_port_picker") {
            _deckState.update { it.copy(showPortSheet = true) }
            queryListeningPorts()
            return
        }

        setActionState(action.id, ActionVisualState.PENDING)
        if (_deckState.value.demoMode) {
            simulateDemoAction(action)
            return
        }

        val payload = ActionInvokePayload(
            requestId = UUID.randomUUID().toString(),
            actionId = action.id,
            profileId = _deckState.value.activeProfile.id
        )
        socket?.send(ProtocolCodec.encode("action_invoke", payload))
    }

    fun queryBrowserTabs(browser: String? = null) {
        val reqId = UUID.randomUUID().toString()
        latestTabRequestId = reqId
        if (!browser.isNullOrBlank()) {
            _deckState.update { it.copy(browserName = browser) }
        }
        val req = QueryBrowserTabsPayload(requestId = reqId, browser = browser)
        socket?.send(ProtocolCodec.encode("query_browser_tabs", req))
    }

    fun sendBrowserTabOp(
        op: String,
        windowIndex: Int = 1,
        tabIndex: Int = 1,
        url: String? = null,
        browser: String? = _deckState.value.browserName
    ) {
        val reqId = UUID.randomUUID().toString()
        latestTabRequestId = reqId

        // Apply instant 0ms optimistic UI update so phone responds immediately on tap.
        _deckState.update { state ->
            state.copy(
                browserTabs = applyOptimisticTabOp(
                    tabs = state.browserTabs,
                    op = op,
                    windowIndex = windowIndex,
                    tabIndex = tabIndex,
                    url = url
                )
            )
        }

        val req = BrowserTabOpPayload(
            requestId = reqId,
            browser = browser,
            op = op,
            windowIndex = windowIndex,
            tabIndex = tabIndex,
            url = url
        )
        socket?.send(ProtocolCodec.encode("browser_tab_op", req))
    }

    fun focusBrowserTabInScreen(tab: BrowserTabItem) {
        sendBrowserTabOp("focus", tab.windowIndex, tab.tabIndex)
        ensureBrowserWindowStreamedIfPinned(_deckState.value.browserName)
    }

    fun openBrowserTabInScreen(url: String) {
        sendBrowserTabOp("new_tab", url = url)
        ensureBrowserWindowStreamedIfPinned(_deckState.value.browserName)
    }

    private fun ensureBrowserWindowStreamedIfPinned(browserName: String) {
        if (activeWindowId == null) return
        val match = findMatchingBrowserWindow(browserName)
        if (match != null && match.windowId != activeWindowId) {
            selectStreamWindow(match.windowId)
            return
        }
        if (match == null) {
            scope.launch {
                delay(250)
                queryMacWindows()
                delay(250)
                findMatchingBrowserWindow(browserName)?.let { selectStreamWindow(it.windowId) }
            }
        }
    }

    private fun findMatchingBrowserWindow(browserName: String): MacWindowItem? {
        val isChrome = browserName.contains("Chrome", ignoreCase = true)
        val expectedBundle = if (isChrome) "com.google.Chrome" else "com.brave.Browser"
        return _deckState.value.macWindows.firstOrNull { win ->
            win.bundleId.equals(expectedBundle, ignoreCase = true) ||
                win.appName.contains(if (isChrome) "Chrome" else "Brave", ignoreCase = true)
        }
    }

    fun attachVideoSurface(surface: Surface) {
        h264Decoder.attachSurface(surface)
    }

    fun detachVideoSurface(surface: Surface) {
        h264Decoder.detachSurface(surface)
    }

    fun startScreenStream(
        maxWidth: Int = if (targetHost == USB_LOOPBACK_HOST) 1600 else 1280,
        fps: Int = _deckState.value.preferredStreamFps,
        quality: Double = 0.65,
        displayIndex: Int = activeDisplayIndex,
        windowId: Long? = activeWindowId
    ) {
        activeDisplayIndex = displayIndex
        activeWindowId = windowId
        h264Decoder.setTargetFpsHint(fps)
        val req = ScreenStreamStartPayload(
            maxWidth = maxWidth,
            fps = fps,
            quality = quality,
            displayIndex = displayIndex,
            windowId = windowId,
            codec = "h264"
        )
        socket?.send(ProtocolCodec.encode("screen_stream_start", req))
    }

    fun selectStreamWindow(windowId: Long?) {
        pendingLaunchFocusJob?.cancel()
        activeWindowId = windowId
        // Optimistically update the side-rail window label immediately on tap.
        val winTitle = windowId?.let { id ->
            _deckState.value.macWindows.firstOrNull { it.windowId == id }?.title
        }
        _deckState.update { state ->
            state.copy(
                screenStatus = state.screenStatus.copy(
                    windowId = windowId,
                    windowTitle = winTitle
                )
            )
        }
        startScreenStream(windowId = windowId)
    }

    fun queryMacWindows() {
        val req = QueryWindowsPayload(requestId = UUID.randomUUID().toString())
        socket?.send(ProtocolCodec.encode("query_windows", req))
    }

    fun launchAppAndFocusWindow(app: MacAppItem) {
        pendingLaunchFocusJob?.cancel()
        applyOptimisticAppFocus(bundleId = app.bundleId, name = app.name)

        // Fast path (0ms): if the app already has an on-screen window, hot-swap directly to it
        // (ScreenStreamer also activates the owning app on macOS in the same single command).
        val existingWin = _deckState.value.macWindows.firstOrNull {
            it.bundleId.equals(app.bundleId, ignoreCase = true)
        }
        if (existingWin != null) {
            selectStreamWindow(existingWin.windowId)
            return
        }

        // Cold-launch path: launch app on Mac and poll rapidly until its first window appears.
        launchMacApp(bundleId = app.bundleId, name = app.name)
        pendingLaunchFocusJob = scope.launch {
            repeat(15) { attempt ->
                delay(if (attempt == 0) 100L else 120L)
                queryMacWindows()
                delay(40L)
                val matched = _deckState.value.macWindows.firstOrNull {
                    it.bundleId.equals(app.bundleId, ignoreCase = true)
                }
                if (matched != null) {
                    selectStreamWindow(matched.windowId)
                    return@launch
                }
            }
        }
    }

    fun toggleStreamFps() {
        val nextFps = if (_deckState.value.preferredStreamFps >= 120) 60 else 120
        _deckState.update { it.copy(preferredStreamFps = nextFps) }
        if (_deckState.value.workspaceMode == DeckWorkspaceMode.SCREEN) {
            startScreenStream(fps = nextFps)
        }
    }

    fun switchScreenDisplay() {
        val count = (_deckState.value.screenStatus.displayCount ?: 1).coerceAtLeast(1)
        val nextIndex = (activeDisplayIndex + 1) % count
        startScreenStream(displayIndex = nextIndex)
    }

    fun stopScreenStream() {
        socket?.send(ProtocolCodec.encode("screen_stream_stop", ScreenStreamStopPayload()))
        _screenFrameState.value = null
        h264Decoder.reset()
        _deckState.update { it.copy(screenStatus = ScreenStreamStatusPayload(streaming = false)) }
    }

    fun sendRemoteInput(payload: RemoteInputPayload) {
        socket?.send(ProtocolCodec.encode("remote_input", payload))
    }

    fun queryMacApps() {
        val req = QueryAppsPayload(requestId = UUID.randomUUID().toString())
        socket?.send(ProtocolCodec.encode("query_apps", req))
    }

    fun launchMacApp(bundleId: String?, name: String? = null, url: String? = null) {
        if (!bundleId.isNullOrBlank()) {
            applyOptimisticAppFocus(bundleId = bundleId, name = name)
            if (_deckState.value.workspaceMode != DeckWorkspaceMode.SCREEN && activeWindowId != null) {
                val matchingWin = _deckState.value.macWindows.firstOrNull {
                    it.bundleId.equals(bundleId, ignoreCase = true)
                }
                activeWindowId = matchingWin?.windowId
            }
        }
        val req = LaunchAppPayload(
            requestId = UUID.randomUUID().toString(),
            bundleId = bundleId,
            name = name,
            url = url
        )
        socket?.send(ProtocolCodec.encode("launch_app", req))
    }

    private fun applyOptimisticAppFocus(bundleId: String, name: String?) {
        _deckState.update { state ->
            val matchedProfile = state.availableProfiles.firstOrNull { profile ->
                profile.bundleIds.any { it.equals(bundleId, ignoreCase = true) }
            } ?: state.availableProfiles.firstOrNull { it.id == "global" } ?: state.activeProfile
            val updatedApps = state.macApps.map { item ->
                val isTarget = item.bundleId.equals(bundleId, ignoreCase = true)
                item.copy(
                    isFrontmost = isTarget,
                    isRunning = item.isRunning || isTarget
                )
            }
            state.copy(
                activeBundleId = bundleId,
                activeAppName = name?.takeIf { it.isNotBlank() } ?: state.activeAppName,
                activeProfile = matchedProfile,
                macApps = updatedApps
            )
        }
    }

    fun sendSystemControl(op: String, value: Double? = null, arg: String? = null) {
        // Optimistic instant local feedback for continuous faders & toggles
        _deckState.update { state ->
            val cur = state.systemControl
            val updated = when (op) {
                "set_volume" -> cur.copy(
                    volume = (value ?: cur.volume).coerceIn(0.0, 1.0),
                    muted = if ((value ?: 0.0) > 0.01) false else cur.muted
                )
                "toggle_mute" -> cur.copy(muted = !cur.muted)
                "toggle_mic_mute" -> cur.copy(micMuted = !cur.micMuted)
                "set_brightness" -> cur.copy(brightness = (value ?: cur.brightness).coerceIn(0.05, 1.0))
                "set_clipboard", "paste_clipboard" -> cur.copy(clipboardText = arg ?: cur.clipboardText)
                else -> cur
            }
            state.copy(systemControl = updated)
        }
        val req = SystemControlPayload(op = op, value = value, arg = arg)
        socket?.send(ProtocolCodec.encode("system_control", req))
    }

    fun sendFileUrisToMac(uris: List<Uri>, destinationDir: String? = null) {
        if (uris.isEmpty()) return
        if (_deckState.value.phase != ConnectionPhase.CONNECTED) {
            synchronized(pendingSharedFileUris) {
                pendingSharedFileUris.addAll(uris)
            }
            showToast("Queued ${uris.size} file(s) — connecting to Mac…")
            if (_deckState.value.phase == ConnectionPhase.DISCONNECTED) {
                val firstSaved = _deckState.value.savedDevices.firstOrNull()
                if (firstSaved != null) {
                    connectToSavedDevice(firstSaved)
                }
            }
            return
        }
        val targetDir = destinationDir?.takeIf { it.isNotBlank() }
        uris.forEach { fileTransferEngine.sendFileUri(it, targetDir) }
    }

    fun setPhoneSaveFolder(treeUri: Uri?) {
        val label = fileTransferEngine.setPhoneDestinationTree(treeUri)
        _deckState.update {
            it.copy(
                phoneSaveFolderLabel = label,
                hasCustomPhoneSaveFolder = fileTransferEngine.hasCustomPhoneDestination()
            )
        }
        showToast("Phone downloads → $label")
    }

    fun queryMacFiles(folder: String = _deckState.value.macFilesFolder, path: String? = null) {
        _deckState.update { it.copy(macFilesFolder = folder) }
        val req = QueryMacFilesPayload(
            requestId = UUID.randomUUID().toString(),
            folder = folder,
            path = path
        )
        socket?.send(ProtocolCodec.encode("query_mac_files", req))
    }

    fun pullMacFile(path: String) {
        val req = RequestMacFilePayload(path = path)
        socket?.send(ProtocolCodec.encode("request_mac_file", req))
    }

    fun cancelFileTransfer(transferId: String) {
        fileTransferEngine.cancelTransfer(transferId)
    }

    private fun sendTypedJson(type: String, payload: Any): Boolean {
        val ws = socket ?: return false
        val encoded = when (payload) {
            is FileOfferPayload -> ProtocolCodec.encode(type, payload)
            is FileChunkAckPayload -> ProtocolCodec.encode(type, payload)
            is FileCompletePayload -> ProtocolCodec.encode(type, payload)
            is FileCancelPayload -> ProtocolCodec.encode(type, payload)
            else -> return false
        }
        return ws.send(encoded)
    }

    fun runMacShell(command: String, openInTerminal: Boolean = false) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        _deckState.update { it.copy(shellRunning = true) }
        val req = RunShellPayload(
            requestId = UUID.randomUUID().toString(),
            command = trimmed,
            openInTerminal = openInTerminal
        )
        socket?.send(ProtocolCodec.encode("run_shell", req))
    }

    fun clearShellHistory() {
        _deckState.update { it.copy(shellHistory = emptyList(), shellRunning = false) }
    }

    fun sendVoiceTextToMac(text: String, pressReturn: Boolean = false) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        sendRemoteInput(RemoteInputPayload(kind = "text", text = clean))
        if (pressReturn) {
            scope.launch {
                delay(80)
                sendRemoteInput(RemoteInputPayload(kind = "key", key = "return", modifiers = emptyList()))
            }
        }
        showToast("Typed: ${clean.take(28)}")
    }

    fun invokeGlobalAction(actionId: String) {
        if (actionId == "dev.kill_port") {
            _deckState.update { it.copy(showPortSheet = true) }
            queryListeningPorts()
            return
        }
        val payload = ActionInvokePayload(
            requestId = UUID.randomUUID().toString(),
            actionId = actionId,
            profileId = "global"
        )
        socket?.send(ProtocolCodec.encode("action_invoke", payload))
    }

    fun queryListeningPorts() {
        if (_deckState.value.demoMode) {
            _deckState.update { it.copy(listeningPorts = demoController.samplePorts()) }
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

    fun startDemoMode() {
        reconnectJob?.cancel()
        pingJob?.cancel()
        activePlan = null
        socket?.cancel()
        socket = null
        _deckState.update {
            it.copy(
                phase = ConnectionPhase.CONNECTED,
                showDevicePicker = false,
                connectingDeviceId = null,
                connectionStatusDetail = null,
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
        demoController.startTelemetry { sample ->
            _telemetryState.update { it.append(sample) }
        }
    }

    fun shutdown() {
        stopScreenStream()
        h264Decoder.shutdown()
        demoController.stop()
        pingJob?.cancel()
        reconnectJob?.cancel()
        socket?.cancel()
        nsdDiscovery.stop()
        scope.cancel()
        client.dispatcher.executorService.shutdown()
        usbProbeClient.dispatcher.executorService.shutdown()
    }

    private fun requestWorkspaceData(mode: DeckWorkspaceMode) {
        when (mode) {
            DeckWorkspaceMode.APPS -> queryMacApps()
            DeckWorkspaceMode.SCREEN -> {
                // Start video stream FIRST so metadata queries never head-of-line delay the first frame.
                startScreenStream()
                queryMacWindows()
                queryMacApps()
                queryBrowserTabs()
            }
            DeckWorkspaceMode.DECK -> Unit
        }
    }

    private fun createSocketListener(allowFallback: Boolean, tokenOverride: String?) = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (webSocket !== socket) return
            reconnectAttempt = 0
            // Server sends `auth_challenge` immediately upon TLS 1.3 handshake ready.
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (webSocket !== socket) return
            handleIncoming(text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (webSocket !== socket) return
            handleIncomingBinaryPacket(bytes)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (webSocket !== socket) return
            val isCertMismatch = generateSequence(t) { it.cause }.any {
                it.message?.contains("certificate mismatch", ignoreCase = true) == true ||
                    it is javax.net.ssl.SSLPeerUnverifiedException
            }
            if (isCertMismatch) {
                activePlan = null
                _deckState.update {
                    it.copy(
                        phase = ConnectionPhase.DISCONNECTED,
                        connectingDeviceId = null,
                        connectionStatusDetail = null,
                        authError = "TLS certificate mismatch on $targetHost. Remove and re-pair if you reinstalled PhoneDeck on Mac."
                    )
                }
                return
            }
            handleSocketClosed(allowFallback = allowFallback)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (webSocket !== socket) return
            handleSocketClosed(allowFallback = false)
        }
    }

    private fun simulateDemoAction(action: DeckAction) {
        val currentToggle = _deckState.value.actionFeedback[action.id]?.toggleActive ?: false
        scope.launch {
            delay(45)
            val nextToggle = if (action.isToggle) !currentToggle else false
            setActionState(action.id, ActionVisualState.SUCCESS, nextToggle)
            showToast("Demo: ${action.label} (${action.subtitle ?: "OK"})")
            delay(700)
            setActionState(action.id, ActionVisualState.IDLE, nextToggle)
        }
    }

    private fun handleIncomingBinaryPacket(bytes: ByteString) {
        if (FileTransferCodec.isFileChunkPacket(bytes)) {
            fileTransferEngine.handleIncomingBinaryChunk(bytes)
            return
        }
        val header = ScreenFrameDecoder.parseHeader(bytes) ?: return
        if (header.frameType == ScreenFrameDecoder.FRAME_TYPE_H264) {
            h264Decoder.enqueue(
                H264AccessUnit(
                    width = header.width,
                    height = header.height,
                    isKeyframe = header.isKeyframe,
                    packet = bytes
                )
            )
            return
        }
        frameDecoder.decodeJpegAsync(bytes, header, scope) { frame ->
            _screenFrameState.value = frame
        }
    }

    private fun handleIncoming(text: String) {
        val msg = ProtocolCodec.decode(text) ?: return
        if (handleAuthOrControlMessage(msg)) return
        handleWorkspaceMessage(msg)
    }

    private fun handleAuthOrControlMessage(msg: IncomingMessage): Boolean = when (msg) {
        is IncomingMessage.AuthChallenge -> {
            handleAuthChallenge(msg.payload)
            true
        }
        is IncomingMessage.AuthOk -> {
            handleAuthOk(msg.payload)
            true
        }
        is IncomingMessage.AuthError -> {
            val plan = activePlan
            if (plan != null && plan.attemptingUsb) {
                // Another Mac on USB rejected this saved device's token — try this Mac on LAN first.
                socket?.cancel()
                socket = null
                if (fallbackSavedDeviceToLan(plan)) {
                    return true
                }
            }
            activePlan = null
            val errorText = if (msg.payload.reason == "pin_required") null else msg.payload.message
            _deckState.update {
                it.copy(
                    phase = ConnectionPhase.AWAITING_PIN,
                    connectingDeviceId = null,
                    connectionStatusDetail = null,
                    authError = errorText
                )
            }
            true
        }
        is IncomingMessage.Telemetry -> {
            _telemetryState.update { it.append(msg.payload) }
            val currentHost = _deckState.value.hostName
            if (currentHost.isNotBlank() && msg.payload.batteryPct in 0..100) {
                val updated = tokenStore.updateLastBatteryPct(currentHost, msg.payload.batteryPct)
                if (updated != _deckState.value.savedDevices) {
                    _deckState.update { it.copy(savedDevices = updated) }
                }
            }
            true
        }
        is IncomingMessage.Pong -> {
            val rtt = (System.currentTimeMillis() - msg.payload.tsMs).toInt().coerceAtLeast(0)
            _deckState.update { it.copy(rttMs = rtt) }
            true
        }
        else -> false
    }

    private fun handleWorkspaceMessage(msg: IncomingMessage) {
        when (msg) {
            is IncomingMessage.StateSnapshot -> {
                val updatedSaved = tokenStore.updateLastActiveApp(
                    hostName = _deckState.value.hostName,
                    appName = msg.payload.activeAppName
                )
                _deckState.update {
                    it.copy(
                        activeBundleId = msg.payload.activeBundleId,
                        activeAppName = msg.payload.activeAppName,
                        macAwake = msg.payload.macAwake,
                        activeProfile = msg.payload.profile,
                        availableProfiles = msg.payload.availableProfiles,
                        permissions = msg.payload.permissions,
                        savedDevices = updatedSaved
                    )
                }
            }
            is IncomingMessage.FocusChanged -> {
                val updatedSaved = tokenStore.updateLastActiveApp(
                    hostName = _deckState.value.hostName,
                    appName = msg.payload.appName
                )
                _deckState.update {
                    it.copy(
                        activeBundleId = msg.payload.bundleId,
                        activeAppName = msg.payload.appName,
                        macAwake = msg.payload.macAwake,
                        activeProfile = msg.payload.profile,
                        savedDevices = updatedSaved
                    )
                }
            }
            is IncomingMessage.ActionResult -> handleActionResult(msg.payload)
            is IncomingMessage.PortList -> _deckState.update { it.copy(listeningPorts = msg.payload.ports) }
            is IncomingMessage.BrowserTabs -> {
                val expectedId = latestTabRequestId
                if (expectedId == null || msg.payload.requestId == expectedId) {
                    _deckState.update {
                        it.copy(browserName = msg.payload.browser, browserTabs = msg.payload.tabs)
                    }
                }
            }
            is IncomingMessage.ScreenStreamStatus -> {
                msg.payload.displayIndex?.let { activeDisplayIndex = it }
                if (!msg.payload.streaming) {
                    _screenFrameState.value = null
                    h264Decoder.reset()
                }
                _deckState.update { it.copy(screenStatus = msg.payload) }
            }
            is IncomingMessage.TextInputFocus -> _deckState.update {
                it.copy(
                    textInputFocus = TextInputFocusEvent(
                        isTextInput = msg.payload.isTextInput,
                        hint = msg.payload.hint,
                        seq = it.textInputFocus.seq + 1
                    )
                )
            }
            is IncomingMessage.WindowList -> _deckState.update { it.copy(macWindows = msg.payload.windows) }
            is IncomingMessage.AppList -> _deckState.update { it.copy(macApps = msg.payload.apps) }
            is IncomingMessage.SystemControlState -> _deckState.update { it.copy(systemControl = msg.payload) }
            is IncomingMessage.ShellOutput -> _deckState.update { state ->
                state.copy(
                    shellRunning = false,
                    shellHistory = (state.shellHistory + msg.payload).takeLast(12)
                )
            }
            is IncomingMessage.HostThumbnail -> {
                val updated = tokenStore.saveHostThumbnail(
                    hostName = msg.payload.hostName,
                    jpegBase64 = msg.payload.jpegBase64,
                    capturedAtMs = msg.payload.capturedAtMs
                )
                _deckState.update { it.copy(savedDevices = updated) }
            }
            is IncomingMessage.FileOffer -> fileTransferEngine.handleIncomingOffer(msg.payload)
            is IncomingMessage.FileChunkAck -> fileTransferEngine.handleIncomingAck(msg.payload)
            is IncomingMessage.FileComplete -> fileTransferEngine.handleIncomingComplete(msg.payload)
            is IncomingMessage.FileCancel -> fileTransferEngine.handleIncomingCancel(msg.payload)
            is IncomingMessage.MacFilesList -> _deckState.update {
                it.copy(
                    macFilesFolder = msg.payload.folder,
                    macFilesPath = msg.payload.currentPath,
                    macFilesDisplayPath = msg.payload.displayPath.ifBlank { "~/Downloads" },
                    macFilesParentPath = msg.payload.parentPath,
                    macFiles = msg.payload.files
                )
            }
            else -> Unit
        }
    }

    private fun handleAuthChallenge(payload: AuthChallengePayload) {
        val observedFp = observedCertFingerprint
        if (!observedFp.isNullOrBlank() &&
            payload.certFingerprint.isNotBlank() &&
            !MutualAuthCrypto.constantTimeEquals(observedFp, payload.certFingerprint.lowercase())
        ) {
            socket?.cancel()
            socket = null
            activePlan = null
            _deckState.update {
                it.copy(
                    phase = ConnectionPhase.DISCONNECTED,
                    connectingDeviceId = null,
                    connectionStatusDetail = null,
                    authError = "Mac TLS fingerprint mismatch during handshake"
                )
            }
            return
        }

        val serverNonce = payload.serverNonce
        val clientNonce = MutualAuthCrypto.generateNonce()
        pendingServerNonce = serverNonce
        pendingClientNonce = clientNonce

        val pin = pendingPin
        val secret = pendingReconnectSecret
        val authPayload = when {
            !pin.isNullOrBlank() -> AuthRequestPayload(
                deviceId = tokenStore.deviceId,
                deviceName = deviceName,
                pin = pin,
                clientNonce = clientNonce
            )
            !secret.isNullOrBlank() -> AuthRequestPayload(
                deviceId = tokenStore.deviceId,
                deviceName = deviceName,
                clientNonce = clientNonce,
                clientProof = MutualAuthCrypto.computeClientProof(
                    secret = secret,
                    serverNonce = serverNonce,
                    clientNonce = clientNonce,
                    deviceId = tokenStore.deviceId
                )
            )
            else -> AuthRequestPayload(
                deviceId = tokenStore.deviceId,
                deviceName = deviceName,
                clientNonce = clientNonce
            )
        }
        socket?.send(ProtocolCodec.encode("auth_request", authPayload))
    }

    private fun handleAuthOk(payload: AuthOkPayload) {
        val effectiveSecret = payload.token.ifEmpty { pendingReconnectSecret.orEmpty() }
        val sNonce = pendingServerNonce
        val cNonce = pendingClientNonce
        if (!sNonce.isNullOrBlank() && !cNonce.isNullOrBlank() && effectiveSecret.isNotBlank()) {
            val expectedServerProof = MutualAuthCrypto.computeServerProof(
                secret = effectiveSecret,
                serverNonce = sNonce,
                clientNonce = cNonce,
                deviceId = tokenStore.deviceId
            )
            val actualProof = payload.serverProof.orEmpty().lowercase()
            if (actualProof.isEmpty() || !MutualAuthCrypto.constantTimeEquals(actualProof, expectedServerProof)) {
                socket?.cancel()
                socket = null
                activePlan = null
                _deckState.update {
                    it.copy(
                        phase = ConnectionPhase.DISCONNECTED,
                        connectingDeviceId = null,
                        connectionStatusDetail = null,
                        authError = "Mac identity verification failed (server proof invalid)"
                    )
                }
                return
            }
        }

        val plan = activePlan
        if (plan != null && plan.attemptingUsb && !matchesSelectedSavedMac(plan.device, payload.hostName)) {
            socket?.cancel()
            socket = null
            if (!fallbackSavedDeviceToLan(plan)) {
                activePlan = null
                _deckState.update {
                    it.copy(
                        phase = ConnectionPhase.DISCONNECTED,
                        connectingDeviceId = null,
                        connectionStatusDetail = null,
                        authError = "USB is connected to ${payload.hostName}; ${plan.device.hostName} not found on LAN."
                    )
                }
            }
            return
        }

        val desiredMode = plan?.targetMode ?: DeckWorkspaceMode.DECK
        activePlan = null
        val transport = if (targetHost == USB_LOOPBACK_HOST) "USB" else "Wi-Fi"
        val resolvedLanHost = SavedDeviceRegistry.sanitizeLanHost(payload.lanHost)
            ?: SavedDeviceRegistry.sanitizeLanHost(targetHost)
            ?: SavedDeviceRegistry.sanitizeLanHost(plan?.device?.lanHost)

        val resolvedToken = payload.token.ifEmpty { pendingReconnectSecret.orEmpty() }
        val pinnedFp = observedCertFingerprint
            ?: payload.certFingerprint?.takeIf { it.isNotBlank() }
            ?: pendingCertFingerprint
            ?: plan?.device?.certFingerprint

        if (resolvedToken.isNotBlank()) {
            tokenStore.saveConnection(host = targetHost, port = targetPort, token = resolvedToken)
        }
        val updatedDevices = tokenStore.upsertSavedDevice(
            hostName = payload.hostName,
            chipName = payload.chipName,
            lanHost = resolvedLanHost,
            port = targetPort,
            lastTransport = if (targetHost == USB_LOOPBACK_HOST) "USB" else "LAN",
            token = resolvedToken,
            certFingerprint = pinnedFp
        )

        _deckState.update {
            it.copy(
                phase = ConnectionPhase.CONNECTED,
                workspaceMode = desiredMode,
                showDevicePicker = false,
                connectingDeviceId = null,
                connectionStatusDetail = null,
                savedDevices = updatedDevices,
                transportLabel = transport,
                host = targetHost,
                port = targetPort,
                hostName = payload.hostName,
                chipName = payload.chipName,
                authError = null
            )
        }
        startPingLoop()
        queryMacApps()
        if (desiredMode != DeckWorkspaceMode.DECK) {
            requestWorkspaceData(desiredMode)
        }
        pendingSharedUrl?.let { shared ->
            pendingSharedUrl = null
            launchMacApp(bundleId = null, name = null, url = shared)
        }
        val queuedFiles = synchronized(pendingSharedFileUris) {
            pendingSharedFileUris.toList().also { pendingSharedFileUris.clear() }
        }
        queuedFiles.forEach { fileTransferEngine.sendFileUri(it) }
    }

    private fun matchesSelectedSavedMac(selected: SavedMacDevice, actualHostName: String): Boolean {
        if (selected.id == SavedDeviceRegistry.LEGACY_MIGRATED_ID) return true
        return selected.hostName.equals(actualHostName.trim(), ignoreCase = true)
    }

    private fun fallbackSavedDeviceToLan(plan: SavedDeviceConnectPlan): Boolean {
        val candidate = SavedDeviceRegistry.resolveLanCandidate(
            device = plan.device,
            discovered = _deckState.value.discoveredMacs
        ) ?: return false

        activePlan = plan.copy(attemptingUsb = false)
        _deckState.update {
            it.copy(
                phase = ConnectionPhase.CONNECTING,
                host = candidate.host,
                port = candidate.port,
                transportLabel = "Wi-Fi",
                connectingDeviceId = plan.device.id,
                connectionStatusDetail = "USB unavailable · Trying LAN (${candidate.host})...",
                authError = null
            )
        }
        openSocket(
            host = candidate.host,
            port = candidate.port,
            pin = null,
            certFingerprint = plan.device.certFingerprint,
            allowFallback = false,
            tokenOverride = plan.token,
            useFastUsbProbe = false
        )
        return true
    }

    private fun handleActionResult(result: ActionResultPayload) {
        val visual = if (result.ok) ActionVisualState.SUCCESS else ActionVisualState.ERROR
        val resolvedToggle = result.toggleState ?: resolveClientToggle(result)
        setActionState(result.actionId, visual, resolvedToggle)
        showToast(result.message)
        scope.launch {
            delay(850)
            setActionState(result.actionId, ActionVisualState.IDLE, resolvedToggle)
        }
    }

    private fun resolveClientToggle(result: ActionResultPayload): Boolean? {
        if (!result.ok) return null
        val action = _deckState.value.activeProfile.actions.firstOrNull { it.id == result.actionId }
        if (action?.isToggle != true) return null
        val prev = _deckState.value.actionFeedback[result.actionId]?.toggleActive ?: false
        return !prev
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
                socket?.send(ProtocolCodec.encode("ping", PingPongPayload(System.currentTimeMillis())))
                delay(3000)
            }
        }
    }

    private fun handleSocketClosed(allowFallback: Boolean) {
        pingJob?.cancel()
        if (_deckState.value.demoMode) return

        val plan = activePlan
        if (plan != null) {
            if (plan.attemptingUsb && fallbackSavedDeviceToLan(plan)) {
                return
            }
            activePlan = null
            val targetLabel = if (plan.attemptingUsb) "USB or LAN" else "USB or LAN ($targetHost)"
            _deckState.update {
                it.copy(
                    phase = ConnectionPhase.DISCONNECTED,
                    rttMs = null,
                    connectingDeviceId = null,
                    connectionStatusDetail = null,
                    authError = "Couldn't reach ${plan.device.hostName} on $targetLabel. Check PhoneDeck is running on Mac."
                )
            }
            return
        }

        if (allowFallback && tryWifiFallback()) return
        if (_deckState.value.phase == ConnectionPhase.AWAITING_PIN) return

        _deckState.update {
            it.copy(
                phase = ConnectionPhase.DISCONNECTED,
                rttMs = null,
                connectingDeviceId = null,
                connectionStatusDetail = null
            )
        }
        if (!_deckState.value.showDevicePicker) {
            scheduleReconnect()
        }
    }

    private fun tryWifiFallback(): Boolean {
        if (targetHost != USB_LOOPBACK_HOST) return false
        val savedWifi = tokenStore.lastHost.takeIf { it != USB_LOOPBACK_HOST }
        val bonjourMac = _deckState.value.discoveredMacs.firstOrNull()
        val fallbackHost = savedWifi ?: bonjourMac?.host ?: return false
        val fallbackPort = bonjourMac?.port ?: DEFAULT_PORT
        connect(host = fallbackHost, port = fallbackPort, allowFallback = false)
        return true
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
        const val USB_LOOPBACK_HOST = TokenStore.USB_LOOPBACK_HOST
        const val DEFAULT_PORT = TokenStore.DEFAULT_PORT

        fun applyOptimisticTabOp(
            tabs: List<BrowserTabItem>,
            op: String,
            windowIndex: Int,
            tabIndex: Int,
            url: String?
        ): List<BrowserTabItem> = when (op) {
            "focus" -> tabs.map { item ->
                if (item.windowIndex == windowIndex) {
                    item.copy(isActive = item.tabIndex == tabIndex)
                } else {
                    item
                }
            }
            "close" -> tabs.mapNotNull { item ->
                when {
                    item.windowIndex == windowIndex && item.tabIndex == tabIndex -> null
                    item.windowIndex == windowIndex && item.tabIndex > tabIndex -> item.copy(tabIndex = item.tabIndex - 1)
                    else -> item
                }
            }
            "update_url" -> tabs.map { item ->
                if (item.windowIndex == windowIndex && item.tabIndex == tabIndex) {
                    item.copy(url = url ?: item.url, isActive = true)
                } else if (item.windowIndex == windowIndex) {
                    item.copy(isActive = false)
                } else {
                    item
                }
            }
            else -> tabs
        }
    }
}
