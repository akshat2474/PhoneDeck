package com.phonedeck.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        LauncherTopBar(discoveredCount = discoveredMacs.size)

        if (!authError.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            InlineNotice(text = authError, isError = true)
        }

        when {
            savedDevices.isEmpty() -> {
                EmptyLauncherStage(
                    nearbyUnsaved = nearbyUnsaved,
                    onPairNearbyMac = onPairNearbyMac,
                    onOpenManualPairing = onOpenManualPairing,
                    onDemoMode = onDemoMode,
                    modifier = Modifier.weight(1f)
                )
            }

            savedDevices.size == 1 && nearbyUnsaved.isEmpty() -> {
                val primary = savedDevices.first()
                SingleMacHeroStage(
                    device = primary,
                    discoveredMacs = discoveredMacs,
                    isConnecting = connectingDeviceId == primary.id,
                    statusDetail = if (connectingDeviceId == primary.id) connectionStatusDetail else null,
                    onConnect = { onConnectSavedDevice(primary) },
                    onRemove = { onRemoveSavedDevice(primary.id) },
                    onOpenManualPairing = onOpenManualPairing,
                    onDemoMode = onDemoMode,
                    modifier = Modifier.weight(1f)
                )
            }

            else -> {
                MultiMacLauncherStage(
                    savedDevices = savedDevices,
                    nearbyUnsaved = nearbyUnsaved,
                    discoveredMacs = discoveredMacs,
                    connectingDeviceId = connectingDeviceId,
                    connectionStatusDetail = connectionStatusDetail,
                    onConnectSavedDevice = onConnectSavedDevice,
                    onRemoveSavedDevice = onRemoveSavedDevice,
                    onPairNearbyMac = onPairNearbyMac,
                    onOpenManualPairing = onOpenManualPairing,
                    onDemoMode = onDemoMode,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun LauncherTopBar(discoveredCount: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(DeckColors.SignalRed)
            )
            Text(
                text = "PhoneDeck",
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                letterSpacing = (-0.2).sp
            )
        }

        Row(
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
                text = if (discoveredCount > 0) "LAN online" else "Scanning LAN",
                color = DeckColors.InkSecondary,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 11.sp,
                    fontFeatureSettings = "tnum"
                )
            )
        }
    }
}

/**
 * Composes the entire viewport around the user's single primary Mac so there is zero dead void
 * and no generic rectangular list card.
 */
@Composable
private fun SingleMacHeroStage(
    device: SavedMacDevice,
    discoveredMacs: List<DiscoveredMac>,
    isConnecting: Boolean,
    statusDetail: String?,
    onConnect: () -> Unit,
    onRemove: () -> Unit,
    onOpenManualPairing: () -> Unit,
    onDemoMode: () -> Unit,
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
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.weight(0.75f))

        MacHardwareVisual(
            chipLabel = shortChipLabel(device.chipName),
            liveOnLan = liveOnLan,
            isConnecting = isConnecting,
            height = 228.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !isConnecting, onClick = onConnect)
        )

        Spacer(modifier = Modifier.height(28.dp))

        Text(
            text = device.hostName,
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.SemiBold,
            fontSize = 26.sp,
            letterSpacing = (-0.5).sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(8.dp))

        val metaParts = buildList {
            add(device.chipName)
            resolvedLan?.host?.let { add(it) }
            add(formatRelativeTime(device.lastConnectedAtMs))
        }
        Row(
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
                            else -> DeckColors.InkMuted
                        }
                    )
            )
            Text(
                text = metaParts.joinToString(" · "),
                color = DeckColors.InkSecondary,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 12.sp,
                    fontFeatureSettings = "tnum"
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(28.dp))

        PrimaryConnectButton(
            label = if (isConnecting) (statusDetail ?: "Connecting…") else "Connect",
            isConnecting = isConnecting,
            onClick = onConnect,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = if (liveOnLan) {
                "USB first, automatic LAN fallback ready"
            } else {
                "Tries USB tunnel first, then saved LAN address"
            },
            color = DeckColors.InkMuted,
            fontFamily = DeckFonts.Interface,
            fontSize = 12.sp,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.weight(1f))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DeckColors.Hairline)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            QuietFooterAction(label = "Pair another Mac", onClick = onOpenManualPairing)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                QuietFooterAction(label = "Forget", onClick = onRemove, muted = true)
                QuietFooterAction(label = "Demo", onClick = onDemoMode, muted = true)
            }
        }
    }
}

