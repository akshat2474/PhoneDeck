package com.phonedeck.app.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phonedeck.app.data.transport.DeckWorkspaceMode
import com.phonedeck.app.data.transport.DiscoveredMac
import com.phonedeck.app.data.transport.SavedDeviceRegistry
import com.phonedeck.app.data.transport.SavedMacDevice
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts
import java.io.File
import java.util.concurrent.TimeUnit

@Composable
fun ConnectionLauncherView(
    savedDevices: List<SavedMacDevice>,
    discoveredMacs: List<DiscoveredMac>,
    connectingDeviceId: String?,
    connectionStatusDetail: String?,
    authError: String?,
    onConnectSavedDevice: (SavedMacDevice, DeckWorkspaceMode) -> Unit,
    onRemoveSavedDevice: (String) -> Unit,
    onPairNearbyMac: (DiscoveredMac) -> Unit,
    onOpenManualPairing: () -> Unit,
    modifier: Modifier = Modifier
) {
    val nearbyUnsaved = remember(savedDevices, discoveredMacs) {
        SavedDeviceRegistry.nearbyUnsaved(savedDevices, discoveredMacs)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DeckColors.Canvas)
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(14.dp))
        LauncherHeaderBar(discoveredCount = discoveredMacs.size)

        if (!authError.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(16.dp))
            LauncherErrorBanner(text = authError)
        }

        Spacer(modifier = Modifier.height(26.dp))

        when {
            savedDevices.isEmpty() -> {
                EmptyHostsView(
                    nearbyUnsaved = nearbyUnsaved,
                    onPairNearbyMac = onPairNearbyMac,
                    onOpenManualPairing = onOpenManualPairing,
                    modifier = Modifier.weight(1f)
                )
            }

            savedDevices.size == 1 && nearbyUnsaved.isEmpty() -> {
                val host = savedDevices.first()
                SingleHostParsecLayout(
                    device = host,
                    discoveredMacs = discoveredMacs,
                    isConnecting = connectingDeviceId == host.id,
                    statusDetail = if (connectingDeviceId == host.id) connectionStatusDetail else null,
                    onConnect = { mode -> onConnectSavedDevice(host, mode) },
                    onRemove = { onRemoveSavedDevice(host.id) },
                    modifier = Modifier.weight(1f)
                )
            }

            else -> {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(savedDevices, key = { it.id }) { device ->
                        val isConnecting = connectingDeviceId == device.id
                        HostPreviewCard(
                            device = device,
                            discoveredMacs = discoveredMacs,
                            isConnecting = isConnecting,
                            statusDetail = if (isConnecting) connectionStatusDetail else null,
                            previewAspectRatio = 16f / 10f,
                            onConnect = { mode -> onConnectSavedDevice(device, mode) },
                            onRemove = { onRemoveSavedDevice(device.id) }
                        )
                    }

                    if (nearbyUnsaved.isNotEmpty()) {
                        item(key = "nearby_header") {
                            Text(
                                text = "Nearby on your network",
                                color = DeckColors.InkMuted,
                                fontFamily = DeckFonts.Interface,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        items(nearbyUnsaved, key = { "${it.host}:${it.port}" }) { mac ->
                            NearbyHostRow(mac = mac, onClick = { onPairNearbyMac(mac) })
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        LauncherFooterBar(
            onOpenManualPairing = onOpenManualPairing
        )
    }
}

@Composable
private fun LauncherHeaderBar(discoveredCount: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        DotMatrixText(
            text = "PHONEDECK",
            dotSize = 3.0.dp,
            dotGap = 1.4.dp,
            litColor = DeckColors.InkPrimary,
            unlitColor = DeckColors.DotDim
        )

        val badgeShape = RoundedCornerShape(8.dp)
        Row(
            modifier = Modifier
                .clip(badgeShape)
                .background(DeckColors.SurfaceRecessed)
                .border(1.dp, DeckColors.Hairline, badgeShape)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(
                        if (discoveredCount > 0) DeckColors.SemanticPositive else DeckColors.InkMuted
                    )
            )
            Text(
                text = if (discoveredCount > 0) "LAN READY" else "SCANNING",
                color = DeckColors.InkSecondary,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum"
                )
            )
        }
    }
}

/**
 * Single-Mac layout inspired by Parsec / Moonlight:
 * puts the real Mac desktop preview card front and center, paired with real connection metadata
 * underneath so the screen feels purposeful and balanced with zero wasted space.
 */
@Composable
private fun SingleHostParsecLayout(
    device: SavedMacDevice,
    discoveredMacs: List<DiscoveredMac>,
    isConnecting: Boolean,
    statusDetail: String?,
    onConnect: (DeckWorkspaceMode) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val liveOnLan = remember(device, discoveredMacs) {
        SavedDeviceRegistry.isLiveOnLan(device, discoveredMacs)
    }
    val resolvedLan = remember(device, discoveredMacs) {
        SavedDeviceRegistry.resolveLanCandidate(device, discoveredMacs)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        HostPreviewCard(
            device = device,
            discoveredMacs = discoveredMacs,
            isConnecting = isConnecting,
            statusDetail = statusDetail,
            previewAspectRatio = 16f / 11f,
            onConnect = onConnect,
            onRemove = onRemove
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(DeckColors.SurfaceRecessed)
                .border(1.dp, DeckColors.Hairline, RoundedCornerShape(14.dp))
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            ConnectionSpecRow(
                label = "Connection order",
                value = "USB first, then LAN",
                showDivider = true
            )
            ConnectionSpecRow(
                label = "LAN address",
                value = resolvedLan?.let { "${it.host}:${it.port}" } ?: "Saved after next connect",
                valueAccent = if (liveOnLan) DeckColors.SemanticPositive else DeckColors.InkSecondary,
                showDivider = true
            )
            ConnectionSpecRow(
                label = "Last active app",
                value = device.lastActiveApp ?: "Ready to resume",
                showDivider = true
            )
            ConnectionSpecRow(
                label = "Last connected",
                value = formatRelativeTime(device.lastConnectedAtMs),
                showDivider = false
            )
        }

        Spacer(modifier = Modifier.weight(1f))
    }
}

/**
 * Parsec / Moonlight-style host card displaying the real captured Mac desktop thumbnail,
 * unobtrusive translucent status badge, Mac name, and direct Deck / Screen connect triggers.
 */
@Composable
private fun HostPreviewCard(
    device: SavedMacDevice,
    discoveredMacs: List<DiscoveredMac>,
    isConnecting: Boolean,
    statusDetail: String?,
    previewAspectRatio: Float,
    onConnect: (DeckWorkspaceMode) -> Unit,
    onRemove: () -> Unit
) {
    val liveOnLan = remember(device, discoveredMacs) {
        SavedDeviceRegistry.isLiveOnLan(device, discoveredMacs)
    }
    val resolvedLan = remember(device, discoveredMacs) {
        SavedDeviceRegistry.resolveLanCandidate(device, discoveredMacs)
    }
    val previewBitmap = remember(device.thumbnailPath, device.thumbnailUpdatedAtMs) {
        loadHostThumbnail(device.thumbnailPath)
    }

    val cardShape = RoundedCornerShape(16.dp)
    val borderColor = if (isConnecting) DeckColors.SignalRed else DeckColors.HairlineStrong

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, borderColor, cardShape)
    ) {
        // Real Mac desktop preview surface (tap anywhere to connect)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(previewAspectRatio)
                .clickable(enabled = !isConnecting) { onConnect(DeckWorkspaceMode.DECK) }
        ) {
            if (previewBitmap != null) {
                Image(
                    bitmap = previewBitmap,
                    contentDescription = "${device.hostName} desktop preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                FallbackDesktopBackdrop(chipName = device.chipName)
            }

            // Subtle dark scrim at bottom so typography always has high contrast over any wallpaper
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.28f),
                            0.42f to Color.Transparent,
                            0.74f to Color.Black.copy(alpha = 0.72f),
                            1.0f to DeckColors.SurfaceRecessed
                        )
                    )
            )

            // Top overlay: live availability + forget button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isConnecting -> DeckColors.SignalRed
                                    liveOnLan -> DeckColors.SemanticPositive
                                    else -> DeckColors.InkSecondary
                                }
                            )
                    )
                    Text(
                        text = when {
                            isConnecting -> statusDetail ?: "Connecting…"
                            liveOnLan -> "Online · LAN"
                            else -> "USB · LAN"
                        },
                        color = DeckColors.InkPrimary,
                        style = TextStyle(
                            fontFamily = DeckFonts.Mono,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }

                if (!isConnecting) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.56f))
                            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                            .clickable(onClick = onRemove),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "×",
                            color = DeckColors.InkPrimary,
                            fontFamily = DeckFonts.Mono,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            // Bottom overlay: Mac host name + silicon + IP
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = device.hostName,
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 20.sp,
                    letterSpacing = (-0.3).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = buildList {
                    add(device.chipName)
                    resolvedLan?.host?.let { add(it) }
                    if (previewBitmap == null) add("Preview loads on connect")
                }.joinToString(" · ")
                Text(
                    text = subtitle,
                    color = DeckColors.InkSecondary,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.5.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Clean integrated action bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DeckColors.Hairline)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1.45f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isConnecting) DeckColors.SurfaceRaised else DeckColors.SurfaceInverted)
                    .clickable(enabled = !isConnecting) { onConnect(DeckWorkspaceMode.DECK) },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isConnecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = DeckColors.SignalRed,
                            trackColor = DeckColors.Hairline
                        )
                    }
                    Text(
                        text = if (isConnecting) "Connecting…" else "Connect",
                        color = if (isConnecting) DeckColors.InkPrimary else DeckColors.Canvas,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(DeckColors.Surface)
                    .border(1.dp, DeckColors.HairlineStrong, RoundedCornerShape(10.dp))
                    .clickable(enabled = !isConnecting) { onConnect(DeckWorkspaceMode.SCREEN) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Open Screen",
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.5.sp
                )
            }
        }
    }
}

