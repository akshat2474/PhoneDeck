package com.phonedeck.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phonedeck.app.data.transport.DiscoveredMac
import com.phonedeck.app.data.transport.SavedDeviceRegistry
import com.phonedeck.app.data.transport.SavedMacDevice
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts
import java.util.concurrent.TimeUnit

@Composable
fun ConnectionLauncherView(
    savedDevices: List<SavedMacDevice>,
    discoveredMacs: List<DiscoveredMac>,
    connectingDeviceId: String?,
    connectionStatusDetail: String?,
    authError: String?,
    onConnectSavedDevice: (SavedMacDevice) -> Unit,
    onRemoveSavedDevice: (String) -> Unit,
    onPairNearbyMac: (DiscoveredMac) -> Unit,
    onOpenManualPairing: () -> Unit,
    onDemoMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val nearbyUnsaved = remember(savedDevices, discoveredMacs) {
        SavedDeviceRegistry.nearbyUnsaved(savedDevices, discoveredMacs)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DeckColors.Canvas)
            .dotMatrixBackdrop(spacing = 12.dp, dotRadius = 0.85.dp)
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        LauncherHeader(discoveredCount = discoveredMacs.size)

        if (!authError.isNullOrBlank()) {
            StatusBanner(
                text = authError,
                accent = DeckColors.SignalRed
            )
        } else if (!connectionStatusDetail.isNullOrBlank() && connectingDeviceId == null) {
            StatusBanner(
                text = connectionStatusDetail,
                accent = DeckColors.InkPrimary
            )
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "header_saved") {
                LauncherSectionHeader(
                    code = "01",
                    title = "SAVED MACS",
                    meta = "USB FIRST · LAN AUTO"
                )
            }

            if (savedDevices.isEmpty()) {
                item(key = "empty_saved") {
                    EmptySavedDevicesModule()
                }
            } else {
                itemsIndexed(savedDevices, key = { _, item -> item.id }) { index, device ->
                    val isConnecting = connectingDeviceId == device.id
                    val liveOnLan = SavedDeviceRegistry.isLiveOnLan(device, discoveredMacs)
                    val resolvedLan = SavedDeviceRegistry.resolveLanCandidate(device, discoveredMacs)
                    SavedMacDeviceCard(
                        index = index + 1,
                        device = device,
                        resolvedLanHost = resolvedLan?.host,
                        liveOnLan = liveOnLan,
                        isConnecting = isConnecting,
                        statusDetail = if (isConnecting) connectionStatusDetail else null,
                        onClick = { onConnectSavedDevice(device) },
                        onRemove = { onRemoveSavedDevice(device.id) }
                    )
                }
            }

            if (nearbyUnsaved.isNotEmpty()) {
                item(key = "header_nearby") {
                    Spacer(modifier = Modifier.height(4.dp))
                    LauncherSectionHeader(
                        code = "02",
                        title = "NEARBY ON LAN",
                        meta = "${nearbyUnsaved.size} FOUND"
                    )
                }
                itemsIndexed(nearbyUnsaved, key = { _, item -> "${item.host}:${item.port}" }) { index, mac ->
                    NearbyMacCard(
                        index = index + 1,
                        mac = mac,
                        onClick = { onPairNearbyMac(mac) }
                    )
                }
            }
        }

        LauncherBottomActions(
            onOpenManualPairing = onOpenManualPairing,
            onDemoMode = onDemoMode
        )
    }
}

@Composable
private fun LauncherHeader(discoveredCount: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DotMatrixText(
                    text = "PHONEDECK",
                    dotSize = 2.6.dp,
                    dotGap = 1.3.dp,
                    litColor = DeckColors.InkPrimary,
                    unlitColor = DeckColors.DotDim
                )
                Text(
                    text = "SELECT A MAC TO AUTO-CONNECT",
                    color = DeckColors.InkMuted,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 10.sp,
                        letterSpacing = 0.8.sp
                    )
                )
            }

            val badgeShape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .clip(badgeShape)
                    .background(DeckColors.SurfaceRecessed)
                    .border(1.dp, DeckColors.Hairline, badgeShape)
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(
                            if (discoveredCount > 0) DeckColors.SemanticPositive else DeckColors.SignalRed
                        )
                )
                Text(
                    text = if (discoveredCount > 0) "LAN $discoveredCount LIVE" else "LAN SCAN",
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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DeckColors.Hairline)
        )
    }
}

@Composable
private fun LauncherSectionHeader(
    code: String,
    title: String,
    meta: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = code,
                color = DeckColors.SignalRed,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 10.sp
                )
            )
            Text(
                text = title,
                color = DeckColors.InkSecondary,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp,
                    letterSpacing = 0.8.sp
                )
            )
        }
        Text(
            text = meta,
            color = DeckColors.InkMuted,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontSize = 9.5.sp,
                letterSpacing = 0.4.sp
            )
        )
    }
}

