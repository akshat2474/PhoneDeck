package com.phonedeck.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.DesktopMac
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.phonedeck.app.data.protocol.AudioOutputDevice
import com.phonedeck.app.data.protocol.MediaSourceItem
import com.phonedeck.app.data.protocol.SystemControlStatePayload
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts
import kotlin.math.roundToInt

/**
 * Tactile Elgato Stream Deck+ × Nothing Bento Console:
 * 1. Live Now Playing Media Card with real title/artist/playing state + multi-source Switcher
 * 2. Full-width tactile Volume (+ Mute) & Brightness (+ Mic) scrub-fill faders
 * 3. Airy 2-column horizontal Mac Tools keycap grid (zero cramping)
 * 4. Visual geometric Window Snap & Spaces hardware strip
 * 5. Live Dual Clipboard Bridge showing actual contents of BOTH Mac and Android
 */
@Composable
fun MacControlDeckView(
    controlState: SystemControlStatePayload,
    activeTransferCount: Int = 0,
    onSystemControl: (op: String, value: Double?, arg: String?) -> Unit,
    onOpenSpotlight: () -> Unit,
    onOpenTerminal: () -> Unit,
    onStartVoiceType: () -> Unit,
    onGlobalAction: (actionId: String) -> Unit,
    onOpenScreen: () -> Unit = {},
    onOpenFiles: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showMediaSwitcher by remember { mutableStateOf(false) }
    var showAudioSwitcher by remember { mutableStateOf(false) }
    var showClipboardSheet by remember { mutableStateOf(false) }
    var showMoreTools by remember { mutableStateOf(false) }
    val (pinnedTools, savePinnedTools) = rememberPinnedHomeTools()
    val clipboardBridge = rememberAndroidClipboardBridge()

    val invokeTool: (DeckToolId) -> Unit = { toolId ->
        when (toolId) {
            DeckToolId.AUDIO_OUT -> {
                if (controlState.audioOutputs.size <= 1) {
                    onSystemControl("cycle_audio_output", null, null)
                } else {
                    showAudioSwitcher = true
                }
            }
            DeckToolId.MIC_MUTE -> onSystemControl("toggle_mic_mute", null, null)
            DeckToolId.KEEP_AWAKE -> onSystemControl("toggle_keep_awake", null, null)
            DeckToolId.FILES -> onOpenFiles()
            DeckToolId.DESKTOP -> onSystemControl("show_desktop", null, null)
            DeckToolId.SCREENSHOT -> onGlobalAction("sys.screenshot")
            DeckToolId.LOCK_MAC -> onGlobalAction("sys.lock")
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val fitsWithoutScroll = maxHeight >= 520.dp
        Column(
            modifier = if (fitsWithoutScroll) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            },
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Flagship full-width Remote Screen launch bar right below Mac identity
            RemoteScreenLaunchCard(onOpenScreen = onOpenScreen)

            // 2. Live Now Playing Media Hero Card + Source Switcher
            LiveMediaHeroCard(
                controlState = controlState,
                onPlayPause = { onSystemControl("media_play_pause", null, null) },
                onPrev = { onSystemControl("media_prev", null, null) },
                onNext = { onSystemControl("media_next", null, null) },
                onOpenSwitcher = {
                    onSystemControl("refresh_media", null, null)
                    showMediaSwitcher = true
                }
            )

            // 3. Adaptive Asymmetric Bento: fills exact remaining height cleanly (zero dead space)
            BentoControlsBlock(
                controlState = controlState,
                pinnedTools = pinnedTools,
                onInvokeTool = invokeTool,
                onSystemControl = onSystemControl,
                onOpenMoreTools = { showMoreTools = true },
                modifier = if (fitsWithoutScroll) {
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .height(206.dp)
                }
            )

            // 4. Compact Dual Clipboard Card seated cleanly 12dp above the bottom Profile Rail
            BentoDualClipboardCard(
                macClipboard = controlState.clipboardText,
                androidClipboard = clipboardBridge.text,
                activeTransferCount = activeTransferCount,
                onCopyMacToPhone = {
                    val macText = controlState.clipboardText.trim()
                    if (macText.isNotEmpty()) {
                        clipboardBridge.writeText(macText)
                    }
                },
                onSendPhoneToMac = {
                    val fresh = clipboardBridge.refresh()
                    if (fresh.isNotEmpty()) onSystemControl("set_clipboard", null, fresh)
                    else clipboardBridge.notifyEmpty()
                },
                onPastePhoneToMac = {
                    val fresh = clipboardBridge.refresh()
                    if (fresh.isNotEmpty()) onSystemControl("paste_clipboard", null, fresh)
                    else clipboardBridge.notifyEmpty()
                },
                onOpenFiles = onOpenFiles,
                onExpand = {
                    clipboardBridge.refresh()
                    showClipboardSheet = true
                }
            )
        }
    }

    if (showMediaSwitcher) {
        MediaSourceSwitcherDialog(
            sources = controlState.mediaSources,
            currentTitle = controlState.mediaTitle,
            onRefresh = { onSystemControl("refresh_media", null, null) },
            onSelectSource = { source ->
                showMediaSwitcher = false
                onSystemControl("switch_media_source", null, source.id)
            },
            onDismiss = { showMediaSwitcher = false }
        )
    }

    if (showAudioSwitcher) {
        AudioOutputSwitcherDialog(
            outputs = controlState.audioOutputs,
            onSelectOutput = { device ->
                showAudioSwitcher = false
                onSystemControl("set_audio_output", null, device.id)
            },
            onDismiss = { showAudioSwitcher = false }
        )
    }

    if (showMoreTools) {
        MoreToolsSheetDialog(
            controlState = controlState,
            pinnedTools = pinnedTools,
            onUpdatePinnedTools = savePinnedTools,
            onInvokeTool = invokeTool,
            onSystemControl = onSystemControl,
            onDismiss = { showMoreTools = false }
        )
    }

    if (showClipboardSheet) {
        DualClipboardSheetDialog(
            macClipboard = controlState.clipboardText,
            androidClipboard = clipboardBridge.text,
            onRefreshAndroid = { clipboardBridge.refresh() },
            onCopyMacToPhone = { text -> clipboardBridge.writeText(text) },
            onSendPhoneToMac = {
                val fresh = clipboardBridge.refresh()
                if (fresh.isNotEmpty()) onSystemControl("set_clipboard", null, fresh)
                else clipboardBridge.notifyEmpty()
            },
            onPastePhoneToMac = {
                val fresh = clipboardBridge.refresh()
                if (fresh.isNotEmpty()) onSystemControl("paste_clipboard", null, fresh)
                else clipboardBridge.notifyEmpty()
            },
            onDismiss = { showClipboardSheet = false }
        )
    }
}

