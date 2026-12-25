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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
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
 * Tactile Elgato Stream Deck+ × Nothing Bento Console:
 * Zero nested box-in-box clutter — every surface sits cleanly on the OLED dot-matrix canvas
 * with asymmetric hierarchy, full-height scrub-fill faders, physical keycaps, and visual snap glyphs.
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
        // 1. Asymmetric Hero Bento Stage: Stark-white Media Deck + Dual Tactile Scrub-Fill Faders
        MediaAndFadersBento(
            controlState = controlState,
            onSystemControl = onSystemControl
        )

        // 2. Sculpted 3x2 Physical Elgato Tools Keycap Matrix (directly on OLED canvas)
        ToolsKeycapMatrix(
            onOpenSpotlight = onOpenSpotlight,
            onOpenTerminal = onOpenTerminal,
            onStartVoiceType = onStartVoiceType,
            onGlobalAction = onGlobalAction
        )

        // 3. Visual Window Snap & Spaces Hardware Strip (drawn layout glyphs, zero text soup)
        WindowSnapHardwareStrip(onSystemControl = onSystemControl)

        // 4. Clean 1-row Mac <-> Phone Clipboard Handoff Bar
        ClipboardHandoffBar(
            macClipboard = controlState.clipboardText,
            onSystemControl = onSystemControl
        )

        Spacer(modifier = Modifier.height(4.dp))
    }
}

@Composable
private fun MediaAndFadersBento(
    controlState: SystemControlStatePayload,
    onSystemControl: (String, Double?, String?) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(142.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Left: Stark cold-white hero Media Pad (anchors visual hierarchy like 01 Connect on launcher)
        val mediaShape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .weight(0.92f)
                .fillMaxHeight()
                .clip(mediaShape)
                .background(DeckColors.SurfaceInverted),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Main Play / Pause hit area
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clickable { onSystemControl("media_play_pause", null, null) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "MEDIA",
                        color = DeckColors.Canvas.copy(alpha = 0.55f),
                        style = TextStyle(
                            fontFamily = DeckFonts.Mono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 9.5.sp,
                            letterSpacing = 0.6.sp
                        )
                    )
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(DeckColors.SignalRed)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play / Pause",
                        tint = DeckColors.Canvas,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Play",
                        color = DeckColors.Canvas,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 20.sp,
                        letterSpacing = (-0.4).sp
                    )
                }
            }

            // Integrated Prev / Next bottom rail
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(DeckColors.Canvas.copy(alpha = 0.12f))
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onSystemControl("media_prev", null, null) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous track",
                        tint = DeckColors.Canvas,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(18.dp)
                        .background(DeckColors.Canvas.copy(alpha = 0.14f))
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onSystemControl("media_next", null, null) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next track",
                        tint = DeckColors.Canvas,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        // Right: Dual Full-Height Scrub-Fill Fader Strips (Volume + Brightness)
        Column(
            modifier = Modifier
                .weight(1.28f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TactileScrubFaderRow(
                label = "VOL",
                value = controlState.volume.toFloat(),
                fillColor = if (controlState.muted) Color(0xFF2B2B33) else DeckColors.SignalRed,
                icon = if (controlState.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                toggleLabel = if (controlState.muted) "OFF" else "MUTE",
                toggleActive = controlState.muted,
                toggleIcon = null,
                onValueChange = { v -> onSystemControl("set_volume", v.toDouble(), null) },
                onToggle = { onSystemControl("toggle_mute", null, null) },
                modifier = Modifier.weight(1f)
            )
            TactileScrubFaderRow(
                label = "BRI",
                value = controlState.brightness.toFloat(),
                fillColor = DeckColors.InkPrimary,
                icon = Icons.Rounded.BrightnessHigh,
                toggleLabel = null,
                toggleActive = controlState.micMuted,
                toggleIcon = if (controlState.micMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                onValueChange = { b -> onSystemControl("set_brightness", b.toDouble().coerceAtLeast(0.05), null) },
                onToggle = { onSystemControl("toggle_mic_mute", null, null) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun TactileScrubFaderRow(
    label: String,
    value: Float,
    fillColor: Color,
    icon: ImageVector,
    toggleLabel: String?,
    toggleActive: Boolean,
    toggleIcon: ImageVector?,
    onValueChange: (Float) -> Unit,
    onToggle: () -> Unit,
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

    val shape = RoundedCornerShape(14.dp)
    val isLightFill = fillColor == DeckColors.InkPrimary

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Full-height tactile scrub bar
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(shape)
                .background(DeckColors.SurfaceRecessed)
                .border(1.dp, DeckColors.HairlineStrong, shape)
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
                }
        ) {
            // Smooth luminous fill bar (sharp boundary serves as clean scrub edge without colliding with text)
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(localFraction.coerceIn(0f, 1f))
                    .background(fillColor.copy(alpha = if (isLightFill) 0.24f else 0.88f))
            )
            // Foreground icon + percentage readout
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = DeckColors.InkPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = label,
                        color = DeckColors.InkPrimary.copy(alpha = 0.78f),
                        style = TextStyle(
                            fontFamily = DeckFonts.Mono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 10.sp
                        )
                    )
                }
                Text(
                    text = "${(localFraction * 100).roundToInt()}%",
                    color = DeckColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        fontFeatureSettings = "tnum"
                    )
                )
            }
        }

        // End-cap hardware toggle (MUTE or MIC)
        Box(
            modifier = Modifier
                .width(50.dp)
                .fillMaxHeight()
                .clip(shape)
                .background(if (toggleActive) DeckColors.SignalRed else DeckColors.SurfaceRecessed)
                .border(
                    1.dp,
                    if (toggleActive) DeckColors.SignalRed else DeckColors.HairlineStrong,
                    shape
                )
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center
        ) {
            if (toggleIcon != null) {
                Icon(
                    imageVector = toggleIcon,
                    contentDescription = "Toggle Mic",
                    tint = DeckColors.InkPrimary,
                    modifier = Modifier.size(18.dp)
                )
            } else {
                Text(
                    text = toggleLabel.orEmpty(),
                    color = DeckColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 9.5.sp
                    )
                )
            }
        }
    }
}

