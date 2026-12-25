package com.phonedeck.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonedeck.app.data.transport.TelemetryFrame
import com.phonedeck.app.ui.theme.DeckColors
import com.phonedeck.app.ui.theme.DeckFonts
import com.phonedeck.app.ui.theme.PhoneDeckTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive

/**
 * Isolated Nothing / Dot-Matrix Apple Silicon telemetry module:
 * Collects TelemetryFrame in its own scope so 4Hz updates never recompose surrounding Deck keycaps.
 */
@Composable
fun BtopTelemetryCockpit(
    telemetryFlow: StateFlow<TelemetryFrame>,
    chipName: String,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val frameState = telemetryFlow.collectAsStateWithLifecycle()
    BtopTelemetryCockpitContent(
        frameState = frameState,
        chipName = chipName,
        compact = compact,
        modifier = modifier
    )
}

@Composable
fun BtopTelemetryCockpitContent(
    frameState: State<TelemetryFrame>,
    chipName: String,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val smoothCpu = remember { mutableFloatStateOf(frameState.value.latest.cpuTotalPct.toFloat()) }
    val smoothRam = remember { mutableFloatStateOf(ramPercent(frameState.value)) }

    LaunchedEffect(Unit) {
        while (isActive) {
            withFrameNanos {
                val target = frameState.value
                val diffCpu = target.latest.cpuTotalPct.toFloat() - smoothCpu.floatValue
                val diffRam = ramPercent(target) - smoothRam.floatValue
                if (abs(diffCpu) > 0.05f) smoothCpu.floatValue += diffCpu * 0.16f
                if (abs(diffRam) > 0.05f) smoothRam.floatValue += diffRam * 0.14f
            }
        }
    }

    val shape = RoundedCornerShape(14.dp)
    if (compact) {
        val sample = frameState.value.latest
        val cpuInt = sample.cpuTotalPct.toInt().coerceIn(0, 100)
        val gpuInt = sample.gpuUtilPct.toInt().coerceIn(0, 100)
        val ramGb = sample.ramUsedBytes.toDouble() / 1_073_741_824.0
        val ramTotalGb = (sample.ramTotalBytes.toDouble() / 1_073_741_824.0).coerceAtLeast(1.0)
        val ramRatio = (ramGb / ramTotalGb).toFloat().coerceIn(0f, 1f)
        val batPct = sample.batteryPct.coerceIn(0, 100)

        Row(
            modifier = modifier
                .height(54.dp)
                .clip(shape)
                .background(DeckColors.SurfaceRecessed)
                .border(1.dp, DeckColors.Hairline, shape),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompactInstrumentCell(
                label = "CPU",
                value = "$cpuInt%",
                fillFraction = cpuInt / 100f,
                accentColor = if (cpuInt >= 75) DeckColors.SignalRed else DeckColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CompactInstrumentDivider()
            CompactInstrumentCell(
                label = "MEM",
                value = String.format("%.1fG", ramGb),
                fillFraction = ramRatio,
                accentColor = if (sample.ramPressure == "critical") DeckColors.SignalRed else DeckColors.InkPrimary,
                modifier = Modifier.weight(1.1f)
            )
            CompactInstrumentDivider()
            CompactInstrumentCell(
                label = "GPU",
                value = "$gpuInt%",
                fillFraction = gpuInt / 100f,
                accentColor = DeckColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CompactInstrumentDivider()
            CompactInstrumentCell(
                label = if (sample.batteryCharging) "CHG" else "BAT",
                value = "$batPct%",
                fillFraction = batPct / 100f,
                accentColor = if (batPct <= 15 && !sample.batteryCharging) DeckColors.SignalRed else DeckColors.SemanticPositive,
                modifier = Modifier.weight(1f)
            )
        }
        return
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(DeckColors.SurfaceRecessed)
            .dotMatrixBackdrop(spacing = 11.dp, dotRadius = 0.75.dp)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        InstrumentHeader(chipName = chipName, frameState = frameState)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.35f),
            contentAlignment = Alignment.Center
        ) {
            DotMatrixRadialGauge(
                smoothCpu = smoothCpu,
                smoothRam = smoothRam,
                frameState = frameState,
                modifier = Modifier.fillMaxSize(0.95f)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DeckColors.Hairline)
        )
        Spacer(modifier = Modifier.height(6.dp))
        MetricSummaryRow(frameState = frameState)
        Spacer(modifier = Modifier.height(6.dp))
        DottedCoreMatrixStrip(
            frameState = frameState,
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
        )
        Spacer(modifier = Modifier.height(6.dp))
        TelemetryWaveformPlot(
            frameState = frameState,
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
        )
        Spacer(modifier = Modifier.height(6.dp))
        BatteryStatusRow(frameState = frameState)
    }
}

