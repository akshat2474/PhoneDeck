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
 * Pure 1x viewport coordinate & keyboard-centering math for MacScreenView.
 * Centers any tapped Mac textbox strictly between the persistent top HUD bar and the bottom
 * keyboard + floating bar, then restores cleanly to (zoom=1f, panX=0f, panY=0f) when done.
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
        panY: Float
    ): Pair<Double, Double> {
        val cw = containerWidth.coerceAtLeast(1f)
        val ch = containerHeight.coerceAtLeast(1f)
        val rect = computeBaseVideoRect(cw, ch, videoWidth, videoHeight)
        val unshiftedY = screenY - panY
        val nx = ((screenX - rect.left) / rect.width.coerceAtLeast(1f)).toDouble().coerceIn(0.0, 1.0)
        val ny = ((unshiftedY - rect.top) / rect.height.coerceAtLeast(1f)).toDouble().coerceIn(0.0, 1.0)
        return nx to ny
    }

    fun normalizedToScreen(
        nx: Double,
        ny: Double,
        containerWidth: Float,
        containerHeight: Float,
        videoWidth: Int,
        videoHeight: Int,
        panY: Float
    ): Pair<Float, Float> {
        val cw = containerWidth.coerceAtLeast(1f)
        val ch = containerHeight.coerceAtLeast(1f)
        val rect = computeBaseVideoRect(cw, ch, videoWidth, videoHeight)
        val sx = rect.left + (nx.toFloat().coerceIn(0f, 1f) * rect.width)
        val sy = rect.top + (ny.toFloat().coerceIn(0f, 1f) * rect.height) + panY
        return sx to sy
    }

    /**
     * Computes exact 1x vertical shift (panY) so the tapped Mac textbox at targetNormY
     * sits dead-center in the unobstructed band between topBarPx and (containerHeight - keyboardCoveredBottomPx).
     */
    fun computeKeyboardFocusTransform(
        targetNormY: Double,
        containerWidth: Float,
        containerHeight: Float,
        videoWidth: Int,
        videoHeight: Int,
        topBarPx: Float,
        keyboardCoveredBottomPx: Float
    ): ViewportTransform {
        val cw = containerWidth.coerceAtLeast(1f)
        val ch = containerHeight.coerceAtLeast(1f)
        val safeTop = topBarPx.coerceIn(0f, ch * 0.25f)
        val bottomEdge = (ch - keyboardCoveredBottomPx).coerceAtLeast(safeTop + ch * 0.12f)
        val visibleCenterY = (safeTop + bottomEdge) / 2f

        val rect = computeBaseVideoRect(cw, ch, videoWidth, videoHeight)
        val baseY = rect.top + (targetNormY.toFloat().coerceIn(0f, 1f) * rect.height)
        return ViewportTransform(
            zoom = 1.0f,
            panX = 0f,
            panY = visibleCenterY - baseY
        )
    }
}
