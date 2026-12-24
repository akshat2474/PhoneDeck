package com.phonedeck.app.data.transport

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class H264AccessUnit(
    val width: Int,
    val height: Int,
    val isKeyframe: Boolean,
    val data: ByteArray
)

data class ScreenStreamStats(
    val hasVideo: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val codec: String = "h264"
)

/**
 * Ultra-low-latency hardware H.264 (AVC) decoder rendering zero-copy onto a Surface/TextureView.
 * Uses a minimal 2-slot queue + KEY_LOW_LATENCY + KEY_OPERATING_RATE=120 to eliminate frame buffering lag.
 */
class H264SurfaceDecoder(private val scope: CoroutineScope) {
    private val _stats = MutableStateFlow(ScreenStreamStats())
    val stats: StateFlow<ScreenStreamStats> = _stats.asStateFlow()

    private val queue = Channel<H264AccessUnit>(
        capacity = 2,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    @Volatile
    private var activeSurface: Surface? = null

    @Volatile
    private var surfaceVersion: Int = 0

    @Volatile
    private var lastKeyframe: H264AccessUnit? = null

    private var decodeJob: Job? = null
    private var codec: MediaCodec? = null
    private var configuredWidth = 0
    private var configuredHeight = 0
    private var configuredSurfaceVersion = -1
    private var awaitingKeyframe = true
    private var ptsCounterUs = 0L
    private var fpsWindowStart = System.currentTimeMillis()
    private var fpsWindowCount = 0
    private var measuredFps = 0

    init {
        startDecodeLoop()
    }

    fun attachSurface(surface: Surface) {
        activeSurface = surface
        surfaceVersion++
        awaitingKeyframe = true
        lastKeyframe?.let { queue.trySend(it) }
    }

    fun detachSurface(surface: Surface) {
        if (activeSurface === surface) {
            activeSurface = null
            surfaceVersion++
            awaitingKeyframe = true
        }
    }

    fun enqueue(unit: H264AccessUnit) {
        if (unit.isKeyframe) {
            lastKeyframe = unit
        }
        queue.trySend(unit)
    }

    fun reset() {
        lastKeyframe = null
        awaitingKeyframe = true
        measuredFps = 0
        fpsWindowCount = 0
        while (queue.tryReceive().isSuccess) {
            // Drain stale frames
        }
        _stats.value = ScreenStreamStats()
    }

    fun shutdown() {
        decodeJob?.cancel()
        decodeJob = null
        releaseCodec()
        queue.close()
    }

    private fun startDecodeLoop() {
        decodeJob?.cancel()
        decodeJob = scope.launch(Dispatchers.Default) {
            val bufferInfo = MediaCodec.BufferInfo()
            while (isActive) {
                val unit = queue.receiveCatching().getOrNull() ?: break
                processAccessUnit(unit, bufferInfo)
            }
            releaseCodec()
        }
    }

    private fun processAccessUnit(unit: H264AccessUnit, bufferInfo: MediaCodec.BufferInfo) {
        val surface = activeSurface ?: return
        if (!surface.isValid) return

        val needsReconfigure = codec == null ||
            configuredWidth != unit.width ||
            configuredHeight != unit.height ||
            configuredSurfaceVersion != surfaceVersion

        if (needsReconfigure) {
            if (!unit.isKeyframe) return
            if (!configureCodec(surface, unit.width, unit.height)) return
            awaitingKeyframe = false
        }

        if (awaitingKeyframe && !unit.isKeyframe) return
        if (unit.isKeyframe) awaitingKeyframe = false

        val activeCodec = codec ?: return
        runCatching {
            val inIdx = activeCodec.dequeueInputBuffer(4_000L)
            if (inIdx >= 0) {
                val inBuf = activeCodec.getInputBuffer(inIdx)
                inBuf?.clear()
                inBuf?.put(unit.data)
                ptsCounterUs += 8_333L
                val flags = if (unit.isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                activeCodec.queueInputBuffer(inIdx, 0, unit.data.size, ptsCounterUs, flags)
            }
            drainOutputs(activeCodec, bufferInfo, unit.width, unit.height)
        }.onFailure {
            releaseCodec()
            awaitingKeyframe = true
        }
    }

    private fun drainOutputs(
        activeCodec: MediaCodec,
        bufferInfo: MediaCodec.BufferInfo,
        width: Int,
        height: Int
    ) {
        var outIdx = activeCodec.dequeueOutputBuffer(bufferInfo, 1_000L)
        while (outIdx >= 0) {
            activeCodec.releaseOutputBuffer(outIdx, true)
            recordRenderedFrame(width, height)
            outIdx = activeCodec.dequeueOutputBuffer(bufferInfo, 0L)
        }
    }

    private fun recordRenderedFrame(width: Int, height: Int) {
        val now = System.currentTimeMillis()
        fpsWindowCount++
        val elapsed = now - fpsWindowStart
        if (elapsed >= 1000L) {
            measuredFps = ((fpsWindowCount * 1000.0) / elapsed).toInt().coerceAtLeast(1)
            fpsWindowCount = 0
            fpsWindowStart = now
        }
        val reportedFps = if (measuredFps > 0) measuredFps else fpsWindowCount
        _stats.value = ScreenStreamStats(
            hasVideo = true,
            width = width,
            height = height,
            fps = reportedFps,
            codec = "h264"
        )
    }

    private fun configureCodec(surface: Surface, width: Int, height: Int): Boolean {
        releaseCodec()
        return runCatching {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            format.setInteger(MediaFormat.KEY_OPERATING_RATE, 120)
            format.setInteger(MediaFormat.KEY_PRIORITY, 0)
            val created = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            created.configure(format, surface, null, 0)
            created.start()
            codec = created
            configuredWidth = width
            configuredHeight = height
            configuredSurfaceVersion = surfaceVersion
            true
        }.getOrElse {
            releaseCodec()
            false
        }
    }

    private fun releaseCodec() {
        val existing = codec
        codec = null
        configuredWidth = 0
        configuredHeight = 0
        if (existing != null) {
            runCatching { existing.stop() }
            runCatching { existing.release() }
        }
    }
}
