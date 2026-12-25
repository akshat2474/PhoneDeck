package com.phonedeck.app.data.transport

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.ByteString

data class H264AccessUnit(
    val width: Int,
    val height: Int,
    val isKeyframe: Boolean,
    val packet: ByteString,
    val payloadOffset: Int = ScreenFrameDecoder.HEADER_SIZE
) {
    val payloadSize: Int
        get() = (packet.size - payloadOffset).coerceAtLeast(0)
}

data class ScreenStreamStats(
    val hasVideo: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val codec: String = "h264"
)

/**
 * Zero-polling asynchronous hardware H.264 (AVC) decoder rendering zero-copy onto a Surface/TextureView.
 * Uses MediaCodec.Callback on a dedicated URGENT_DISPLAY HandlerThread so input feeding and output
 * rendering never block each other, preserves H.264 P-frame reference integrity under bursts, and hints
 * Surface.setFrameRate(120Hz) so LTPO OLED displays stay locked at peak refresh rate.
 */
class H264SurfaceDecoder(private val scope: CoroutineScope) {
    private val _stats = MutableStateFlow(ScreenStreamStats())
    val stats: StateFlow<ScreenStreamStats> = _stats.asStateFlow()

    private val lock = Any()
    private val pendingUnits = ArrayDeque<H264AccessUnit>(16)
    private val availableInputIndices = ArrayDeque<Int>(8)

