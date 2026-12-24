package com.phonedeck.app.ui.components

import kotlin.math.min

data class ViewportTransform(
    val zoom: Float,
    val panX: Float,
    val panY: Float
)

data class VideoRectF(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

/**
 * Pure viewport coordinate & keyboard-centering math for MacScreenView.
 * Guarantees that any tapped Mac textbox (even at the bottom edge ny=0.95) centers cleanly
 * inside the visible region above the Android IME + floating typing bar, and that screen touches
 * invert accurately back to normalized Mac coordinates at any zoom/pan state.
 */
object ScreenViewportMath {
    fun computeBaseVideoRect(
        containerWidth: Float,
        containerHeight: Float,
        videoWidth: Int,
        videoHeight: Int
    ): VideoRectF {
        val cw = containerWidth.coerceAtLeast(1f)
        val ch = containerHeight.coerceAtLeast(1f)
        val vw = videoWidth.coerceAtLeast(1).toFloat()
        val vh = videoHeight.coerceAtLeast(1).toFloat()
        val scale = min(cw / vw, ch / vh)
        val drawW = vw * scale
        val drawH = vh * scale
        val left = (cw - drawW) / 2f
        val top = (ch - drawH) / 2f
        return VideoRectF(left = left, top = top, width = drawW, height = drawH)
    }

    fun screenToNormalized(
        screenX: Float,
        screenY: Float,
        containerWidth: Float,
        containerHeight: Float,
        videoWidth: Int,
        videoHeight: Int,
        zoom: Float,
        panX: Float,
        panY: Float
    ): Pair<Double, Double> {
        val cw = containerWidth.coerceAtLeast(1f)
        val ch = containerHeight.coerceAtLeast(1f)
        val cx = cw / 2f
        val cy = ch / 2f
        val safeZoom = zoom.coerceAtLeast(0.5f)
        val unzoomedX = (screenX - cx - panX) / safeZoom + cx
        val unzoomedY = (screenY - cy - panY) / safeZoom + cy
        val rect = computeBaseVideoRect(cw, ch, videoWidth, videoHeight)
        val nx = ((unzoomedX - rect.left) / rect.width.coerceAtLeast(1f)).toDouble().coerceIn(0.0, 1.0)
        val ny = ((unzoomedY - rect.top) / rect.height.coerceAtLeast(1f)).toDouble().coerceIn(0.0, 1.0)
        return nx to ny
    }

    fun normalizedToScreen(
        nx: Double,
        ny: Double,
        containerWidth: Float,
        containerHeight: Float,
        videoWidth: Int,
        videoHeight: Int,
        zoom: Float,
        panX: Float,
        panY: Float
    ): Pair<Float, Float> {
        val cw = containerWidth.coerceAtLeast(1f)
        val ch = containerHeight.coerceAtLeast(1f)
        val cx = cw / 2f
        val cy = ch / 2f
        val rect = computeBaseVideoRect(cw, ch, videoWidth, videoHeight)
        val baseX = rect.left + (nx.toFloat().coerceIn(0f, 1f) * rect.width)
        val baseY = rect.top + (ny.toFloat().coerceIn(0f, 1f) * rect.height)
        val sx = cx + (baseX - cx) * zoom + panX
        val sy = cy + (baseY - cy) * zoom + panY
        return sx to sy
    }

    fun clampPan(
        scale: Float,
        panX: Float,
        panY: Float,
        containerWidth: Float,
        containerHeight: Float
    ): Pair<Float, Float> {
        val maxX = ((containerWidth * (scale - 1f)) / 2f).coerceAtLeast(0f)
        val maxY = ((containerHeight * (scale - 1f)) / 2f).coerceAtLeast(0f)
        return panX.coerceIn(-maxX, maxX) to panY.coerceIn(-maxY, maxY)
    }

    /**
     * Computes exact (zoom, panX, panY) so the tapped Mac textbox at (targetNormX, targetNormY)
     * appears dead-center inside the unobstructed frame above the keyboard + floating bar.
     */
    fun computeKeyboardFocusTransform(
        targetNormX: Double,
        targetNormY: Double,
        containerWidth: Float,
        containerHeight: Float,
        videoWidth: Int,
        videoHeight: Int,
        keyboardCoveredBottomPx: Float,
        currentZoom: Float
    ): ViewportTransform {
        val cw = containerWidth.coerceAtLeast(1f)
        val ch = containerHeight.coerceAtLeast(1f)
        val cx = cw / 2f
        val cy = ch / 2f
        val targetZoom = currentZoom.coerceIn(1.45f, 2.4f)

        val visibleHeight = (ch - keyboardCoveredBottomPx).coerceAtLeast(ch * 0.18f)
        val visibleCenterY = visibleHeight / 2f

        val rect = computeBaseVideoRect(cw, ch, videoWidth, videoHeight)
        val baseX = rect.left + (targetNormX.toFloat().coerceIn(0f, 1f) * rect.width)
        val baseY = rect.top + (targetNormY.toFloat().coerceIn(0f, 1f) * rect.height)

        // Solve: cx + (baseX - cx) * zoom + panX = cx  => panX = (cx - baseX) * zoom
        // Solve: cy + (baseY - cy) * zoom + panY = visibleCenterY => panY = visibleCenterY - cy + (cy - baseY) * zoom
        val rawPanX = (cx - baseX) * targetZoom
        val rawPanY = (visibleCenterY - cy) + (cy - baseY) * targetZoom

        val maxX = ((cw * (targetZoom - 1f)) / 2f).coerceAtLeast(0f)
        val clampedPanX = rawPanX.coerceIn(-maxX, maxX)

        // Allow panning freely enough upward/downward to place even top/bottom edge fields in visibleCenterY.
        return ViewportTransform(
            zoom = targetZoom,
            panX = clampedPanX,
            panY = rawPanY
        )
    }
}
