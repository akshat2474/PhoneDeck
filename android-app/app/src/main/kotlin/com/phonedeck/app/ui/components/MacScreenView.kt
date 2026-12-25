package com.phonedeck.app.ui.components

import android.content.Intent
import android.graphics.SurfaceTexture
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DesktopMac
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonedeck.app.data.protocol.BrowserTabItem
import com.phonedeck.app.data.protocol.MacAppItem
import com.phonedeck.app.data.protocol.MacWindowItem
import com.phonedeck.app.data.protocol.RemoteInputPayload
import com.phonedeck.app.data.protocol.ScreenStreamStatusPayload
import com.phonedeck.app.data.transport.ScreenStreamStats
import com.phonedeck.app.data.transport.ScreenVideoFrame
import com.phonedeck.app.data.transport.TextInputFocusEvent
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts
import com.phonedeck.app.ui.theme.DeckMotion
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

enum class ScreenPointerMode(val label: String) {
    CLICK("Click"),
    SCROLL("Scroll"),
    DRAG("Drag")
}

/**
 * Landscape-only 1x 60/120fps Mac display & per-app window viewport:
 * - Always-visible compact top control bar (Deck, App/Window, Hz, Click/Scroll/Drag, R-Click, Keyboard)
 * - Zero-delay tap-on-up click injection + dedicated 1-finger Scroll mode
 * - Smooth 1x vertical shift centering any tapped Mac textbox between the top bar and floating keyboard,
 *   returning smoothly to panY = 0 when done.
 */