@Composable
private fun SavedMacDeviceCard(
    index: Int,
    device: SavedMacDevice,
    resolvedLanHost: String?,
    liveOnLan: Boolean,
    isConnecting: Boolean,
    statusDetail: String?,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val borderColor = when {
        isConnecting -> DeckColors.SignalRed
        liveOnLan -> DeckColors.HairlineStrong
        else -> DeckColors.Hairline
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (isConnecting) DeckColors.SurfaceRaised else DeckColors.SurfaceRecessed)
            .border(1.dp, borderColor, shape)
            .clickable(enabled = !isConnecting, onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DeviceIndexBadge(index = index, active = isConnecting || liveOnLan)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = device.hostName,
                        color = DeckColors.InkPrimary,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = device.chipName,
                        color = DeckColors.InkSecondary,
                        style = TextStyle(
                            fontFamily = DeckFonts.Mono,
                            fontSize = 11.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (isConnecting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = DeckColors.SignalRed,
                    trackColor = DeckColors.Hairline
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(DeckColors.Surface)
                        .border(1.dp, DeckColors.Hairline, RoundedCornerShape(8.dp))
                        .clickable(onClick = onRemove),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "×",
                        color = DeckColors.InkMuted,
                        fontFamily = DeckFonts.Mono,
                        fontSize = 14.sp
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MetaTag(
                    label = "USB → LAN",
                    accent = DeckColors.InkPrimary
                )
                if (liveOnLan) {
                    MetaTag(
                        label = "LAN READY",
                        accent = DeckColors.SemanticPositive
                    )
                }
                if (!resolvedLanHost.isNullOrBlank()) {
                    MetaTag(
                        label = resolvedLanHost,
                        accent = DeckColors.InkMuted
                    )
                }
            }

            Text(
                text = formatRelativeTime(device.lastConnectedAtMs),
                color = DeckColors.InkMuted,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 10.sp,
                    fontFeatureSettings = "tnum"
                )
            )
        }

        if (!statusDetail.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(DeckColors.Surface)
                    .border(1.dp, DeckColors.SignalRed.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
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
                    text = statusDetail,
                    color = DeckColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun NearbyMacCard(
    index: Int,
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
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DeviceIndexBadge(index = index, active = false)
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
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(DeckColors.Surface)
                .border(1.dp, DeckColors.HairlineStrong, RoundedCornerShape(7.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Text(
                text = "PAIR",
                color = DeckColors.InkPrimary,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 10.sp
                )
            )
        }
    }
}

@Composable
private fun EmptySavedDevicesModule() {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "NO SAVED MACS YET",
            color = DeckColors.InkPrimary,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                letterSpacing = 0.6.sp
            )
        )
        Text(
            text = "Pair once with your Mac's 6-digit PIN or QR code. After that, tap your Mac here to auto-connect over USB first, with automatic LAN fallback.",
            color = DeckColors.InkSecondary,
            fontFamily = DeckFonts.Interface,
            fontSize = 13.sp,
            lineHeight = 19.sp
        )
    }
}

@Composable
private fun StatusBanner(text: String, accent: Color) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, accent.copy(alpha = 0.65f), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(accent)
        )
        Text(
            text = text,
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontSize = 12.sp,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun DeviceIndexBadge(index: Int, active: Boolean) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(shape)
            .background(if (active) DeckColors.SurfaceRaised else DeckColors.Surface)
            .border(1.dp, if (active) DeckColors.HairlineStrong else DeckColors.Hairline, shape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = index.toString().padStart(2, '0'),
            color = if (active) DeckColors.SignalRed else DeckColors.InkSecondary,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                fontFeatureSettings = "tnum"
            )
        )
    }
}

@Composable
private fun MetaTag(label: String, accent: Color) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            color = accent,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum"
            )
        )
    }
}

@Composable
private fun LauncherBottomActions(
    onOpenManualPairing: () -> Unit,
    onDemoMode: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val primaryShape = RoundedCornerShape(12.dp)
        Box(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .clip(primaryShape)
                .background(DeckColors.SurfaceInverted)
                .clickable(onClick = onOpenManualPairing),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "+ PAIR NEW MAC",
                color = DeckColors.Canvas,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    letterSpacing = 0.6.sp
                )
            )
        }

        val secondaryShape = RoundedCornerShape(12.dp)
        Box(
            modifier = Modifier
                .width(96.dp)
                .height(48.dp)
                .clip(secondaryShape)
                .background(DeckColors.SurfaceRecessed)
                .border(1.dp, DeckColors.HairlineStrong, secondaryShape)
                .clickable(onClick = onDemoMode),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "DEMO",
                color = DeckColors.InkSecondary,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    letterSpacing = 0.6.sp
                )
            )
        }
    }
}

private fun formatRelativeTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return "SAVED"
    val diffMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMs)
    val hours = TimeUnit.MILLISECONDS.toHours(diffMs)
    val days = TimeUnit.MILLISECONDS.toDays(diffMs)
    return when {
        minutes < 1 -> "JUST NOW"
        minutes < 60 -> "${minutes}M AGO"
        hours < 24 -> "${hours}H AGO"
        else -> "${days}D AGO"
    }
}
