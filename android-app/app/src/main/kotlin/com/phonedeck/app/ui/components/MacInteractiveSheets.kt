package com.phonedeck.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.phonedeck.app.data.protocol.ShellOutputPayload
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts
import kotlinx.coroutines.delay

/**
 * Interactive Mac Spotlight command sheet: type on your phone keyboard and launch or search
 * Spotlight directly on your Mac without leaving Deck mode.
 */
@Composable
fun SpotlightCommandDialog(
    onRunSpotlight: (query: String, pressEnter: Boolean) -> Unit,
    onOpenInScreen: (query: String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val quickSuggestions = remember { listOf("Activity Monitor", "System Settings", "Finder", "Calculator", "Notes") }

    LaunchedEffect(Unit) {
        delay(80)
        runCatching { focusRequester.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(shape)
                .background(DeckColors.SurfaceRecessed)
                .dotMatrixBackdrop(spacing = 12.dp, dotRadius = 0.75.dp)
                .border(1.dp, DeckColors.HairlineStrong, shape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(DeckColors.SignalRed))
                    Text(
                        text = "SPOTLIGHT → MAC",
                        color = DeckColors.InkPrimary,
                        style = TextStyle(fontFamily = DeckFonts.Mono, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 0.8.sp)
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = DeckColors.InkSecondary, modifier = Modifier.size(16.dp))
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(DeckColors.Canvas)
                    .border(1.dp, DeckColors.HairlineStrong, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = DeckColors.InkMuted, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = "App, file, calculation, or search...",
                            color = DeckColors.InkMuted,
                            fontFamily = DeckFonts.Interface,
                            fontSize = 13.sp
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = DeckColors.InkPrimary,
                            fontFamily = DeckFonts.Interface,
                            fontSize = 14.sp
                        ),
                        cursorBrush = SolidColor(DeckColors.SignalRed),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(
                            onGo = {
                                if (query.isNotBlank()) {
                                    onRunSpotlight(query.trim(), true)
                                    onDismiss()
                                }
                            },
                            onSearch = {
                                if (query.isNotBlank()) {
                                    onRunSpotlight(query.trim(), true)
                                    onDismiss()
                                }
                            },
                            onDone = {
                                if (query.isNotBlank()) {
                                    onRunSpotlight(query.trim(), true)
                                    onDismiss()
                                }
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                quickSuggestions.forEach { preset ->
                    Text(
                        text = preset,
                        color = DeckColors.InkSecondary,
                        fontFamily = DeckFonts.Mono,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(DeckColors.Surface)
                            .border(1.dp, DeckColors.Hairline, RoundedCornerShape(6.dp))
                            .clickable {
                                onRunSpotlight(preset, true)
                                onDismiss()
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SheetActionButton(
                    label = "Open on Mac",
                    inverted = true,
                    onClick = {
                        onRunSpotlight(query.trim(), true)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1.3f)
                )
                SheetActionButton(
                    label = "Type Only",
                    inverted = false,
                    onClick = {
                        onRunSpotlight(query.trim(), false)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
                SheetActionButton(
                    label = "Screen",
                    inverted = false,
                    onClick = {
                        onOpenInScreen(query.trim())
                        onDismiss()
                    },
                    modifier = Modifier.weight(0.9f)
                )
            }
        }
    }
}

/**
 * Interactive Mac Terminal sheet: run real zsh commands on Mac from your phone and read live
 * monospace stdout/stderr output right inside the modal (or hand off to Mac Terminal.app).
 */
@Composable
fun MacTerminalDialog(
    history: List<ShellOutputPayload>,
    running: Boolean,
    onRunCommand: (command: String, openInTerminal: Boolean) -> Unit,
    onClearHistory: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var command by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val presets = remember { listOf("git status", "uptime", "pwd", "ls -la", "df -h /", "ifconfig en0 | grep inet") }

    LaunchedEffect(history.size) {
        if (history.isNotEmpty()) {
            listState.animateScrollToItem(history.lastIndex)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(min = 380.dp, max = 560.dp)
                .clip(shape)
                .background(DeckColors.SurfaceRecessed)
                .dotMatrixBackdrop(spacing = 12.dp, dotRadius = 0.7.dp)
                .border(1.dp, DeckColors.HairlineStrong, shape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (running) DeckColors.SignalRed else DeckColors.SemanticPositive)
                    )
                    Text(
                        text = if (running) "MAC TERMINAL · RUNNING" else "MAC TERMINAL · ZSH",
                        color = DeckColors.InkPrimary,
                        style = TextStyle(fontFamily = DeckFonts.Mono, fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.7.sp)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClearHistory, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear", tint = DeckColors.InkMuted, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = DeckColors.InkSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Quick preset command bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                presets.forEach { preset ->
                    Text(
                        text = "$ $preset",
                        color = DeckColors.InkSecondary,
                        fontFamily = DeckFonts.Mono,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(DeckColors.Surface)
                            .border(1.dp, DeckColors.Hairline, RoundedCornerShape(6.dp))
                            .clickable { onRunCommand(preset, false) }
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }

            // Monospace output console
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(DeckColors.Canvas)
                    .border(1.dp, DeckColors.Hairline, RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                if (history.isEmpty()) {
                    Text(
                        text = "Tap a preset above or type a zsh command below to run it on your Mac and see output here.",
                        color = DeckColors.InkMuted,
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.sp
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 4.dp)
                    ) {
                        items(items = history, key = { "${it.requestId}:${it.command}" }) { entry ->
                            TerminalOutputBlock(
                                entry = entry,
                                onCopy = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Shell Output", entry.output))
                                    Toast.makeText(context, "Copied output", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    }
                }
            }

            // Command input bar + Run + Open in Mac Terminal.app
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(DeckColors.Canvas)
                        .border(1.dp, DeckColors.HairlineStrong, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$",
                        color = DeckColors.SignalRed,
                        fontFamily = DeckFonts.Mono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (command.isEmpty()) {
                            Text(
                                text = "Run command on Mac",
                                color = DeckColors.InkMuted,
                                fontFamily = DeckFonts.Mono,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = command,
                            onValueChange = { command = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = DeckColors.InkPrimary,
                                fontFamily = DeckFonts.Mono,
                                fontSize = 12.sp
                            ),
                            cursorBrush = SolidColor(DeckColors.SignalRed),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (command.isNotBlank()) {
                                        onRunCommand(command.trim(), false)
                                        command = ""
                                    }
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(DeckColors.SurfaceInverted)
                        .clickable {
                            if (command.isNotBlank()) {
                                onRunCommand(command.trim(), false)
                                command = ""
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Run", tint = DeckColors.Canvas, modifier = Modifier.size(18.dp))
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(DeckColors.Surface)
                        .border(1.dp, DeckColors.Hairline, RoundedCornerShape(8.dp))
                        .clickable {
                            val cmd = command.trim().ifEmpty { "ls -la" }
                            onRunCommand(cmd, true)
                            command = ""
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open in Mac Terminal", tint = DeckColors.InkPrimary, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun TerminalOutputBlock(
    entry: ShellOutputPayload,
    onCopy: () -> Unit
) {
    val ok = entry.exitCode == 0
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$ ${entry.command}",
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (ok) "OK ${entry.durationMs}ms" else "ERR ${entry.exitCode}",
                    color = if (ok) DeckColors.SemanticPositive else DeckColors.SignalRed,
                    style = TextStyle(fontFamily = DeckFonts.Mono, fontSize = 9.sp, fontFeatureSettings = "tnum")
                )
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = "Copy output",
                    tint = DeckColors.InkMuted,
                    modifier = Modifier
                        .size(13.dp)
                        .clickable(onClick = onCopy)
                )
            }
        }
        Text(
            text = entry.output,
            color = DeckColors.InkSecondary,
            fontFamily = DeckFonts.Mono,
            fontSize = 10.sp,
            lineHeight = 14.sp
        )
    }
}

@Composable
private fun SheetActionButton(
    label: String,
    inverted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(shape)
            .background(if (inverted) DeckColors.SurfaceInverted else DeckColors.Surface)
            .border(1.dp, if (inverted) DeckColors.SurfaceInverted else DeckColors.Hairline, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (inverted) DeckColors.Canvas else DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = if (inverted) FontWeight.SemiBold else FontWeight.Medium,
            fontSize = 12.sp,
            maxLines = 1
        )
    }
}
