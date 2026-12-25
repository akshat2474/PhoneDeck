package com.phonedeck.app.ui.deck

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.speech.RecognizerIntent
import android.view.Surface
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonedeck.app.data.protocol.BrowserTabItem
import com.phonedeck.app.data.protocol.DeckAction
import com.phonedeck.app.data.protocol.DeckProfile
import com.phonedeck.app.data.protocol.MacAppItem
import com.phonedeck.app.data.protocol.RemoteInputPayload
import com.phonedeck.app.data.transport.ActionFeedback
import com.phonedeck.app.data.transport.ConnectionPhase
import com.phonedeck.app.data.transport.DeckSessionState
import com.phonedeck.app.data.transport.DeckTransportManager
import com.phonedeck.app.data.transport.DeckWorkspaceMode
import com.phonedeck.app.data.transport.DefaultDemoProfiles
import com.phonedeck.app.data.transport.ScreenStreamStats
import com.phonedeck.app.data.transport.ScreenVideoFrame
import com.phonedeck.app.data.transport.TelemetryFrame
import com.phonedeck.app.system.DisplayRefreshRateEffect
import com.phonedeck.app.system.HapticEngine
import com.phonedeck.app.ui.components.BtopTelemetryCockpit
import com.phonedeck.app.ui.components.ConnectionLauncherView
import com.phonedeck.app.ui.components.DeckProfileRail
import com.phonedeck.app.ui.components.DotMatrixText
import com.phonedeck.app.ui.components.KillPortSheet
import com.phonedeck.app.ui.components.MacAppIcon
import com.phonedeck.app.ui.components.MacAppsLauncherDialog
import com.phonedeck.app.ui.components.MacControlDeckView
import com.phonedeck.app.ui.components.MacScreenView
import com.phonedeck.app.ui.components.MacTerminalDialog
import com.phonedeck.app.ui.components.PairingOverlay
import com.phonedeck.app.ui.components.SpotlightCommandDialog
import com.phonedeck.app.ui.components.TactileKeycap
import com.phonedeck.app.ui.components.dotMatrixBackdrop
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts
import com.phonedeck.app.ui.theme.DeckMotion
import com.phonedeck.app.ui.theme.PhoneDeckTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Composable
fun DeckRoute(
    transport: DeckTransportManager,
    haptics: HapticEngine
) {
    val session by transport.deckState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showPairingDialog by remember { mutableStateOf(false) }
    var pairingHostOverride by remember { mutableStateOf<String?>(null) }
    var pairingPortOverride by remember { mutableStateOf<Int?>(null) }
    var showAppsDialog by remember { mutableStateOf(false) }
    var openAppKeysSeq by remember { mutableIntStateOf(0) }
    var showSpotlightDialog by remember { mutableStateOf(false) }
    var showTerminalDialog by remember { mutableStateOf(false) }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                haptics.keyRelease()
                transport.sendVoiceTextToMac(spoken, pressReturn = false)
            }
        }
    }

    // Connection Launcher, Deck & Apps stay vertical portrait; Mac Screen locks strictly to landscape.
    LaunchedEffect(session.workspaceMode, session.showDevicePicker) {
        val activity = context.findActivity() ?: return@LaunchedEffect
        val targetOrientation = if (!session.showDevicePicker && session.workspaceMode == DeckWorkspaceMode.SCREEN) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        if (activity.requestedOrientation != targetOrientation) {
            activity.requestedOrientation = targetOrientation
        }
    }

    LaunchedEffect(session.activeProfile.id) {
        haptics.deckMorph()
    }

    LaunchedEffect(session.phase) {
        if (session.phase == ConnectionPhase.AWAITING_PIN) {
            pairingHostOverride = session.host
            pairingPortOverride = session.port
            showPairingDialog = true
        }
    }

    // If launched via the launcher's "03 Apps" Bento tile, open the Mac Apps sheet directly over Deck.
    LaunchedEffect(session.workspaceMode, session.showDevicePicker) {
        if (!session.showDevicePicker && session.workspaceMode == DeckWorkspaceMode.APPS) {
            transport.setWorkspaceMode(DeckWorkspaceMode.DECK)
            transport.queryMacApps()
            showAppsDialog = true
        }
    }

    DisplayRefreshRateEffect(
        keepScreenOn = !session.showDevicePicker && session.phase == ConnectionPhase.CONNECTED && session.macAwake,
        immersiveMode = !session.showDevicePicker && session.workspaceMode == DeckWorkspaceMode.SCREEN
    )

    if (session.showDevicePicker) {
        ConnectionLauncherView(
            savedDevices = session.savedDevices,
            discoveredMacs = session.discoveredMacs,
            connectingDeviceId = session.connectingDeviceId,
            connectionStatusDetail = session.connectionStatusDetail,
            authError = session.authError,
            onConnectSavedDevice = { device, targetMode ->
                haptics.keyPress()
                transport.connectToSavedDevice(device, initialMode = targetMode)
            },
            onRemoveSavedDevice = { deviceId ->
                haptics.portKilled()
                transport.removeSavedDevice(deviceId)
            },
            onPairNearbyMac = { mac ->
                haptics.keyPress()
                pairingHostOverride = mac.host
                pairingPortOverride = mac.port
                showPairingDialog = true
            },
            onOpenManualPairing = {
                haptics.keyPress()
                pairingHostOverride = DeckTransportManager.USB_LOOPBACK_HOST
                pairingPortOverride = DeckTransportManager.DEFAULT_PORT
                showPairingDialog = true
            }
        )
    } else {
        DeckScreen(
        session = session,
        openAppKeysSeq = openAppKeysSeq,
        telemetryFlow = transport.telemetryState,
        screenFrameFlow = transport.screenFrameState,
        screenStatsFlow = transport.screenStatsState,
        onKeyPressDown = { haptics.keyPress() },
        onInvokeAction = { action ->
            haptics.keyRelease()
            transport.invokeAction(action)
        },
        onSystemControl = { op, value, arg ->
            if (op != "set_volume" && op != "set_brightness") {
                haptics.keyPress()
            }
            transport.sendSystemControl(op = op, value = value, arg = arg)
        },
        onOpenSpotlight = {
            haptics.keyPress()
            showSpotlightDialog = true
        },
        onOpenTerminal = {
            haptics.keyPress()
            showTerminalDialog = true
        },
        onStartVoiceType = {
            haptics.keyPress()
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to type on Mac")
            }
            runCatching { voiceLauncher.launch(intent) }.onFailure {
                Toast.makeText(context, "Speech recognition unavailable on this device", Toast.LENGTH_SHORT).show()
            }
        },
        onGlobalAction = { actionId ->
            haptics.keyPress()
            transport.invokeGlobalAction(actionId)
        },
        onSelectMode = { mode ->
            haptics.keyPress()
            transport.setWorkspaceMode(mode)
        },
        onOpenPairing = {
            haptics.keyPress()
            transport.openDevicePicker()
        },
        onOpenAppsLauncher = {
            haptics.keyPress()
            transport.queryMacApps()
            showAppsDialog = true
        },
        onSwitchAppDirect = { app ->
            haptics.keyPress()
            transport.launchMacApp(bundleId = app.bundleId, name = app.name)
        },
        onSelectBrowser = { browser -> transport.queryBrowserTabs(browser) },
        onFocusTab = { tab ->
            haptics.keyPress()
            transport.focusBrowserTabInScreen(tab)
        },
        onReloadTab = { tab ->
            haptics.keyPress()
            transport.sendBrowserTabOp("reload", tab.windowIndex, tab.tabIndex)
        },
        onCloseTab = { tab ->
            haptics.portKilled()
            transport.sendBrowserTabOp("close", tab.windowIndex, tab.tabIndex)
        },
        onOpenNewTab = { url ->
            haptics.keyPress()
            transport.openBrowserTabInScreen(url)
        },
        onRetryStream = { transport.startScreenStream() },
        onToggleFps = {
            haptics.keyPress()
            transport.toggleStreamFps()
        },
        onSwitchDisplay = { transport.switchScreenDisplay() },
        onRefreshWindows = {
            transport.queryMacWindows()
            transport.queryMacApps()
            transport.queryBrowserTabs(session.browserName)
        },
        onSelectWindow = { windowId ->
            haptics.keyPress()
            transport.selectStreamWindow(windowId)
        },
        onLaunchAppInScreen = { app ->
            haptics.keyPress()
            transport.launchAppAndFocusWindow(app)
        },
        onAttachSurface = { surface -> transport.attachVideoSurface(surface) },
        onDetachSurface = { surface -> transport.detachVideoSurface(surface) },
        onRemoteInput = { input -> transport.sendRemoteInput(input) }
        )
    }

    if (showAppsDialog) {
        MacAppsLauncherDialog(
            apps = session.macApps,
            onRefresh = { transport.queryMacApps() },
            onLaunchApp = { app ->
                haptics.keyPress()
                showAppsDialog = false
                transport.launchMacApp(bundleId = app.bundleId, name = app.name)
                openAppKeysSeq += 1
            },
            onDismiss = { showAppsDialog = false }
        )
    }

    if (session.showPortSheet) {
        KillPortSheet(
            ports = session.listeningPorts,
            onRefresh = { transport.queryListeningPorts() },
            onKill = { port, force ->
                haptics.portKilled()
                transport.killPort(port, force)
            },
            onDismiss = { transport.dismissPortSheet() }
        )
    }

    if (showSpotlightDialog) {
        SpotlightCommandDialog(
            onRunSpotlight = { query, pressEnter ->
                haptics.keyRelease()
                transport.sendSystemControl(
                    op = if (pressEnter) "spotlight_run" else "spotlight_type",
                    arg = query
                )
            },
            onOpenInScreen = { query ->
                haptics.keyRelease()
                transport.sendSystemControl(op = "spotlight_type", arg = query)
                transport.setWorkspaceMode(DeckWorkspaceMode.SCREEN)
            },
            onDismiss = { showSpotlightDialog = false }
        )
    }

    if (showTerminalDialog) {
        MacTerminalDialog(
            history = session.shellHistory,
            running = session.shellRunning,
            onRunCommand = { cmd, openInTerminal ->
                haptics.keyPress()
                transport.runMacShell(command = cmd, openInTerminal = openInTerminal)
            },
            onClearHistory = { transport.clearShellHistory() },
            onDismiss = { showTerminalDialog = false }
        )
    }

    if (showPairingDialog) {
        PairingOverlay(
            currentHost = pairingHostOverride ?: session.host,
            currentPort = pairingPortOverride ?: session.port,
            authError = session.authError,
            discoveredMacs = session.discoveredMacs,
            onConnect = { host, port, pin ->
                showPairingDialog = false
                pairingHostOverride = null
                pairingPortOverride = null
                if (pin.isEmpty()) {
                    transport.connect(host = host, port = port)
                } else {
                    transport.submitPin(pin = pin, host = host, port = port)
                }
            },
            onDemoMode = {
                showPairingDialog = false
                pairingHostOverride = null
                pairingPortOverride = null
                transport.startDemoMode()
            },
            onDismiss = {
                showPairingDialog = false
                pairingHostOverride = null
                pairingPortOverride = null
            }
        )
    }
}

