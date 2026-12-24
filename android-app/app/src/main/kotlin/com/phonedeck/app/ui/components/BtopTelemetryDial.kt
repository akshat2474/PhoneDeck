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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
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
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive

/**
 * Isolated Apple Silicon telemetry instrument: collects TelemetryFrame in its own scope
 * so 4Hz updates never recompose the surrounding DeckScreen or keycaps.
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
    val smoothGpu = remember { mutableFloatStateOf(frameState.value.latest.gpuUtilPct.toFloat()) }

    LaunchedEffect(Unit) {
        while (isActive) {
            withFrameNanos {
                val target = frameState.value
                val diffCpu = target.latest.cpuTotalPct.toFloat() - smoothCpu.floatValue
                val diffRam = ramPercent(target) - smoothRam.floatValue
                val diffGpu = target.latest.gpuUtilPct.toFloat() - smoothGpu.floatValue
                if (abs(diffCpu) > 0.05f) smoothCpu.floatValue += diffCpu * 0.14f
                if (abs(diffRam) > 0.05f) smoothRam.floatValue += diffRam * 0.12f
                if (abs(diffGpu) > 0.05f) smoothGpu.floatValue += diffGpu * 0.14f
            }
        }
    }

    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(DeckColors.Surface)
            .border(1.dp, DeckColors.Hairline, shape)
            .padding(if (compact) 12.dp else 16.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        InstrumentHeader(chipName = chipName, frameState = frameState)

        if (compact) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PrecisionArcGauge(
                    smoothCpu = smoothCpu,
                    smoothRam = smoothRam,
                    smoothGpu = smoothGpu,
                    frameState = frameState,
                    modifier = Modifier.size(100.dp)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    CoreEqualizerStrip(
                        frameState = frameState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                    )
                    TelemetrySparkline(
                        frameState = frameState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    )
                    BatteryStatusRow(frameState = frameState)
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1.3f),
                contentAlignment = Alignment.Center
            ) {
                PrecisionArcGauge(
                    smoothCpu = smoothCpu,
                    smoothRam = smoothRam,
                    smoothGpu = smoothGpu,
                    frameState = frameState,
                    modifier = Modifier.fillMaxSize(0.92f)
                )
            }

            MetricSummaryRow(frameState = frameState)
            Spacer(modifier = Modifier.height(8.dp))
            CoreEqualizerStrip(
                frameState = frameState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            TelemetrySparkline(
                frameState = frameState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            BatteryStatusRow(frameState = frameState)
        }
    }
}

@Composable
private fun InstrumentHeader(chipName: String, frameState: State<TelemetryFrame>) {
    val thermal = frameState.value.latest.thermalState.replaceFirstChar { it.uppercase() }
    val thermalColor = when (frameState.value.latest.thermalState) {
        "critical" -> DeckColors.SemanticNegative
        "serious" -> DeckColors.SemanticCaution
        else -> DeckColors.InkMuted
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = chipName.removePrefix("Apple "),
            color = DeckColors.InkSecondary,
            fontFamily = DeckFonts.Interface,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp
        )
        Text(
            text = thermal,
            color = thermalColor,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Normal,
                fontSize = 11.sp,
                fontFeatureSettings = "tnum"
            )
        )
    }
}

/**
 * Un-glowing precision concentric arc instrument:
 * Ember accent leads on CPU; RAM and GPU step down quietly in neutral tones.
 */