@Composable
fun MacScreenView(
    frameFlow: StateFlow<ScreenVideoFrame?>,
    statsFlow: StateFlow<ScreenStreamStats>,
    streamStatus: ScreenStreamStatusPayload,
    accessibilityGranted: Boolean = true,
    preferredFps: Int,
    textInputFocus: TextInputFocusEvent,
    macWindows: List<MacWindowItem>,
    macApps: List<MacAppItem>,
    browserName: String,
    browserTabs: List<BrowserTabItem>,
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
    onExitToDeck: () -> Unit,
    onAttachSurface: (Surface) -> Unit,
    onDetachSurface: (Surface) -> Unit,
    onRemoteInput: (RemoteInputPayload) -> Unit,
    modifier: Modifier = Modifier
) {
    val frameState = frameFlow.collectAsStateWithLifecycle()
    val statsState = statsFlow.collectAsStateWithLifecycle()
    val keyboardController = LocalSoftwareKeyboardController.current
    val inputFocusRequester = remember { FocusRequester() }
    val density = LocalDensity.current

    var pointerMode by remember { mutableStateOf(ScreenPointerMode.CLICK) }
    var showKeyboardBar by remember { mutableStateOf(false) }
    var showWindowSwitcher by remember { mutableStateOf(false) }
    var focusTriggerCount by remember { mutableIntStateOf(0) }
    var textDraft by remember { mutableStateOf("") }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var lastPointerNorm by remember { mutableStateOf(0.5 to 0.5) }
    var keyboardBarHeightPx by remember { mutableIntStateOf(0) }

    val stats = statsState.value
    val jpegFrame = frameState.value
    val videoWidth = when {
        stats.width > 0 -> stats.width
        jpegFrame != null -> jpegFrame.width
        streamStatus.width > 0 -> streamStatus.width
        else -> 1600
    }
    val videoHeight = when {
        stats.height > 0 -> stats.height
        jpegFrame != null -> jpegFrame.height
        streamStatus.height > 0 -> streamStatus.height
        else -> 1040
    }
    val hasActiveVideo = stats.hasVideo || jpegFrame != null
    val useH264Surface = (streamStatus.codec ?: "h264") == "h264"

    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val activeKeyBarPx = if (keyboardBarHeightPx > 0) keyboardBarHeightPx.toFloat() else with(density) { 44.dp.toPx() }

    var sawImeOpen by remember { mutableStateOf(false) }
    LaunchedEffect(imeBottomPx, showKeyboardBar) {
        if (showKeyboardBar && imeBottomPx > 100) {
            sawImeOpen = true
        } else if (showKeyboardBar && sawImeOpen && imeBottomPx == 0) {
            sawImeOpen = false
            showKeyboardBar = false
        }
        if (!showKeyboardBar) {
            sawImeOpen = false
        }
    }

    LaunchedEffect(textInputFocus.seq) {
        if (textInputFocus.seq == 0L) return@LaunchedEffect
        if (textInputFocus.isTextInput) {
            showKeyboardBar = true
            focusTriggerCount++
        } else if (textDraft.isEmpty()) {
            keyboardController?.hide()
            showKeyboardBar = false
        }
    }

    LaunchedEffect(showKeyboardBar, focusTriggerCount) {
        if (showKeyboardBar) {
            delay(35)
            runCatching { inputFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    fun dismissKeyboardAndRestore() {
        keyboardController?.hide()
        showKeyboardBar = false
        sawImeOpen = false
    }

    // Pure 1x vertical shift when typing; HUD lives in left/right black rails so top edge is 100% unobstructed.
    val targetPanY = if (showKeyboardBar && containerSize.width > 0 && containerSize.height > 0) {
        val estimatedImePx = if (imeBottomPx > 0) imeBottomPx.toFloat() else containerSize.height * 0.56f
        ScreenViewportMath.computeKeyboardFocusTransform(
            targetNormY = lastPointerNorm.second,
            containerWidth = containerSize.width.toFloat(),
            containerHeight = containerSize.height.toFloat(),
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            topBarPx = 0f,
            keyboardCoveredBottomPx = estimatedImePx + activeKeyBarPx
        ).panY
    } else {
        0f
    }

    val effectivePanY by animateFloatAsState(
        targetValue = targetPanY,
        animationSpec = tween(durationMillis = DeckMotion.StandardMs, easing = DeckMotion.EaseOut),
        label = "screen_pan_y"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { containerSize = it }
    ) {
        // 1x hardware video layer
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = effectivePanY },
            contentAlignment = Alignment.Center
        ) {
            if (useH264Surface) {
                val aspect = (videoWidth.toFloat() / videoHeight.coerceAtLeast(1).toFloat()).coerceIn(0.4f, 3.2f)
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            var boundSurface: Surface? = null
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                    boundSurface?.release()
                                    val s = Surface(st)
                                    boundSurface = s
                                    onAttachSurface(s)
                                }

                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                    boundSurface?.let(onAttachSurface)
                                }

                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    boundSurface?.let {
                                        onDetachSurface(it)
                                        it.release()
                                    }
                                    boundSurface = null
                                    return true
                                }

                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                            }
                        }
                    },
                    modifier = Modifier.aspectRatio(aspect)
                )
            }
        }

        MacVideoGestureOverlay(
            frameState = frameState,
            drawJpeg = !useH264Surface,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            containerSize = containerSize,
            panY = effectivePanY,
            pointerMode = pointerMode,
            onPointerNormalized = { nx, ny -> lastPointerNorm = nx to ny },
            onRemoteInput = onRemoteInput,
            modifier = Modifier.fillMaxSize()
        )

        if (!hasActiveVideo) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = streamStatus.error ?: "Waiting for Mac display",
                    color = if (streamStatus.error != null) DeckColors.InkPrimary else DeckColors.InkSecondary,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 13.sp
                )
                Button(
                    onClick = onRetryStream,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DeckColors.InkPrimary,
                        contentColor = DeckColors.Canvas
                    ),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Start stream", fontFamily = DeckFonts.Interface, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                }
            }
        }

        if (!accessibilityGranted) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xE618181D))
                    .border(1.dp, DeckColors.SignalRed.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(DeckColors.SignalRed)
                )
                Text(
                    text = "Grant Accessibility on Mac to enable remote clicks & typing",
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp
                )
            }
        }

        // Always-visible Left & Right side rails placed in the unused black pillarbox margins
        // so 100% of the Mac display stays unobstructed (and all controls remain visible above the keyboard).
        val activeSourceLabel = streamStatus.windowTitle
            ?.takeIf { it.isNotBlank() }
            ?.take(10)
            ?: "App / Full"
        val liveFps = if (stats.hasVideo) stats.fps else (jpegFrame?.fps ?: 0)

        ScreenLeftSideRail(
            hasActiveVideo = hasActiveVideo,
            liveFps = liveFps,
            preferredFps = preferredFps,
            sourceLabel = activeSourceLabel,
            streamStatus = streamStatus,
            showKeyboardBar = showKeyboardBar,
            onExitToDeck = onExitToDeck,
            onOpenWindowSwitcher = {
                onRefreshWindows()
                showWindowSwitcher = true
            },
            onToggleFps = onToggleFps,
            onSwitchDisplay = onSwitchDisplay,
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(start = 6.dp, top = 4.dp)
        )

        ScreenRightSideRail(
            pointerMode = pointerMode,
            showKeyboardBar = showKeyboardBar,
            onCyclePointerMode = {
                pointerMode = when (pointerMode) {
                    ScreenPointerMode.CLICK -> ScreenPointerMode.SCROLL
                    ScreenPointerMode.SCROLL -> ScreenPointerMode.DRAG
                    ScreenPointerMode.DRAG -> ScreenPointerMode.CLICK
                }
            },
            onRightClick = {
                val (nx, ny) = lastPointerNorm
                onRemoteInput(RemoteInputPayload(kind = "right_click", xNorm = nx, yNorm = ny))
            },
            onToggleKeyboard = {
                if (showKeyboardBar) {
                    dismissKeyboardAndRestore()
                } else {
                    showKeyboardBar = true
                    focusTriggerCount++
                }
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(end = 6.dp, top = 4.dp)
        )

        if (showKeyboardBar) {
            FloatingKeyboardBar(
                textDraft = textDraft,
                placeholder = textInputFocus.hint?.takeIf { it.isNotBlank() } ?: "Type to Mac",
                focusRequester = inputFocusRequester,
                onTextChange = { textDraft = it },
                onSendTextOnly = {
                    if (textDraft.isNotEmpty()) {
                        onRemoteInput(RemoteInputPayload(kind = "text", text = textDraft))
                        textDraft = ""
                    }
                },
                onSendAndDone = {
                    if (textDraft.isNotEmpty()) {
                        onRemoteInput(RemoteInputPayload(kind = "text", text = textDraft))
                        textDraft = ""
                    }
                    onRemoteInput(RemoteInputPayload(kind = "key", key = "return", modifiers = emptyList()))
                    dismissKeyboardAndRestore()
                },
                onSendKey = { key, mods ->
                    onRemoteInput(RemoteInputPayload(kind = "key", key = key, modifiers = mods))
                },
                onClose = { dismissKeyboardAndRestore() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .imePadding()
                    .onSizeChanged { keyboardBarHeightPx = it.height }
            )
        }
    }

    if (showWindowSwitcher) {
        ScreenWindowSwitcherDialog(
            activeWindowId = streamStatus.windowId,
            windows = macWindows,
            apps = macApps,
            browserName = browserName,
            browserTabs = browserTabs,
            onRefresh = onRefreshWindows,
            onSelectBrowser = onSelectBrowser,
            onSelectFullDisplay = {
                showWindowSwitcher = false
                onSelectWindow(null)
            },
            onSelectWindow = { win ->
                showWindowSwitcher = false
                onSelectWindow(win.windowId)
            },
            onFocusTab = { tab ->
                showWindowSwitcher = false
                onFocusTab(tab)
            },
            onReloadTab = onReloadTab,
            onCloseTab = onCloseTab,
            onOpenNewTab = { url ->
                showWindowSwitcher = false
                onOpenNewTab(url)
            },
            onLaunchApp = { app ->
                showWindowSwitcher = false
                onLaunchAppInScreen(app)
            },
            onDismiss = { showWindowSwitcher = false }
        )
    }
}