@Composable
private fun CompactInstrumentDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(26.dp)
            .background(DeckColors.Hairline)
    )
}

@Composable
private fun CompactInstrumentCell(
    label: String,
    value: String,
    fillFraction: Float,
    accentColor: Color,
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
                fontSize = 8.5.sp,
                letterSpacing = 0.6.sp
            )
        )
        Text(
            text = value,
            color = DeckColors.InkPrimary,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                fontFeatureSettings = "tnum"
            )
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.68f)
                .height(2.dp)
                .clip(CircleShape)
                .background(DeckColors.DotDim)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fillFraction.coerceIn(0.06f, 1f))
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(accentColor)
            )
        }
    }
}

@Composable
private fun InstrumentHeader(chipName: String, frameState: State<TelemetryFrame>) {
    val state = frameState.value.latest.thermalState
    val thermalLabel = when (state) {
        "critical" -> "CRIT"
        "serious" -> "WARM"
        "fair" -> "FAIR"
        else -> "NOM"
    }
    val dotColor = when (state) {
        "critical" -> DeckColors.SignalRed
        "serious" -> DeckColors.SemanticCaution
        else -> DeckColors.SemanticPositive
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
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(DeckColors.SignalRed)
            )
            Text(
                text = chipName.removePrefix("Apple ").uppercase(),
                color = DeckColors.InkPrimary,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp,
                    letterSpacing = 0.6.sp
                )
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = thermalLabel,
                color = DeckColors.InkMuted,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontWeight = FontWeight.Normal,
                    fontSize = 10.sp,
                    fontFeatureSettings = "tnum"
                )
            )
        }
    }
}

/**
 * Nothing OS–inspired discrete 36-dot Glyph ring + 5x7 LED dot-matrix CPU readout.
 */
@Composable
private fun DotMatrixRadialGauge(
    smoothCpu: State<Float>,
    smoothRam: State<Float>,
    frameState: State<TelemetryFrame>,
    modifier: Modifier = Modifier
) {
    val cpuInt = frameState.value.latest.cpuTotalPct.toInt().coerceIn(0, 100)
    val highLoad = cpuInt >= 75

    Box(
        modifier = modifier.drawWithCache {
            val outerDots = 36
            val innerDots = 24
            val startDeg = 135.0
            val sweepDeg = 270.0
            val unlitColor = DeckColors.DotDim
            val litWhite = DeckColors.InkPrimary
            val litRed = DeckColors.SignalRed
            val ramLit = DeckColors.InkMuted

            onDrawBehind {
                val minDim = min(size.width, size.height)
                val cx = size.width / 2f
                val cy = size.height / 2f
                val outerR = minDim * 0.45f
                val innerR = minDim * 0.36f
                val outerDotR = (minDim * 0.019f).coerceAtLeast(1.8f)
                val innerDotR = (minDim * 0.012f).coerceAtLeast(1.2f)

                val cpuFrac = smoothCpu.value.coerceIn(0f, 100f) / 100f
                val ramFrac = smoothRam.value.coerceIn(0f, 100f) / 100f

                drawDottedRing(
                    cx = cx,
                    cy = cy,
                    radius = outerR,
                    dotCount = outerDots,
                    dotRadius = outerDotR,
                    startDeg = startDeg,
                    sweepDeg = sweepDeg,
                    fraction = cpuFrac,
                    baseLit = litWhite,
                    peakLit = litRed,
                    peakThreshold = 0.72f,
                    unlit = unlitColor
                )
                drawDottedRing(
                    cx = cx,
                    cy = cy,
                    radius = innerR,
                    dotCount = innerDots,
                    dotRadius = innerDotR,
                    startDeg = startDeg,
                    sweepDeg = sweepDeg,
                    fraction = ramFrac,
                    baseLit = ramLit,
                    peakLit = ramLit,
                    peakThreshold = 1.1f,
                    unlit = unlitColor.copy(alpha = 0.65f)
                )
            }
        },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            DotMatrixText(
                text = "$cpuInt%",
                dotSize = 2.6.dp,
                dotGap = 1.3.dp,
                litColor = if (highLoad) DeckColors.SignalRed else DeckColors.InkPrimary,
                unlitColor = DeckColors.DotDim.copy(alpha = 0.7f)
            )
            Text(
                text = "CPU LOAD",
                color = DeckColors.InkMuted,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontSize = 9.sp,
                    letterSpacing = 0.8.sp
                )
            )
        }
    }
}

