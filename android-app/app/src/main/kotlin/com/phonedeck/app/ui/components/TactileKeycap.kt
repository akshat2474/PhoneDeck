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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
 * Machined matte obsidian keycap:
 * Quiet monochrome icon, single surgical ember LED when active, recessed shortcut keycap badge,
 * and calm cubic-bezier depression with zero rainbow glows or bouncy overshoot.
 */
@Composable
fun TactileKeycap(
    action: DeckAction,
    feedback: ActionFeedback,
    onPressDown: () -> Unit,
    onReleaseInvoke: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pressScale = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val latestOnPressDown by rememberUpdatedState(onPressDown)
    val latestOnReleaseInvoke by rememberUpdatedState(onReleaseInvoke)
    val shape = RoundedCornerShape(12.dp)

    val ledColor = when {
        feedback.state == ActionVisualState.ERROR -> DeckColors.SemanticNegative
        feedback.state == ActionVisualState.SUCCESS -> DeckColors.SemanticPositive
        feedback.state == ActionVisualState.PENDING -> DeckColors.Ember
        feedback.toggleActive -> DeckColors.Ember
        else -> Color(0xFF262528)
    }

    val surfaceColor = if (feedback.toggleActive) DeckColors.SurfaceRaised else DeckColors.Surface
    val borderColor = when {
        feedback.state == ActionVisualState.ERROR -> DeckColors.SemanticNegative.copy(alpha = 0.65f)
        feedback.state == ActionVisualState.SUCCESS -> DeckColors.SemanticPositive.copy(alpha = 0.55f)
        feedback.toggleActive -> DeckColors.Ember.copy(alpha = 0.55f)
        else -> DeckColors.Hairline
    }
    val iconTint = if (feedback.toggleActive) DeckColors.InkPrimary else DeckColors.InkSecondary

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = pressScale.value
                scaleY = pressScale.value
            }
            .clip(shape)
            .background(surfaceColor)
            .drawBehind {
                // Crisp 1px top machined edge catchlight + recessed bottom lip (zero radial glow)
                drawLine(
                    color = DeckColors.MachinedEdge,
                    start = Offset(12.dp.toPx(), 1.dp.toPx()),
                    end = Offset(size.width - 12.dp.toPx(), 1.dp.toPx()),
                    strokeWidth = 1.dp.toPx()
                )
                drawRect(
                    color = Color.Black.copy(alpha = 0.30f),
                    topLeft = Offset(0f, size.height - 2.dp.toPx()),
                    size = Size(size.width, 2.dp.toPx())
                )
            }
            .border(1.dp, borderColor, shape)
            .pointerInput(action.id) {
                while (true) {
                    awaitPointerEventScope {
                        awaitFirstDown(requireUnconsumed = false)
                        latestOnPressDown()
                        scope.launch {
                            pressScale.animateTo(
                                targetValue = 0.97f,
                                animationSpec = tween(DeckMotion.FastMs, easing = DeckMotion.EaseOut)
                            )
                        }
                        val up = waitForUpOrCancellation()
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
            .padding(12.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = resolveActionIcon(action.icon),
                    contentDescription = action.label,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp)
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(ledColor)
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = action.label,
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!action.subtitle.isNullOrBlank()) {
                    ShortcutKeycapChip(text = action.subtitle)
                }
            }
        }
    }
}

/**
 * Signature detail: recessed miniature hardware keycap for keyboard shortcuts & tool hints.
 */
@Composable
fun ShortcutKeycapChip(text: String, modifier: Modifier = Modifier) {
    val chipShape = RoundedCornerShape(4.dp)
    Box(
        modifier = modifier
            .clip(chipShape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, chipShape)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = DeckColors.InkMuted,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Normal,
                fontSize = 11.sp,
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
