package com.pocketlink.host.controller

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Hardware-accelerated H.264 Annex-B decoder rendering directly into a SurfaceView Surface.
 * Zero CPU pixel copies, low-latency output drain, and automatic resolution/rotation reconfiguration.
 */
class HardwareH264SurfaceDecoder(
    private val onDimensionsChanged: (Int, Int) -> Unit,
    private val onFirstFrameRendered: () -> Unit
) {
    companion object {
        private const val TAG = "PocketLinkH264Dec"
    }

    private val lock = Any()
    private val released = AtomicBoolean(false)
    private val firstRenderedNotified = AtomicBoolean(false)
    val renderedFrames = AtomicLong(0L)

    @Volatile
    private var surface: Surface? = null
    private var codec: MediaCodec? = null
    private var configuredWidth = 0
    private var configuredHeight = 0
    private var cachedSps: ByteArray? = null
    private var cachedPps: ByteArray? = null
    private var awaitingKeyframe = true
    private var drainThread: Thread? = null

    fun attachSurface(newSurface: Surface?) {
        synchronized(lock) {
            if (released.get()) return
            if (surface === newSurface) return
            stopCodecLocked()
            surface = newSurface
            val sps = cachedSps
            val pps = cachedPps
            if (newSurface != null && newSurface.isValid && sps != null && pps != null && configuredWidth > 0 && configuredHeight > 0) {
                configureCodecLocked(newSurface, configuredWidth, configuredHeight, sps, pps)
            }
        }
    }

    fun resetForNewStream() {
        synchronized(lock) {
            firstRenderedNotified.set(false)
            awaitingKeyframe = true
            stopCodecLocked()
            cachedSps = null
            cachedPps = null
            configuredWidth = 0
            configuredHeight = 0
        }
    }

    fun decodeFrame(frame: AssembledH264Frame) {
        if (released.get()) return
        synchronized(lock) {
            if (released.get()) return

            var configChanged = false
            if (frame.sps != null && !frame.sps.contentEquals(cachedSps)) {
                cachedSps = frame.sps
                configChanged = true
            }
            if (frame.pps != null && !frame.pps.contentEquals(cachedPps)) {
                cachedPps = frame.pps
                configChanged = true
            }

            val targetW = if (frame.width > 0) frame.width else configuredWidth
            val targetH = if (frame.height > 0) frame.height else configuredHeight
            if (targetW > 0 && targetH > 0 && (targetW != configuredWidth || targetH != configuredHeight)) {
                configuredWidth = targetW
                configuredHeight = targetH
                configChanged = true
                onDimensionsChanged(targetW, targetH)
            }

            val activeSurface = surface
            if (activeSurface == null || !activeSurface.isValid) return

            val sps = cachedSps
            val pps = cachedPps
            if (codec == null || configChanged) {
                if (sps != null && pps != null && configuredWidth > 0 && configuredHeight > 0) {
                    configureCodecLocked(activeSurface, configuredWidth, configuredHeight, sps, pps)
                }
            }

            val activeCodec = codec ?: return
            if (frame.isConfig && !frame.isKeyFrame) {
                // SPS/PPS already supplied via MediaFormat csd-0/csd-1; avoid feeding empty non-VCL buffers.
                return
            }
            if (awaitingKeyframe && !frame.isKeyFrame) {
                return
            }
            if (frame.isKeyFrame) {
                awaitingKeyframe = false
            }

            val payload = frame.annexBData
            if (payload.isEmpty()) return

            try {
                val inputIdx = activeCodec.dequeueInputBuffer(10_000L)
                if (inputIdx >= 0) {
                    val inputBuf = activeCodec.getInputBuffer(inputIdx) ?: return
                    inputBuf.clear()
                    if (inputBuf.capacity() >= payload.size) {
                        inputBuf.put(payload)
                        val flags = if (frame.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        activeCodec.queueInputBuffer(
                            inputIdx,
                            0,
                            payload.size,
                            (frame.ptsMs.toLong() and 0xFFFFFFFFL) * 1000L,
                            flags
                        )
                    } else {
                        activeCodec.queueInputBuffer(inputIdx, 0, 0, 0L, 0)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "MediaCodec queueInputBuffer failed, resetting decoder: ${e.message}")
                stopCodecLocked()
                awaitingKeyframe = true
            }
        }
    }

    fun release() {
        synchronized(lock) {
            released.set(true)
            surface = null
            stopCodecLocked()
        }
    }

    private fun configureCodecLocked(
        targetSurface: Surface,
        width: Int,
        height: Int,
        sps: ByteArray,
        pps: ByteArray
    ) {
        stopCodecLocked()
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(H264StreamReassembler.withStartCode(sps)))
                setByteBuffer("csd-1", ByteBuffer.wrap(H264StreamReassembler.withStartCode(pps)))
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(width * height, 512 * 1024))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                setInteger(MediaFormat.KEY_PRIORITY, 0)
            }
            val newCodec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            newCodec.configure(format, targetSurface, null, 0)
            newCodec.start()
            codec = newCodec
            awaitingKeyframe = true

            val worker = Thread({ drainLoop(newCodec) }, "PocketLink-H264-Drain").apply {
                isDaemon = true
                start()
            }
            drainThread = worker
        } catch (e: Exception) {
            Log.e(TAG, "Failed configuring MediaCodec (${width}x$height): ${e.message}")
            stopCodecLocked()
        }
    }

    private fun drainLoop(targetCodec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (!released.get()) {
            synchronized(lock) {
                if (codec !== targetCodec) return
            }
            try {
                val outIdx = targetCodec.dequeueOutputBuffer(info, 20_000L)
                when {
                    outIdx >= 0 -> {
                        val render = info.size > 0
                        targetCodec.releaseOutputBuffer(outIdx, render)
                        if (render) {
                            renderedFrames.incrementAndGet()
                            if (firstRenderedNotified.compareAndSet(false, true)) {
                                onFirstFrameRendered()
                            }
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        runCatching {
                            val fmt = targetCodec.outputFormat
                            val w = fmt.getInteger(MediaFormat.KEY_WIDTH)
                            val h = fmt.getInteger(MediaFormat.KEY_HEIGHT)
                            if (w > 0 && h > 0) onDimensionsChanged(w, h)
                        }
                    }
                }
            } catch (_: IllegalStateException) {
                return
            } catch (_: Exception) {
                return
            }
        }
    }

    private fun stopCodecLocked() {
        val prev = codec
        codec = null
        drainThread?.interrupt()
        drainThread = null
        if (prev != null) {
            runCatching { prev.stop() }
            runCatching { prev.release() }
        }
    }
}