@Composable
private fun FallbackDesktopBackdrop(chipName: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF17181E), Color(0xFF0E0F14), Color(0xFF09090C))
                )
            )
            .dotMatrixBackdrop(spacing = 14.dp, dotRadius = 0.85.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = chipName.replace("Apple ", "", ignoreCase = true),
            color = DeckColors.InkMuted.copy(alpha = 0.6f),
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                letterSpacing = 1.2.sp
            )
        )
    }
}

@Composable
private fun ConnectionSpecRow(
    label: String,
    value: String,
    valueAccent: Color = DeckColors.InkPrimary,
    showDivider: Boolean
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 13.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = DeckColors.InkMuted,
                fontFamily = DeckFonts.Interface,
                fontSize = 13.sp
            )
            Text(
                text = value,
                color = valueAccent,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 12.sp,
                    fontFeatureSettings = "tnum"
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(DeckColors.Hairline)
            )
        }
    }
}

@Composable
private fun NearbyHostRow(
    mac: DiscoveredMac,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(DeckColors.SemanticPositive)
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = mac.name,
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${mac.host}:${mac.port}",
                    color = DeckColors.InkMuted,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.sp,
                        fontFeatureSettings = "tnum"
                    )
                )
            }
        }
        Text(
            text = "Pair",
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp
        )
    }
}

