package com.phonedeck.app.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import com.phonedeck.app.data.update.AndroidReleaseUpdate
import com.phonedeck.app.data.update.AppUpdateUiState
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
    updateState: AppUpdateUiState = AppUpdateUiState.Idle,
    onInstallUpdate: (AndroidReleaseUpdate) -> Unit = {},
    onLaunchDownloadedUpdate: (File) -> Unit = {},
    onDismissUpdate: () -> Unit = {},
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
            .dotMatrixBackdrop(spacing = 14.dp, dotRadius = 0.75.dp)
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(14.dp))
        LauncherHeaderBar()

        if (updateState !is AppUpdateUiState.Idle) {
            Spacer(modifier = Modifier.height(12.dp))
            LauncherUpdateBanner(
                state = updateState,
                onInstall = onInstallUpdate,
                onLaunchApk = onLaunchDownloadedUpdate,
                onDismiss = onDismissUpdate
            )
        }

        if (!authError.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(14.dp))
            LauncherErrorBanner(text = authError)
        }

        Spacer(modifier = Modifier.height(24.dp))

        if (savedDevices.isEmpty()) {
            EmptyHostsView(
                nearbyUnsaved = nearbyUnsaved,
                onPairNearbyMac = onPairNearbyMac,
                onOpenManualPairing = onOpenManualPairing,
                modifier = Modifier.weight(1f)
            )
        } else {
            val pagerState = rememberPagerState(pageCount = { savedDevices.size })
            val currentIndex = pagerState.currentPage.coerceIn(0, savedDevices.lastIndex)
            val activeMac = savedDevices[currentIndex]
            val isConnecting = connectingDeviceId == activeMac.id
            val liveOnLan = remember(activeMac, discoveredMacs) {
                SavedDeviceRegistry.isLiveOnLan(activeMac, discoveredMacs)
            }
            val resolvedLan = remember(activeMac, discoveredMacs) {
                SavedDeviceRegistry.resolveLanCandidate(activeMac, discoveredMacs)
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Real macOS Wallpaper Host Poster Carousel (Nothing X + Parsec hybrid)
                if (savedDevices.size == 1) {
                    WallpaperHostPosterCard(
                        device = activeMac,
                        resolvedLanHost = resolvedLan?.host,
                        liveOnLan = liveOnLan,
                        isConnecting = isConnecting,
                        statusDetail = if (isConnecting) connectionStatusDetail else null,
                        onClick = { onConnectSavedDevice(activeMac, DeckWorkspaceMode.DECK) },
                        onRemove = { onRemoveSavedDevice(activeMac.id) }
                    )
                } else {
                    HorizontalPager(
                        state = pagerState,
                        pageSpacing = 12.dp,
                        contentPadding = PaddingValues(end = 20.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) { page ->
                        val item = savedDevices[page]
                        val itemLive = SavedDeviceRegistry.isLiveOnLan(item, discoveredMacs)
                        val itemLan = SavedDeviceRegistry.resolveLanCandidate(item, discoveredMacs)
                        val itemConnecting = connectingDeviceId == item.id
                        WallpaperHostPosterCard(
                            device = item,
                            resolvedLanHost = itemLan?.host,
                            liveOnLan = itemLive,
                            isConnecting = itemConnecting,
                            statusDetail = if (itemConnecting) connectionStatusDetail else null,
                            onClick = { onConnectSavedDevice(item, DeckWorkspaceMode.DECK) },
                            onRemove = { onRemoveSavedDevice(item.id) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        repeat(savedDevices.size) { i ->
                            val selected = i == currentIndex
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 3.dp)
                                    .height(5.dp)
                                    .width(if (selected) 18.dp else 5.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) DeckColors.SignalRed else DeckColors.HairlineStrong)
                            )
                        }
                    }
                }

                // 2. Nothing OS × Teenage Engineering Asymmetric Bento Launch Matrix
                BentoLaunchGrid(
                    device = activeMac,
                    isConnecting = isConnecting,
                    statusDetail = if (isConnecting) connectionStatusDetail else null,
                    onConnectMode = { mode -> onConnectSavedDevice(activeMac, mode) }
                )

                // 3. Sleek 3-Cell Hardware Instrument Strip (Battery · Route · Last Used)
                HardwareTelemetryStrip(
                    batteryPct = activeMac.lastBatteryPct,
                    liveOnLan = liveOnLan,
                    lastConnectedAtMs = activeMac.lastConnectedAtMs
                )

                // Optional newly discovered unsaved Mac strip on LAN
                if (nearbyUnsaved.isNotEmpty()) {
                    NearbyMacStrip(
                        mac = nearbyUnsaved.first(),
                        onClick = { onPairNearbyMac(nearbyUnsaved.first()) }
                    )
                }

                Spacer(modifier = Modifier.weight(1f))
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        LauncherFooterBar(onOpenManualPairing = onOpenManualPairing)
    }
}