    private val codecThread = HandlerThread("PhoneDeck-H264", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply {
        start()
    }
    private val codecHandler = Handler(codecThread.looper)

    @Volatile
    private var activeSurface: Surface? = null

    @Volatile
    private var surfaceVersion: Int = 0

    @Volatile
    private var targetFpsHint: Int = 120

    @Volatile
    private var lastKeyframe: H264AccessUnit? = null

    @Volatile
    private var isShutdown = false

    private var codec: MediaCodec? = null
    private var configuredWidth = 0
    private var configuredHeight = 0
    private var configuredSurfaceVersion = -1
    private var awaitingKeyframe = true
    private var ptsCounterUs = 0L
    private var fpsWindowStartMs = System.currentTimeMillis()
    private var fpsWindowCount = 0
    private var lastReportedFps = 0
    private var hasReportedFirstFrame = false
    private var payloadScratch = ByteArray(0)

    fun setTargetFpsHint(fps: Int) {
        targetFpsHint = fps.coerceIn(30, 120)
        val surface = activeSurface ?: return
        applySurfaceFrameRateHint(surface, targetFpsHint)
    }

    fun attachSurface(surface: Surface) {
        activeSurface = surface
        surfaceVersion++
        applySurfaceFrameRateHint(surface, targetFpsHint)
        codecHandler.post {
            synchronized(lock) {
                awaitingKeyframe = true
                lastKeyframe?.let { kf ->
                    pendingUnits.clear()
                    pendingUnits.addLast(kf)
                }
            }
            pumpCodecOnHandlerThread()
        }
    }

    fun detachSurface(surface: Surface) {
        if (activeSurface === surface) {
            activeSurface = null
            surfaceVersion++
            codecHandler.post {
                releaseCodecLocked()
                synchronized(lock) {
                    awaitingKeyframe = true
                    pendingUnits.clear()
                    availableInputIndices.clear()
                }
            }
        }
    }

    fun enqueue(unit: H264AccessUnit) {
        if (isShutdown) return
        if (unit.isKeyframe) {
            lastKeyframe = unit
        }
        synchronized(lock) {
            if (unit.isKeyframe && pendingUnits.size >= 4) {
                // Fast-forward cleanly to the fresh IDR keyframe without breaking reference frames.
                pendingUnits.clear()
            } else if (pendingUnits.size >= MAX_PENDING_UNITS) {
                // Never drop a single P-frame mid-GOP; resync cleanly on the next keyframe instead.
                pendingUnits.clear()
                awaitingKeyframe = true
                if (!unit.isKeyframe) return
            }
            pendingUnits.addLast(unit)
        }
        codecHandler.post { pumpCodecOnHandlerThread() }
    }

    fun reset() {
        lastKeyframe = null
        codecHandler.post {
            releaseCodecLocked()
            synchronized(lock) {
                pendingUnits.clear()
                availableInputIndices.clear()
                awaitingKeyframe = true
            }
            fpsWindowCount = 0
            lastReportedFps = 0
            hasReportedFirstFrame = false
            fpsWindowStartMs = System.currentTimeMillis()
            _stats.value = ScreenStreamStats()
        }
    }

    fun shutdown() {
        isShutdown = true
        codecHandler.post {
            releaseCodecLocked()
            synchronized(lock) {
                pendingUnits.clear()
                availableInputIndices.clear()
            }
            codecThread.quitSafely()
        }
    }

    private fun pumpCodecOnHandlerThread() {
        if (isShutdown) return
        val surface = activeSurface ?: return
        if (!surface.isValid) return

        while (true) {
            val nextUnit = synchronized(lock) { pendingUnits.firstOrNull() } ?: return

            val needsReconfigure = codec == null ||
                configuredWidth != nextUnit.width ||
                configuredHeight != nextUnit.height ||
                configuredSurfaceVersion != surfaceVersion

            if (needsReconfigure) {
                if (!nextUnit.isKeyframe) {
                    synchronized(lock) {
                        if (pendingUnits.isNotEmpty()) pendingUnits.removeFirst()
                    }
                    continue
                }
                if (!configureCodec(surface, nextUnit.width, nextUnit.height)) {
                    return
                }
                awaitingKeyframe = false
            }

            if (awaitingKeyframe && !nextUnit.isKeyframe) {
                synchronized(lock) {
                    if (pendingUnits.isNotEmpty()) pendingUnits.removeFirst()
                }
                continue
            }

            val inputIdx = synchronized(lock) {
                if (availableInputIndices.isEmpty()) -1 else availableInputIndices.removeFirst()
            }
            if (inputIdx < 0) return

            val unit = synchronized(lock) {
                if (pendingUnits.isEmpty()) null else pendingUnits.removeFirst()
            }
            if (unit == null) {
                synchronized(lock) { availableInputIndices.addFirst(inputIdx) }
                return
            }

            if (unit.isKeyframe) awaitingKeyframe = false
            queueUnitToCodec(inputIdx, unit)
        }
    }

    private fun queueUnitToCodec(inputIdx: Int, unit: H264AccessUnit) {
        val activeCodec = codec ?: return
        runCatching {
            val inBuf = activeCodec.getInputBuffer(inputIdx) ?: return
            inBuf.clear()
            val payloadSize = unit.payloadSize
            if (payloadSize <= 0 || payloadSize > inBuf.capacity()) {
                return
            }
            copyPayloadToInput(unit, inBuf)
            ptsCounterUs += 8_333L
            val flags = if (unit.isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            activeCodec.queueInputBuffer(inputIdx, 0, payloadSize, ptsCounterUs, flags)
        }.onFailure {
            releaseCodecLocked()
            awaitingKeyframe = true
        }
    }

    private fun copyPayloadToInput(unit: H264AccessUnit, dest: ByteBuffer) {
        val offset = unit.payloadOffset
        val length = unit.payloadSize
        if (dest.hasArray() && !dest.isReadOnly) {
            unit.packet.copyInto(
                offset = offset,
                target = dest.array(),
                targetOffset = dest.arrayOffset() + dest.position(),
                byteCount = length
            )
            dest.position(dest.position() + length)
            return
        }
        // Contiguous Okio ByteString.asByteBuffer() wraps the backing array with no copy.
        // SegmentedByteString.asByteBuffer() flattens the whole packet, so copy payload only.
        if (unit.packet.javaClass == ByteString::class.java) {
            val view = unit.packet.asByteBuffer()
            view.position(offset)
            view.limit(offset + length)
            dest.put(view)
            return
        }
        if (payloadScratch.size < length) {
            payloadScratch = ByteArray(length)
        }
        unit.packet.copyInto(offset, payloadScratch, 0, length)
        dest.put(payloadScratch, 0, length)
    }

    private fun configureCodec(surface: Surface, width: Int, height: Int): Boolean {
        releaseCodecLocked()
        synchronized(lock) { availableInputIndices.clear() }
        applySurfaceFrameRateHint(surface, targetFpsHint)

        return runCatching {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            format.setInteger(MediaFormat.KEY_OPERATING_RATE, 120)
            format.setInteger(MediaFormat.KEY_PRIORITY, 0)

            val created = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            created.setCallback(
                object : MediaCodec.Callback() {
                    override fun onInputBufferAvailable(mc: MediaCodec, index: Int) {
                        if (mc !== codec || isShutdown) return
                        synchronized(lock) { availableInputIndices.addLast(index) }
                        pumpCodecOnHandlerThread()
                    }

                    override fun onOutputBufferAvailable(
                        mc: MediaCodec,
                        index: Int,
                        info: MediaCodec.BufferInfo
                    ) {
                        if (mc !== codec || isShutdown) return
                        runCatching {
                            mc.releaseOutputBuffer(index, true)
                            recordRenderedFrame(configuredWidth, configuredHeight)
                        }.onFailure {
                            releaseCodecLocked()
                            awaitingKeyframe = true
                        }
                    }

                    override fun onError(mc: MediaCodec, e: MediaCodec.CodecException) {
                        if (mc !== codec) return
                        releaseCodecLocked()
                        awaitingKeyframe = true
                    }

                    override fun onOutputFormatChanged(mc: MediaCodec, format: MediaFormat) = Unit
                },
                codecHandler
            )
            created.configure(format, surface, null, 0)
            created.start()
            codec = created
            configuredWidth = width
            configuredHeight = height
            configuredSurfaceVersion = surfaceVersion
            true
        }.getOrElse {
            releaseCodecLocked()
            false
        }
    }

    private fun recordRenderedFrame(width: Int, height: Int) {
        val now = System.currentTimeMillis()
        fpsWindowCount++
        val elapsed = now - fpsWindowStartMs

        if (!hasReportedFirstFrame) {
            hasReportedFirstFrame = true
            fpsWindowStartMs = now
            _stats.value = ScreenStreamStats(
                hasVideo = true,
                width = width,
                height = height,
                fps = lastReportedFps,
                codec = "h264"
            )
            return
        }

        if (elapsed >= 500L) {
            val instantFps = ((fpsWindowCount * 1000.0) / elapsed).toInt().coerceAtLeast(1)
            lastReportedFps = instantFps
            fpsWindowCount = 0
            fpsWindowStartMs = now
            _stats.value = ScreenStreamStats(
                hasVideo = true,
                width = width,
                height = height,
                fps = instantFps,
                codec = "h264"
            )
        }
    }

    private fun applySurfaceFrameRateHint(surface: Surface, fps: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && surface.isValid) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    surface.setFrameRate(
                        fps.toFloat(),
                        Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                        Surface.CHANGE_FRAME_RATE_ALWAYS
                    )
                } else {
                    surface.setFrameRate(fps.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
                }
            }
        }
    }

    private fun releaseCodecLocked() {
        val existing = codec
        codec = null
        configuredWidth = 0
        configuredHeight = 0
        if (existing != null) {
            runCatching { existing.stop() }
            runCatching { existing.release() }
        }
    }

    companion object {
        private const val MAX_PENDING_UNITS = 14
    }
}
