package com.phonedeck.app.ui.deck

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.Surface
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
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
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
import com.phonedeck.app.ui.components.BrowserTabsView
import com.phonedeck.app.ui.components.BtopTelemetryCockpit
import com.phonedeck.app.ui.components.KillPortSheet
import com.phonedeck.app.ui.components.MacAppsView
import com.phonedeck.app.ui.components.MacScreenView
import com.phonedeck.app.ui.components.PairingOverlay
import com.phonedeck.app.ui.components.TactileKeycap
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

@Composable
fun DeckRoute(
    transport: DeckTransportManager,
    haptics: HapticEngine
) {
    val session by transport.deckState.collectAsStateWithLifecycle()
    var showPairingDialog by remember { mutableStateOf(false) }

    LaunchedEffect(session.activeProfile.id) {
        haptics.deckMorph()
    }

    LaunchedEffect(session.phase) {
        if (session.phase == ConnectionPhase.AWAITING_PIN) {
            showPairingDialog = true
        }
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val activity = LocalContext.current.findActivity()
    DisplayRefreshRateEffect(
        keepScreenOn = session.phase == ConnectionPhase.CONNECTED && session.macAwake,
        immersiveMode = isLandscape
    )

    DeckScreen(
        session = session,
        telemetryFlow = transport.telemetryState,
        screenFrameFlow = transport.screenFrameState,
        screenStatsFlow = transport.screenStatsState,
        isLandscape = isLandscape,
        onToggleOrientation = {
            haptics.keyPress()
            activity?.requestedOrientation = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        },
        onKeyPressDown = { haptics.keyPress() },
        onInvokeAction = { action ->
            haptics.keyRelease()
            transport.invokeAction(action)
        },
        onSelectMode = { mode ->
            haptics.keyPress()
            transport.setWorkspaceMode(mode)
        },
        onOpenPairing = { showPairingDialog = true },
        onSelectBrowser = { browser -> transport.queryBrowserTabs(browser) },
        onRefreshTabs = { transport.queryBrowserTabs(session.browserName) },
        onFocusTab = { tab ->
            haptics.keyPress()
            transport.sendBrowserTabOp("focus", tab.windowIndex, tab.tabIndex)
        },
        onReloadTab = { tab ->
            haptics.keyPress()
            transport.sendBrowserTabOp("reload", tab.windowIndex, tab.tabIndex)
        },
        onCloseTab = { tab ->
            haptics.portKilled()
            transport.sendBrowserTabOp("close", tab.windowIndex, tab.tabIndex)
        },
        onUpdateTabUrl = { tab, newUrl ->
            haptics.keyPress()
            transport.sendBrowserTabOp("update_url", tab.windowIndex, tab.tabIndex, url = newUrl)
        },
        onOpenNewTab = { url ->
            haptics.keyPress()
            transport.sendBrowserTabOp("new_tab", url = url)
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
        onRemoteInput = { input -> transport.sendRemoteInput(input) },
        onRefreshApps = { transport.queryMacApps() },
        onLaunchApp = { app ->
            haptics.keyPress()
            transport.launchMacApp(bundleId = app.bundleId, name = app.name)
            transport.setWorkspaceMode(DeckWorkspaceMode.DECK)
        }
    )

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

    if (showPairingDialog) {
        PairingOverlay(
            currentHost = session.host,
            currentPort = session.port,
            authError = session.authError,
            discoveredMacs = session.discoveredMacs,
            onConnect = { host, port, pin ->
                showPairingDialog = false
                if (pin.isEmpty()) {
                    transport.connect(host = host, port = port)
                } else {
                    transport.submitPin(pin = pin, host = host, port = port)
                }
            },
            onDemoMode = {
                showPairingDialog = false
                transport.startDemoMode()
            },
            onDismiss = { showPairingDialog = false }
        )
    }
}

@Composable
fun DeckScreen(
    session: DeckSessionState,
    telemetryFlow: StateFlow<TelemetryFrame>,
    screenFrameFlow: StateFlow<ScreenVideoFrame?>,
    screenStatsFlow: StateFlow<ScreenStreamStats>,
    isLandscape: Boolean,
    onToggleOrientation: () -> Unit,
    onKeyPressDown: () -> Unit,
    onInvokeAction: (DeckAction) -> Unit,
    onSelectMode: (DeckWorkspaceMode) -> Unit,
    onOpenPairing: () -> Unit,
    onSelectBrowser: (String) -> Unit,
    onRefreshTabs: () -> Unit,
    onFocusTab: (BrowserTabItem) -> Unit,
    onReloadTab: (BrowserTabItem) -> Unit,
    onCloseTab: (BrowserTabItem) -> Unit,
    onUpdateTabUrl: (BrowserTabItem, String) -> Unit,
    onOpenNewTab: (String) -> Unit,
    onRetryStream: () -> Unit,
    onToggleFps: () -> Unit,
    onSwitchDisplay: () -> Unit,
    onRefreshWindows: () -> Unit,
    onSelectWindow: (Long?) -> Unit,
    onLaunchAppInScreen: (MacAppItem) -> Unit,
    onAttachSurface: (Surface) -> Unit,
    onDetachSurface: (Surface) -> Unit,
    onRemoteInput: (RemoteInputPayload) -> Unit,
    onRefreshApps: () -> Unit,
    onLaunchApp: (MacAppItem) -> Unit
) {
    val isFullScreenScreen = session.workspaceMode == DeckWorkspaceMode.SCREEN && isLandscape
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isFullScreenScreen) Color.Black else DeckColors.Canvas)
            .then(
                if (isFullScreenScreen) Modifier
                else Modifier.safeDrawingPadding().padding(horizontal = 16.dp, vertical = 12.dp)
            )
    ) {
        if (session.workspaceMode == DeckWorkspaceMode.SCREEN) {
            if (isLandscape) {
                MacScreenView(
                    frameFlow = screenFrameFlow,
                    statsFlow = screenStatsFlow,
                    streamStatus = session.screenStatus,
                    preferredFps = session.preferredStreamFps,
                    textInputFocus = session.textInputFocus,
                    macWindows = session.macWindows,
                    macApps = session.macApps,
                    isFullScreenLandscape = true,
                    onRetryStream = onRetryStream,
                    onToggleFps = onToggleFps,
                    onSwitchDisplay = onSwitchDisplay,
                    onRefreshWindows = onRefreshWindows,
                    onSelectWindow = onSelectWindow,
                    onLaunchAppInScreen = onLaunchAppInScreen,
                    onToggleOrientation = onToggleOrientation,
                    onExitFullScreen = { onSelectMode(DeckWorkspaceMode.DECK) },
                    onAttachSurface = onAttachSurface,
                    onDetachSurface = onDetachSurface,
                    onRemoteInput = onRemoteInput,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DeckHeaderBar(
                        session = session,
                        isLandscape = false,
                        onSelectMode = onSelectMode,
                        onToggleOrientation = onToggleOrientation,
                        onOpenPairing = onOpenPairing
                    )
                    MacScreenView(
                        frameFlow = screenFrameFlow,
                        statsFlow = screenStatsFlow,
                        streamStatus = session.screenStatus,
                        preferredFps = session.preferredStreamFps,
                        textInputFocus = session.textInputFocus,
                        macWindows = session.macWindows,
                        macApps = session.macApps,
                        isFullScreenLandscape = false,
                        onRetryStream = onRetryStream,
                        onToggleFps = onToggleFps,
                        onSwitchDisplay = onSwitchDisplay,
                        onRefreshWindows = onRefreshWindows,
                        onSelectWindow = onSelectWindow,
                        onLaunchAppInScreen = onLaunchAppInScreen,
                        onToggleOrientation = onToggleOrientation,
                        onExitFullScreen = { onSelectMode(DeckWorkspaceMode.DECK) },
                        onAttachSurface = onAttachSurface,
                        onDetachSurface = onDetachSurface,
                        onRemoteInput = onRemoteInput,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }
            }
        } else if (isLandscape) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                BtopTelemetryCockpit(
                    telemetryFlow = telemetryFlow,
                    chipName = session.chipName,
                    compact = false,
                    modifier = Modifier
                        .weight(0.30f)
                        .fillMaxHeight()
                )
                Column(
                    modifier = Modifier
                        .weight(0.70f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DeckHeaderBar(
                        session = session,
                        isLandscape = true,
                        onSelectMode = onSelectMode,
                        onToggleOrientation = onToggleOrientation,
                        onOpenPairing = onOpenPairing
                    )
                    WorkspaceRightPane(
                        session = session,
                        columns = 4,
                        onKeyPressDown = onKeyPressDown,
                        onInvokeAction = onInvokeAction,
                        onSelectBrowser = onSelectBrowser,
                        onRefreshTabs = onRefreshTabs,
                        onFocusTab = onFocusTab,
                        onReloadTab = onReloadTab,
                        onCloseTab = onCloseTab,
                        onUpdateTabUrl = onUpdateTabUrl,
                        onOpenNewTab = onOpenNewTab,
                        onRefreshApps = onRefreshApps,
                        onLaunchApp = onLaunchApp,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DeckHeaderBar(
                    session = session,
                    isLandscape = false,
                    onSelectMode = onSelectMode,
                    onToggleOrientation = onToggleOrientation,
                    onOpenPairing = onOpenPairing
                )
                if (session.workspaceMode == DeckWorkspaceMode.DECK) {
                    BtopTelemetryCockpit(
                        telemetryFlow = telemetryFlow,
                        chipName = session.chipName,
                        compact = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                WorkspaceRightPane(
                    session = session,
                    columns = 2,
                    onKeyPressDown = onKeyPressDown,
                    onInvokeAction = onInvokeAction,
                    onSelectBrowser = onSelectBrowser,
                    onRefreshTabs = onRefreshTabs,
                    onFocusTab = onFocusTab,
                    onReloadTab = onReloadTab,
                    onCloseTab = onCloseTab,
                    onUpdateTabUrl = onUpdateTabUrl,
                    onOpenNewTab = onOpenNewTab,
                    onRefreshApps = onRefreshApps,
                    onLaunchApp = onLaunchApp,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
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
            .background(Color.Black.copy(alpha = 0.94f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = timeString,
                color = DeckColors.InkPrimary.copy(alpha = 0.48f),
                fontFamily = DeckFonts.Editorial,
                fontWeight = FontWeight.Normal,
                fontSize = 44.sp,
                letterSpacing = (-1.5).sp
            )
            Text(
                text = "Mac sleeping",
                color = DeckColors.InkMuted.copy(alpha = 0.6f),
                fontFamily = DeckFonts.Interface,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun WorkspaceRightPane(
    session: DeckSessionState,
    columns: Int,
    onKeyPressDown: () -> Unit,
    onInvokeAction: (DeckAction) -> Unit,
    onSelectBrowser: (String) -> Unit,
    onRefreshTabs: () -> Unit,
    onFocusTab: (BrowserTabItem) -> Unit,
    onReloadTab: (BrowserTabItem) -> Unit,
    onCloseTab: (BrowserTabItem) -> Unit,
    onUpdateTabUrl: (BrowserTabItem, String) -> Unit,
    onOpenNewTab: (String) -> Unit,
    onRefreshApps: () -> Unit,
    onLaunchApp: (MacAppItem) -> Unit,
    modifier: Modifier = Modifier
) {
    when (session.workspaceMode) {
        DeckWorkspaceMode.DECK -> MorphingKeycapGrid(
            profile = session.activeProfile,
            columns = columns,
            feedbackMap = session.actionFeedback,
            onKeyPressDown = onKeyPressDown,
            onInvokeAction = onInvokeAction,
            modifier = modifier
        )

        DeckWorkspaceMode.TABS -> BrowserTabsView(
            browserName = session.browserName,
            tabs = session.browserTabs,
            onSelectBrowser = onSelectBrowser,
            onRefresh = onRefreshTabs,
            onFocusTab = onFocusTab,
            onReloadTab = onReloadTab,
            onCloseTab = onCloseTab,
            onUpdateTabUrl = onUpdateTabUrl,
            onOpenNewTab = onOpenNewTab,
            modifier = modifier
        )

        DeckWorkspaceMode.APPS -> MacAppsView(
            apps = session.macApps,
            onRefresh = onRefreshApps,
            onLaunchApp = onLaunchApp,
            modifier = modifier
        )

        DeckWorkspaceMode.SCREEN -> Unit
    }
}

@Composable
private fun DeckHeaderBar(
    session: DeckSessionState,
    isLandscape: Boolean,
    onSelectMode: (DeckWorkspaceMode) -> Unit,
    onToggleOrientation: () -> Unit,
    onOpenPairing: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (isLandscape) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                HeaderTitleBlock(session = session, modifier = Modifier.weight(1f))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HeaderNavTabs(activeMode = session.workspaceMode, onSelectMode = onSelectMode)
                    OrientationPillButton(onClick = onToggleOrientation)
                    ConnectionReadout(session = session, onClick = onOpenPairing)
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                HeaderTitleBlock(session = session, modifier = Modifier.weight(1f))
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OrientationPillButton(onClick = onToggleOrientation)
                    ConnectionReadout(session = session, onClick = onOpenPairing)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HeaderNavTabs(activeMode = session.workspaceMode, onSelectMode = onSelectMode)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DeckColors.Hairline)
        )
    }
}

@Composable
private fun OrientationPillButton(onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.Hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.ScreenRotation,
            contentDescription = "Rotate orientation",
            tint = DeckColors.InkSecondary,
            modifier = Modifier.size(14.dp)
        )
    }
}

@Composable
private fun HeaderTitleBlock(session: DeckSessionState, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
    ) {
        Text(
            text = session.activeAppName,
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Editorial,
            fontWeight = FontWeight.Medium,
            fontSize = 20.sp,
            letterSpacing = (-0.4).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!session.toastMessage.isNullOrBlank()) {
            Text(
                text = session.toastMessage,
                color = DeckColors.InkSecondary,
                fontFamily = DeckFonts.Interface,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HeaderNavTabs(
    activeMode: DeckWorkspaceMode,
    onSelectMode: (DeckWorkspaceMode) -> Unit
) {
    QuietNavTab("Deck", activeMode == DeckWorkspaceMode.DECK) { onSelectMode(DeckWorkspaceMode.DECK) }
    QuietNavTab("Tabs", activeMode == DeckWorkspaceMode.TABS) { onSelectMode(DeckWorkspaceMode.TABS) }
    QuietNavTab("Screen", activeMode == DeckWorkspaceMode.SCREEN) { onSelectMode(DeckWorkspaceMode.SCREEN) }
    QuietNavTab("Apps", activeMode == DeckWorkspaceMode.APPS) { onSelectMode(DeckWorkspaceMode.APPS) }
}

/**
 * Quiet editorial navigation tab with a crisp 1.5dp ember bottom underline when selected.
 */
@Composable
private fun QuietNavTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(IntrinsicSize.Max)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            color = if (selected) DeckColors.InkPrimary else DeckColors.InkMuted,
            fontFamily = DeckFonts.Interface,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            fontSize = 13.sp
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.5.dp)
                .background(if (selected) DeckColors.Ember else Color.Transparent)
        )
    }
}

@Composable
private fun ConnectionReadout(session: DeckSessionState, onClick: () -> Unit) {
    val (dotColor, label) = when (session.phase) {
        ConnectionPhase.CONNECTED -> {
            val rtt = session.rttMs?.let { "${it}ms" } ?: session.transportLabel
            DeckColors.SemanticPositive to rtt
        }
        ConnectionPhase.CONNECTING -> DeckColors.SemanticCaution to "Connecting"
        ConnectionPhase.AWAITING_PIN -> DeckColors.Ember to "Enter pin"
        ConnectionPhase.DISCONNECTED -> DeckColors.InkMuted to "Pair"
    }
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.Hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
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
            rows.forEach { rowActions ->
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowActions.forEach { action ->
                        TactileKeycap(
                            action = action,
                            feedback = feedbackMap[action.id] ?: ActionFeedback(),
                            onPressDown = onKeyPressDown,
                            onReleaseInvoke = { onInvokeAction(action) },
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

@Preview(
    name = "Galaxy S25 Landscape Dock",
    widthDp = 780,
    heightDp = 360,
    showBackground = true,
    backgroundColor = 0xFF0A0A0B
)
@Composable
fun DeckScreenLandscapePreview() {
    PhoneDeckTheme {
        val fakeTelemetry = remember { MutableStateFlow(TelemetryFrame()) }
        val fakeScreen = remember { MutableStateFlow<ScreenVideoFrame?>(null) }
        val fakeStats = remember { MutableStateFlow(ScreenStreamStats()) }
        DeckScreen(
            session = DeckSessionState(
                phase = ConnectionPhase.CONNECTED,
                transportLabel = "Wi-Fi",
                rttMs = 3,
                activeAppName = "Brave Browser",
                activeProfile = DefaultDemoProfiles.browserProfile
            ),
            telemetryFlow = fakeTelemetry,
            screenFrameFlow = fakeScreen,
            screenStatsFlow = fakeStats,
            isLandscape = true,
            onToggleOrientation = {},
            onKeyPressDown = {},
            onInvokeAction = {},
            onSelectMode = {},
            onOpenPairing = {},
            onSelectBrowser = {},
            onRefreshTabs = {},
            onFocusTab = {},
            onReloadTab = {},
            onCloseTab = {},
            onUpdateTabUrl = { _, _ -> },
            onOpenNewTab = {},
            onRetryStream = {},
            onToggleFps = {},
            onSwitchDisplay = {},
            onRefreshWindows = {},
            onSelectWindow = {},
            onLaunchAppInScreen = {},
            onAttachSurface = {},
            onDetachSurface = {},
            onRemoteInput = {},
            onRefreshApps = {},
            onLaunchApp = {}
        )
    }
}

private fun formatCurrentTime(): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
