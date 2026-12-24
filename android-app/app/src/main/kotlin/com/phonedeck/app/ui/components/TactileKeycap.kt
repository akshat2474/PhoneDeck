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
    val shape = RoundedCornerShape(12.dp)

    val isDestructive = remember(action.icon, action.kind) {
        action.kind == "kill_port_picker" ||
            action.icon.lowercase() in setOf("skull", "close", "stop", "mic_off", "volume_off")
    }
    val inverted = isPressed || feedback.toggleActive

    val surfaceColor = when {
        inverted -> DeckColors.SurfaceInverted
        feedback.state == ActionVisualState.PENDING -> DeckColors.SurfaceRaised
        else -> DeckColors.Surface
    }
    val borderColor = when {
        inverted -> DeckColors.SurfaceInverted
        feedback.state == ActionVisualState.ERROR -> DeckColors.SignalRed
        feedback.state == ActionVisualState.SUCCESS -> DeckColors.SemanticPositive.copy(alpha = 0.75f)
        else -> DeckColors.Hairline
    }
    val ledColor = when {
        feedback.state == ActionVisualState.ERROR -> DeckColors.SignalRed
        feedback.state == ActionVisualState.SUCCESS -> DeckColors.SemanticPositive
        feedback.state == ActionVisualState.PENDING -> DeckColors.SignalRed
        feedback.toggleActive -> DeckColors.SignalRed
        isDestructive -> DeckColors.SignalRed.copy(alpha = 0.85f)
        else -> DeckColors.DotMid
    }
    val primaryInk = if (inverted) DeckColors.Canvas else DeckColors.InkPrimary
    val mutedInk = if (inverted) DeckColors.Canvas.copy(alpha = 0.55f) else DeckColors.InkMuted
    val iconTint = when {
        inverted -> DeckColors.Canvas
        isDestructive -> DeckColors.InkPrimary
        else -> DeckColors.InkPrimary
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = pressScale.value
                scaleY = pressScale.value
                translationY = (1f - pressScale.value) * 48f
            }
            .clip(shape)
            .background(surfaceColor)
            .then(
                if (feedback.toggleActive) {
                    Modifier.dotMatrixBackdrop(
                        spacing = 9.dp,
                        dotRadius = 0.7.dp,
                        color = DeckColors.Canvas.copy(alpha = 0.12f)
                    )
                } else {
                    Modifier
                }
            )
            .drawBehind {
                if (!inverted) {
                    // Subtle mechanical bottom depth lip inside socket
                    drawRect(
                        color = Color.Black.copy(alpha = 0.45f),
                        topLeft = Offset(0f, size.height - 2.5.dp.toPx()),
                        size = Size(size.width, 2.5.dp.toPx())
                    )
                }
            }
            .border(1.dp, borderColor, shape)
            .pointerInput(action.id) {
                while (true) {
                    awaitPointerEventScope {
                        awaitFirstDown(requireUnconsumed = false)
                        isPressed = true
                        latestOnPressDown()
                        scope.launch {
                            pressScale.animateTo(
                                targetValue = 0.965f,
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
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top mechanical header: index number (01..08) + status LED dot
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = keyIndex.toString().padStart(2, '0'),
                    color = mutedInk,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontWeight = FontWeight.Normal,
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    )
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(ledColor)
                )
            }

            // Prominent glyph for instant peripheral recognition
            Icon(
                imageVector = resolveActionIcon(action.icon),
                contentDescription = action.label,
                tint = iconTint,
                modifier = Modifier.size(22.dp)
            )

            // Bottom label stacked cleanly above shortcut legend (never truncates labels!)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = action.label,
                    color = primaryInk,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!action.subtitle.isNullOrBlank()) {
                    ShortcutKeycapChip(
                        text = action.subtitle,
                        inverted = inverted
                    )
                }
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