@Composable
private fun PrecisionArcGauge(
    smoothCpu: State<Float>,
    smoothRam: State<Float>,
    smoothGpu: State<Float>,
    frameState: State<TelemetryFrame>,
    modifier: Modifier = Modifier
) {
    val latest = frameState.value.latest
    Box(
        modifier = modifier.drawWithCache {
            val strokeCpu = size.minDimension * 0.052f
            val strokeRam = size.minDimension * 0.040f
            val strokeGpu = size.minDimension * 0.032f
            val trackColor = Color(0xFF212022)
            val cpuColor = DeckColors.Ember
            val ramColor = DeckColors.InkPrimary.copy(alpha = 0.72f)
            val gpuColor = DeckColors.InkMuted
            val startAngle = 135f
            val maxSweep = 270f

            onDrawBehind {
                val cpu = smoothCpu.value.coerceIn(0f, 100f)
                val ram = smoothRam.value.coerceIn(0f, 100f)
                val gpu = smoothGpu.value.coerceIn(0f, 100f)

                val minDim = min(size.width, size.height)
                val cx = size.width / 2f
                val cy = size.height / 2f

                drawHairlineArc(cx, cy, minDim * 0.44f, strokeCpu, startAngle, maxSweep, cpu / 100f, cpuColor, trackColor)
                drawHairlineArc(cx, cy, minDim * 0.35f, strokeRam, startAngle, maxSweep, ram / 100f, ramColor, trackColor)
                drawHairlineArc(cx, cy, minDim * 0.27f, strokeGpu, startAngle, maxSweep, gpu / 100f, gpuColor, trackColor)
            }
        },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "${latest.cpuTotalPct.toInt()}%",
                color = DeckColors.InkPrimary,
                style = TextStyle(
                    fontFamily = DeckFonts.Mono,
                    fontWeight = FontWeight.Medium,
                    fontSize = 22.sp,
                    fontFeatureSettings = "tnum"
                )
            )
            Text(
                text = "Cpu",
                color = DeckColors.InkMuted,
                fontFamily = DeckFonts.Interface,
                fontWeight = FontWeight.Normal,
                fontSize = 11.sp
            )
        }
    }
}

private fun DrawScope.drawHairlineArc(
    cx: Float,
    cy: Float,
    radius: Float,
    strokeWidth: Float,
    startAngle: Float,
    maxSweep: Float,
    fraction: Float,
    color: Color,
    trackColor: Color
) {
    val topLeft = Offset(cx - radius, cy - radius)
    val arcSize = Size(radius * 2f, radius * 2f)
    val sweep = maxSweep * fraction.coerceIn(0.015f, 1f)

    drawArc(
        color = trackColor,
        startAngle = startAngle,
        sweepAngle = maxSweep,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
    )
    drawArc(
        color = color,
        startAngle = startAngle,
        sweepAngle = sweep,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
    )
}

@Composable
private fun MetricSummaryRow(frameState: State<TelemetryFrame>) {
    val t = frameState.value.latest
    val usedGb = t.ramUsedBytes / 1_073_741_824.0
    val totalGb = (t.ramTotalBytes / 1_073_741_824.0).coerceAtLeast(1.0)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        MetricColumn("Cpu", "${t.cpuTotalPct.toInt()}%", DeckColors.Ember)
        MetricColumn("Memory", String.format("%.1f/%.0f GB", usedGb, totalGb), DeckColors.InkPrimary)
        MetricColumn("Gpu", "${t.gpuUtilPct.toInt()}%", DeckColors.InkSecondary)
    }
}

@Composable
private fun MetricColumn(label: String, value: String, valueColor: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            color = DeckColors.InkMuted,
            fontFamily = DeckFonts.Interface,
            fontSize = 11.sp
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

@Composable
private fun CoreEqualizerStrip(
    frameState: State<TelemetryFrame>,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, RoundedCornerShape(8.dp))
            .drawWithCache {
                val trackColor = Color(0xFF1E1D1F)
                val pCoreInk = DeckColors.InkPrimary.copy(alpha = 0.85f)
                val eCoreInk = DeckColors.InkSecondary.copy(alpha = 0.65f)
                val hotInk = DeckColors.Ember

                onDrawBehind {
                    val latest = frameState.value.latest
                    val pCores = latest.pCoreLoads
                    val eCores = latest.eCoreLoads
                    val total = pCores.size + eCores.size
                    if (total == 0) return@onDrawBehind

                    val pad = 4.dp.toPx()
                    val gap = 3.dp.toPx()
                    val splitGap = 8.dp.toPx()
                    val extraGap = if (pCores.isNotEmpty() && eCores.isNotEmpty()) splitGap else 0f
                    val usableW = size.width - pad * 2 - gap * (total - 1) - extraGap
                    val barW = (usableW / total).coerceAtLeast(2f)
                    val maxH = size.height - pad * 2
                    var x = pad

                    pCores.forEach { load ->
                        drawCoreBar(x, pad, barW, maxH, load.toFloat(), pCoreInk, hotInk, trackColor)
                        x += barW + gap
                    }
                    if (extraGap > 0f) x += splitGap
                    eCores.forEach { load ->
                        drawCoreBar(x, pad, barW, maxH, load.toFloat(), eCoreInk, hotInk, trackColor)
                        x += barW + gap
                    }
                }
            }
    )
}