@Composable
private fun LauncherHeaderBar() {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.CenterStart
    ) {
        DotMatrixText(
            text = "PHONEDECK",
            dotSize = 3.3.dp,
            dotGap = 1.5.dp,
            litColor = DeckColors.InkPrimary,
            unlitColor = DeckColors.DotDim
        )
    }
}

/**
 * Full-bleed macOS wallpaper poster card with crisp typography, live transport pill, and tap-to-connect.
 */
@Composable
private fun WallpaperHostPosterCard(
    device: SavedMacDevice,
    resolvedLanHost: String?,
    liveOnLan: Boolean,
    isConnecting: Boolean,
    statusDetail: String?,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val previewBitmap = remember(device.thumbnailPath, device.thumbnailUpdatedAtMs) {
        loadHostThumbnail(device.thumbnailPath)
    }
    val shape = RoundedCornerShape(18.dp)
    val borderColor = if (isConnecting) DeckColors.SignalRed else DeckColors.HairlineStrong

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 10.6f)
            .clip(shape)
            .border(1.dp, borderColor, shape)
            .clickable(enabled = !isConnecting, onClick = onClick)
    ) {
        if (previewBitmap != null) {
            Image(
                bitmap = previewBitmap,
                contentDescription = "${device.hostName} wallpaper",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            FallbackWallpaperBackdrop(chipName = device.chipName)
        }

        // Smooth bottom vignette so text is always crisp over any bright or dark wallpaper
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Black.copy(alpha = 0.28f),
                        0.40f to Color.Transparent,
                        0.72f to Color.Black.copy(alpha = 0.68f),
                        1.0f to Color.Black.copy(alpha = 0.92f)
                    )
                )
        )

        // Top overlay: status pill + remove button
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
                    .background(Color.Black.copy(alpha = 0.58f))
                    .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(20.dp))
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
                                else -> DeckColors.InkPrimary
                            }
                        )
                )
                Text(
                    text = when {
                        isConnecting -> statusDetail ?: "Connecting…"
                        liveOnLan -> "LAN LIVE"
                        else -> "USB → LAN"
                    },
                    color = DeckColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.4.sp
                    )
                )
            }

            if (!isConnecting) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.54f))
                        .border(1.dp, Color.White.copy(alpha = 0.09f), CircleShape)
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

        // Bottom overlay: Mac host identity + chip/IP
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
                fontSize = 22.sp,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val meta = buildList {
                add(device.chipName)
                resolvedLanHost?.let { add(it) }
            }.joinToString(" · ")
            Text(
                text = meta,
                color = DeckColors.InkPrimary.copy(alpha = 0.78f),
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
}

/**
 * Asymmetric 2-column Bento launch console:
 * 01 tall stark-white Connect (Deck) pad on the left,
 * 02 Screen (120Hz) and 03 Apps (Last active app) stacked on the right.
 */
