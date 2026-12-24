package com.phonedeck.app.ui.components

import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonedeck.app.data.protocol.RemoteInputPayload
import com.phonedeck.app.data.protocol.ScreenStreamStatusPayload
import com.phonedeck.app.data.transport.ScreenStreamStats
import com.phonedeck.app.data.transport.ScreenVideoFrame
import com.phonedeck.app.data.transport.TextInputFocusEvent
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Hardware-accelerated 60/120fps Mac display viewport (H.264 MediaCodec SurfaceView + JPEG fallback)
 * with direct touch/drag/scroll control, FPS switcher, orientation toggle, and remote keyboard strip.
 */
@Composable
fun MacScreenView(
    frameFlow: StateFlow<ScreenVideoFrame?>,
    statsFlow: StateFlow<ScreenStreamStats>,
    streamStatus: ScreenStreamStatusPayload,
    preferredFps: Int,
    textInputFocus: TextInputFocusEvent,
    isFullScreenLandscape: Boolean,
    onRetryStream: () -> Unit,
    onToggleFps: () -> Unit,
    onSwitchDisplay: () -> Unit,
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
    var dragMode by remember { mutableStateOf(false) }
    var showKeyboardBar by remember { mutableStateOf(false) }
    var focusTriggerCount by remember { mutableIntStateOf(0) }
    var textDraft by remember { mutableStateOf("") }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var lastPointerNorm by remember { mutableStateOf(0.5 to 0.5) }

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
            delay(40)
            runCatching { inputFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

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

    val frameShape = if (isFullScreenLandscape) RoundedCornerShape(0.dp) else RoundedCornerShape(16.dp)
    val frameBorder = if (isFullScreenLandscape) Color.Transparent else DeckColors.Hairline

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .clip(frameShape)
            .background(Color.Black)
            .border(if (isFullScreenLandscape) 0.dp else 1.dp, frameBorder, frameShape)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { containerSize = it }
        ) {
            if (useH264Surface) {
                val aspect = (videoWidth.toFloat() / videoHeight.coerceAtLeast(1).toFloat()).coerceIn(0.5f, 3.0f)
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { ctx ->
                            SurfaceView(ctx).apply {
                                holder.addCallback(object : SurfaceHolder.Callback {
                                    override fun surfaceCreated(holder: SurfaceHolder) {
                                        onAttachSurface(holder.surface)
                                    }

                                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                        onAttachSurface(holder.surface)
                                    }

                                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                                        onDetachSurface(holder.surface)
                                    }
                                })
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
                dragMode = dragMode,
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

            ScreenFloatingHud(
                hasActiveVideo = hasActiveVideo,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                liveFps = if (stats.hasVideo) stats.fps else (jpegFrame?.fps ?: 0),
                preferredFps = preferredFps,
                streamStatus = streamStatus,
                dragMode = dragMode,
                showKeyboardBar = showKeyboardBar,
                isFullScreenLandscape = isFullScreenLandscape,
                onToggleFps = onToggleFps,
                onSwitchDisplay = onSwitchDisplay,
                onToggleDrag = { dragMode = !dragMode },
                onRightClick = {
                    val (nx, ny) = lastPointerNorm
                    onRemoteInput(RemoteInputPayload(kind = "right_click", xNorm = nx, yNorm = ny))
                },
                onToggleKeyboard = {
                    val next = !showKeyboardBar
                    showKeyboardBar = next
                    if (next) {
                        focusTriggerCount++
                    } else {
                        keyboardController?.hide()
                    }
                },
                onToggleOrientation = onToggleOrientation,
                onExitFullScreen = onExitFullScreen,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
            )
        }

        if (showKeyboardBar) {
            RemoteKeyboardBar(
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
                onSendAndEnter = {
                    if (textDraft.isNotEmpty()) {
                        onRemoteInput(RemoteInputPayload(kind = "text", text = textDraft))
                        textDraft = ""
                    }
                    onRemoteInput(RemoteInputPayload(kind = "key", key = "return", modifiers = emptyList()))
                },
                onSendKey = { key, mods ->
                    onRemoteInput(RemoteInputPayload(kind = "key", key = key, modifiers = mods))
                }
            )
        }
    }
}

