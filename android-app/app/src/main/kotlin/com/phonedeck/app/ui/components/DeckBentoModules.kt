package com.phonedeck.app.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.DesktopMac
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.phonedeck.app.data.protocol.SystemControlStatePayload
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts
import kotlin.math.roundToInt

private const val PREFS_NAME = "phonedeck_home_prefs"
private const val KEY_PINNED_TOOLS = "pinned_home_tools"
private const val MAX_HOME_SLOTS = 3

enum class DeckToolId(val id: String, val shortTag: String, val title: String) {
    AUDIO_OUT("audio_out", "AUDIO", "Audio Out"),
    MIC_MUTE("mic_mute", "MIC", "Mic Mute"),
    KEEP_AWAKE("keep_awake", "AWAKE", "Keep Awake"),
    FILES("files", "FILES", "File Transfer"),
    DESKTOP("desktop", "DESK", "Desktop"),
    SCREENSHOT("screenshot", "SHOT", "Screenshot"),
    LOCK_MAC("lock_mac", "LOCK", "Lock Mac");

    companion object {
        val defaultPinned: List<DeckToolId> = listOf(AUDIO_OUT, MIC_MUTE, KEEP_AWAKE)

        fun fromId(raw: String): DeckToolId? = entries.firstOrNull { it.id == raw }
    }
}

data class ResolvedToolSpec(
    val toolId: DeckToolId,
    val icon: ImageVector,
    val label: String,
    val sublabel: String,
    val active: Boolean,
    val activeColor: Color,
    val danger: Boolean
)

@Composable
internal fun rememberPinnedHomeTools(): Pair<List<DeckToolId>, (List<DeckToolId>) -> Unit> {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    var pinned by remember(prefs) {
        val raw = prefs.getString(KEY_PINNED_TOOLS, null)
        val parsed = raw?.split(",")?.mapNotNull { DeckToolId.fromId(it.trim()) }?.distinct().orEmpty()
        mutableStateOf(if (parsed.size == MAX_HOME_SLOTS) parsed else DeckToolId.defaultPinned)
    }
    val save: (List<DeckToolId>) -> Unit = remember(prefs) {
        { next ->
            val clean = next.distinct().take(MAX_HOME_SLOTS)
            pinned = clean
            prefs.edit().putString(KEY_PINNED_TOOLS, clean.joinToString(",") { it.id }).apply()
        }
    }
    return pinned to save
}