@Composable
private fun BentoLaunchGrid(
    device: SavedMacDevice,
    isConnecting: Boolean,
    statusDetail: String?,
    onConnectMode: (DeckWorkspaceMode) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(174.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 01 Tall Primary Launch Keycap (Deck)
        val primaryShape = RoundedCornerShape(16.dp)
        Column(
            modifier = Modifier
                .weight(1.12f)
                .fillMaxHeight()
                .clip(primaryShape)
                .background(if (isConnecting) DeckColors.SurfaceRaised else DeckColors.SurfaceInverted)
                .border(
                    width = 1.dp,
                    color = if (isConnecting) DeckColors.SignalRed else Color.Transparent,
                    shape = primaryShape
                )
                .clickable(enabled = !isConnecting) { onConnectMode(DeckWorkspaceMode.DECK) }
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "01",
                    color = DeckColors.SignalRed,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp
                    )
                )
                if (isConnecting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = DeckColors.SignalRed,
                        trackColor = DeckColors.Hairline
                    )
                } else {
                    Text(
                        text = "↗",
                        color = DeckColors.Canvas.copy(alpha = 0.65f),
                        fontFamily = DeckFonts.Mono,
                        fontSize = 15.sp
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (isConnecting) "Linking" else "Connect",
                    color = if (isConnecting) DeckColors.InkPrimary else DeckColors.Canvas,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 22.sp,
                    letterSpacing = (-0.4).sp
                )
                Text(
                    text = if (isConnecting) {
                        statusDetail ?: "USB → LAN"
                    } else {
                        "DECK · USB FIRST"
                    },
                    color = if (isConnecting) DeckColors.InkSecondary else DeckColors.Canvas.copy(alpha = 0.62f),
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.4.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Right Column: 02 Screen + 03 Apps
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            BentoSecondaryTile(
                code = "02",
                title = "Screen",
                subtitle = "120HZ REMOTE",
                accentDot = true,
                enabled = !isConnecting,
                onClick = { onConnectMode(DeckWorkspaceMode.SCREEN) },
                modifier = Modifier.weight(1f)
            )
            BentoSecondaryTile(
                code = "03",
                title = "Apps",
                subtitle = device.lastActiveApp?.uppercase()?.take(14) ?: "LAUNCHPAD",
                accentDot = false,
                enabled = !isConnecting,
                onClick = { onConnectMode(DeckWorkspaceMode.APPS) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun BentoSecondaryTile(
    code: String,
    title: String,
    subtitle: String,
    accentDot: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.HairlineStrong, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = code,
                color = DeckColors.InkMuted,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 10.sp
                )
            )
            if (accentDot) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(DeckColors.SignalRed)
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                letterSpacing = (-0.2).sp
            )
            Text(
                text = subtitle,
                color = DeckColors.InkMuted,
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

/**
 * Compact 3-cell hardware instrument bar (replaces the boring 4-row Settings table).
 */
@Composable
private fun HardwareTelemetryStrip(
    batteryPct: Int?,
    liveOnLan: Boolean,
    lastConnectedAtMs: Long
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, shape),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TelemetryStripCell(
            label = "BATTERY",
            value = batteryPct?.let { "$it%" } ?: "--",
            valueColor = DeckColors.InkPrimary,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(28.dp)
                .background(DeckColors.Hairline)
        )
        TelemetryStripCell(
            label = "ROUTE",
            value = if (liveOnLan) "LAN LIVE" else "USB → LAN",
            valueColor = if (liveOnLan) DeckColors.SemanticPositive else DeckColors.InkPrimary,
            modifier = Modifier.weight(1.15f)
        )
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(28.dp)
                .background(DeckColors.Hairline)
        )
        TelemetryStripCell(
            label = "LAST USED",
            value = formatRelativeTime(lastConnectedAtMs),
            valueColor = DeckColors.InkSecondary,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun TelemetryStripCell(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = label,
            color = DeckColors.InkMuted,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontSize = 9.sp,
                letterSpacing = 0.6.sp
            )
        )
        Text(
            text = value,
            color = valueColor,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 11.5.sp,
                fontFeatureSettings = "tnum"
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun NearbyMacStrip(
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
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(DeckColors.SemanticPositive)
            )
            Text(
                text = "Found ${mac.name}",
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = "PAIR",
            color = DeckColors.SignalRed,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp
            )
        )
    }
}