/**
 * Asymmetric layout for 2+ saved Macs or discovered nearby Macs:
 * the most recent Mac gets the sculptural stage, secondary Macs sit as quiet hairline rows below.
 */
@Composable
private fun MultiMacLauncherStage(
    savedDevices: List<SavedMacDevice>,
    nearbyUnsaved: List<DiscoveredMac>,
    discoveredMacs: List<DiscoveredMac>,
    connectingDeviceId: String?,
    connectionStatusDetail: String?,
    onConnectSavedDevice: (SavedMacDevice) -> Unit,
    onRemoveSavedDevice: (String) -> Unit,
    onPairNearbyMac: (DiscoveredMac) -> Unit,
    onOpenManualPairing: () -> Unit,
    onDemoMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = savedDevices.first()
    val others = savedDevices.drop(1)
    val primaryLive = remember(primary, discoveredMacs) {
        SavedDeviceRegistry.isLiveOnLan(primary, discoveredMacs)
    }
    val primaryLan = remember(primary, discoveredMacs) {
        SavedDeviceRegistry.resolveLanCandidate(primary, discoveredMacs)
    }
    val primaryConnecting = connectingDeviceId == primary.id

    Column(modifier = modifier.fillMaxWidth()) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            item(key = "featured_primary") {
                Spacer(modifier = Modifier.height(18.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    MacHardwareVisual(
                        chipLabel = shortChipLabel(primary.chipName),
                        liveOnLan = primaryLive,
                        isConnecting = primaryConnecting,
                        height = 164.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !primaryConnecting) { onConnectSavedDevice(primary) }
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = primary.hostName,
                        color = DeckColors.InkPrimary,
                        fontFamily = DeckFonts.Interface,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 21.sp,
                        letterSpacing = (-0.3).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = buildList {
                            add(primary.chipName)
                            primaryLan?.host?.let { add(it) }
                            add(formatRelativeTime(primary.lastConnectedAtMs))
                        }.joinToString(" · "),
                        color = DeckColors.InkSecondary,
                        style = TextStyle(
                            fontFamily = DeckFonts.Mono,
                            fontSize = 11.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    PrimaryConnectButton(
                        label = if (primaryConnecting) {
                            connectionStatusDetail ?: "Connecting…"
                        } else {
                            "Connect · USB / LAN"
                        },
                        isConnecting = primaryConnecting,
                        onClick = { onConnectSavedDevice(primary) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.height(24.dp))
            }

            if (others.isNotEmpty()) {
                item(key = "other_saved_header") {
                    SectionCaption(label = "Other saved Macs")
                }
                items(others, key = { it.id }) { device ->
                    val isConnecting = connectingDeviceId == device.id
                    val live = SavedDeviceRegistry.isLiveOnLan(device, discoveredMacs)
                    val lan = SavedDeviceRegistry.resolveLanCandidate(device, discoveredMacs)
                    SecondaryDeviceRow(
                        title = device.hostName,
                        subtitle = if (isConnecting) {
                            connectionStatusDetail ?: "Connecting…"
                        } else {
                            buildList {
                                add(device.chipName)
                                lan?.host?.let { add(it) }
                            }.joinToString(" · ")
                        },
                        trailingMeta = formatRelativeTime(device.lastConnectedAtMs),
                        liveDotColor = when {
                            isConnecting -> DeckColors.SignalRed
                            live -> DeckColors.SemanticPositive
                            else -> DeckColors.InkMuted
                        },
                        isConnecting = isConnecting,
                        onClick = { onConnectSavedDevice(device) },
                        onRemove = { onRemoveSavedDevice(device.id) }
                    )
                }
            }

            if (nearbyUnsaved.isNotEmpty()) {
                item(key = "nearby_header") {
                    Spacer(modifier = Modifier.height(16.dp))
                    SectionCaption(label = "Nearby on LAN")
                }
                items(nearbyUnsaved, key = { "${it.host}:${it.port}" }) { mac ->
                    NearbyMacRow(
                        mac = mac,
                        onClick = { onPairNearbyMac(mac) }
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DeckColors.Hairline)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            QuietFooterAction(label = "Pair another Mac", onClick = onOpenManualPairing)
            QuietFooterAction(label = "Preview demo", onClick = onDemoMode, muted = true)
        }
    }
}

@Composable
private fun EmptyLauncherStage(
    nearbyUnsaved: List<DiscoveredMac>,
    onPairNearbyMac: (DiscoveredMac) -> Unit,
    onOpenManualPairing: () -> Unit,
    onDemoMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.weight(0.75f))

        MacHardwareVisual(
            chipLabel = "STANDBY",
            liveOnLan = nearbyUnsaved.isNotEmpty(),
            isConnecting = false,
            height = 200.dp,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Connect your Mac",
            color = DeckColors.InkPrimary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.SemiBold,
            fontSize = 24.sp,
            letterSpacing = (-0.4).sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Pair once with the 6-digit PIN from your Mac menu bar. After that, PhoneDeck connects over USB first and falls back to LAN automatically.",
            color = DeckColors.InkSecondary,
            fontFamily = DeckFonts.Interface,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        )

        if (nearbyUnsaved.isNotEmpty()) {
            Spacer(modifier = Modifier.height(20.dp))
            SectionCaption(label = "Found on your network")
            nearbyUnsaved.take(2).forEach { mac ->
                NearbyMacRow(mac = mac, onClick = { onPairNearbyMac(mac) })
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        PrimaryConnectButton(
            label = "Pair with Mac",
            isConnecting = false,
            onClick = onOpenManualPairing,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.weight(1f))

        QuietFooterAction(label = "Preview demo", onClick = onDemoMode, muted = true)
    }
}

/**
 * Sculptural anodized MacBook silhouette + live signal-bridge visual built on Canvas.
 * Carries the visual weight of the screen with real light, bevels, and restrained dot-matrix craft.
 */
@Composable
private fun MacHardwareVisual(
    chipLabel: String,
    liveOnLan: Boolean,
    isConnecting: Boolean,
    height: Dp,
    modifier: Modifier = Modifier
) {
    val pulseTransition = rememberInfiniteTransition(label = "signalPulse")
    val pulsePos by pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulsePos"
    )

    Box(
        modifier = modifier.height(height),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // MacBook lid geometry centered cleanly in the stage
            val lidW = (w * 0.84f).coerceAtMost(h * 1.48f)
            val lidH = lidW * 0.63f
            val lidX = (w - lidW) / 2f
            val lidY = (h - lidH - 22.dp.toPx()) / 2f
            val lidRadius = 16.dp.toPx()

            // Outer machined anodized aluminum chassis
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF2B2B33), Color(0xFF141418), Color(0xFF0C0C0F)),
                    startY = lidY,
                    endY = lidY + lidH
                ),
                topLeft = Offset(lidX, lidY),
                size = Size(lidW, lidH),
                cornerRadius = CornerRadius(lidRadius, lidRadius)
            )
            // Crisp specular top bezel rim
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0x55FFFFFF), Color(0x18FFFFFF), Color(0x0CFFFFFF)),
                    startY = lidY,
                    endY = lidY + lidH
                ),
                topLeft = Offset(lidX, lidY),
                size = Size(lidW, lidH),
                cornerRadius = CornerRadius(lidRadius, lidRadius),
                style = Stroke(width = 1.2.dp.toPx())
            )

            // Recessed matte OLED screen well
            val bezel = 9.dp.toPx()
            val scrX = lidX + bezel
            val scrY = lidY + bezel
            val scrW = lidW - bezel * 2f
            val scrH = lidH - bezel * 2f
            val scrRadius = 9.dp.toPx()
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF0A0A0D), Color(0xFF050507)),
                    startY = scrY,
                    endY = scrY + scrH
                ),
                topLeft = Offset(scrX, scrY),
                size = Size(scrW, scrH),
                cornerRadius = CornerRadius(scrRadius, scrRadius)
            )

            // Subtle camera notch tick at top center
            val notchW = scrW * 0.14f
            val notchH = 5.dp.toPx()
            drawRoundRect(
                color = Color(0xFF141418),
                topLeft = Offset(scrX + (scrW - notchW) / 2f, scrY),
                size = Size(notchW, notchH),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            )

            // Precision micro-dot grid inside the screen well
            val step = 11.dp.toPx()
            val dotR = 0.85.dp.toPx()
            var dy = scrY + step * 1.1f
            while (dy < scrY + scrH - step * 0.7f) {
                var dx = scrX + step
                while (dx < scrX + scrW - step * 0.7f) {
                    drawCircle(
                        color = Color(0xFF1E1E25),
                        radius = dotR,
                        center = Offset(dx, dy)
                    )
                    dx += step
                }
                dy += step
            }

            // Corner instrument framing ticks inside the display
            val tickLen = 7.dp.toPx()
            val tickInset = 10.dp.toPx()
            val tickColor = Color(0xFF34343D)
            val tickStroke = 1.dp.toPx()
            // Top-left
            drawLine(tickColor, Offset(scrX + tickInset, scrY + tickInset), Offset(scrX + tickInset + tickLen, scrY + tickInset), tickStroke)
            drawLine(tickColor, Offset(scrX + tickInset, scrY + tickInset), Offset(scrX + tickInset, scrY + tickInset + tickLen), tickStroke)
            // Bottom-right
            val brX = scrX + scrW - tickInset
            val brY = scrY + scrH - tickInset
            drawLine(tickColor, Offset(brX, brY), Offset(brX - tickLen, brY), tickStroke)
            drawLine(tickColor, Offset(brX, brY), Offset(brX, brY - tickLen), tickStroke)

            // Live LED status indicator in top-right of display
            val ledColor = when {
                isConnecting -> DeckColors.SignalRed
                liveOnLan -> DeckColors.SemanticPositive
                else -> Color(0xFF454550)
            }
            drawCircle(
                color = ledColor,
                radius = 3.2.dp.toPx(),
                center = Offset(scrX + scrW - tickInset - 2.dp.toPx(), scrY + tickInset + 2.dp.toPx())
            )

            // Sculpted aluminum base lip beneath the lid
            val baseW = lidW * 1.10f
            val baseH = 9.dp.toPx()
            val baseX = (w - baseW) / 2f
            val baseY = lidY + lidH + 3.dp.toPx()
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF3A3A44), Color(0xFF1C1C22), Color(0xFF0E0E12)),
                    startY = baseY,
                    endY = baseY + baseH
                ),
                topLeft = Offset(baseX, baseY),
                size = Size(baseW, baseH),
                cornerRadius = CornerRadius(4.5.dp.toPx(), 4.5.dp.toPx())
            )
            // Center thumb-scoop indent on base lip
            val scoopW = baseW * 0.16f
            drawRoundRect(
                color = Color(0xFF0D0D10),
                topLeft = Offset((w - scoopW) / 2f, baseY),
                size = Size(scoopW, 3.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )

            // Signal-link trace below base (subtle hardware cable/link line)
            val traceY = baseY + baseH + 14.dp.toPx()
            val traceW = lidW * 0.42f
            val traceStart = (w - traceW) / 2f
            val traceEnd = traceStart + traceW
            drawLine(
                color = DeckColors.HairlineStrong,
                start = Offset(traceStart, traceY),
                end = Offset(traceEnd, traceY),
                strokeWidth = 1.dp.toPx()
            )
            drawCircle(color = DeckColors.InkMuted, radius = 2.dp.toPx(), center = Offset(traceStart, traceY))
            drawCircle(
                color = if (liveOnLan) DeckColors.SemanticPositive else DeckColors.InkMuted,
                radius = 2.dp.toPx(),
                center = Offset(traceEnd, traceY)
            )

            if (isConnecting) {
                val px = traceStart + traceW * pulsePos
                drawCircle(
                    color = DeckColors.SignalRed,
                    radius = 3.5.dp.toPx(),
                    center = Offset(px, traceY)
                )
            }
        }

        // Centered dot-matrix silicon readout inside the screen well
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(bottom = 18.dp)
        ) {
            DotMatrixText(
                text = chipLabel,
                dotSize = if (height >= 200.dp) 3.2.dp else 2.5.dp,
                dotGap = if (height >= 200.dp) 1.5.dp else 1.2.dp,
                litColor = DeckColors.InkPrimary,
                unlitColor = DeckColors.DotDim.copy(alpha = 0.55f)
            )
        }
    }
}