@Composable
private fun LiveMediaHeroCard(
    controlState: SystemControlStatePayload,
    onPlayPause: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onOpenSwitcher: () -> Unit
) {
    val hasTrack = controlState.mediaTitle.isNotBlank()
    val isPlaying = controlState.mediaPlaying
    val sourceLabel = controlState.mediaSource.ifBlank { "MAC MEDIA" }.uppercase()
    val statusText = when {
        isPlaying -> "PLAYING · $sourceLabel"
        hasTrack -> "PAUSED · $sourceLabel"
        else -> "IDLE · $sourceLabel"
    }
    val sourceCount = controlState.mediaSources.size
    val artworkBitmap = remember(controlState.mediaArtworkBase64) {
        decodeMediaArtwork(controlState.mediaArtworkBase64)
    }
    val hasArt = artworkBitmap != null
    val isLandscapeThumb = artworkBitmap != null && artworkBitmap.width > artworkBitmap.height * 1.22f
    val shape = RoundedCornerShape(16.dp)

    val primaryInk = if (hasArt) DeckColors.InkPrimary else DeckColors.Canvas
    val secondaryInk = if (hasArt) DeckColors.InkPrimary.copy(alpha = 0.72f) else DeckColors.Canvas.copy(alpha = 0.58f)
    val pillBg = if (hasArt) Color.Black.copy(alpha = 0.48f) else DeckColors.Canvas.copy(alpha = 0.09f)
    val transportBg = if (hasArt) Color.White.copy(alpha = 0.14f) else DeckColors.Canvas.copy(alpha = 0.08f)
    val playBg = if (hasArt) DeckColors.SurfaceInverted else DeckColors.Canvas
    val playTint = if (hasArt) DeckColors.Canvas else DeckColors.SurfaceInverted

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (hasArt) DeckColors.SurfaceRecessed else DeckColors.SurfaceInverted)
            .border(
                width = 1.dp,
                color = if (hasArt) DeckColors.HairlineStrong else Color.Transparent,
                shape = shape
            )
    ) {
        if (artworkBitmap != null) {
            // Subtle atmospheric color bleed from the real thumbnail/album cover behind the dark glass scrim
            Image(
                bitmap = artworkBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.30f,
                modifier = Modifier.matchParentSize()
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0xBB09090D),
                            0.55f to Color(0xD608080C),
                            1.0f to Color(0xEC07070A)
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 15.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Row 1: Crisp thumbnail / album cover + full-width status, title & artist (zero tight truncation)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSwitcher),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (artworkBitmap != null) {
                    val thumbShape = RoundedCornerShape(10.dp)
                    Image(
                        bitmap = artworkBitmap,
                        contentDescription = controlState.mediaTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(
                                width = if (isLandscapeThumb) 92.dp else 58.dp,
                                height = if (isLandscapeThumb) 54.dp else 58.dp
                            )
                            .clip(thumbShape)
                            .border(1.dp, Color.White.copy(alpha = 0.22f), thumbShape)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.5.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isPlaying) DeckColors.SignalRed
                                    else if (hasArt) DeckColors.InkMuted
                                    else DeckColors.Canvas.copy(alpha = 0.35f)
                                )
                        )
                        Text(
                            text = statusText,
                            color = secondaryInk,
                            style = TextStyle(
                                fontFamily = DeckFonts.Mono,
                                fontWeight = FontWeight.Medium,
                                fontSize = 9.5.sp,
                                letterSpacing = 0.4.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = controlState.mediaTitle.ifBlank { "Nothing playing on Mac" },
                        color = primaryInk,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        letterSpacing = (-0.25).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            controlState.mediaArtist.isNotBlank() -> controlState.mediaArtist
                            hasTrack -> controlState.mediaSource.ifBlank { "Tap Switch to change source" }
                            else -> "Tap Switch to pick a browser tab or app"
                        },
                        color = secondaryInk,
                        fontFamily = DeckFonts.Interface,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Row 2: Switch Source pill on left + tactile Prev / Play-Pause / Next transport on right
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(pillBg)
                        .then(
                            if (hasArt) Modifier.border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(20.dp))
                            else Modifier
                        )
                        .clickable(onClick = onOpenSwitcher)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapHoriz,
                        contentDescription = "Switch media source",
                        tint = primaryInk,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (sourceCount > 0) "Switch ($sourceCount)" else "Switch",
                        color = primaryInk,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.5.sp
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(transportBg)
                            .clickable(onClick = onPrev),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = "Previous track",
                            tint = primaryInk,
                            modifier = Modifier.size(17.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(playBg)
                            .clickable(onClick = onPlayPause),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = playTint,
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(transportBg)
                            .clickable(onClick = onNext),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "Next track",
                            tint = primaryInk,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun decodeMediaArtwork(base64: String?): ImageBitmap? {
    if (base64.isNullOrBlank()) return null
    return runCatching {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()
}

@Composable
private fun MediaSourceSwitcherDialog(
    sources: List<MediaSourceItem>,
    currentTitle: String,
    onRefresh: () -> Unit,
    onSelectSource: (MediaSourceItem) -> Unit,
    onDismiss: () -> Unit
) {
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MediaSwitcherHeader(
                sourceCount = sources.size,
                onRefresh = onRefresh,
                onDismiss = onDismiss
            )

            if (sources.isEmpty()) {
                MediaSwitcherEmptyState(currentTitle = currentTitle)
            } else {
                val listShape = RoundedCornerShape(14.dp)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .clip(listShape)
                        .background(DeckColors.SurfaceRecessed)
                        .border(1.dp, DeckColors.Hairline, listShape)
                ) {
                    itemsIndexed(sources, key = { _, item -> item.id }) { index, source ->
                        MediaSourceRow(
                            source = source,
                            onClick = { onSelectSource(source) }
                        )
                        if (index < sources.lastIndex) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 108.dp, end = 12.dp)
                                    .height(1.dp)
                                    .background(DeckColors.Hairline)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaSwitcherHeader(
    sourceCount: Int,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Media sources",
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp
            )
            Text(
                text = if (sourceCount == 1) "1 open on Mac" else "$sourceCount open on Mac",
                color = DeckColors.InkMuted,
                style = TextStyle(
                    fontFamily = DeckFonts.Interface,
                    fontSize = 12.sp,
                    fontFeatureSettings = "tnum"
                )
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MediaSheetIconButton(
                icon = Icons.Rounded.Refresh,
                contentDescription = "Refresh media sources",
                onClick = onRefresh
            )
            MediaSheetIconButton(
                icon = Icons.Rounded.Close,
                contentDescription = "Close media sources",
                onClick = onDismiss
            )
        }
    }
}

@Composable
private fun MediaSheetIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.Hairline, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = DeckColors.InkSecondary,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun MediaSwitcherEmptyState(currentTitle: String) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(16.dp)
    ) {
        Text(
            text = if (currentTitle.isNotBlank()) {
                "Currently playing $currentTitle. Open Spotify, Music, or YouTube in Brave or Chrome to switch sources here."
            } else {
                "No media players or YouTube tabs open on Mac"
            },
            color = DeckColors.InkSecondary,
            fontFamily = DeckFonts.Interface,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
    }
}

@Composable
private fun MediaSourceRow(
    source: MediaSourceItem,
    onClick: () -> Unit
) {
    val rowBg = if (source.isActive) DeckColors.SurfaceRaised else Color.Transparent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MediaSourceThumbnail(
            artworkBase64 = source.artworkBase64,
            title = source.title,
            isActive = source.isActive
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = source.title,
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = if (source.isActive) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 13.5.sp,
                lineHeight = 17.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = source.app,
                    color = DeckColors.InkMuted,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (source.isActive) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(DeckColors.SignalRed)
                    )
                    Text(
                        text = "Active",
                        color = DeckColors.InkPrimary,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaSourceThumbnail(
    artworkBase64: String?,
    title: String,
    isActive: Boolean
) {
    val bitmap = remember(artworkBase64) { decodeMediaArtwork(artworkBase64) }
    val thumbShape = RoundedCornerShape(8.dp)
    val isLandscape = bitmap != null && bitmap.width > bitmap.height * 1.22f

    Box(
        modifier = Modifier
            .size(width = 84.dp, height = 48.dp)
            .clip(thumbShape)
            .background(DeckColors.Surface)
            .border(
                width = 1.dp,
                color = if (isActive) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.10f),
                shape = thumbShape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            if (!isLandscape) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = 0.28f,
                    modifier = Modifier.matchParentSize()
                )
            }
            Image(
                bitmap = bitmap,
                contentDescription = title,
                contentScale = if (isLandscape) ContentScale.Crop else ContentScale.Fit,
                modifier = Modifier.matchParentSize()
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = DeckColors.InkMuted,
                modifier = Modifier.size(18.dp)
            )
        }

        if (isActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(DeckColors.SignalRed)
                )
            }
        }
    }
}