@Composable
private fun ScreenFloatingHud(
    hasActiveVideo: Boolean,
    videoWidth: Int,
    videoHeight: Int,
    liveFps: Int,
    preferredFps: Int,
    streamStatus: ScreenStreamStatusPayload,
    dragMode: Boolean,
    showKeyboardBar: Boolean,
    isFullScreenLandscape: Boolean,
    onToggleFps: () -> Unit,
    onSwitchDisplay: () -> Unit,
    onToggleDrag: () -> Unit,
    onRightClick: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onToggleOrientation: () -> Unit,
    onExitFullScreen: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(DeckColors.Canvas.copy(alpha = 0.82f))
            .border(1.dp, DeckColors.Hairline, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isFullScreenLandscape) {
            HudControl(label = "Deck", active = false, onClick = onExitFullScreen)
        }
        if (hasActiveVideo) {
            Text(
                text = "${videoWidth}×${videoHeight} · ${liveFps} fps",
                color = DeckColors.InkSecondary,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 11.sp,
                    fontFeatureSettings = "tnum"
                )
            )
        }
        HudControl(
            label = "${preferredFps}Hz",
            active = preferredFps >= 120,
            onClick = onToggleFps
        )
        val displayCount = streamStatus.displayCount ?: 1
        if (displayCount > 1) {
            val activeIdx = (streamStatus.displayIndex ?: 0) + 1
            HudControl(
                label = "Disp $activeIdx/$displayCount",
                active = false,
                onClick = onSwitchDisplay
            )
        }
        HudControl(
            label = if (dragMode) "Drag" else "Touch",
            active = dragMode,
            onClick = onToggleDrag
        )
        HudControl(
            label = "R-Click",
            active = false,
            onClick = onRightClick
        )
        HudIconButton(
            active = showKeyboardBar,
            onClick = onToggleKeyboard
        ) {
            Icon(
                imageVector = Icons.Rounded.Keyboard,
                contentDescription = "Keyboard",
                tint = if (showKeyboardBar) DeckColors.Canvas else DeckColors.InkSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
        HudIconButton(
            active = false,
            onClick = onToggleOrientation
        ) {
            Icon(
                imageVector = Icons.Rounded.ScreenRotation,
                contentDescription = "Rotate screen",
                tint = DeckColors.InkSecondary,
                modifier = Modifier.size(16.dp)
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
            .padding(horizontal = 7.dp, vertical = 4.dp),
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
    dragMode: Boolean,
    onPointerNormalized: (Double, Double) -> Unit,
    onRemoteInput: (RemoteInputPayload) -> Unit,
    modifier: Modifier = Modifier
) {
    fun computeVideoRect(): Rect {
        val cw = containerSize.width.toFloat().coerceAtLeast(1f)
        val ch = containerSize.height.toFloat().coerceAtLeast(1f)
        val vw = videoWidth.coerceAtLeast(1)
        val vh = videoHeight.coerceAtLeast(1)
        val scale = min(cw / vw, ch / vh)
        val drawW = vw * scale
        val drawH = vh * scale
        val left = (cw - drawW) / 2f
        val top = (ch - drawH) / 2f
        return Rect(left, top, left + drawW, top + drawH)
    }

    fun toNormalized(pos: Offset): Pair<Double, Double> {
        val rect = computeVideoRect()
        val nx = ((pos.x - rect.left) / rect.width.coerceAtLeast(1f)).toDouble().coerceIn(0.0, 1.0)
        val ny = ((pos.y - rect.top) / rect.height.coerceAtLeast(1f)).toDouble().coerceIn(0.0, 1.0)
        onPointerNormalized(nx, ny)
        return nx to ny
    }

    Canvas(
        modifier = modifier
            .pointerInput(dragMode, containerSize, videoWidth, videoHeight) {
                if (!dragMode) {
                    detectTapGestures(
                        onTap = { offset ->
                            val (nx, ny) = toNormalized(offset)
                            onRemoteInput(RemoteInputPayload(kind = "click", xNorm = nx, yNorm = ny))
                        },
                        onDoubleTap = { offset ->
                            val (nx, ny) = toNormalized(offset)
                            onRemoteInput(RemoteInputPayload(kind = "double_click", xNorm = nx, yNorm = ny))
                        },
                        onLongPress = { offset ->
                            val (nx, ny) = toNormalized(offset)
                            onRemoteInput(RemoteInputPayload(kind = "right_click", xNorm = nx, yNorm = ny))
                        }
                    )
                }
            }
            .pointerInput(dragMode, containerSize, videoWidth, videoHeight) {
                awaitEachGesture {
                    handlePointerGesture(
                        dragMode = dragMode,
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
        val dstTop = ((size.height - dstH) / 2f).roundToInt()
        drawImage(
            image = frame.bitmap,
            dstOffset = IntOffset(dstLeft, dstTop),
            dstSize = IntSize(dstW, dstH)
        )
    }
}

private suspend fun AwaitPointerEventScope.handlePointerGesture(
    dragMode: Boolean,
    toNormalized: (Offset) -> Pair<Double, Double>,
    onRemoteInput: (RemoteInputPayload) -> Unit
) {
    val firstDown = awaitFirstDown(requireUnconsumed = false)
    var lastSingle = firstDown.position
    var lastMultiCenter: Offset? = null

    if (dragMode) {
        val (nx, ny) = toNormalized(firstDown.position)
        onRemoteInput(RemoteInputPayload(kind = "mouse_down", xNorm = nx, yNorm = ny))
    }

    while (true) {
        val pressed = awaitPointerEvent().changes.filter { it.pressed }
        if (pressed.isEmpty()) break

        if (pressed.size >= 2) {
            lastMultiCenter = handleTwoFingerScroll(pressed, lastMultiCenter, onRemoteInput)
        } else {
            lastMultiCenter = null
            lastSingle = handleSingleFingerMove(pressed.first(), lastSingle, dragMode, toNormalized, onRemoteInput)
        }
    }

    if (dragMode) {
        val (nx, ny) = toNormalized(lastSingle)
        onRemoteInput(RemoteInputPayload(kind = "mouse_up", xNorm = nx, yNorm = ny))
    }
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
        val dx = (center.x - prev.x) * 1.4
        val dy = (center.y - prev.y) * 1.4
        if (abs(dx) > 1.0 || abs(dy) > 1.0) {
            onRemoteInput(RemoteInputPayload(kind = "scroll", dx = dx, dy = dy))
        }
    }
    pressed.forEach { it.consume() }
    return center
}

private fun handleSingleFingerMove(
    change: PointerInputChange,
    lastSingle: Offset,
    dragMode: Boolean,
    toNormalized: (Offset) -> Pair<Double, Double>,
    onRemoteInput: (RemoteInputPayload) -> Unit
): Offset {
    val pos = change.position
    if (dragMode) {
        val (nx, ny) = toNormalized(pos)
        onRemoteInput(RemoteInputPayload(kind = "mouse_drag", xNorm = nx, yNorm = ny))
        change.consume()
        return pos
    }
    if ((pos - lastSingle).getDistance() > 14f) {
        val (nx, ny) = toNormalized(pos)
        onRemoteInput(RemoteInputPayload(kind = "move", xNorm = nx, yNorm = ny))
        return pos
    }
    return lastSingle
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
        modifier = Modifier
            .clip(shape)
            .background(if (active) DeckColors.Ember else DeckColors.SurfaceRaised)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun RemoteKeyboardBar(
    textDraft: String,
    placeholder: String,
    focusRequester: FocusRequester,
    onTextChange: (String) -> Unit,
    onSendTextOnly: () -> Unit,
    onSendAndEnter: () -> Unit,
    onSendKey: (String, List<String>) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(DeckColors.Surface)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = textDraft,
                onValueChange = onTextChange,
                placeholder = { Text(placeholder, color = DeckColors.InkMuted, fontSize = 13.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSendAndEnter() }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
            )
            Button(
                onClick = onSendTextOnly,
                colors = ButtonDefaults.buttonColors(
                    containerColor = DeckColors.InkPrimary,
                    contentColor = DeckColors.Canvas
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Type", fontFamily = DeckFonts.Interface, fontWeight = FontWeight.Medium, fontSize = 13.sp)
            }
        }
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
            QuickKeycap("↵", Modifier.weight(0.9f)) { onSendKey("return", emptyList()) }
        }
    }
}

@Composable
private fun QuickKeycap(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .height(32.dp)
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