@Composable
private fun ToolsKeycapMatrix(
    onOpenSpotlight: () -> Unit,
    onOpenTerminal: () -> Unit,
    onStartVoiceType: () -> Unit,
    onGlobalAction: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DeckToolKeycap(
                icon = Icons.Rounded.Search,
                label = "Spotlight",
                sublabel = "⌘ SPACE",
                accentDot = false,
                onClick = onOpenSpotlight,
                modifier = Modifier.weight(1f)
            )
            DeckToolKeycap(
                icon = Icons.Rounded.Terminal,
                label = "Terminal",
                sublabel = "RUN CMD",
                accentDot = false,
                onClick = onOpenTerminal,
                modifier = Modifier.weight(1f)
            )
            DeckToolKeycap(
                icon = Icons.Rounded.Mic,
                label = "Voice",
                sublabel = "DICTATE",
                accentDot = false,
                onClick = onStartVoiceType,
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DeckToolKeycap(
                icon = Icons.Rounded.CameraAlt,
                label = "Capture",
                sublabel = "CLIP+DESK",
                accentDot = false,
                onClick = { onGlobalAction("sys.screenshot") },
                modifier = Modifier.weight(1f)
            )
            DeckToolKeycap(
                icon = Icons.Rounded.Dangerous,
                label = "Kill Port",
                sublabel = "DEV NET",
                accentDot = true,
                onClick = { onGlobalAction("dev.kill_port") },
                modifier = Modifier.weight(1f)
            )
            DeckToolKeycap(
                icon = Icons.Rounded.Lock,
                label = "Lock Mac",
                sublabel = "SLEEP",
                accentDot = true,
                onClick = { onGlobalAction("sys.lock") },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun DeckToolKeycap(
    icon: ImageVector,
    label: String,
    sublabel: String,
    accentDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .height(92.dp)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF17171C), Color(0xFF0E0E12))
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0x28FFFFFF), Color(0x0EFFFFFF))
                ),
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.06f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = DeckColors.InkPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                if (accentDot) {
                    Box(
                        modifier = Modifier
                            .size(5.5.dp)
                            .clip(CircleShape)
                            .background(DeckColors.SignalRed)
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = label,
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = sublabel,
                    color = DeckColors.InkMuted,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 8.5.sp,
                        letterSpacing = 0.4.sp
                    ),
                    maxLines = 1
                )
            }
        }
    }
}

private enum class SnapGlyphKind { LEFT, RIGHT, CENTER, MAX }

@Composable
private fun WindowSnapHardwareStrip(
    onSystemControl: (String, Double?, String?) -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SnapGlyphButton(SnapGlyphKind.LEFT, { onSystemControl("snap_window", null, "left") }, Modifier.weight(1f))
        SnapGlyphButton(SnapGlyphKind.RIGHT, { onSystemControl("snap_window", null, "right") }, Modifier.weight(1f))
        SnapGlyphButton(SnapGlyphKind.CENTER, { onSystemControl("snap_window", null, "center") }, Modifier.weight(1f))
        SnapGlyphButton(SnapGlyphKind.MAX, { onSystemControl("snap_window", null, "max") }, Modifier.weight(1f))

        Box(
            modifier = Modifier
                .width(1.dp)
                .height(22.dp)
                .background(DeckColors.HairlineStrong)
        )

        SpaceArrowButton(
            icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
            description = "Previous Space",
            onClick = { onSystemControl("switch_space", null, "prev") },
            modifier = Modifier.weight(0.85f)
        )
        SpaceArrowButton(
            icon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            description = "Next Space",
            onClick = { onSystemControl("switch_space", null, "next") },
            modifier = Modifier.weight(0.85f)
        )
    }
}

