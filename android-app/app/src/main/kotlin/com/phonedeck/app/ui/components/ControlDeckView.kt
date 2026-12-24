package com.phonedeck.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.Dangerous
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phonedeck.app.data.protocol.SystemControlStatePayload
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts
import kotlin.math.roundToInt

/**
 * High-utility vertical Nothing / Stream Deck+ Mac Command Console:
 * - Universal Media transport (Prev / Play-Pause / Next)
 * - Live dotted-track Volume (+ Mute) & Brightness touch faders
 * - 2-way Mac <-> Phone Clipboard handoff (Copy / Open URL / Send / Paste)
 * - 1-tap Native macOS Window Snapping (Left, Right, Center, Max) & Spaces
 * - Global Hardware Utilities (System Mic Mute, Screenshot, Kill Port, Spotlight, Terminal, Lock)
 */
@Composable
fun MacControlDeckView(
    controlState: SystemControlStatePayload,
    onSystemControl: (op: String, value: Double?, arg: String?) -> Unit,
    onOpenSpotlight: () -> Unit,
    onOpenTerminal: () -> Unit,
    onStartVoiceType: () -> Unit,
    onGlobalAction: (actionId: String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        MediaAndFadersModule(
            controlState = controlState,
            onSystemControl = onSystemControl
        )
        ClipboardBridgeModule(
            macClipboard = controlState.clipboardText,
            onSystemControl = onSystemControl
        )
        WindowSnapModule(onSystemControl = onSystemControl)
        GlobalUtilitiesGrid(
            onOpenSpotlight = onOpenSpotlight,
            onOpenTerminal = onOpenTerminal,
            onStartVoiceType = onStartVoiceType,
            onGlobalAction = onGlobalAction
        )
        Spacer(modifier = Modifier.height(6.dp))
    }
}