private fun DrawScope.drawDottedRing(
    cx: Float,
    cy: Float,
    radius: Float,
    dotCount: Int,
    dotRadius: Float,
    startDeg: Double,
    sweepDeg: Double,
    fraction: Float,
    baseLit: Color,
    peakLit: Color,
    peakThreshold: Float,
    unlit: Color
) {
    val litCount = (dotCount * fraction).toInt().coerceIn(0, dotCount)
    for (i in 0 until dotCount) {
        val t = i.toDouble() / (dotCount - 1).coerceAtLeast(1)
        val angleRad = (startDeg + sweepDeg * t) * PI / 180.0
        val x = cx + (radius * cos(angleRad)).toFloat()
        val y = cy + (radius * sin(angleRad)).toFloat()
        val isLit = i < litCount
        val color = when {
            !isLit -> unlit
            t >= peakThreshold -> peakLit
            else -> baseLit
        }
        drawCircle(color = color, radius = dotRadius, center = Offset(x, y))
    }
}

@Composable
private fun MetricSummaryRow(frameState: State<TelemetryFrame>) {
    val t = frameState.value.latest
    val usedGb = t.ramUsedBytes / 1_073_741_824.0
    val totalGb = (t.ramTotalBytes / 1_073_741_824.0).coerceAtLeast(1.0)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        MetricColumn("CPU", "${t.cpuTotalPct.toInt()}%", if (t.cpuTotalPct >= 75.0) DeckColors.SignalRed else DeckColors.InkPrimary)
        Box(modifier = Modifier.width(1.dp).height(20.dp).background(DeckColors.Hairline))
        MetricColumn("MEM", String.format("%.1f/%.0fG", usedGb, totalGb), DeckColors.InkPrimary)
        Box(modifier = Modifier.width(1.dp).height(20.dp).background(DeckColors.Hairline))
        MetricColumn("GPU", "${t.gpuUtilPct.toInt()}%", DeckColors.InkSecondary)
    }
}

@Composable
private fun MetricColumn(label: String, value: String, valueColor: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            color = DeckColors.InkMuted,
            style = TextStyle(fontFamily = DeckFonts.Mono, fontSize = 9.sp, letterSpacing = 0.6.sp)
        )
        Text(
            text = value,
            color = valueColor,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                fontFeatureSettings = "tnum"
            )
        )
    }
}

/**
 * Discrete LED dot-column core equalizer (5 stacked circular LEDs per Apple Silicon P/E core).
 */
@Composable
private fun DottedCoreMatrixStrip(
    frameState: State<TelemetryFrame>,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(DeckColors.Canvas)
            .border(1.dp, DeckColors.Hairline, RoundedCornerShape(6.dp))
            .drawWithCache {
                val rows = 5
                val unlit = DeckColors.DotDim
                val pLit = DeckColors.InkPrimary
                val eLit = DeckColors.InkSecondary
                val hot = DeckColors.SignalRed

                onDrawBehind {
                    val latest = frameState.value.latest
                    val pCores = latest.pCoreLoads
                    val eCores = latest.eCoreLoads
                    val total = pCores.size + eCores.size
                    if (total == 0) return@onDrawBehind

                    val padX = 5.dp.toPx()
                    val padY = 4.dp.toPx()
                    val splitGap = if (pCores.isNotEmpty() && eCores.isNotEmpty()) 6.dp.toPx() else 0f
                    val usableW = size.width - padX * 2 - splitGap
                    val colPitch = usableW / total
                    val rowPitch = (size.height - padY * 2) / rows
                    val dotR = (min(colPitch, rowPitch) * 0.34f).coerceIn(1.2f, 2.6f)

                    fun drawCoreCol(cx: Float, loadPct: Double, litColor: Color) {
                        val litRows = ((loadPct.coerceIn(0.0, 100.0) / 100.0) * rows).toInt().coerceIn(0, rows)
                        for (r in 0 until rows) {
                            val cy = size.height - padY - (r + 0.5f) * rowPitch
                            val lit = r < litRows
                            val color = when {
                                !lit -> unlit
                                r == rows - 1 && loadPct >= 82.0 -> hot
                                else -> litColor
                            }
                            drawCircle(color = color, radius = dotR, center = Offset(cx, cy))
                        }
                    }

                    var x = padX + colPitch * 0.5f
                    pCores.forEach { load ->
                        drawCoreCol(x, load, pLit)
                        x += colPitch
                    }
                    x += splitGap
                    eCores.forEach { load ->
                        drawCoreCol(x, load, eLit)
                        x += colPitch
                    }
                }
            }
    )
}