@Composable
private fun EmptyHostsView(
    nearbyUnsaved: List<DiscoveredMac>,
    onPairNearbyMac: (DiscoveredMac) -> Unit,
    onOpenManualPairing: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Add your Mac",
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.SemiBold,
            fontSize = 24.sp,
            letterSpacing = (-0.4).sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Pair once with the 6-digit PIN from PhoneDeck in your Mac menu bar. After that, your Mac appears here with a live desktop preview and connects over USB first, then LAN.",
            color = DeckColors.InkSecondary,
            fontFamily = DeckFonts.Interface,
            fontSize = 14.sp,
            lineHeight = 20.sp
        )

        if (nearbyUnsaved.isNotEmpty()) {
            Spacer(modifier = Modifier.height(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                nearbyUnsaved.forEach { mac ->
                    NearbyHostRow(mac = mac, onClick = { onPairNearbyMac(mac) })
                }
            }
        }

        Spacer(modifier = Modifier.height(22.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(DeckColors.SurfaceInverted)
                .clickable(onClick = onOpenManualPairing),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Pair with Mac",
                color = DeckColors.Canvas,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp
            )
        }
    }
}

@Composable
private fun LauncherFooterBar(
    onOpenManualPairing: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.HairlineStrong, RoundedCornerShape(14.dp))
            .clickable(onClick = onOpenManualPairing),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "+ Pair another Mac",
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.5.sp
        )
    }
}

@Composable
private fun LauncherErrorBanner(text: String) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.SignalRed.copy(alpha = 0.6f), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(DeckColors.SignalRed)
        )
        Text(
            text = text,
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
    }
}

private fun loadHostThumbnail(path: String?): ImageBitmap? {
    if (path.isNullOrBlank()) return null
    val file = File(path)
    if (!file.exists() || file.length() <= 0L) return null
    return runCatching {
        BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
    }.getOrNull()
}

private fun formatRelativeTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return "Saved"
    val diffMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMs)
    val hours = TimeUnit.MILLISECONDS.toHours(diffMs)
    val days = TimeUnit.MILLISECONDS.toDays(diffMs)
    return when {
        minutes < 1 -> "Just now"
        minutes < 60 -> "${minutes}m ago"
        hours < 24 -> "${hours}h ago"
        else -> "${days}d ago"
    }
}