@Composable
private fun SnapGlyphButton(
    kind: SnapGlyphKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.Hairline, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(width = 22.dp, height = 15.dp)) {
            val w = size.width
            val h = size.height
            val stroke = 1.3.dp.toPx()
            val r = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
            // Outer monitor outline
            drawRoundRect(
                color = DeckColors.InkMuted,
                topLeft = Offset(0f, 0f),
                size = Size(w, h),
                cornerRadius = r,
                style = Stroke(width = stroke)
            )
            val pad = 2.4.dp.toPx()
            val innerW = w - pad * 2f
            val innerH = h - pad * 2f
            val fillR = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
            when (kind) {
                SnapGlyphKind.LEFT -> drawRoundRect(
                    color = DeckColors.InkPrimary,
                    topLeft = Offset(pad, pad),
                    size = Size(innerW * 0.48f, innerH),
                    cornerRadius = fillR
                )
                SnapGlyphKind.RIGHT -> drawRoundRect(
                    color = DeckColors.InkPrimary,
                    topLeft = Offset(pad + innerW * 0.52f, pad),
                    size = Size(innerW * 0.48f, innerH),
                    cornerRadius = fillR
                )
                SnapGlyphKind.CENTER -> drawRoundRect(
                    color = DeckColors.InkPrimary,
                    topLeft = Offset(pad + innerW * 0.16f, pad + innerH * 0.12f),
                    size = Size(innerW * 0.68f, innerH * 0.76f),
                    cornerRadius = fillR
                )
                SnapGlyphKind.MAX -> drawRoundRect(
                    color = DeckColors.InkPrimary,
                    topLeft = Offset(pad, pad),
                    size = Size(innerW, innerH),
                    cornerRadius = fillR
                )
            }
        }
    }
}

@Composable
private fun SpaceArrowButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.Hairline, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = DeckColors.InkPrimary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun ClipboardHandoffBar(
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

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "CLIPBOARD",
                color = DeckColors.InkMuted,
                style = TextStyle(fontFamily = DeckFonts.Mono, fontSize = 8.5.sp, letterSpacing = 0.6.sp)
            )
            Text(
                text = trimmed.ifEmpty { "Mac clipboard synced" },
                color = if (trimmed.isEmpty()) DeckColors.InkMuted else DeckColors.InkPrimary,
                fontFamily = DeckFonts.Mono,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        ClipboardIconButton(
            icon = Icons.Rounded.ContentCopy,
            description = "Copy Mac clipboard to phone",
            accent = false
        ) {
            if (trimmed.isNotEmpty()) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Mac Clipboard", trimmed))
                Toast.makeText(context, "Copied Mac clipboard", Toast.LENGTH_SHORT).show()
            }
        }
        if (isUrl) {
            ClipboardIconButton(
                icon = Icons.Rounded.OpenInBrowser,
                description = "Open URL on phone",
                accent = true
            ) {
                runCatching {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed))
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }
            }
        }
        ClipboardIconButton(
            icon = Icons.AutoMirrored.Rounded.Send,
            description = "Send phone clipboard to Mac",
            accent = false
        ) {
            val phoneText = readPhoneClipboard()
            if (phoneText != null) {
                onSystemControl("set_clipboard", null, phoneText)
            } else {
                Toast.makeText(context, "Phone clipboard is empty", Toast.LENGTH_SHORT).show()
            }
        }
        ClipboardIconButton(
            icon = Icons.Rounded.ContentPasteGo,
            description = "Paste phone clipboard on Mac",
            accent = false
        ) {
            val phoneText = readPhoneClipboard()
            if (phoneText != null) {
                onSystemControl("paste_clipboard", null, phoneText)
            } else {
                Toast.makeText(context, "Phone clipboard is empty", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
private fun ClipboardIconButton(
    icon: ImageVector,
    description: String,
    accent: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(shape)
            .background(if (accent) DeckColors.SurfaceInverted else DeckColors.Surface)
            .border(1.dp, if (accent) DeckColors.SurfaceInverted else DeckColors.Hairline, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (accent) DeckColors.Canvas else DeckColors.InkPrimary,
            modifier = Modifier.size(16.dp)
        )
    }
}
