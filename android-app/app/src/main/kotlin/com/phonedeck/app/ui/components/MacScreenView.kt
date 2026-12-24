package com.phonedeck.app.ui.components

import android.graphics.SurfaceTexture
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenRotation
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
import androidx.compose.runtime.mutableFloatStateOf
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
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

enum class ScreenPointerMode(val label: String) {
    TOUCH("Touch"),
    SCROLL("Scroll"),
    DRAG("Drag")
}

/**
 * Ultra-low-latency 60/120fps Mac display & per-app window viewport:
 * - Hardware MediaCodec on TextureView supporting smooth 120Hz pinch-to-zoom, pan, and Fill presets
 * - Dedicated 1-finger Scroll mode (plus Touch and Drag) working cleanly at any zoom level
 * - Zero-delay tap-on-up click injection
 * - IME-aware keyboard auto-centering: shifts any tapped Mac textbox into the center of the visible
 *   frame above the keyboard, then smoothly shifts back to normal when typing finishes.
 */
@Composable
fun MacScreenView(
    frameFlow: StateFlow<ScreenVideoFrame?>,
    statsFlow: StateFlow<ScreenStreamStats>,
    streamStatus: ScreenStreamStatusPayload,
    preferredFps: Int,
    textInputFocus: TextInputFocusEvent,
    macWindows: List<MacWindowItem>,
    macApps: List<MacAppItem>,
    isFullScreenLandscape: Boolean,
    onRetryStream: () -> Unit,
    onToggleFps: () -> Unit,
    onSwitchDisplay: () -> Unit,
    onRefreshWindows: () -> Unit,
    onSelectWindow: (Long?) -> Unit,
    onLaunchAppInScreen: (MacAppItem) -> Unit,
    onToggleOrientation: () -> Unit,
    onExitFullScreen: () -> Unit,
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

    var pointerMode by remember { mutableStateOf(ScreenPointerMode.TOUCH) }
    var showKeyboardBar by remember { mutableStateOf(false) }
    var showWindowSwitcher by remember { mutableStateOf(false) }
    var focusTriggerCount by remember { mutableIntStateOf(0) }
    var textDraft by remember { mutableStateOf("") }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var lastPointerNorm by remember { mutableStateOf(0.5 to 0.5) }
    var keyboardBarHeightPx by remember { mutableIntStateOf(0) }

    // Normal user-controlled viewport transform (defaults to 1.25x for readable text on phone).
    var userZoom by remember { mutableFloatStateOf(1.25f) }
    var userPanX by remember { mutableFloatStateOf(0f) }
    var userPanY by remember { mutableFloatStateOf(0f) }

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

    // Live IME height in px so we know the exact visible strip above the keyboard + floating bar.
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val fallbackBarPx = with(density) { (if (isFullScreenLandscape) 46.dp else 88.dp).toPx() }
    val activeBarPx = if (keyboardBarHeightPx > 0) keyboardBarHeightPx.toFloat() else fallbackBarPx

    // Track whether the user dismissed the system keyboard manually via Android's back/down key.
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

    // Compute active target transform:
    // - While typing: center the tapped Mac textbox cleanly in the visible strip above the keyboard!
    // - When done: automatically shift smoothly back to the user's normal (userZoom, userPanX, userPanY)!
    val isKeyboardViewportActive = showKeyboardBar && containerSize.width > 0 && containerSize.height > 0
    val targetTransform = if (isKeyboardViewportActive) {
        val estimatedImePx = if (imeBottomPx > 0) {
            imeBottomPx.toFloat()
        } else {
            containerSize.height * (if (isFullScreenLandscape) 0.56f else 0.36f)
        }
        ScreenViewportMath.computeKeyboardFocusTransform(
            targetNormX = lastPointerNorm.first,
            targetNormY = lastPointerNorm.second,
            containerWidth = containerSize.width.toFloat(),
            containerHeight = containerSize.height.toFloat(),
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            keyboardCoveredBottomPx = estimatedImePx + activeBarPx,
            currentZoom = userZoom
        )
    } else {
        ViewportTransform(zoom = userZoom, panX = userPanX, panY = userPanY)
    }

    val animSpec = tween<Float>(durationMillis = DeckMotion.StandardMs, easing = DeckMotion.EaseOut)
    val effectiveZoom by animateFloatAsState(
        targetValue = targetTransform.zoom,
        animationSpec = animSpec,
        label = "screen_zoom"
    )
    val effectivePanX by animateFloatAsState(
        targetValue = targetTransform.panX,
        animationSpec = animSpec,
        label = "screen_pan_x"
    )
    val effectivePanY by animateFloatAsState(
        targetValue = targetTransform.panY,
        animationSpec = animSpec,
        label = "screen_pan_y"
    )

    fun applyUserZoom(newScale: Float) {
        val clamped = newScale.coerceIn(1.0f, 3.5f)
        userZoom = clamped
        if (clamped <= 1.02f) {
            userPanX = 0f
            userPanY = 0f
        } else {
            val (cx, cy) = ScreenViewportMath.clampPan(
                scale = clamped,
                panX = userPanX,
                panY = userPanY,
                containerWidth = containerSize.width.toFloat(),
                containerHeight = containerSize.height.toFloat()
            )
            userPanX = cx
            userPanY = cy
        }
    }

    val frameShape = if (isFullScreenLandscape) RoundedCornerShape(0.dp) else RoundedCornerShape(16.dp)
    val frameBorder = if (isFullScreenLandscape) Color.Transparent else DeckColors.Hairline

    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(frameShape)
            .background(Color.Black)
            .border(if (isFullScreenLandscape) 0.dp else 1.dp, frameBorder, frameShape)
            .onSizeChanged { containerSize = it }
    ) {
        // Video layer — smoothly shifts upward when typing, and glides back to normal when done!
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = effectiveZoom
                    scaleY = effectiveZoom
                    translationX = effectivePanX
                    translationY = effectivePanY
                },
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
            zoomScale = effectiveZoom,
            panX = effectivePanX,
            panY = effectivePanY,
            pointerMode = pointerMode,
            onPinchAndPan = { zoomFactor, deltaX, deltaY ->
                if (!showKeyboardBar) {
                    val nextScale = (userZoom * zoomFactor).coerceIn(1.0f, 3.5f)
                    val (cx, cy) = ScreenViewportMath.clampPan(
                        scale = nextScale,
                        panX = userPanX + deltaX,
                        panY = userPanY + deltaY,
                        containerWidth = containerSize.width.toFloat(),
                        containerHeight = containerSize.height.toFloat()
                    )
                    userZoom = nextScale
                    userPanX = if (nextScale <= 1.02f) 0f else cx
                    userPanY = if (nextScale <= 1.02f) 0f else cy
                }
            },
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

        if (!(showKeyboardBar && isFullScreenLandscape)) {
            val activeSourceLabel = streamStatus.windowTitle
                ?.takeIf { it.isNotBlank() }
                ?.take(12)
                ?: "Full"

            ScreenFloatingHud(
                hasActiveVideo = hasActiveVideo,
                liveFps = if (stats.hasVideo) stats.fps else (jpegFrame?.fps ?: 0),
                preferredFps = preferredFps,
                zoomScale = userZoom,
                sourceLabel = activeSourceLabel,
                streamStatus = streamStatus,
                pointerMode = pointerMode,
                showKeyboardBar = showKeyboardBar,
                isFullScreenLandscape = isFullScreenLandscape,
                onOpenWindowSwitcher = {
                    onRefreshWindows()
                    showWindowSwitcher = true
                },
                onCycleZoom = {
                    val next = when {
                        userZoom < 1.15f -> 1.35f
                        userZoom < 1.85f -> 2.0f
                        else -> 1.0f
                    }
                    applyUserZoom(next)
                },
                onToggleFps = onToggleFps,
                onSwitchDisplay = onSwitchDisplay,
                onCyclePointerMode = {
                    pointerMode = when (pointerMode) {
                        ScreenPointerMode.TOUCH -> ScreenPointerMode.SCROLL
                        ScreenPointerMode.SCROLL -> ScreenPointerMode.DRAG
                        ScreenPointerMode.DRAG -> ScreenPointerMode.TOUCH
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
                onToggleOrientation = onToggleOrientation,
                onExitFullScreen = onExitFullScreen,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            )
        }

        if (showKeyboardBar) {
            FloatingKeyboardBar(
                textDraft = textDraft,
                placeholder = textInputFocus.hint?.takeIf { it.isNotBlank() } ?: "Type to Mac",
                compactLandscape = isFullScreenLandscape,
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
            onRefresh = onRefreshWindows,
            onSelectFullDisplay = {
                showWindowSwitcher = false
                onSelectWindow(null)
            },
            onSelectWindow = { win ->
                showWindowSwitcher = false
                onSelectWindow(win.windowId)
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
private fun ScreenFloatingHud(
    hasActiveVideo: Boolean,
    liveFps: Int,
    preferredFps: Int,
    zoomScale: Float,
    sourceLabel: String,
    streamStatus: ScreenStreamStatusPayload,
    pointerMode: ScreenPointerMode,
    showKeyboardBar: Boolean,
    isFullScreenLandscape: Boolean,
    onOpenWindowSwitcher: () -> Unit,
    onCycleZoom: () -> Unit,
    onToggleFps: () -> Unit,
    onSwitchDisplay: () -> Unit,
    onCyclePointerMode: () -> Unit,
    onRightClick: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onToggleOrientation: () -> Unit,
    onExitFullScreen: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(DeckColors.Canvas.copy(alpha = 0.80f))
            .border(1.dp, DeckColors.Hairline, RoundedCornerShape(10.dp))
            .padding(horizontal = 7.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isFullScreenLandscape) {
            HudControl(label = "Deck", active = false, onClick = onExitFullScreen)
        }
        HudControl(
            label = sourceLabel,
            active = streamStatus.windowId != null,
            onClick = onOpenWindowSwitcher
        )
        if (hasActiveVideo) {
            Text(
                text = "${liveFps}fps",
                color = DeckColors.InkSecondary,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 11.sp,
                    fontFeatureSettings = "tnum"
                )
            )
        }
        HudControl(
            label = "${String.format("%.1f", zoomScale)}×",
            active = zoomScale > 1.05f,
            onClick = onCycleZoom
        )
        HudControl(
            label = "${preferredFps}Hz",
            active = preferredFps >= 120,
            onClick = onToggleFps
        )
        val displayCount = streamStatus.displayCount ?: 1
        if (displayCount > 1 && streamStatus.windowId == null) {
            val activeIdx = (streamStatus.displayIndex ?: 0) + 1
            HudControl(
                label = "D$activeIdx/$displayCount",
                active = false,
                onClick = onSwitchDisplay
            )
        }
        HudControl(
            label = pointerMode.label,
            active = pointerMode != ScreenPointerMode.TOUCH,
            onClick = onCyclePointerMode
        )
        HudControl(
            label = "R-Click",
            active = false,
            onClick = onRightClick
        )
        HudIconButton(active = showKeyboardBar, onClick = onToggleKeyboard) {
            Icon(
                imageVector = Icons.Rounded.Keyboard,
                contentDescription = "Keyboard",
                tint = if (showKeyboardBar) DeckColors.Canvas else DeckColors.InkSecondary,
                modifier = Modifier.size(15.dp)
            )
        }
        HudIconButton(active = false, onClick = onToggleOrientation) {
            Icon(
                imageVector = Icons.Rounded.ScreenRotation,
                contentDescription = "Rotate screen",
                tint = DeckColors.InkSecondary,
                modifier = Modifier.size(15.dp)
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

/**
 * Single-pass zero-lag gesture handler supporting Touch, Scroll, and Drag modes:
 * - Immediate click on finger-up (<2ms, zero 300ms double-tap delay)
 * - In SCROLL mode: 1-finger swipe scrolls the Mac smoothly at 120Hz at any zoom level (taps still click!)
 * - In TOUCH mode: 1-finger drag moves Mac cursor; 2-finger pinch zooms/pans (or scrolls at 1x)
 * - In DRAG mode: 1-finger drag holds left mouse button down.
 */
@Composable
private fun MacVideoGestureOverlay(
    frameState: State<ScreenVideoFrame?>,
    drawJpeg: Boolean,
    videoWidth: Int,
    videoHeight: Int,
    containerSize: IntSize,
    zoomScale: Float,
    panX: Float,
    panY: Float,
    pointerMode: ScreenPointerMode,
    onPinchAndPan: (zoomFactor: Float, dx: Float, dy: Float) -> Unit,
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
            zoom = zoomScale,
            panX = panX,
            panY = panY
        )
        onPointerNormalized(nx, ny)
        return nx to ny
    }

    var lastTapTimeMs by remember { mutableStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }

    Canvas(
        modifier = modifier
            .pointerInput(pointerMode, containerSize, videoWidth, videoHeight, zoomScale, panX, panY) {
                awaitEachGesture {
                    handleZeroLagGesture(
                        pointerMode = pointerMode,
                        zoomScale = zoomScale,
                        lastTapTimeMs = lastTapTimeMs,
                        lastTapPos = lastTapPos,
                        onRecordTap = { t, p ->
                            lastTapTimeMs = t
                            lastTapPos = p
                        },
                        toNormalized = ::toNormalized,
                        onPinchAndPan = onPinchAndPan,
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
        val dstTop = ((size.height - dstH) / 2f).roundToInt()
        drawImage(
            image = frame.bitmap,
            dstOffset = IntOffset(dstLeft, dstTop),
            dstSize = IntSize(dstW, dstH)
        )
    }
}

private suspend fun AwaitPointerEventScope.handleZeroLagGesture(
    pointerMode: ScreenPointerMode,
    zoomScale: Float,
    lastTapTimeMs: Long,
    lastTapPos: Offset,
    onRecordTap: (Long, Offset) -> Unit,
    toNormalized: (Offset) -> Pair<Double, Double>,
    onPinchAndPan: (zoomFactor: Float, dx: Float, dy: Float) -> Unit,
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
    var lastMultiSpan: Float? = null

    if (pointerMode == ScreenPointerMode.DRAG) {
        val (nx, ny) = toNormalized(downPos)
        onRemoteInput(RemoteInputPayload(kind = "mouse_down", xNorm = nx, yNorm = ny))
    } else if (pointerMode == ScreenPointerMode.SCROLL) {
        // Position cursor under finger so macOS scrolls the window/pane the user is touching
        val (nx, ny) = toNormalized(downPos)
        onRemoteInput(RemoteInputPayload(kind = "move", xNorm = nx, yNorm = ny))
    }

    while (true) {
        val pressed = awaitPointerEvent().changes.filter { it.pressed }
        if (pressed.isEmpty()) break

        if (pressed.size >= 2) {
            usedMultiTouch = true
            val (nextCenter, nextSpan) = handleTwoFingerPinchOrScroll(
                pressed = pressed,
                previousCenter = lastMultiCenter,
                previousSpan = lastMultiSpan,
                zoomScale = zoomScale,
                onPinchAndPan = onPinchAndPan,
                onRemoteInput = onRemoteInput
            )
            lastMultiCenter = nextCenter
            lastMultiSpan = nextSpan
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
                ScreenPointerMode.TOUCH -> {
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

private fun handleTwoFingerPinchOrScroll(
    pressed: List<PointerInputChange>,
    previousCenter: Offset?,
    previousSpan: Float?,
    zoomScale: Float,
    onPinchAndPan: (zoomFactor: Float, dx: Float, dy: Float) -> Unit,
    onRemoteInput: (RemoteInputPayload) -> Unit
): Pair<Offset, Float> {
    val p0 = pressed[0].position
    val p1 = pressed[1].position
    val center = Offset((p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)
    val span = hypot((p0.x - p1.x).toDouble(), (p0.y - p1.y).toDouble()).toFloat().coerceAtLeast(1f)

    if (previousCenter != null && previousSpan != null) {
        val dx = center.x - previousCenter.x
        val dy = center.y - previousCenter.y
        val spanRatio = span / previousSpan
        val isPinching = abs(spanRatio - 1f) > 0.015f

        if (isPinching || zoomScale > 1.05f) {
            onPinchAndPan(if (isPinching) spanRatio else 1f, dx, dy)
        } else if (abs(dx) > 1.0f || abs(dy) > 1.0f) {
            onRemoteInput(RemoteInputPayload(kind = "scroll", dx = dx * 1.5, dy = dy * 1.5))
        }
    }
    pressed.forEach { it.consume() }
    return center to span
}

@Composable
private fun HudControl(label: String, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Text(
        text = label,
        color = if (active) DeckColors.Canvas else DeckColors.InkPrimary,
        fontFamily = DeckFonts.Interface,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        maxLines = 1,
        modifier = Modifier
            .clip(shape)
            .background(if (active) DeckColors.Ember else DeckColors.SurfaceRaised)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp)
    )
}

@Composable
private fun FloatingKeyboardBar(
    textDraft: String,
    placeholder: String,
    compactLandscape: Boolean,
    focusRequester: FocusRequester,
    onTextChange: (String) -> Unit,
    onSendTextOnly: () -> Unit,
    onSendAndDone: () -> Unit,
    onSendKey: (String, List<String>) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(DeckColors.Surface.copy(alpha = 0.92f))
            .border(1.dp, DeckColors.Hairline)
            .padding(horizontal = 10.dp, vertical = if (compactLandscape) 5.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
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
            if (compactLandscape) {
                HudControl(label = "Esc", active = false, onClick = { onSendKey("escape", emptyList()) })
            }
            HudIconButton(active = false, onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = "Close keyboard", tint = DeckColors.InkSecondary, modifier = Modifier.size(14.dp))
            }
        }

        if (!compactLandscape) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                QuickKeycap("Esc", Modifier.weight(1f)) { onSendKey("escape", emptyList()) }
                QuickKeycap("⌘Space", Modifier.weight(1.3f)) { onSendKey("space", listOf("cmd")) }
                QuickKeycap("⌘Tab", Modifier.weight(1f)) { onSendKey("tab", listOf("cmd")) }
                QuickKeycap("⌘C", Modifier.weight(0.9f)) { onSendKey("c", listOf("cmd")) }
                QuickKeycap("⌘V", Modifier.weight(0.9f)) { onSendKey("v", listOf("cmd")) }
                QuickKeycap("⌘W", Modifier.weight(0.9f)) { onSendKey("w", listOf("cmd")) }
                QuickKeycap("⌫", Modifier.weight(0.9f)) { onSendKey("delete", emptyList()) }
                QuickKeycap("↵", Modifier.weight(0.9f)) { onSendAndDone() }
            }
        }
    }
}

@Composable
private fun QuickKeycap(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .height(30.dp)
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = DeckColors.InkSecondary,
            fontFamily = DeckFonts.Mono,
            fontWeight = FontWeight.Normal,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun ScreenWindowSwitcherDialog(
    activeWindowId: Long?,
    windows: List<MacWindowItem>,
    apps: List<MacAppItem>,
    onRefresh: () -> Unit,
    onSelectFullDisplay: () -> Unit,
    onSelectWindow: (MacWindowItem) -> Unit,
    onLaunchApp: (MacAppItem) -> Unit,
    onDismiss: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
    var appQuery by remember { mutableStateOf("") }
    val filteredApps = remember(apps, appQuery) {
        if (appQuery.isBlank()) apps else apps.filter { it.name.contains(appQuery, ignoreCase = true) }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val shape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .heightIn(max = 360.dp)
                .clip(shape)
                .background(DeckColors.Surface)
                .border(1.dp, DeckColors.HairlineStrong, shape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    HudControl(label = "Windows (${windows.size})", active = tab == 0, onClick = { tab = 0 })
                    HudControl(label = "+ Open App", active = tab == 1, onClick = { tab = 1 })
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

            if (tab == 0) {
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
                            onClick = { onSelectWindow(win) }
                        )
                    }
                }
            } else {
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
                            subtitle = if (app.isRunning) "Running · tap to focus & stream" else "Closed · tap to launch & stream",
                            selected = app.isFrontmost,
                            onClick = { onLaunchApp(app) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WindowOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) DeckColors.SurfaceRaised else DeckColors.SurfaceRecessed)
            .border(1.dp, if (selected) DeckColors.Ember else DeckColors.Hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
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
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (selected) DeckColors.Ember else DeckColors.HairlineStrong)
        )
    }
}