@Composable
private fun PrimaryConnectButton(
    label: String,
    isConnecting: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .height(54.dp)
            .clip(shape)
            .background(if (isConnecting) DeckColors.SurfaceRaised else DeckColors.SurfaceInverted)
            .border(
                width = 1.dp,
                color = if (isConnecting) DeckColors.SignalRed else Color.Transparent,
                shape = shape
            )
            .clickable(enabled = !isConnecting, onClick = onClick)
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isConnecting) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = DeckColors.SignalRed,
                trackColor = DeckColors.Hairline
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        Text(
            text = label,
            color = if (isConnecting) DeckColors.InkPrimary else DeckColors.Canvas,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SectionCaption(label: String) {
    Text(
        text = label,
        color = DeckColors.InkMuted,
        fontFamily = DeckFonts.Interface,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    )
}

@Composable
private fun SecondaryDeviceRow(
    title: String,
    subtitle: String,
    trailingMeta: String,
    liveDotColor: Color,
    isConnecting: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DeckColors.Hairline)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !isConnecting, onClick = onClick)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(liveDotColor)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = DeckColors.InkMuted,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isConnecting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = DeckColors.SignalRed,
                    trackColor = DeckColors.Hairline
                )
            } else {
                Text(
                    text = trailingMeta,
                    color = DeckColors.InkMuted,
                    style = TextStyle(
                        fontFamily = DeckFonts.Mono,
                        fontSize = 11.sp,
                        fontFeatureSettings = "tnum"
                    )
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onRemove),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "×",
                        color = DeckColors.InkMuted,
                        fontFamily = DeckFonts.Mono,
                        fontSize = 15.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun NearbyMacRow(
    mac: DiscoveredMac,
    onClick: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DeckColors.Hairline)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(DeckColors.SemanticPositive)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = mac.name,
                    color = DeckColors.InkPrimary,
                    fontFamily = DeckFonts.Interface,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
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
            Text(
                text = "Pair",
                color = DeckColors.InkPrimary,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun InlineNotice(text: String, isError: Boolean) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .border(
                1.dp,
                if (isError) DeckColors.SignalRed.copy(alpha = 0.6f) else DeckColors.Hairline,
                shape
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (isError) DeckColors.SignalRed else DeckColors.InkPrimary)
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

@Composable
private fun QuietFooterAction(
    label: String,
    onClick: () -> Unit,
    muted: Boolean = false
) {
    Text(
        text = label,
        color = if (muted) DeckColors.InkMuted else DeckColors.InkSecondary,
        fontFamily = DeckFonts.Interface,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp)
    )
}

private fun shortChipLabel(chipName: String): String {
    val cleaned = chipName
        .replace("Apple ", "", ignoreCase = true)
        .trim()
        .uppercase()
    if (cleaned.isEmpty()) return "MAC"
    return cleaned.take(9)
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