internal fun resolveToolSpec(
    toolId: DeckToolId,
    controlState: SystemControlStatePayload
): ResolvedToolSpec = when (toolId) {
    DeckToolId.AUDIO_OUT -> ResolvedToolSpec(
        toolId = toolId,
        icon = Icons.Rounded.Headphones,
        label = "Audio",
        sublabel = controlState.audioOutputName
            .replace("MacBook Pro ", "")
            .ifBlank { "SWITCH" }
            .uppercase(),
        active = false,
        activeColor = DeckColors.SurfaceInverted,
        danger = false
    )
    DeckToolId.MIC_MUTE -> ResolvedToolSpec(
        toolId = toolId,
        icon = if (controlState.micMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
        label = if (controlState.micMuted) "Muted" else "Mic",
        sublabel = if (controlState.micMuted) "TAP UNMUTE" else "LIVE",
        active = controlState.micMuted,
        activeColor = DeckColors.SignalRed,
        danger = false
    )
    DeckToolId.KEEP_AWAKE -> ResolvedToolSpec(
        toolId = toolId,
        icon = Icons.Rounded.Coffee,
        label = "Awake",
        sublabel = if (controlState.keepAwakeEnabled) "CAFFEINE" else "SLEEP OK",
        active = controlState.keepAwakeEnabled,
        activeColor = DeckColors.SurfaceInverted,
        danger = false
    )
    DeckToolId.FILES -> ResolvedToolSpec(
        toolId = toolId,
        icon = Icons.Rounded.UploadFile,
        label = "Files",
        sublabel = "SEND · PULL",
        active = false,
        activeColor = DeckColors.SurfaceInverted,
        danger = false
    )
    DeckToolId.DESKTOP -> ResolvedToolSpec(
        toolId = toolId,
        icon = Icons.Rounded.DesktopMac,
        label = "Desktop",
        sublabel = "SHOW / HIDE",
        active = false,
        activeColor = DeckColors.SurfaceInverted,
        danger = false
    )
    DeckToolId.SCREENSHOT -> ResolvedToolSpec(
        toolId = toolId,
        icon = Icons.Rounded.CameraAlt,
        label = "Shot",
        sublabel = "CLIP+DESK",
        active = false,
        activeColor = DeckColors.SurfaceInverted,
        danger = false
    )
    DeckToolId.LOCK_MAC -> ResolvedToolSpec(
        toolId = toolId,
        icon = Icons.Rounded.Lock,
        label = "Lock Mac",
        sublabel = "SLEEP",
        active = false,
        activeColor = DeckColors.SignalRed,
        danger = true
    )
}

/**
 * Option A Asymmetric Bento Center:
 * Left: Tall vertical VOL (red) & BRI (matte) tactile sliders with integrated Mute / Night Shift toggles.
 * Right: Spacious 2x2 flat matte tiles — 3 user-customizable home tools + "More" folder.
 */
@Composable
internal fun BentoControlsBlock(
    controlState: SystemControlStatePayload,
    pinnedTools: List<DeckToolId>,
    onInvokeTool: (DeckToolId) -> Unit,
    onSystemControl: (String, Double?, String?) -> Unit,
    onOpenMoreTools: () -> Unit,
    modifier: Modifier = Modifier
) {
    val unpinned = remember(pinnedTools) {
        DeckToolId.entries.filterNot { it in pinnedTools }
    }
    val moreSublabel = remember(unpinned) {
        unpinned.take(2).joinToString(" · ") { it.shortTag }.ifBlank { "TOOLS" }
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Left: Dual tall vertical tactile sliders (VOL + BRI)
        Row(
            modifier = Modifier
                .width(126.dp)
                .fillMaxHeight(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VerticalTactileFader(
                label = "VOL",
                value = controlState.volume.toFloat(),
                fillColor = if (controlState.muted) Color(0xFF2B2B33) else DeckColors.SignalRed,
                icon = if (controlState.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                toggleActive = controlState.muted,
                toggleInvertedWhite = false,
                toggleDescription = if (controlState.muted) "Unmute speakers" else "Mute speakers",
                onValueChange = { v -> onSystemControl("set_volume", v.toDouble(), null) },
                onToggle = { onSystemControl("toggle_mute", null, null) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
            VerticalTactileFader(
                label = "BRI",
                value = controlState.brightness.toFloat(),
                fillColor = Color(0xFF34343D),
                icon = if (controlState.nightShiftEnabled) Icons.Rounded.Bedtime else Icons.Rounded.BrightnessHigh,
                toggleActive = controlState.nightShiftEnabled,
                toggleInvertedWhite = true,
                toggleDescription = if (controlState.nightShiftEnabled) "Disable Night Shift" else "Enable Night Shift",
                onValueChange = { b -> onSystemControl("set_brightness", b.toDouble().coerceAtLeast(0.05), null) },
                onToggle = { onSystemControl("toggle_night_shift", null, null) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        }

        // Right: 2x2 customizable square flat matte hardware tiles
        val slot0 = pinnedTools.getOrElse(0) { DeckToolId.AUDIO_OUT }
        val slot1 = pinnedTools.getOrElse(1) { DeckToolId.MIC_MUTE }
        val slot2 = pinnedTools.getOrElse(2) { DeckToolId.KEEP_AWAKE }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BentoSquareToolTile(
                    spec = resolveToolSpec(slot0, controlState),
                    onClick = { onInvokeTool(slot0) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                BentoSquareToolTile(
                    spec = resolveToolSpec(slot1, controlState),
                    onClick = { onInvokeTool(slot1) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BentoSquareToolTile(
                    spec = resolveToolSpec(slot2, controlState),
                    onClick = { onInvokeTool(slot2) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                BentoMoreFolderTile(
                    sublabel = moreSublabel,
                    onClick = onOpenMoreTools,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
        }
    }
}

@Composable
private fun VerticalTactileFader(
    label: String,
    value: Float,
    fillColor: Color,
    icon: ImageVector,
    toggleActive: Boolean,
    toggleInvertedWhite: Boolean,
    toggleDescription: String,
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

    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, shape)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.height > 0) {
                        val frac = 1f - (offset.y / size.height.toFloat())
                        emitThrottled(frac, force = true)
                    }
                }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { emitThrottled(localFraction, force = true) }
                ) { change, _ ->
                    change.consume()
                    if (size.height > 0) {
                        val frac = 1f - (change.position.y / size.height.toFloat())
                        emitThrottled(frac)
                    }
                }
            }
    ) {
        // Flat solid vertical fill from bottom up
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(localFraction.coerceIn(0f, 1f))
                .background(fillColor)
        )

        // Top percentage + label
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 11.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                text = "${(localFraction * 100).roundToInt()}%",
                color = DeckColors.InkPrimary,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp,
                    fontFeatureSettings = "tnum"
                )
            )
            Text(
                text = label,
                color = DeckColors.InkPrimary.copy(alpha = 0.65f),
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 8.5.sp,
                    letterSpacing = 0.5.sp
                )
            )
        }

        // Bottom clickable Mute / Night Shift toggle pill
        val chipBg = when {
            toggleActive && toggleInvertedWhite -> DeckColors.SurfaceInverted
            toggleActive -> DeckColors.SignalRed
            else -> Color.Black.copy(alpha = 0.34f)
        }
        val chipTint = if (toggleActive && toggleInvertedWhite) DeckColors.Canvas else DeckColors.InkPrimary
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp)
                .size(34.dp)
                .clip(CircleShape)
                .background(chipBg)
                .border(
                    width = 1.dp,
                    color = if (toggleActive) chipBg else Color.White.copy(alpha = 0.16f),
                    shape = CircleShape
                )
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = toggleDescription,
                tint = chipTint,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun BentoSquareToolTile(
    spec: ResolvedToolSpec,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(15.dp)
    val invertedLight = spec.active && spec.activeColor == DeckColors.SurfaceInverted
    val bgColor = if (spec.active) spec.activeColor else DeckColors.Surface
    val borderColor = if (spec.active) spec.activeColor else DeckColors.Hairline
    val primaryInk = if (invertedLight) DeckColors.Canvas else DeckColors.InkPrimary
    val subInk = when {
        invertedLight -> DeckColors.Canvas.copy(alpha = 0.62f)
        spec.active -> DeckColors.InkPrimary.copy(alpha = 0.82f)
        else -> DeckColors.InkMuted
    }
    val iconTint = when {
        invertedLight -> DeckColors.Canvas
        spec.active -> DeckColors.InkPrimary
        spec.danger -> DeckColors.SignalRed
        else -> DeckColors.InkPrimary
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(bgColor)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Icon(
            imageVector = spec.icon,
            contentDescription = spec.label,
            tint = iconTint,
            modifier = Modifier.size(19.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = spec.label,
                color = primaryInk,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp,
                letterSpacing = (-0.2).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = spec.sublabel,
                color = subInk,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 9.sp,
                    letterSpacing = 0.35.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BentoMoreFolderTile(
    sublabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(15.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.HairlineStrong, shape)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.GridView,
                contentDescription = "More tools",
                tint = DeckColors.InkPrimary,
                modifier = Modifier.size(18.dp)
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = DeckColors.InkMuted,
                modifier = Modifier.size(16.dp)
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "More",
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp,
                letterSpacing = (-0.2).sp,
                maxLines = 1
            )
            Text(
                text = sublabel,
                color = DeckColors.InkMuted,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 9.sp,
                    letterSpacing = 0.35.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Generous Option B-inspired Dual Clipboard card showing BOTH Mac and Android clipboards
 * clearly right on the home screen (with 1-tap Open / Copy / Send / Paste + tap to expand).
 */
@Composable
internal fun BentoDualClipboardCard(
    macClipboard: String,
    androidClipboard: String,
    activeTransferCount: Int = 0,
    onCopyMacToPhone: () -> Unit,
    onSendPhoneToMac: () -> Unit,
    onPastePhoneToMac: () -> Unit,
    onOpenFiles: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val macText = macClipboard.trim()
    val phoneText = androidClipboard.trim()
    val macIsUrl = macText.startsWith("http://", ignoreCase = true) || macText.startsWith("https://", ignoreCase = true)
    val shape = RoundedCornerShape(16.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.Hairline, shape)
            .clickable(onClick = onExpand)
    ) {
        // Compact card header with integrated 1-tap Files Transfer pill (zero extra height)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Clipboard",
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp
            )
            val filesPillShape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .clip(filesPillShape)
                    .background(if (activeTransferCount > 0) DeckColors.SurfaceInverted else DeckColors.SurfaceRecessed)
                    .border(
                        1.dp,
                        if (activeTransferCount > 0) DeckColors.SurfaceInverted else DeckColors.HairlineStrong,
                        filesPillShape
                    )
                    .clickable(onClick = onOpenFiles)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (activeTransferCount > 0) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(DeckColors.SignalRed)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.SwapHoriz,
                        contentDescription = null,
                        tint = DeckColors.InkPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                }
                Text(
                    text = if (activeTransferCount > 0) "Files ($activeTransferCount)" else "Files",
                    color = if (activeTransferCount > 0) DeckColors.Canvas else DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DeckColors.Hairline)
        )

        // Compact 1-line MAC clipboard slot
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(if (macText.isNotEmpty()) DeckColors.InkPrimary else DeckColors.InkMuted)
            )
            Text(
                text = "MAC",
                color = DeckColors.InkMuted,
                style = TextStyle(fontFamily = DeckFonts.Mono, fontSize = 9.sp, letterSpacing = 0.4.sp),
                modifier = Modifier.width(34.dp)
            )
            Text(
                text = macText.ifEmpty { "Empty" },
                color = if (macText.isEmpty()) DeckColors.InkMuted else DeckColors.InkPrimary,
                fontFamily = DeckFonts.Mono,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (macIsUrl) {
                    ClipboardSmallIconButton(
                        icon = Icons.Rounded.OpenInBrowser,
                        contentDescription = "Open Mac URL on phone",
                        highlighted = true,
                        enabled = true
                    ) {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(macText))
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        }
                    }
                }
                ClipboardSmallIconButton(
                    icon = Icons.Rounded.ContentCopy,
                    contentDescription = "Copy Mac clipboard to phone",
                    highlighted = false,
                    enabled = macText.isNotEmpty(),
                    onClick = onCopyMacToPhone
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp)
                .height(1.dp)
                .background(DeckColors.Hairline)
        )

        // Compact 1-line PHONE clipboard slot
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(if (phoneText.isNotEmpty()) DeckColors.SemanticPositive else DeckColors.InkMuted)
            )
            Text(
                text = "PHONE",
                color = DeckColors.InkMuted,
                style = TextStyle(fontFamily = DeckFonts.Mono, fontSize = 9.sp, letterSpacing = 0.4.sp),
                modifier = Modifier.width(34.dp)
            )
            Text(
                text = phoneText.ifEmpty { "Empty" },
                color = if (phoneText.isEmpty()) DeckColors.InkMuted else DeckColors.InkPrimary,
                fontFamily = DeckFonts.Mono,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ClipboardSmallIconButton(
                    icon = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Send Android clipboard to Mac",
                    highlighted = false,
                    enabled = phoneText.isNotEmpty(),
                    onClick = onSendPhoneToMac
                )
                ClipboardSmallIconButton(
                    icon = Icons.Rounded.ContentPasteGo,
                    contentDescription = "Paste Android clipboard on Mac",
                    highlighted = false,
                    enabled = phoneText.isNotEmpty(),
                    onClick = onPastePhoneToMac
                )
            }
        }
    }
}

