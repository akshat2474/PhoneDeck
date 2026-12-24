package com.phonedeck.app.data.transport

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asImageBitmap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okio.ByteString

data class BinaryFrameHeader(
    val frameType: Byte,
    val isKeyframe: Boolean,
    val width: Int,
    val height: Int
)

/**
 * Decodes PhoneDeck 8-byte binary screen stream headers (JPEG 0x01 and H.264 0x02)
 * and decodes fallback JPEG packets off the main thread with drop-if-busy gating.
 */
class ScreenFrameDecoder {
    private val isDecoding = AtomicBoolean(false)
    private var frameSeq = 0L
    private var fpsWindowStart = System.currentTimeMillis()
    private var fpsWindowCount = 0
    private var measuredFps = 0

    fun decodeJpegAsync(
        bytes: ByteString,
        header: BinaryFrameHeader,
        scope: CoroutineScope,
        onFrame: (ScreenVideoFrame) -> Unit
    ) {
        if (header.frameType != FRAME_TYPE_JPEG) return
        if (!isDecoding.compareAndSet(false, true)) return

        val raw = bytes.toByteArray()
        scope.launch(Dispatchers.Default) {
            try {
                val bmp = BitmapFactory.decodeByteArray(raw, HEADER_SIZE, raw.size - HEADER_SIZE) ?: return@launch
                val fps = recordFpsSample()
                frameSeq++
                onFrame(
                    ScreenVideoFrame(
                        bitmap = bmp.asImageBitmap(),
                        width = header.width,
                        height = header.height,
                        fps = fps,
                        seq = frameSeq
                    )
                )
            } finally {
                isDecoding.set(false)
            }
        }
    }

    private fun recordFpsSample(): Int {
        val now = System.currentTimeMillis()
        fpsWindowCount++
        if (now - fpsWindowStart >= 1000L) {
            measuredFps = fpsWindowCount
            fpsWindowCount = 0
            fpsWindowStart = now
        }
        return measuredFps
    }

    companion object {
        const val HEADER_SIZE = 8
        private const val MAGIC_0: Byte = 0x50
        private const val MAGIC_1: Byte = 0x44
        const val FRAME_TYPE_JPEG: Byte = 0x01
        const val FRAME_TYPE_H264: Byte = 0x02
        private const val FLAG_KEYFRAME: Int = 0x01

        fun parseHeader(bytes: ByteString): BinaryFrameHeader? {
            if (bytes.size <= HEADER_SIZE) return null
            if (bytes[0] != MAGIC_0 || bytes[1] != MAGIC_1) return null
            val frameType = bytes[2]
            if (frameType != FRAME_TYPE_JPEG && frameType != FRAME_TYPE_H264) return null
            val isKeyframe = (bytes[3].toInt() and FLAG_KEYFRAME) != 0
            val width = ((bytes[4].toInt() and 0xFF) shl 8) or (bytes[5].toInt() and 0xFF)
            val height = ((bytes[6].toInt() and 0xFF) shl 8) or (bytes[7].toInt() and 0xFF)
            if (width <= 0 || height <= 0) return null
            return BinaryFrameHeader(
                frameType = frameType,
                isKeyframe = isKeyframe,
                width = width,
                height = height
            )
        }
    }
}