@Composable
private fun ScreenLeftSideRail(
    hasActiveVideo: Boolean,
    liveFps: Int,
    preferredFps: Int,
    sourceLabel: String,
    streamStatus: ScreenStreamStatusPayload,
    showKeyboardBar: Boolean,
    onExitToDeck: () -> Unit,
    onOpenWindowSwitcher: () -> Unit,
    onToggleFps: () -> Unit,
    onSwitchDisplay: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(68.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(DeckColors.Canvas.copy(alpha = 0.88f))
            .border(1.dp, DeckColors.Hairline, RoundedCornerShape(10.dp))
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SideRailButton(label = "Deck", active = false, onClick = onExitToDeck)
        SideRailButton(
            label = sourceLabel,
            active = streamStatus.windowId != null,
            onClick = onOpenWindowSwitcher
        )
        SideRailHzButton(
            preferredFps = preferredFps,
            liveFps = if (hasActiveVideo) liveFps else null,
            active = preferredFps >= 120,
            onClick = onToggleFps
        )
        val displayCount = streamStatus.displayCount ?: 1
        if (displayCount > 1 && streamStatus.windowId == null && !showKeyboardBar) {
            val activeIdx = (streamStatus.displayIndex ?: 0) + 1
            SideRailButton(
                label = "D$activeIdx/$displayCount",
                active = false,
                onClick = onSwitchDisplay
            )
        }
    }
}

