package com.phonedeck.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Dangerous
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.HeadsetOff
import androidx.compose.material.icons.rounded.KeyboardCommandKey
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PhoneIphone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phonedeck.app.data.protocol.DeckAction
import com.phonedeck.app.data.transport.ActionFeedback
import com.phonedeck.app.data.transport.ActionVisualState
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts
import com.phonedeck.app.ui.theme.DeckMotion
import kotlinx.coroutines.launch

/**
 * Nothing / Mechanical Console Keycap:
 * Recessed pure-black housing with numbered index (01..08), bold centered-left glyph,
 * Nothing Red surgical LED for toggles/danger keys, and instant stark white hardware inversion on press.
 */
@Composable
fun TactileKeycap(
    action: DeckAction,
    feedback: ActionFeedback,
    onPressDown: () -> Unit,
    onReleaseInvoke: () -> Unit,
    keyIndex: Int = 1,
    modifier: Modifier = Modifier
) {
    val pressScale = remember { Animatable(1f) }
    var isPressed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val latestOnPressDown by rememberUpdatedState(onPressDown)
    val latestOnReleaseInvoke by rememberUpdatedState(onReleaseInvoke)

    val isDestructive = remember(action.icon, action.kind) {
        action.kind == "kill_port_picker" ||
            action.icon.lowercase() in setOf("skull", "close", "stop", "mic_off", "volume_off")
    }
    val isFeaturedPrimary = keyIndex == 1 && !isDestructive
    val inverted = isPressed || feedback.toggleActive

    val shape = RoundedCornerShape(16.dp)
    val bgBrush = when {
        inverted -> Brush.verticalGradient(listOf(DeckColors.SurfaceInverted, DeckColors.SurfaceInverted))
        isFeaturedPrimary -> Brush.verticalGradient(listOf(Color(0xFF1F1F26), Color(0xFF131318)))
        feedback.state == ActionVisualState.PENDING -> Brush.verticalGradient(listOf(Color(0xFF1D1D24), Color(0xFF15151B)))
        else -> Brush.verticalGradient(listOf(Color(0xFF16161B), Color(0xFF0D0D11)))
    }
    val borderBrush = when {
        inverted -> Brush.verticalGradient(listOf(DeckColors.SurfaceInverted, DeckColors.SurfaceInverted))
        feedback.state == ActionVisualState.ERROR -> Brush.verticalGradient(listOf(DeckColors.SignalRed, DeckColors.SignalRed))
        feedback.state == ActionVisualState.SUCCESS -> Brush.verticalGradient(
            listOf(DeckColors.SemanticPositive.copy(alpha = 0.85f), DeckColors.SemanticPositive.copy(alpha = 0.4f))
        )
        isFeaturedPrimary -> Brush.verticalGradient(listOf(Color(0x45FFFFFF), Color(0x16FFFFFF)))
        else -> Brush.verticalGradient(listOf(Color(0x26FFFFFF), Color(0x0DFFFFFF)))
    }
    val ledColor = when {
        feedback.state == ActionVisualState.ERROR -> DeckColors.SignalRed
        feedback.state == ActionVisualState.SUCCESS -> DeckColors.SemanticPositive
        feedback.state == ActionVisualState.PENDING -> DeckColors.SignalRed
        feedback.toggleActive -> DeckColors.SignalRed
        isDestructive -> DeckColors.SignalRed
        isFeaturedPrimary -> DeckColors.SignalRed
        else -> Color.Transparent
    }
    val primaryInk = if (inverted) DeckColors.Canvas else DeckColors.InkPrimary
    val mutedInk = if (inverted) DeckColors.Canvas.copy(alpha = 0.58f) else DeckColors.InkMuted
    val iconWellBg = when {
        inverted -> DeckColors.Canvas.copy(alpha = 0.10f)
        isDestructive -> DeckColors.SignalRed.copy(alpha = 0.14f)
        isFeaturedPrimary -> Color.White.copy(alpha = 0.11f)
        else -> Color.White.copy(alpha = 0.06f)
    }
    val iconTint = when {
        inverted -> DeckColors.Canvas
        isDestructive -> DeckColors.SignalRed
        else -> DeckColors.InkPrimary
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = pressScale.value
                scaleY = pressScale.value
                translationY = (1f - pressScale.value) * 52f
            }
            .clip(shape)
            .background(bgBrush)
            .drawBehind {
                if (!inverted) {
                    // Subtle anodized bottom socket lip for real physical keycap depth
                    drawRect(
                        color = Color.Black.copy(alpha = 0.55f),
                        topLeft = Offset(0f, size.height - 3.dp.toPx()),
                        size = Size(size.width, 3.dp.toPx())
                    )
                }
            }
            .border(1.dp, borderBrush, shape)
            .pointerInput(action.id) {
                while (true) {
                    awaitPointerEventScope {
                        awaitFirstDown(requireUnconsumed = false)
                        isPressed = true
                        latestOnPressDown()
                        scope.launch {
                            pressScale.animateTo(
                                targetValue = 0.96f,
                                animationSpec = tween(DeckMotion.FastMs, easing = DeckMotion.EaseOut)
                            )
                        }
                        val up = waitForUpOrCancellation()
                        isPressed = false
                        scope.launch {
                            pressScale.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(DeckMotion.FastMs, easing = DeckMotion.EaseOut)
                            )
                        }
                        if (up != null) {
                            latestOnReleaseInvoke()
                        }
                    }
                }
            }
            .padding(14.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top row: Anchored recessed icon well on left + Shortcut badge / status LED on right
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(iconWellBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = resolveActionIcon(action.icon),
                        contentDescription = action.label,
                        tint = iconTint,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!action.subtitle.isNullOrBlank()) {
                        ShortcutKeycapChip(
                            text = action.subtitle,
                            inverted = inverted
                        )
                    }
                    if (ledColor != Color.Transparent) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(ledColor)
                        )
                    }
                }
            }

            // Bottom row: Clean bold action label + quiet index code
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = action.label,
                    color = primaryInk,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.5.sp,
                    letterSpacing = (-0.2).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = keyIndex.toString().padStart(2, '0'),
                    color = mutedInk,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontWeight = FontWeight.Normal,
                        fontSize = 9.5.sp,
                        fontFeatureSettings = "tnum"
                    )
                )
            }
        }
    }
}