@Composable
private fun MediaAndFadersModule(
    controlState: SystemControlStatePayload,
    onSystemControl: (String, Double?, String?) -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .dotMatrixBackdrop(spacing = 12.dp, dotRadius = 0.7.dp)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ModuleSectionLabel(code = "01", title = "MEDIA & FADERS")

        // Universal HID Media Transport Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MediaTransportButton(
                icon = Icons.Rounded.SkipPrevious,
                label = "Prev",
                inverted = false,
                onClick = { onSystemControl("media_prev", null, null) },
                modifier = Modifier.weight(1f)
            )
            MediaTransportButton(
                icon = Icons.Rounded.PlayArrow,
                label = "Play / Pause",
                inverted = true,
                onClick = { onSystemControl("media_play_pause", null, null) },
                modifier = Modifier.weight(1.6f)
            )
            MediaTransportButton(
                icon = Icons.Rounded.SkipNext,
                label = "Next",
                inverted = false,
                onClick = { onSystemControl("media_next", null, null) },
                modifier = Modifier.weight(1f)
            )
        }

        // Volume Touch Fader + Mute Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DottedTouchFader(
                label = "VOL",
                value = controlState.volume.toFloat(),
                activeColor = if (controlState.muted) DeckColors.InkMuted else DeckColors.SignalRed,
                icon = if (controlState.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                onValueChange = { v -> onSystemControl("set_volume", v.toDouble(), null) },
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .height(42.dp)
                    .width(58.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (controlState.muted) DeckColors.SignalRed else DeckColors.Surface)
                    .border(1.dp, if (controlState.muted) DeckColors.SignalRed else DeckColors.Hairline, RoundedCornerShape(8.dp))
                    .clickable { onSystemControl("toggle_mute", null, null) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (controlState.muted) "MUTED" else "MUTE",
                    color = DeckColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.sp
                    )
                )
            }
        }

        // Display Brightness Touch Fader + Mac Mic Hardware Mute Toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DottedTouchFader(
                label = "BRI",
                value = controlState.brightness.toFloat(),
                activeColor = DeckColors.InkPrimary,
                icon = Icons.Rounded.BrightnessHigh,
                onValueChange = { b -> onSystemControl("set_brightness", b.toDouble().coerceAtLeast(0.05), null) },
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .height(42.dp)
                    .width(58.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (controlState.micMuted) DeckColors.SignalRed else DeckColors.Surface)
                    .border(1.dp, if (controlState.micMuted) DeckColors.SignalRed else DeckColors.Hairline, RoundedCornerShape(8.dp))
                    .clickable { onSystemControl("toggle_mic_mute", null, null) },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (controlState.micMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        contentDescription = "Toggle Mac mic mute",
                        tint = DeckColors.InkPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (controlState.micMuted) "OFF" else "MIC",
                        color = DeckColors.InkPrimary,
                        style = TextStyle(
                            fontFamily = DeckFonts.Mono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 9.sp
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaTransportButton(
    icon: ImageVector,
    label: String,
    inverted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .height(38.dp)
            .clip(shape)
            .background(if (inverted) DeckColors.SurfaceInverted else DeckColors.Surface)
            .border(1.dp, if (inverted) DeckColors.SurfaceInverted else DeckColors.Hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (inverted) DeckColors.Canvas else DeckColors.InkPrimary,
            modifier = Modifier.size(18.dp)
        )
        if (inverted) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                color = DeckColors.Canvas,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DottedTouchFader(
    label: String,
    value: Float,
    activeColor: Color,
    icon: ImageVector,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var localFraction by remember(value) { mutableFloatStateOf(value.coerceIn(0f, 1f)) }
    var lastSentMs by remember { mutableLongStateOf(0L) }

    fun emitThrottled(rawFraction: Float, force: Boolean = false) {
        val clamped = rawFraction.coerceIn(0f, 1f)
        localFraction = clamped
        val now = System.currentTimeMillis()
        if (force || now - lastSentMs >= 35L) {
            lastSentMs = now
            onValueChange(clamped)
        }
    }

    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .height(42.dp)
            .clip(shape)
            .background(DeckColors.Canvas)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = DeckColors.InkSecondary,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            color = DeckColors.InkMuted,
            style = TextStyle(fontFamily = DeckFonts.Mono, fontSize = 10.sp)
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(28.dp)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (size.width > 0) emitThrottled(offset.x / size.width.toFloat(), force = true)
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = { emitThrottled(localFraction, force = true) }
                    ) { change, _ ->
                        change.consume()
                        if (size.width > 0) emitThrottled(change.position.x / size.width.toFloat())
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val dots = 20
                val padX = 4.dp.toPx()
                val step = (size.width - padX * 2) / (dots - 1).coerceAtLeast(1)
                val cy = size.height / 2f
                val litCount = (localFraction * dots).roundToInt().coerceIn(0, dots)
                for (i in 0 until dots) {
                    val cx = padX + i * step
                    val lit = i < litCount
                    val isThumb = i == (litCount - 1).coerceAtLeast(0) && litCount > 0
                    val radius = if (isThumb) 4.dp.toPx() else 2.2.dp.toPx()
                    drawCircle(
                        color = if (lit) activeColor else DeckColors.DotDim,
                        radius = radius,
                        center = Offset(cx, cy)
                    )
                }
            }
        }
        Text(
            text = "${(localFraction * 100).roundToInt()}%",
            color = DeckColors.InkPrimary,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                fontFeatureSettings = "tnum"
            ),
            modifier = Modifier.width(34.dp)
        )
    }
}