@Composable
private fun ClipboardSmallIconButton(
    icon: ImageVector,
    contentDescription: String,
    highlighted: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(shape)
            .background(if (highlighted) DeckColors.SurfaceInverted else DeckColors.SurfaceRecessed)
            .border(
                1.dp,
                if (highlighted) DeckColors.SurfaceInverted else DeckColors.HairlineStrong,
                shape
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                highlighted -> DeckColors.Canvas
                enabled -> DeckColors.InkPrimary
                else -> DeckColors.InkMuted
            },
            modifier = Modifier.size(15.dp)
        )
    }
}

/**
 * Prominent full-width Remote Screen launch card seated in the ergonomic thumb zone
 * directly above the bottom Profile Rail — fills vertical space cleanly and makes
 * the 120Hz interactive Mac Screen impossible to miss.
 */
@Composable
internal fun RemoteScreenLaunchCard(
    onOpenScreen: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)
    val ctaShape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.HairlineStrong, shape)
            .clickable(onClick = onOpenScreen)
            .padding(horizontal = 15.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = Icons.Rounded.DesktopMac,
                contentDescription = null,
                tint = DeckColors.InkPrimary,
                modifier = Modifier.size(22.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Remote Screen",
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.5.sp,
                    letterSpacing = (-0.2).sp,
                    maxLines = 1
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(DeckColors.SignalRed)
                    )
                    Text(
                        text = "120HZ · TOUCH & KEYBOARD",
                        color = DeckColors.InkSecondary,
                        style = TextStyle(
                            fontFamily = DeckFonts.Mono,
                            fontSize = 9.5.sp,
                            letterSpacing = 0.4.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Row(
            modifier = Modifier
                .height(34.dp)
                .clip(ctaShape)
                .background(DeckColors.SurfaceInverted)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Open",
                color = DeckColors.Canvas,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp
            )
            Icon(
                imageVector = Icons.Rounded.NorthEast,
                contentDescription = "Open remote Mac screen",
                tint = DeckColors.Canvas,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

/**
 * Unslopped OLED "More Tools" sheet with built-in Home Customization:
 * - Normal mode: Shows all unpinned Mac tools + Window Snap & Spaces hardware strip.
 * - Customize mode: Lets the user pick ANY 3 tools to pin on the Home 2x2 Bento grid vs inside More.
 */
@Composable
internal fun MoreToolsSheetDialog(
    controlState: SystemControlStatePayload,
    pinnedTools: List<DeckToolId>,
    onUpdatePinnedTools: (List<DeckToolId>) -> Unit,
    onInvokeTool: (DeckToolId) -> Unit,
    onSystemControl: (String, Double?, String?) -> Unit,
    onDismiss: () -> Unit
) {
    var customizing by remember { mutableStateOf(false) }
    val unpinnedTools = remember(pinnedTools) {
        DeckToolId.entries.filterNot { it in pinnedTools }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val sheetShape = RoundedCornerShape(20.dp)
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .fillMaxWidth(0.94f)
                .clip(sheetShape)
                .background(DeckColors.Canvas)
                .border(1.dp, DeckColors.HairlineStrong, sheetShape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = if (customizing) "Customize home" else "More tools",
                        color = DeckColors.InkPrimary,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                        maxLines = 1
                    )
                    Text(
                        text = if (customizing) {
                            "Choose 3 tiles for home"
                        } else {
                            "Mac utilities & window snapping"
                        },
                        color = DeckColors.InkMuted,
                        fontFamily = DeckFonts.Interface,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val custShape = RoundedCornerShape(10.dp)
                    Row(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(custShape)
                            .background(if (customizing) DeckColors.SurfaceInverted else DeckColors.Surface)
                            .border(
                                1.dp,
                                if (customizing) DeckColors.SurfaceInverted else DeckColors.Hairline,
                                custShape
                            )
                            .clickable { customizing = !customizing }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (customizing) Icons.Rounded.Check else Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = if (customizing) DeckColors.Canvas else DeckColors.InkPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (customizing) "Done" else "Edit",
                            color = if (customizing) DeckColors.Canvas else DeckColors.InkPrimary,
                            fontFamily = DeckFonts.Interface,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp
                        )
                    }

                    val closeShape = RoundedCornerShape(10.dp)
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(closeShape)
                            .background(DeckColors.Surface)
                            .border(1.dp, DeckColors.Hairline, closeShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close tools",
                            tint = DeckColors.InkSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (customizing) {
                var draftSelection by remember(pinnedTools) { mutableStateOf(pinnedTools) }
                CustomizeToolsList(
                    controlState = controlState,
                    selectedTools = draftSelection,
                    onToggleTool = { tapped ->
                        val next = if (tapped in draftSelection) {
                            draftSelection - tapped
                        } else if (draftSelection.size < MAX_HOME_SLOTS) {
                            draftSelection + tapped
                        } else {
                            draftSelection.dropLast(1) + tapped
                        }
                        draftSelection = next
                        if (next.size == MAX_HOME_SLOTS) {
                            onUpdatePinnedTools(next)
                        }
                    }
                )
            } else {
                // Unpinned Mac tools grid
                val rows = unpinnedTools.chunked(2)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rows.forEach { rowTools ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowTools.forEach { toolId ->
                                val spec = resolveToolSpec(toolId, controlState)
                                MoreSheetActionTile(
                                    spec = spec,
                                    onClick = {
                                        onInvokeTool(toolId)
                                        if (toolId != DeckToolId.AUDIO_OUT) onDismiss()
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (rowTools.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                // Window Snap & Spaces hardware strip
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Window snap & spaces",
                        color = DeckColors.InkMuted,
                        fontFamily = DeckFonts.Interface,
                        fontSize = 11.5.sp
                    )
                    WindowSnapHardwareStrip(onSystemControl = onSystemControl)
                }
            }
        }
    }
}

@Composable
private fun CustomizeToolsList(
    controlState: SystemControlStatePayload,
    selectedTools: List<DeckToolId>,
    onToggleTool: (DeckToolId) -> Unit
) {
    val listShape = RoundedCornerShape(14.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "${selectedTools.size} of $MAX_HOME_SLOTS pinned to home",
            color = if (selectedTools.size == MAX_HOME_SLOTS) DeckColors.InkSecondary else DeckColors.SignalRed,
            style = TextStyle(fontFamily = DeckFonts.Mono, fontSize = 10.5.sp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(listShape)
                .background(DeckColors.SurfaceRecessed)
                .border(1.dp, DeckColors.Hairline, listShape)
        ) {
            DeckToolId.entries.forEachIndexed { idx, toolId ->
                val isPinned = toolId in selectedTools
                val slotNumber = selectedTools.indexOf(toolId) + 1
                val spec = resolveToolSpec(toolId, controlState)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isPinned) DeckColors.SurfaceRaised else Color.Transparent)
                        .clickable { onToggleTool(toolId) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = spec.icon,
                            contentDescription = null,
                            tint = if (spec.danger) DeckColors.SignalRed else DeckColors.InkPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = toolId.title,
                                color = DeckColors.InkPrimary,
                                fontFamily = DeckFonts.Interface,
                                fontWeight = if (isPinned) FontWeight.SemiBold else FontWeight.Medium,
                                fontSize = 13.5.sp,
                                maxLines = 1
                            )
                            Text(
                                text = if (isPinned) "Pinned · slot $slotNumber" else "Hidden in More",
                                color = if (isPinned) DeckColors.InkSecondary else DeckColors.InkMuted,
                                fontFamily = DeckFonts.Interface,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    val badgeShape = RoundedCornerShape(8.dp)
                    Row(
                        modifier = Modifier
                            .clip(badgeShape)
                            .background(if (isPinned) DeckColors.SurfaceInverted else DeckColors.Surface)
                            .border(
                                1.dp,
                                if (isPinned) DeckColors.SurfaceInverted else DeckColors.Hairline,
                                badgeShape
                            )
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isPinned) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = DeckColors.Canvas,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                        Text(
                            text = if (isPinned) "Home" else "More",
                            color = if (isPinned) DeckColors.Canvas else DeckColors.InkMuted,
                            fontFamily = DeckFonts.Interface,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp
                        )
                    }
                }

                if (idx < DeckToolId.entries.lastIndex) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                            .height(1.dp)
                            .background(DeckColors.Hairline)
                    )
                }
            }
        }
    }
}

@Composable
private fun MoreSheetActionTile(
    spec: ResolvedToolSpec,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(13.dp)
    val invertedLight = spec.active && spec.activeColor == DeckColors.SurfaceInverted
    val bgColor = if (spec.active) spec.activeColor else DeckColors.Surface
    val borderColor = if (spec.active) spec.activeColor else DeckColors.Hairline
    val primaryInk = if (invertedLight) DeckColors.Canvas else DeckColors.InkPrimary
    val subInk = if (invertedLight) DeckColors.Canvas.copy(alpha = 0.62f) else DeckColors.InkMuted
    val iconTint = when {
        invertedLight -> DeckColors.Canvas
        spec.active -> DeckColors.InkPrimary
        spec.danger -> DeckColors.SignalRed
        else -> DeckColors.InkPrimary
    }

    Row(
        modifier = modifier
            .height(58.dp)
            .clip(shape)
            .background(bgColor)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = spec.icon,
            contentDescription = spec.label,
            tint = iconTint,
            modifier = Modifier.size(18.dp)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = spec.label,
                color = primaryInk,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = spec.sublabel,
                color = subInk,
                style = TextStyle(fontFamily = DeckFonts.Mono, fontSize = 9.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