@Composable
fun ShortcutKeycapChip(
    text: String,
    inverted: Boolean = false,
    modifier: Modifier = Modifier
) {
    val chipShape = RoundedCornerShape(4.dp)
    val bg = if (inverted) DeckColors.Canvas.copy(alpha = 0.12f) else DeckColors.SurfaceRecessed
    val border = if (inverted) DeckColors.Canvas.copy(alpha = 0.25f) else DeckColors.Hairline
    val ink = if (inverted) DeckColors.Canvas.copy(alpha = 0.80f) else DeckColors.InkMuted
    Box(
        modifier = modifier
            .clip(chipShape)
            .background(bg)
            .border(1.dp, border, chipShape)
            .padding(horizontal = 5.dp, vertical = 1.5.dp)
    ) {
        Text(
            text = text,
            color = ink,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Normal,
                fontSize = 10.sp,
                fontFeatureSettings = "tnum"
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun resolveActionIcon(name: String): ImageVector = when (name.lowercase()) {
    "play" -> Icons.Rounded.PlayArrow
    "flask" -> Icons.Rounded.Science
    "git_diff" -> Icons.AutoMirrored.Rounded.CompareArrows
    "skull" -> Icons.Rounded.Dangerous
    "smartphone" -> Icons.Rounded.PhoneIphone
    "stop" -> Icons.Rounded.Stop
    "broom" -> Icons.Rounded.CleaningServices
    "hammer" -> Icons.Rounded.Build
    "terminal" -> Icons.Rounded.Terminal
    "command" -> Icons.Rounded.KeyboardCommandKey
    "sparkles" -> Icons.Rounded.AutoAwesome
    "volume_off" -> Icons.AutoMirrored.Rounded.VolumeOff
    "code" -> Icons.Rounded.Code
    "camera" -> Icons.Rounded.CameraAlt
    "link" -> Icons.Rounded.Link
    "undo" -> Icons.AutoMirrored.Rounded.Undo
    "refresh" -> Icons.Rounded.Refresh
    "plus" -> Icons.Rounded.Add
    "close" -> Icons.Rounded.Close
    "mic_off" -> Icons.Rounded.MicOff
    "headphones_off" -> Icons.Rounded.HeadsetOff
    "music" -> Icons.Rounded.MusicNote
    "search" -> Icons.Rounded.Search
    "check" -> Icons.Rounded.Check
    "phone" -> Icons.Rounded.Call
    "grid" -> Icons.Rounded.GridView
    "lock" -> Icons.Rounded.Lock
    else -> Icons.Rounded.PlayArrow
}