@Composable
private fun FadersStack(
    controlState: SystemControlStatePayload,
    onSystemControl: (String, Double?, String?) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TactileScrubFaderRow(
            label = "VOL",
            value = controlState.volume.toFloat(),
            fillColor = if (controlState.muted) Color(0xFF2B2B33) else DeckColors.SignalRed,
            icon = if (controlState.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
            toggleActive = controlState.muted,
            toggleActiveColor = DeckColors.SignalRed,
            toggleIcon = if (controlState.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
            toggleDescription = if (controlState.muted) "Unmute speakers" else "Mute speakers",
            onValueChange = { v -> onSystemControl("set_volume", v.toDouble(), null) },
            onToggle = { onSystemControl("toggle_mute", null, null) }
        )
        TactileScrubFaderRow(
            label = "BRI",
            value = controlState.brightness.toFloat(),
            fillColor = DeckColors.InkPrimary,
            icon = Icons.Rounded.BrightnessHigh,
            toggleActive = controlState.nightShiftEnabled,
            toggleActiveColor = DeckColors.SurfaceInverted,
            toggleIcon = Icons.Rounded.Bedtime,
            toggleDescription = if (controlState.nightShiftEnabled) "Disable Night Shift" else "Enable Night Shift",
            onValueChange = { b -> onSystemControl("set_brightness", b.toDouble().coerceAtLeast(0.05), null) },
            onToggle = { onSystemControl("toggle_night_shift", null, null) }
        )
    }
}

@Composable
private fun TactileScrubFaderRow(
    label: String,
    value: Float,
    fillColor: Color,
    icon: ImageVector,
    toggleActive: Boolean,
    toggleActiveColor: Color,
    toggleIcon: ImageVector,
    toggleDescription: String,
    onValueChange: (Float) -> Unit,
    onToggle: () -> Unit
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

    val shape = RoundedCornerShape(13.dp)
    val isLightFill = fillColor == DeckColors.InkPrimary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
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
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(localFraction.coerceIn(0f, 1f))
                    .background(if (isLightFill) Color(0xFF34343D) else fillColor)
            )
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = DeckColors.InkPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = label,
                        color = DeckColors.InkPrimary.copy(alpha = 0.80f),
                        style = TextStyle(
                            fontFamily = DeckFonts.Mono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 10.5.sp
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

        val toggleTint = if (toggleActive && toggleActiveColor == DeckColors.SurfaceInverted) {
            DeckColors.Canvas
        } else {
            DeckColors.InkPrimary
        }
        Box(
            modifier = Modifier
                .width(52.dp)
                .fillMaxHeight()
                .clip(shape)
                .background(if (toggleActive) toggleActiveColor else DeckColors.SurfaceRecessed)
                .border(
                    1.dp,
                    if (toggleActive) toggleActiveColor else DeckColors.HairlineStrong,
                    shape
                )
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = toggleIcon,
                contentDescription = toggleDescription,
                tint = toggleTint,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * Real daily Mac Stream Deck+ keycaps:
 * Audio Output Switcher, Global Mic Mute, Keep Awake (Caffeine), Show Desktop, Screenshot, Lock Mac.
 */
@Composable
private fun ToolsKeycapMatrix(
    controlState: SystemControlStatePayload,
    onOpenAudioSwitcher: () -> Unit,
    onSystemControl: (String, Double?, String?) -> Unit,
    onGlobalAction: (String) -> Unit
) {
    val activeAudioLabel = controlState.audioOutputName
        .replace("MacBook Pro ", "")
        .ifBlank { "SWITCH" }
        .uppercase()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DeckToolKeycap(
                icon = Icons.Rounded.Headphones,
                label = "Audio Out",
                sublabel = activeAudioLabel,
                activeState = false,
                activeColor = DeckColors.SurfaceInverted,
                danger = false,
                onClick = onOpenAudioSwitcher,
                modifier = Modifier.weight(1f)
            )
            DeckToolKeycap(
                icon = if (controlState.micMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                label = if (controlState.micMuted) "Mic Muted" else "Mic Live",
                sublabel = if (controlState.micMuted) "TAP UNMUTE" else "CALL MUTE",
                activeState = controlState.micMuted,
                activeColor = DeckColors.SignalRed,
                danger = false,
                onClick = { onSystemControl("toggle_mic_mute", null, null) },
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DeckToolKeycap(
                icon = Icons.Rounded.Coffee,
                label = "Keep Awake",
                sublabel = if (controlState.keepAwakeEnabled) "CAFFEINE ON" else "SLEEP OK",
                activeState = controlState.keepAwakeEnabled,
                activeColor = DeckColors.SurfaceInverted,
                danger = false,
                onClick = { onSystemControl("toggle_keep_awake", null, null) },
                modifier = Modifier.weight(1f)
            )
            DeckToolKeycap(
                icon = Icons.Rounded.DesktopMac,
                label = "Desktop",
                sublabel = "SHOW / HIDE",
                activeState = false,
                activeColor = DeckColors.SurfaceInverted,
                danger = false,
                onClick = { onSystemControl("show_desktop", null, null) },
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DeckToolKeycap(
                icon = Icons.Rounded.CameraAlt,
                label = "Screenshot",
                sublabel = "CLIP+DESK",
                activeState = false,
                activeColor = DeckColors.SurfaceInverted,
                danger = false,
                onClick = { onGlobalAction("sys.screenshot") },
                modifier = Modifier.weight(1f)
            )
            DeckToolKeycap(
                icon = Icons.Rounded.Lock,
                label = "Lock Mac",
                sublabel = "SLEEP",
                activeState = false,
                activeColor = DeckColors.SignalRed,
                danger = true,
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
    activeState: Boolean,
    activeColor: Color,
    danger: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    val invertedLight = activeState && activeColor == DeckColors.SurfaceInverted
    val bgColor = if (activeState) activeColor else DeckColors.Surface
    val borderColor = if (activeState) activeColor else DeckColors.Hairline
    val primaryInk = if (invertedLight) DeckColors.Canvas else DeckColors.InkPrimary
    val subInk = when {
        invertedLight -> DeckColors.Canvas.copy(alpha = 0.62f)
        activeState -> DeckColors.InkPrimary.copy(alpha = 0.82f)
        else -> DeckColors.InkMuted
    }
    val iconTint = when {
        invertedLight -> DeckColors.Canvas
        activeState -> DeckColors.InkPrimary
        danger -> DeckColors.SignalRed
        else -> DeckColors.InkPrimary
    }

    Row(
        modifier = modifier
            .height(54.dp)
            .clip(shape)
            .background(bgColor)
            .border(width = 1.dp, color = borderColor, shape = shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = iconTint,
            modifier = Modifier.size(19.dp)
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                color = primaryInk,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp,
                letterSpacing = (-0.2).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = sublabel,
                color = subInk,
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

@Composable
private fun AudioOutputSwitcherDialog(
    outputs: List<AudioOutputDevice>,
    onSelectOutput: (AudioOutputDevice) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val shape = RoundedCornerShape(18.dp)
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .fillMaxWidth(0.90f)
                .clip(shape)
                .background(DeckColors.SurfaceRecessed)
                .border(1.dp, DeckColors.HairlineStrong, shape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Audio Output",
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp
                )
                Text(
                    text = "Switch Mac speakers & headphones",
                    color = DeckColors.InkMuted,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 11.5.sp
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                outputs.forEach { dev ->
                    val itemShape = RoundedCornerShape(12.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(itemShape)
                            .background(if (dev.isDefault) DeckColors.SurfaceRaised else DeckColors.Surface)
                            .border(
                                1.dp,
                                if (dev.isDefault) DeckColors.SignalRed else DeckColors.Hairline,
                                itemShape
                            )
                            .clickable { onSelectOutput(dev) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Headphones,
                                contentDescription = null,
                                tint = if (dev.isDefault) DeckColors.SignalRed else DeckColors.InkPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = dev.name,
                                color = DeckColors.InkPrimary,
                                fontFamily = DeckFonts.Interface,
                                fontWeight = if (dev.isDefault) FontWeight.SemiBold else FontWeight.Medium,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (dev.isDefault) {
                            Text(
                                text = "ACTIVE",
                                color = DeckColors.SignalRed,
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

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(DeckColors.Surface)
                    .border(1.dp, DeckColors.HairlineStrong, RoundedCornerShape(10.dp))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Close",
                    color = DeckColors.InkSecondary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp
                )
            }
        }
    }
}

private enum class SnapGlyphKind { LEFT, RIGHT, CENTER, MAX }

@Composable
internal fun WindowSnapHardwareStrip(
    onSystemControl: (String, Double?, String?) -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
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

private data class AndroidClipboardBridgeState(
    val text: String,
    val refresh: () -> String,
    val writeText: (String) -> Unit,
    val notifyEmpty: () -> Unit
)

@Composable
private fun rememberAndroidClipboardBridge(): AndroidClipboardBridgeState {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val clipboardManager = remember(context) {
        context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    }

    fun readPhoneClipboard(): String {
        return runCatching {
            clipboardManager?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        }.getOrDefault("")
    }

    var androidClipboard by remember { mutableStateOf(readPhoneClipboard()) }
    val windowInfo = LocalWindowInfo.current

    LaunchedEffect(windowInfo.isWindowFocused) {
        if (windowInfo.isWindowFocused) {
            androidClipboard = readPhoneClipboard()
        }
    }

    DisposableEffect(clipboardManager, lifecycleOwner) {
        val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
            androidClipboard = readPhoneClipboard()
        }
        val lifeObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                androidClipboard = readPhoneClipboard()
            }
        }
        clipboardManager?.addPrimaryClipChangedListener(clipListener)
        lifecycleOwner.lifecycle.addObserver(lifeObserver)
        androidClipboard = readPhoneClipboard()
        onDispose {
            clipboardManager?.removePrimaryClipChangedListener(clipListener)
            lifecycleOwner.lifecycle.removeObserver(lifeObserver)
        }
    }

    return AndroidClipboardBridgeState(
        text = androidClipboard,
        refresh = { readPhoneClipboard().also { androidClipboard = it } },
        writeText = { text ->
            clipboardManager?.setPrimaryClip(ClipData.newPlainText("Mac Clipboard", text))
            androidClipboard = text
            Toast.makeText(context, "Copied Mac → Android", Toast.LENGTH_SHORT).show()
        },
        notifyEmpty = {
            Toast.makeText(context, "Android clipboard is empty", Toast.LENGTH_SHORT).show()
        }
    )
}

/**
 * Permanently pinned bottom Dual Clipboard dock so both Mac and Android clipboards
 * are always visible and 1-tap usable without scrolling; tapping opens the full sheet.
 */
@Composable
private fun PinnedClipboardDock(
    macClipboard: String,
    androidClipboard: String,
    onCopyMacToPhone: () -> Unit,
    onSendPhoneToMac: () -> Unit,
    onExpand: () -> Unit
) {
    val macText = macClipboard.trim()
    val phoneText = androidClipboard.trim()
    val shape = RoundedCornerShape(14.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.HairlineStrong, shape)
            .clickable(onClick = onExpand)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ClipboardPreviewLine(
                tag = "MAC",
                text = macText.ifEmpty { "Empty" },
                isEmpty = macText.isEmpty(),
                dotColor = if (macText.isNotEmpty()) DeckColors.InkPrimary else DeckColors.InkMuted
            )
            ClipboardPreviewLine(
                tag = "PHONE",
                text = phoneText.ifEmpty { "Empty" },
                isEmpty = phoneText.isEmpty(),
                dotColor = if (phoneText.isNotEmpty()) DeckColors.SemanticPositive else DeckColors.InkMuted
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PinnedClipboardIconButton(
                icon = Icons.Rounded.ContentCopy,
                contentDescription = "Copy Mac clipboard to Android",
                enabled = macText.isNotEmpty(),
                onClick = onCopyMacToPhone
            )
            PinnedClipboardIconButton(
                icon = Icons.AutoMirrored.Rounded.Send,
                contentDescription = "Send Android clipboard to Mac",
                enabled = phoneText.isNotEmpty(),
                onClick = onSendPhoneToMac
            )
        }
    }
}

@Composable
private fun ClipboardPreviewLine(
    tag: String,
    text: String,
    isEmpty: Boolean,
    dotColor: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = tag,
            color = DeckColors.InkMuted,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 9.sp,
                letterSpacing = 0.4.sp
            ),
            modifier = Modifier.width(34.dp)
        )
        Text(
            text = text,
            color = if (isEmpty) DeckColors.InkMuted else DeckColors.InkPrimary,
            fontFamily = DeckFonts.Mono,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun PinnedClipboardIconButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.HairlineStrong, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) DeckColors.InkPrimary else DeckColors.InkMuted,
            modifier = Modifier.size(16.dp)
        )
    }
}

/**
 * Full OLED two-way Mac & Android clipboard bridge sheet opened from the pinned bottom dock.
 */
@Composable
private fun DualClipboardSheetDialog(
    macClipboard: String,
    androidClipboard: String,
    onRefreshAndroid: () -> Unit,
    onCopyMacToPhone: (String) -> Unit,
    onSendPhoneToMac: () -> Unit,
    onPastePhoneToMac: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val macText = macClipboard.trim()
    val phoneText = androidClipboard.trim()
    val macIsUrl = macText.startsWith("http://", ignoreCase = true) || macText.startsWith("https://", ignoreCase = true)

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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Clipboard",
                        color = DeckColors.InkPrimary,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp
                    )
                    Text(
                        text = "Two-way Mac & Android bridge",
                        color = DeckColors.InkMuted,
                        fontFamily = DeckFonts.Interface,
                        fontSize = 12.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaSheetIconButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "Refresh Android clipboard",
                        onClick = onRefreshAndroid
                    )
                    MediaSheetIconButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = "Close clipboard",
                        onClick = onDismiss
                    )
                }
            }

            val panelShape = RoundedCornerShape(14.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(panelShape)
                    .background(DeckColors.SurfaceRecessed)
                    .border(1.dp, DeckColors.Hairline, panelShape)
            ) {
                ClipboardSheetSlot(
                    label = "Mac clipboard",
                    dotColor = if (macText.isNotEmpty()) DeckColors.InkPrimary else DeckColors.InkMuted,
                    content = macText.ifEmpty { "Empty" },
                    isEmpty = macText.isEmpty()
                ) {
                    if (macIsUrl) {
                        ClipboardActionChip(
                            icon = Icons.Rounded.OpenInBrowser,
                            label = "Open link",
                            accent = true
                        ) {
                            runCatching {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(macText))
                                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            }
                        }
                    }
                    ClipboardActionChip(
                        icon = Icons.Rounded.ContentCopy,
                        label = "Copy to phone",
                        accent = false
                    ) {
                        if (macText.isNotEmpty()) onCopyMacToPhone(macText)
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(DeckColors.Hairline)
                )

                ClipboardSheetSlot(
                    label = "Android clipboard",
                    dotColor = if (phoneText.isNotEmpty()) DeckColors.SemanticPositive else DeckColors.InkMuted,
                    content = phoneText.ifEmpty { "Empty" },
                    isEmpty = phoneText.isEmpty()
                ) {
                    ClipboardActionChip(
                        icon = Icons.AutoMirrored.Rounded.Send,
                        label = "Send to Mac",
                        accent = false,
                        onClick = onSendPhoneToMac
                    )
                    ClipboardActionChip(
                        icon = Icons.Rounded.ContentPasteGo,
                        label = "Paste on Mac",
                        accent = true,
                        onClick = onPastePhoneToMac
                    )
                }
            }
        }
    }
}

@Composable
private fun ClipboardSheetSlot(
    label: String,
    dotColor: Color,
    content: String,
    isEmpty: Boolean,
    actions: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                color = DeckColors.InkSecondary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp
            )
        }

        Text(
            text = content,
            color = if (isEmpty) DeckColors.InkMuted else DeckColors.InkPrimary,
            fontFamily = DeckFonts.Mono,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            actions()
        }
    }
}

@Composable
private fun ClipboardActionChip(
    icon: ImageVector,
    label: String,
    accent: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(9.dp)
    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(shape)
            .background(if (accent) DeckColors.SurfaceInverted else DeckColors.Surface)
            .border(1.dp, if (accent) DeckColors.SurfaceInverted else DeckColors.HairlineStrong, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (accent) DeckColors.Canvas else DeckColors.InkPrimary,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            color = if (accent) DeckColors.Canvas else DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.Medium,
            fontSize = 11.5.sp
        )
    }
}