@Composable
private fun ClipboardBridgeModule(
    macClipboard: String,
    onSystemControl: (String, Double?, String?) -> Unit
) {
    val context = LocalContext.current
    val trimmed = macClipboard.trim()
    val isUrl = trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)
    val shape = RoundedCornerShape(14.dp)

    fun readPhoneClipboard(): String? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        return cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ModuleSectionLabel(code = "02", title = "CLIPBOARD BRIDGE")
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(DeckColors.Canvas)
                .border(1.dp, DeckColors.Hairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                text = trimmed.ifEmpty { "Copy anything on your Mac to see it here" },
                color = if (trimmed.isEmpty()) DeckColors.InkMuted else DeckColors.InkPrimary,
                fontFamily = DeckFonts.Mono,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CompactActionChip(
                icon = Icons.Rounded.ContentCopy,
                label = "Copy",
                onClick = {
                    if (trimmed.isNotEmpty()) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Mac Clipboard", trimmed))
                        Toast.makeText(context, "Copied Mac clipboard to phone", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.weight(1f)
            )
            if (isUrl) {
                CompactActionChip(
                    icon = Icons.Rounded.OpenInBrowser,
                    label = "Open",
                    accent = true,
                    onClick = {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed))
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            CompactActionChip(
                icon = Icons.AutoMirrored.Rounded.Send,
                label = if (isUrl) "Send" else "Phone → Mac",
                onClick = {
                    val phoneText = readPhoneClipboard()
                    if (phoneText != null) {
                        onSystemControl("set_clipboard", null, phoneText)
                    } else {
                        Toast.makeText(context, "Phone clipboard is empty", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.weight(if (isUrl) 1f else 1.25f)
            )
            CompactActionChip(
                icon = Icons.Rounded.ContentPasteGo,
                label = "Paste",
                onClick = {
                    val phoneText = readPhoneClipboard()
                    if (phoneText != null) {
                        onSystemControl("paste_clipboard", null, phoneText)
                    } else {
                        Toast.makeText(context, "Phone clipboard is empty", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun WindowSnapModule(
    onSystemControl: (String, Double?, String?) -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ModuleSectionLabel(code = "03", title = "WINDOW SNAP & SPACES")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SnapPill("Left ½", { onSystemControl("snap_window", null, "left") }, Modifier.weight(1f))
            SnapPill("Right ½", { onSystemControl("snap_window", null, "right") }, Modifier.weight(1f))
            SnapPill("Center", { onSystemControl("snap_window", null, "center") }, Modifier.weight(1f))
            SnapPill("Max", { onSystemControl("snap_window", null, "max") }, Modifier.weight(1f))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SnapPill("← Prev Space", { onSystemControl("switch_space", null, "prev") }, Modifier.weight(1f))
            SnapPill("Next Space →", { onSystemControl("switch_space", null, "next") }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SnapPill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.Hairline, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Mono,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun GlobalUtilitiesGrid(
    onOpenSpotlight: () -> Unit,
    onOpenTerminal: () -> Unit,
    onStartVoiceType: () -> Unit,
    onGlobalAction: (String) -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ModuleSectionLabel(code = "04", title = "MAC INTERACTIVE TOOLS")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UtilityKeyTile(
                icon = Icons.Rounded.Search,
                label = "Spotlight",
                active = false,
                dangerDot = false,
                onClick = onOpenSpotlight,
                modifier = Modifier.weight(1f)
            )
            UtilityKeyTile(
                icon = Icons.Rounded.Terminal,
                label = "Terminal",
                active = false,
                dangerDot = false,
                onClick = onOpenTerminal,
                modifier = Modifier.weight(1f)
            )
            UtilityKeyTile(
                icon = Icons.Rounded.Mic,
                label = "Voice Type",
                active = false,
                dangerDot = false,
                onClick = onStartVoiceType,
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UtilityKeyTile(
                icon = Icons.Rounded.CameraAlt,
                label = "Screenshot",
                active = false,
                dangerDot = false,
                onClick = { onGlobalAction("sys.screenshot") },
                modifier = Modifier.weight(1f)
            )
            UtilityKeyTile(
                icon = Icons.Rounded.Dangerous,
                label = "Kill Port",
                active = false,
                dangerDot = true,
                onClick = { onGlobalAction("dev.kill_port") },
                modifier = Modifier.weight(1f)
            )
            UtilityKeyTile(
                icon = Icons.Rounded.Lock,
                label = "Lock Mac",
                active = false,
                dangerDot = true,
                onClick = { onGlobalAction("sys.lock") },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun UtilityKeyTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    dangerDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(10.dp)
    val bg = if (active) DeckColors.SignalRed else DeckColors.Surface
    val border = if (active) DeckColors.SignalRed else DeckColors.Hairline
    Column(
        modifier = modifier
            .height(64.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = DeckColors.InkPrimary,
                modifier = Modifier.size(18.dp)
            )
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(if (active) DeckColors.InkPrimary else if (dangerDot) DeckColors.SignalRed else DeckColors.DotMid)
            )
        }
        Text(
            text = label,
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CompactActionChip(
    icon: ImageVector,
    label: String,
    accent: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(shape)
            .background(if (accent) DeckColors.SurfaceInverted else DeckColors.Surface)
            .border(1.dp, if (accent) DeckColors.SurfaceInverted else DeckColors.Hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (accent) DeckColors.Canvas else DeckColors.InkPrimary,
            modifier = Modifier.size(13.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            color = if (accent) DeckColors.Canvas else DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ModuleSectionLabel(code: String, title: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = code,
            color = DeckColors.SignalRed,
            style = TextStyle(fontFamily = DeckFonts.Mono, fontWeight = FontWeight.Medium, fontSize = 10.sp)
        )
        Text(
            text = title,
            color = DeckColors.InkMuted,
            style = TextStyle(fontFamily = DeckFonts.Mono, fontSize = 10.sp, letterSpacing = 0.8.sp)
        )
    }
}