@Composable
private fun FallbackWallpaperBackdrop(chipName: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF1F222C), Color(0xFF12131A), Color(0xFF09090D))
                )
            )
            .dotMatrixBackdrop(spacing = 12.dp, dotRadius = 0.85.dp),
        contentAlignment = Alignment.Center
    ) {
        DotMatrixText(
            text = chipName.replace("Apple ", "", ignoreCase = true).take(8),
            dotSize = 2.8.dp,
            dotGap = 1.4.dp,
            litColor = DeckColors.InkPrimary.copy(alpha = 0.65f),
            unlitColor = DeckColors.DotDim.copy(alpha = 0.45f)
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
            text = "Pair your Mac",
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.SemiBold,
            fontSize = 26.sp,
            letterSpacing = (-0.5).sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Pair once with the 6-digit PIN from PhoneDeck in your Mac menu bar. After that, tap your Mac to connect over USB first with automatic LAN fallback.",
            color = DeckColors.InkSecondary,
            fontFamily = DeckFonts.Interface,
            fontSize = 14.sp,
            lineHeight = 20.sp
        )
        if (nearbyUnsaved.isNotEmpty()) {
            Spacer(modifier = Modifier.height(18.dp))
            NearbyMacStrip(
                mac = nearbyUnsaved.first(),
                onClick = { onPairNearbyMac(nearbyUnsaved.first()) }
            )
        }
        Spacer(modifier = Modifier.height(22.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(DeckColors.SurfaceInverted)
                .clickable(onClick = onOpenManualPairing),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Pair with Mac",
                color = DeckColors.Canvas,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp
            )
        }
    }
}

@Composable
private fun LauncherFooterBar(onOpenManualPairing: () -> Unit) {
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

@Composable
private fun LauncherUpdateBanner(
    state: AppUpdateUiState,
    onInstall: (AndroidReleaseUpdate) -> Unit,
    onLaunchApk: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.HairlineStrong, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        when (state) {
            AppUpdateUiState.Idle -> Unit
            is AppUpdateUiState.Available -> {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(DeckColors.SignalRed)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Update v${state.update.version}",
                        color = DeckColors.InkPrimary,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = "SHA-256 verified APK ready",
                        color = DeckColors.InkSecondary,
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(DeckColors.InkPrimary)
                        .clickable { onInstall(state.update) }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "Install",
                        color = DeckColors.Canvas,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp
                    )
                }
            }
            is AppUpdateUiState.Downloading -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = DeckColors.InkPrimary
                )
                Text(
                    text = "Downloading v${state.version} · ${(state.progress * 100).toInt()}%",
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Mono,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
            }
            is AppUpdateUiState.ReadyToInstall -> {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(DeckColors.SemanticPositive)
                )
                Text(
                    text = "v${state.version} verified",
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(DeckColors.InkPrimary)
                        .clickable { onLaunchApk(state.apkFile) }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "Open installer",
                        color = DeckColors.Canvas,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp
                    )
                }
            }
            is AppUpdateUiState.Error -> {
                Text(
                    text = state.message,
                    color = DeckColors.SignalRed,
                    fontFamily = DeckFonts.Interface,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (state.retryUpdate != null) {
                    Text(
                        text = "Retry",
                        color = DeckColors.InkPrimary,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable { onInstall(state.retryUpdate) }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                } else {
                    Text(
                        text = "Dismiss",
                        color = DeckColors.InkSecondary,
                        fontFamily = DeckFonts.Interface,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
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
        minutes < 1 -> "NOW"
        minutes < 60 -> "${minutes}M AGO"
        hours < 24 -> "${hours}H AGO"
        else -> "${days}D AGO"
    }
}