@Composable
fun DeckScreen(
    session: DeckSessionState,
    openAppKeysSeq: Int = 0,
    telemetryFlow: StateFlow<TelemetryFrame>,
    screenFrameFlow: StateFlow<ScreenVideoFrame?>,
    screenStatsFlow: StateFlow<ScreenStreamStats>,
    onKeyPressDown: () -> Unit,
    onInvokeAction: (DeckAction) -> Unit,
    onSystemControl: (op: String, value: Double?, arg: String?) -> Unit,
    onOpenSpotlight: () -> Unit,
    onOpenTerminal: () -> Unit,
    onStartVoiceType: () -> Unit,
    onGlobalAction: (actionId: String) -> Unit,
    onSelectMode: (DeckWorkspaceMode) -> Unit,
    onOpenPairing: () -> Unit,
    onOpenAppsLauncher: () -> Unit,
    onSwitchAppDirect: (MacAppItem) -> Unit,
    onSelectBrowser: (String) -> Unit,
    onFocusTab: (BrowserTabItem) -> Unit,
    onReloadTab: (BrowserTabItem) -> Unit,
    onCloseTab: (BrowserTabItem) -> Unit,
    onOpenNewTab: (String) -> Unit,
    onRetryStream: () -> Unit,
    onToggleFps: () -> Unit,
    onSwitchDisplay: () -> Unit,
    onRefreshWindows: () -> Unit,
    onSelectWindow: (Long?) -> Unit,
    onLaunchAppInScreen: (MacAppItem) -> Unit,
    onAttachSurface: (Surface) -> Unit,
    onDetachSurface: (Surface) -> Unit,
    onRemoteInput: (RemoteInputPayload) -> Unit
) {
    val isFullScreenScreen = session.workspaceMode == DeckWorkspaceMode.SCREEN
    val deckPagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val pagerScope = rememberCoroutineScope()

    LaunchedEffect(openAppKeysSeq) {
        if (openAppKeysSeq > 0) {
            deckPagerState.animateScrollToPage(1)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isFullScreenScreen) Color.Black else DeckColors.Canvas)
            .then(
                if (isFullScreenScreen) Modifier
                else Modifier
                    .dotMatrixBackdrop(spacing = 14.dp, dotRadius = 0.75.dp)
                    .safeDrawingPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
    ) {
        if (isFullScreenScreen) {
            MacScreenView(
                frameFlow = screenFrameFlow,
                statsFlow = screenStatsFlow,
                streamStatus = session.screenStatus,
                preferredFps = session.preferredStreamFps,
                textInputFocus = session.textInputFocus,
                macWindows = session.macWindows,
                macApps = session.macApps,
                browserName = session.browserName,
                browserTabs = session.browserTabs,
                onSelectBrowser = onSelectBrowser,
                onFocusTab = onFocusTab,
                onReloadTab = onReloadTab,
                onCloseTab = onCloseTab,
                onOpenNewTab = onOpenNewTab,
                onRetryStream = onRetryStream,
                onToggleFps = onToggleFps,
                onSwitchDisplay = onSwitchDisplay,
                onRefreshWindows = onRefreshWindows,
                onSelectWindow = onSelectWindow,
                onLaunchAppInScreen = onLaunchAppInScreen,
                onExitToDeck = { onSelectMode(DeckWorkspaceMode.DECK) },
                onAttachSurface = onAttachSurface,
                onDetachSurface = onDetachSurface,
                onRemoteInput = onRemoteInput,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PortraitConsoleHeader(
                    session = session,
                    onSelectMode = onSelectMode,
                    onOpenPairing = onOpenPairing
                )

                BtopTelemetryCockpit(
                    telemetryFlow = telemetryFlow,
                    chipName = session.chipName,
                    compact = true,
                    modifier = Modifier.fillMaxWidth()
                )
                DeckProfileRail(
                    apps = session.macApps,
                    activeBundleId = session.activeBundleId,
                    isSystemSelected = deckPagerState.currentPage == 0,
                    onSelectSystem = {
                        pagerScope.launch { deckPagerState.animateScrollToPage(0) }
                    },
                    onSelectApp = { app ->
                        onSwitchAppDirect(app)
                        pagerScope.launch { deckPagerState.animateScrollToPage(1) }
                    },
                    onOpenAllApps = onOpenAppsLauncher,
                    modifier = Modifier.fillMaxWidth()
                )
                HorizontalPager(
                    state = deckPagerState,
                    pageSpacing = 12.dp,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) { page ->
                    if (page == 0) {
                        MacControlDeckView(
                            controlState = session.systemControl,
                            onSystemControl = onSystemControl,
                            onOpenSpotlight = onOpenSpotlight,
                            onOpenTerminal = onOpenTerminal,
                            onStartVoiceType = onStartVoiceType,
                            onGlobalAction = onGlobalAction,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        AppKeysDeckPage(
                            session = session,
                            onBackToSystem = {
                                pagerScope.launch { deckPagerState.animateScrollToPage(0) }
                            },
                            onKeyPressDown = onKeyPressDown,
                            onInvokeAction = onInvokeAction,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = !session.macAwake && session.phase == ConnectionPhase.CONNECTED,
            enter = fadeIn(tween(DeckMotion.EnterMs, easing = DeckMotion.EaseOut)),
            exit = fadeOut(tween(DeckMotion.StandardMs, easing = DeckMotion.EaseOut)),
            modifier = Modifier.fillMaxSize()
        ) {
            SleepStandbyVeil()
        }
    }
}

@Composable
private fun PortraitConsoleHeader(
    session: DeckSessionState,
    onSelectMode: (DeckWorkspaceMode) -> Unit,
    onOpenPairing: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            HeaderTitleBlock(
                session = session,
                onClick = onOpenPairing,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            ConnectionReadout(session = session, onClick = onOpenPairing)
        }
        HeaderNavTabs(activeMode = session.workspaceMode, onSelectMode = onSelectMode)
    }
}

@Composable
private fun AppKeysDeckPage(
    session: DeckSessionState,
    onBackToSystem: () -> Unit,
    onKeyPressDown: () -> Unit,
    onInvokeAction: (DeckAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeIcon = remember(session.activeBundleId, session.macApps) {
        session.macApps.firstOrNull {
            it.bundleId.equals(session.activeBundleId, ignoreCase = true)
        }?.iconBase64
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(DeckColors.Surface)
                .border(1.dp, DeckColors.Hairline, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                modifier = Modifier.weight(1f)
            ) {
                MacAppIcon(
                    bundleId = session.activeBundleId.ifBlank { session.activeAppName },
                    appName = session.activeAppName,
                    iconBase64 = activeIcon,
                    size = 24.dp
                )
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = session.activeAppName.ifBlank { session.activeProfile.name },
                        color = DeckColors.InkPrimary,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${session.activeProfile.name.uppercase()} · ${session.activeProfile.actions.size} KEYS",
                        color = DeckColors.InkMuted,
                        style = TextStyle(
                            fontFamily = DeckFonts.Mono,
                            fontSize = 9.5.sp,
                            letterSpacing = 0.5.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(DeckColors.SurfaceRecessed)
                    .border(1.dp, DeckColors.Hairline, RoundedCornerShape(8.dp))
                    .clickable(onClick = onBackToSystem)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back to System Controls",
                    tint = DeckColors.InkSecondary,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = "System",
                    color = DeckColors.InkSecondary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp
                )
            }
        }

        MorphingKeycapGrid(
            profile = session.activeProfile,
            columns = 2,
            feedbackMap = session.actionFeedback,
            onKeyPressDown = onKeyPressDown,
            onInvokeAction = onInvokeAction,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )
    }
}

@Composable
private fun SleepStandbyVeil() {
    var timeString by remember { mutableStateOf(formatCurrentTime()) }
    LaunchedEffect(Unit) {
        while (true) {
            timeString = formatCurrentTime()
            delay(10_000L)
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.96f))
            .dotMatrixBackdrop(spacing = 14.dp, dotRadius = 0.7.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            DotMatrixText(
                text = timeString,
                dotSize = 5.5.dp,
                dotGap = 2.4.dp,
                litColor = DeckColors.InkPrimary.copy(alpha = 0.80f),
                unlitColor = DeckColors.DotDim.copy(alpha = 0.45f)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(DeckColors.SignalRed)
                )
                Text(
                    text = "MAC STANDBY",
                    color = DeckColors.InkMuted,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.sp,
                        letterSpacing = 1.2.sp
                    )
                )
            }
        }
    }
}

@Composable
private fun HeaderTitleBlock(
    session: DeckSessionState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val displayMacName = remember(session.hostName) {
        session.hostName
            .removeSuffix(".local")
            .replace("-", " ")
            .ifBlank { "PhoneDeck" }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(DeckColors.Surface)
                .border(1.dp, DeckColors.HairlineStrong, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.LaptopMac,
                contentDescription = null,
                tint = DeckColors.InkPrimary,
                modifier = Modifier.size(15.dp)
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = displayMacName,
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                letterSpacing = (-0.3).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!session.toastMessage.isNullOrBlank()) {
                Text(
                    text = session.toastMessage,
                    color = DeckColors.InkSecondary,
                    fontFamily = DeckFonts.Mono,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun HeaderNavTabs(
    activeMode: DeckWorkspaceMode,
    onSelectMode: (DeckWorkspaceMode) -> Unit
) {
    val pillShape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(pillShape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, pillShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        QuietNavTab("Deck", activeMode != DeckWorkspaceMode.SCREEN, Modifier.weight(1f)) {
            onSelectMode(DeckWorkspaceMode.DECK)
        }
        QuietNavTab("Screen", activeMode == DeckWorkspaceMode.SCREEN, Modifier.weight(1f)) {
            onSelectMode(DeckWorkspaceMode.SCREEN)
        }
    }
}

@Composable
private fun QuietNavTab(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(7.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (selected) DeckColors.SurfaceInverted else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .size(4.5.dp)
                    .clip(CircleShape)
                    .background(DeckColors.SignalRed)
            )
            Spacer(modifier = Modifier.width(5.dp))
        }
        Text(
            text = label,
            color = if (selected) DeckColors.Canvas else DeckColors.InkSecondary,
            fontFamily = DeckFonts.Interface,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun ConnectionReadout(session: DeckSessionState, onClick: () -> Unit) {
    val (dotColor, label) = when (session.phase) {
        ConnectionPhase.CONNECTED -> {
            val tag = if (session.transportLabel == "Wi-Fi") "LAN" else session.transportLabel
            val rtt = session.rttMs?.let { "$tag · ${it}ms" } ?: tag
            DeckColors.SemanticPositive to rtt
        }
        ConnectionPhase.CONNECTING -> DeckColors.SemanticCaution to "Connecting"
        ConnectionPhase.AWAITING_PIN -> DeckColors.SignalRed to "Enter pin"
        ConnectionPhase.DISCONNECTED -> DeckColors.InkMuted to "Pair"
    }
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.Hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = DeckColors.InkSecondary,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Normal,
                fontSize = 11.sp,
                fontFeatureSettings = "tnum"
            )
        )
    }
}

@Composable
private fun MorphingKeycapGrid(
    profile: DeckProfile,
    columns: Int,
    feedbackMap: Map<String, ActionFeedback>,
    onKeyPressDown: () -> Unit,
    onInvokeAction: (DeckAction) -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedContent(
        targetState = profile,
        transitionSpec = {
            (fadeIn(tween(DeckMotion.StandardMs, easing = DeckMotion.EaseOut)) +
                scaleIn(initialScale = 0.985f, animationSpec = tween(DeckMotion.StandardMs, easing = DeckMotion.EaseOut)))
                .togetherWith(fadeOut(tween(DeckMotion.FastMs, easing = DeckMotion.EaseOut)))
        },
        contentKey = { it.id },
        label = "deck_morph",
        modifier = modifier
    ) { activeProfile ->
        val rows = remember(activeProfile.actions, columns) {
            activeProfile.actions.chunked(columns.coerceAtLeast(2))
        }
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            rows.forEachIndexed { rowIdx, rowActions ->
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowActions.forEachIndexed { colIdx, action ->
                        TactileKeycap(
                            action = action,
                            feedback = feedbackMap[action.id] ?: ActionFeedback(),
                            onPressDown = onKeyPressDown,
                            onReleaseInvoke = { onInvokeAction(action) },
                            keyIndex = rowIdx * columns + colIdx + 1,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                    repeat(columns - rowActions.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Preview(
    name = "Galaxy S25 Portrait Control Console",
    widthDp = 360,
    heightDp = 780,
    showBackground = true,
    backgroundColor = 0xFF000000
)
@Composable
fun DeckScreenPortraitPreview() {
    PhoneDeckTheme {
        val fakeTelemetry = remember { MutableStateFlow(TelemetryFrame()) }
        val fakeScreen = remember { MutableStateFlow<ScreenVideoFrame?>(null) }
        val fakeStats = remember { MutableStateFlow(ScreenStreamStats()) }
        DeckScreen(
            session = DeckSessionState(
                phase = ConnectionPhase.CONNECTED,
                transportLabel = "USB",
                rttMs = 5,
                activeAppName = "Brave Browser",
                activeProfile = DefaultDemoProfiles.browserProfile
            ),
            telemetryFlow = fakeTelemetry,
            screenFrameFlow = fakeScreen,
            screenStatsFlow = fakeStats,
            onKeyPressDown = {},
            onInvokeAction = {},
            onSystemControl = { _, _, _ -> },
            onOpenSpotlight = {},
            onOpenTerminal = {},
            onStartVoiceType = {},
            onGlobalAction = {},
            onSelectMode = {},
            onOpenPairing = {},
            onOpenAppsLauncher = {},
            onSwitchAppDirect = {},
            onSelectBrowser = {},
            onFocusTab = {},
            onReloadTab = {},
            onCloseTab = {},
            onOpenNewTab = {},
            onRetryStream = {},
            onToggleFps = {},
            onSwitchDisplay = {},
            onRefreshWindows = {},
            onSelectWindow = {},
            onLaunchAppInScreen = {},
            onAttachSurface = {},
            onDetachSurface = {},
            onRemoteInput = {}
        )
    }
}

private fun formatCurrentTime(): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