@Composable
private fun ScreenRightSideRail(
    pointerMode: ScreenPointerMode,
    showKeyboardBar: Boolean,
    onCyclePointerMode: () -> Unit,
    onRightClick: () -> Unit,
    onToggleKeyboard: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(68.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(DeckColors.Canvas.copy(alpha = 0.88f))
            .border(1.dp, DeckColors.Hairline, RoundedCornerShape(10.dp))
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SideRailButton(
            label = pointerMode.label,
            active = pointerMode != ScreenPointerMode.CLICK,
            onClick = onCyclePointerMode
        )
        SideRailButton(
            label = "R-Click",
            active = false,
            onClick = onRightClick
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (showKeyboardBar) DeckColors.InkPrimary else DeckColors.SurfaceRaised)
                .clickable(onClick = onToggleKeyboard),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Keyboard,
                contentDescription = "Keyboard",
                tint = if (showKeyboardBar) DeckColors.Canvas else DeckColors.InkSecondary,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
private fun SideRailButton(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) DeckColors.SignalRed else DeckColors.Surface)
            .border(1.dp, if (active) DeckColors.SignalRed else DeckColors.Hairline, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.Medium,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SideRailHzButton(
    preferredFps: Int,
    liveFps: Int?,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) DeckColors.SignalRed else DeckColors.Surface)
            .border(1.dp, if (active) DeckColors.SignalRed else DeckColors.Hairline, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 1.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "${preferredFps}Hz",
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp,
            lineHeight = 11.sp,
            maxLines = 1
        )
        if (liveFps != null && liveFps > 0) {
            Text(
                text = "${liveFps}fps",
                color = if (active) DeckColors.InkPrimary.copy(alpha = 0.85f) else DeckColors.InkSecondary,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 9.sp,
                    lineHeight = 10.sp,
                    fontFeatureSettings = "tnum"
                ),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun HudIconButton(
    active: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) DeckColors.InkPrimary else DeckColors.SurfaceRaised)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun MacVideoGestureOverlay(
    frameState: State<ScreenVideoFrame?>,
    drawJpeg: Boolean,
    videoWidth: Int,
    videoHeight: Int,
    containerSize: IntSize,
    panY: Float,
    pointerMode: ScreenPointerMode,
    onPointerNormalized: (Double, Double) -> Unit,
    onRemoteInput: (RemoteInputPayload) -> Unit,
    modifier: Modifier = Modifier
) {
    fun toNormalized(pos: Offset): Pair<Double, Double> {
        val (nx, ny) = ScreenViewportMath.screenToNormalized(
            screenX = pos.x,
            screenY = pos.y,
            containerWidth = containerSize.width.toFloat(),
            containerHeight = containerSize.height.toFloat(),
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            panY = panY
        )
        onPointerNormalized(nx, ny)
        return nx to ny
    }

    var lastTapTimeMs by remember { mutableStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }

    Canvas(
        modifier = modifier
            .pointerInput(pointerMode, containerSize, videoWidth, videoHeight, panY) {
                awaitEachGesture {
                    handleZeroLagGesture(
                        pointerMode = pointerMode,
                        lastTapTimeMs = lastTapTimeMs,
                        lastTapPos = lastTapPos,
                        onRecordTap = { t, p ->
                            lastTapTimeMs = t
                            lastTapPos = p
                        },
                        toNormalized = ::toNormalized,
                        onRemoteInput = onRemoteInput
                    )
                }
            }
    ) {
        if (!drawJpeg) return@Canvas
        val frame = frameState.value ?: return@Canvas
        val scale = min(size.width / frame.width.coerceAtLeast(1), size.height / frame.height.coerceAtLeast(1))
        val dstW = (frame.width * scale).roundToInt().coerceAtLeast(1)
        val dstH = (frame.height * scale).roundToInt().coerceAtLeast(1)
        val dstLeft = ((size.width - dstW) / 2f).roundToInt()
        val dstTop = ((size.height - dstH) / 2f + panY).roundToInt()
        drawImage(
            image = frame.bitmap,
            dstOffset = IntOffset(dstLeft, dstTop),
            dstSize = IntSize(dstW, dstH)
        )
    }
}

private suspend fun AwaitPointerEventScope.handleZeroLagGesture(
    pointerMode: ScreenPointerMode,
    lastTapTimeMs: Long,
    lastTapPos: Offset,
    onRecordTap: (Long, Offset) -> Unit,
    toNormalized: (Offset) -> Pair<Double, Double>,
    onRemoteInput: (RemoteInputPayload) -> Unit
) {
    val firstDown = awaitFirstDown(requireUnconsumed = false)
    val downPos = firstDown.position
    val downTime = System.currentTimeMillis()
    var lastSingle = downPos
    var maxTravel = 0f
    var usedMultiTouch = false
    var lastEventSentMs = 0L
    var lastMultiCenter: Offset? = null

    if (pointerMode == ScreenPointerMode.DRAG) {
        val (nx, ny) = toNormalized(downPos)
        onRemoteInput(RemoteInputPayload(kind = "mouse_down", xNorm = nx, yNorm = ny))
    } else if (pointerMode == ScreenPointerMode.SCROLL) {
        val (nx, ny) = toNormalized(downPos)
        onRemoteInput(RemoteInputPayload(kind = "move", xNorm = nx, yNorm = ny))
    }

    while (true) {
        val pressed = awaitPointerEvent().changes.filter { it.pressed }
        if (pressed.isEmpty()) break

        if (pressed.size >= 2) {
            usedMultiTouch = true
            lastMultiCenter = handleTwoFingerScroll(pressed, lastMultiCenter, onRemoteInput)
        } else if (!usedMultiTouch) {
            val change = pressed.first()
            val pos = change.position
            maxTravel = maxOf(maxTravel, (pos - downPos).getDistance())
            val now = System.currentTimeMillis()
            val delta = pos - lastSingle

            when (pointerMode) {
                ScreenPointerMode.DRAG -> {
                    if (delta.getDistance() > 3f && now - lastEventSentMs >= 8L) {
                        val (nx, ny) = toNormalized(pos)
                        onRemoteInput(RemoteInputPayload(kind = "mouse_drag", xNorm = nx, yNorm = ny))
                        lastSingle = pos
                        lastEventSentMs = now
                    }
                    change.consume()
                }
                ScreenPointerMode.SCROLL -> {
                    if (maxTravel > 10f && (abs(delta.x) > 1.5f || abs(delta.y) > 1.5f) && now - lastEventSentMs >= 8L) {
                        onRemoteInput(
                            RemoteInputPayload(
                                kind = "scroll",
                                dx = delta.x * 1.65,
                                dy = delta.y * 1.65
                            )
                        )
                        lastSingle = pos
                        lastEventSentMs = now
                    }
                    change.consume()
                }
                ScreenPointerMode.CLICK -> {
                    if (delta.getDistance() > 5f && now - lastEventSentMs >= 8L) {
                        val (nx, ny) = toNormalized(pos)
                        onRemoteInput(RemoteInputPayload(kind = "move", xNorm = nx, yNorm = ny))
                        lastSingle = pos
                        lastEventSentMs = now
                    }
                }
            }
        }
    }

    if (pointerMode == ScreenPointerMode.DRAG) {
        val (nx, ny) = toNormalized(lastSingle)
        onRemoteInput(RemoteInputPayload(kind = "mouse_up", xNorm = nx, yNorm = ny))
        return
    }

    if (usedMultiTouch || maxTravel > 18f) return

    val upTime = System.currentTimeMillis()
    val heldMs = upTime - downTime
    val (nx, ny) = toNormalized(downPos)

    if (heldMs >= 380L) {
        onRemoteInput(RemoteInputPayload(kind = "right_click", xNorm = nx, yNorm = ny))
        return
    }

    val isQuickSecondTap = (upTime - lastTapTimeMs) <= 270L && (downPos - lastTapPos).getDistance() <= 56f
    onRecordTap(upTime, downPos)
    val kind = if (isQuickSecondTap) "double_click" else "click"
    onRemoteInput(RemoteInputPayload(kind = kind, xNorm = nx, yNorm = ny))
}

private fun handleTwoFingerScroll(
    pressed: List<PointerInputChange>,
    previousCenter: Offset?,
    onRemoteInput: (RemoteInputPayload) -> Unit
): Offset {
    val center = Offset(
        pressed.map { it.position.x }.average().toFloat(),
        pressed.map { it.position.y }.average().toFloat()
    )
    previousCenter?.let { prev ->
        val dx = (center.x - prev.x) * 1.6
        val dy = (center.y - prev.y) * 1.6
        if (abs(dx) > 1.0f || abs(dy) > 1.0f) {
            onRemoteInput(RemoteInputPayload(kind = "scroll", dx = dx, dy = dy))
        }
    }
    pressed.forEach { it.consume() }
    return center
}

@Composable
private fun HudControl(label: String, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Text(
        text = label,
        color = if (active) DeckColors.Canvas else DeckColors.InkPrimary,
        fontFamily = DeckFonts.Interface,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        fontSize = 11.sp,
        maxLines = 1,
        modifier = Modifier
            .clip(shape)
            .background(if (active) DeckColors.SurfaceInverted else DeckColors.Surface)
            .border(1.dp, if (active) DeckColors.SurfaceInverted else DeckColors.Hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun FloatingKeyboardBar(
    textDraft: String,
    placeholder: String,
    focusRequester: FocusRequester,
    onTextChange: (String) -> Unit,
    onSendTextOnly: () -> Unit,
    onSendAndDone: () -> Unit,
    onSendKey: (String, List<String>) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .background(DeckColors.Surface.copy(alpha = 0.92f))
            .border(1.dp, DeckColors.Hairline)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(DeckColors.SurfaceRecessed)
                .border(1.dp, DeckColors.HairlineStrong, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (textDraft.isEmpty()) {
                Text(
                    text = placeholder,
                    color = DeckColors.InkMuted,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = textDraft,
                onValueChange = onTextChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 13.sp
                ),
                cursorBrush = SolidColor(DeckColors.Ember),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSendAndDone() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
            )
        }
        HudControl(label = "Type", active = false, onClick = onSendTextOnly)
        HudControl(label = "⌫", active = false, onClick = { onSendKey("delete", emptyList()) })
        HudControl(label = "↵", active = true, onClick = onSendAndDone)
        HudControl(label = "Esc", active = false, onClick = { onSendKey("escape", emptyList()) })
        HudIconButton(active = false, onClick = onClose) {
            Icon(Icons.Rounded.Close, contentDescription = "Close keyboard", tint = DeckColors.InkSecondary, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun ScreenWindowSwitcherDialog(
    activeWindowId: Long?,
    windows: List<MacWindowItem>,
    apps: List<MacAppItem>,
    browserName: String,
    browserTabs: List<BrowserTabItem>,
    onRefresh: () -> Unit,
    onSelectBrowser: (String) -> Unit,
    onSelectFullDisplay: () -> Unit,
    onSelectWindow: (MacWindowItem) -> Unit,
    onFocusTab: (BrowserTabItem) -> Unit,
    onReloadTab: (BrowserTabItem) -> Unit,
    onCloseTab: (BrowserTabItem) -> Unit,
    onOpenNewTab: (String) -> Unit,
    onLaunchApp: (MacAppItem) -> Unit,
    onDismiss: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth(0.78f)
                .heightIn(max = 316.dp)
                .clip(shape)
                .background(DeckColors.SurfaceRecessed)
                .dotMatrixBackdrop(spacing = 12.dp, dotRadius = 0.75.dp)
                .border(1.dp, DeckColors.HairlineStrong, shape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    HudControl(label = "Windows (${windows.size})", active = tab == 0, onClick = { tab = 0 })
                    HudControl(label = "Tabs (${browserTabs.size})", active = tab == 1, onClick = { tab = 1 })
                    HudControl(label = "+ Open App", active = tab == 2, onClick = { tab = 2 })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onRefresh, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = DeckColors.InkSecondary, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = DeckColors.InkSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            }

            when (tab) {
                0 -> DrawerWindowsList(
                    activeWindowId = activeWindowId,
                    windows = windows,
                    onSelectFullDisplay = onSelectFullDisplay,
                    onSelectWindow = onSelectWindow
                )
                1 -> DrawerBrowserTabsPanel(
                    browserName = browserName,
                    tabs = browserTabs,
                    onSelectBrowser = onSelectBrowser,
                    onFocusTab = onFocusTab,
                    onReloadTab = onReloadTab,
                    onCloseTab = onCloseTab,
                    onOpenNewTab = onOpenNewTab
                )
                else -> DrawerAppsList(
                    apps = apps,
                    onLaunchApp = onLaunchApp
                )
            }
        }
    }
}

@Composable
private fun DrawerWindowsList(
    activeWindowId: Long?,
    windows: List<MacWindowItem>,
    onSelectFullDisplay: () -> Unit,
    onSelectWindow: (MacWindowItem) -> Unit
) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 4.dp)
    ) {
        item(key = "full_display") {
            WindowOptionRow(
                title = "Full Mac Display",
                subtitle = "Entire desktop screen",
                selected = activeWindowId == null,
                onClick = onSelectFullDisplay
            )
        }
        items(items = windows, key = { it.windowId }) { win ->
            WindowOptionRow(
                title = win.appName,
                subtitle = "${win.title} · ${win.width}×${win.height}",
                selected = activeWindowId == win.windowId,
                bundleId = win.bundleId,
                iconBase64 = win.iconBase64,
                onClick = { onSelectWindow(win) }
            )
        }
    }
}

@Composable
private fun DrawerBrowserTabsPanel(
    browserName: String,
    tabs: List<BrowserTabItem>,
    onSelectBrowser: (String) -> Unit,
    onFocusTab: (BrowserTabItem) -> Unit,
    onReloadTab: (BrowserTabItem) -> Unit,
    onCloseTab: (BrowserTabItem) -> Unit,
    onOpenNewTab: (String) -> Unit
) {
    val context = LocalContext.current
    var newUrl by remember { mutableStateOf("") }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HudControl(
            label = "Brave",
            active = browserName.contains("Brave", ignoreCase = true),
            onClick = { onSelectBrowser("Brave Browser") }
        )
        HudControl(
            label = "Chrome",
            active = browserName.contains("Chrome", ignoreCase = true),
            onClick = { onSelectBrowser("Google Chrome") }
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(30.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(DeckColors.SurfaceRecessed)
                .border(1.dp, DeckColors.Hairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (newUrl.isEmpty()) {
                Text(
                    text = "Open URL or search in $browserName",
                    color = DeckColors.InkMuted,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = newUrl,
                onValueChange = { newUrl = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 12.sp
                ),
                cursorBrush = SolidColor(DeckColors.Ember),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(
                    onGo = {
                        if (newUrl.isNotBlank()) {
                            onOpenNewTab(newUrl.trim())
                            newUrl = ""
                        }
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
        HudControl(
            label = "Open",
            active = newUrl.isNotBlank(),
            onClick = {
                onOpenNewTab(newUrl.trim())
                newUrl = ""
            }
        )
    }

    if (tabs.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "No open tabs in $browserName",
                color = DeckColors.InkMuted,
                fontFamily = DeckFonts.Interface,
                fontSize = 12.sp
            )
        }
    } else {
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(5.dp),
            contentPadding = PaddingValues(bottom = 4.dp)
        ) {
            items(
                items = tabs,
                key = { "${it.windowIndex}:${it.tabIndex}:${it.url}" }
            ) { item ->
                DrawerBrowserTabRow(
                    tab = item,
                    onFocus = { onFocusTab(item) },
                    onReload = { onReloadTab(item) },
                    onOpenOnPhone = {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(item.url))
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        }
                    },
                    onClose = { onCloseTab(item) }
                )
            }
        }
    }
}

@Composable
private fun DrawerBrowserTabRow(
    tab: BrowserTabItem,
    onFocus: () -> Unit,
    onReload: () -> Unit,
    onOpenOnPhone: () -> Unit,
    onClose: () -> Unit
) {
    val host = remember(tab.url) {
        runCatching { Uri.parse(tab.url).host }.getOrNull()?.removePrefix("www.") ?: tab.url
    }
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (tab.isActive) DeckColors.SurfaceRaised else DeckColors.SurfaceRecessed)
            .border(1.dp, if (tab.isActive) DeckColors.Ember else DeckColors.Hairline, shape)
            .clickable(onClick = onFocus)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = tab.title.ifBlank { host },
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = if (tab.isActive) FontWeight.Medium else FontWeight.Normal,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${tab.tabIndex} · $host",
                color = DeckColors.InkMuted,
                fontFamily = DeckFonts.Mono,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onReload, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Rounded.Refresh, contentDescription = "Reload tab", tint = DeckColors.InkSecondary, modifier = Modifier.size(15.dp))
        }
        IconButton(onClick = onOpenOnPhone, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Rounded.OpenInBrowser, contentDescription = "Open on phone", tint = DeckColors.InkSecondary, modifier = Modifier.size(15.dp))
        }
        IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Rounded.Close, contentDescription = "Close tab", tint = DeckColors.InkSecondary, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun DrawerAppsList(
    apps: List<MacAppItem>,
    onLaunchApp: (MacAppItem) -> Unit
) {
    var appQuery by remember { mutableStateOf("") }
    val filteredApps = remember(apps, appQuery) {
        if (appQuery.isBlank()) apps else apps.filter { it.name.contains(appQuery, ignoreCase = true) }
    }
    OutlinedTextField(
        value = appQuery,
        onValueChange = { appQuery = it },
        placeholder = { Text("Search Mac apps to open", color = DeckColors.InkMuted, fontSize = 12.sp) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 4.dp)
    ) {
        items(items = filteredApps, key = { it.bundleId }) { app ->
            WindowOptionRow(
                title = app.name,
                subtitle = if (app.isRunning) "RUNNING · tap to focus & stream" else "IDLE · tap to launch & stream",
                selected = app.isFrontmost,
                bundleId = app.bundleId,
                iconBase64 = app.iconBase64,
                onClick = { onLaunchApp(app) }
            )
        }
    }
}

@Composable
private fun WindowOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    bundleId: String? = null,
    iconBase64: String? = null,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) DeckColors.SurfaceRaised else DeckColors.Surface)
            .border(1.dp, if (selected) DeckColors.SignalRed else DeckColors.Hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (bundleId != null) {
            MacAppIcon(
                bundleId = bundleId,
                appName = title,
                iconBase64 = iconBase64,
                size = 28.dp
            )
        } else {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(DeckColors.SurfaceRecessed)
                    .border(1.dp, DeckColors.Hairline, RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.DesktopMac,
                    contentDescription = title,
                    tint = DeckColors.InkPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = DeckColors.InkMuted,
                fontFamily = DeckFonts.Mono,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (selected) DeckColors.SignalRed else DeckColors.DotMid)
        )
    }
}