@Composable
private fun TelemetryWaveformPlot(
    frameState: State<TelemetryFrame>,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(DeckColors.Canvas)
            .border(1.dp, DeckColors.Hairline, RoundedCornerShape(6.dp))
            .drawWithCache {
                val cpuPath = Path()
                val gpuPath = Path()
                val dotGrid = DeckColors.DotDim
                val strokeCpu = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
                val strokeGpu = Stroke(width = 1.0.dp.toPx(), cap = StrokeCap.Round)

                onDrawBehind {
                    val frame = frameState.value
                    val count = TelemetryFrame.HISTORY_CAPACITY
                    val w = size.width
                    val h = size.height

                    // Subtle instrument dot-grid ticks
                    val cols = 12
                    val rows = 3
                    for (r in 1..rows) {
                        val gy = h * (r.toFloat() / (rows + 1))
                        for (c in 1 until cols) {
                            val gx = w * (c.toFloat() / cols)
                            drawCircle(dotGrid, radius = 1f, center = Offset(gx, gy))
                        }
                    }

                    cpuPath.rewind()
                    gpuPath.rewind()

                    val stepX = w / (count - 1).coerceAtLeast(1)
                    val startIdx = frame.writeIndex
                    var lastCpuY = h * 0.5f

                    for (i in 0 until count) {
                        val ringIdx = (startIdx + i) % count
                        val x = i * stepX
                        val cpuY = h - (frame.cpuHistory[ringIdx] / 100f) * (h - 8f) - 4f
                        val gpuY = h - (frame.gpuHistory[ringIdx] / 100f) * (h - 8f) - 4f
                        lastCpuY = cpuY

                        if (i == 0) {
                            cpuPath.moveTo(x, cpuY)
                            gpuPath.moveTo(x, gpuY)
                        } else {
                            cpuPath.lineTo(x, cpuY)
                            gpuPath.lineTo(x, gpuY)
                        }
                    }

                    drawPath(gpuPath, color = DeckColors.InkMuted.copy(alpha = 0.7f), style = strokeGpu)
                    drawPath(cpuPath, color = DeckColors.SignalRed, style = strokeCpu)
                    drawCircle(
                        color = DeckColors.InkPrimary,
                        radius = 2.4.dp.toPx(),
                        center = Offset(w - 2.dp.toPx(), lastCpuY)
                    )
                }
            }
    )
}

@Composable
private fun BatteryStatusRow(frameState: State<TelemetryFrame>) {
    val t = frameState.value.latest
    val batColor = when {
        t.batteryPct <= 15 && !t.batteryCharging -> DeckColors.SignalRed
        t.batteryCharging -> DeckColors.SemanticPositive
        else -> DeckColors.InkSecondary
    }
    val timeLabel = if (t.batteryMinutesLeft > 0) {
        "${t.batteryMinutesLeft / 60}h${(t.batteryMinutesLeft % 60).toString().padStart(2, '0')}m"
    } else {
        if (t.batteryCharging) "AC" else "—"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (t.batteryCharging) "CHG ${t.batteryPct}%" else "BAT ${t.batteryPct}%",
            color = batColor,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 10.sp,
                fontFeatureSettings = "tnum"
            )
        )
        Text(
            text = String.format("%.1fW · %s", t.batteryWatts, timeLabel),
            color = DeckColors.InkMuted,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Normal,
                fontSize = 10.sp,
                fontFeatureSettings = "tnum"
            )
        )
    }
}

private fun ramPercent(frame: TelemetryFrame): Float {
    val total = frame.latest.ramTotalBytes.coerceAtLeast(1L)
    return ((frame.latest.ramUsedBytes.toDouble() / total.toDouble()) * 100.0).toFloat().coerceIn(0f, 100f)
}

@Preview(widthDp = 240, heightDp = 340, backgroundColor = 0xFF000000, showBackground = true)
@Composable
fun BtopTelemetryDialPreview() {
    PhoneDeckTheme {
        val state = remember { mutableStateOf(TelemetryFrame()) }
        BtopTelemetryCockpitContent(
            frameState = state,
            chipName = "Apple M3 Pro",
            compact = false,
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
        )
    }
}