private fun DrawScope.drawCoreBar(
    x: Float,
    topPad: Float,
    width: Float,
    maxHeight: Float,
    loadPct: Float,
    baseColor: Color,
    hotColor: Color,
    trackColor: Color
) {
    val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
    drawRoundRect(
        color = trackColor,
        topLeft = Offset(x, topPad),
        size = Size(width, maxHeight),
        cornerRadius = radius
    )
    val fillH = maxHeight * (loadPct.coerceIn(6f, 100f) / 100f)
    drawRoundRect(
        color = if (loadPct >= 85f) hotColor else baseColor,
        topLeft = Offset(x, topPad + (maxHeight - fillH)),
        size = Size(width, fillH),
        cornerRadius = radius
    )
}

@Composable
private fun TelemetrySparkline(
    frameState: State<TelemetryFrame>,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(DeckColors.SurfaceRecessed)
            .border(1.dp, DeckColors.Hairline, RoundedCornerShape(8.dp))
            .drawWithCache {
                val cpuPath = Path()
                val cpuFillPath = Path()
                val gpuPath = Path()
                val gridColor = DeckColors.Hairline
                val cpuFill = Brush.verticalGradient(
                    colors = listOf(DeckColors.Ember.copy(alpha = 0.14f), Color.Transparent)
                )
                val strokeCpu = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                val strokeGpu = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round)

                onDrawBehind {
                    val frame = frameState.value
                    val count = TelemetryFrame.HISTORY_CAPACITY
                    val w = size.width
                    val h = size.height

                    drawLine(gridColor, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth = 1f)

                    cpuPath.rewind()
                    cpuFillPath.rewind()
                    gpuPath.rewind()

                    val stepX = w / (count - 1).coerceAtLeast(1)
                    val startIdx = frame.writeIndex

                    for (i in 0 until count) {
                        val ringIdx = (startIdx + i) % count
                        val x = i * stepX
                        val cpuY = h - (frame.cpuHistory[ringIdx] / 100f) * (h - 8f) - 4f
                        val gpuY = h - (frame.gpuHistory[ringIdx] / 100f) * (h - 8f) - 4f

                        if (i == 0) {
                            cpuPath.moveTo(x, cpuY)
                            cpuFillPath.moveTo(x, h)
                            cpuFillPath.lineTo(x, cpuY)
                            gpuPath.moveTo(x, gpuY)
                        } else {
                            cpuPath.lineTo(x, cpuY)
                            cpuFillPath.lineTo(x, cpuY)
                            gpuPath.lineTo(x, gpuY)
                        }
                    }
                    cpuFillPath.lineTo(w, h)
                    cpuFillPath.close()

                    drawPath(cpuFillPath, brush = cpuFill)
                    drawPath(gpuPath, color = DeckColors.InkMuted.copy(alpha = 0.65f), style = strokeGpu)
                    drawPath(cpuPath, color = DeckColors.Ember, style = strokeCpu)
                }
            }
    )
}

@Composable
private fun BatteryStatusRow(frameState: State<TelemetryFrame>) {
    val t = frameState.value.latest
    val batColor = when {
        t.batteryPct <= 15 && !t.batteryCharging -> DeckColors.SemanticNegative
        t.batteryCharging -> DeckColors.SemanticPositive
        else -> DeckColors.InkSecondary
    }
    val timeLabel = if (t.batteryMinutesLeft > 0) {
        "${t.batteryMinutesLeft / 60}h ${(t.batteryMinutesLeft % 60).toString().padStart(2, '0')}m"
    } else {
        if (t.batteryCharging) "AC" else "—"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (t.batteryCharging) "Charging ${t.batteryPct}%" else "Battery ${t.batteryPct}%",
            color = batColor,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Normal,
                fontSize = 11.sp,
                fontFeatureSettings = "tnum"
            )
        )
        Text(
            text = String.format("%.1f W · %s", t.batteryWatts, timeLabel),
            color = DeckColors.InkMuted,
            style = TextStyle(
                fontFamily = DeckFonts.Mono,
                fontWeight = FontWeight.Normal,
                fontSize = 11.sp,
                fontFeatureSettings = "tnum"
            )
        )
    }
}

private fun ramPercent(frame: TelemetryFrame): Float {
    val total = frame.latest.ramTotalBytes.coerceAtLeast(1L)
    return ((frame.latest.ramUsedBytes.toDouble() / total.toDouble()) * 100.0).toFloat().coerceIn(0f, 100f)
}

@Preview(widthDp = 240, heightDp = 340, backgroundColor = 0xFF0A0A0B, showBackground = true)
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
