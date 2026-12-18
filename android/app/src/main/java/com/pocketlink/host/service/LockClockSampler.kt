package com.pocketlink.host.service

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.PowerManager
import android.os.SystemClock
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Only inspect an existing portrait keyframe during an authenticated session.
 * A hidden/secure screen, a nonstandard clock or a decoder error leaves the fallback in place.
 */
internal class LockClockSampler(context: Context, private val token: Any) {
    private val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val working = AtomicBoolean()
    @Volatile private var retryAt = 0L
    private fun visible() = keyguard.isKeyguardLocked && power.isInteractive

    fun offer(scope: CoroutineScope, width: Int, height: Int, config: ByteArray?, key: ByteArray) {
        if (width !in 200..2560 || height !in 400..4096 || width >= height ||
            config == null || config.isEmpty() || key.isEmpty() || SystemClock.elapsedRealtime() < retryAt) return
        val revision = HostDashboard.revisionFor(token) ?: return
        if (!visible() || !working.compareAndSet(false, true)) return
        val stamp = System.currentTimeMillis()
        retryAt = SystemClock.elapsedRealtime() + 10_000L
        scope.launch {
            try {
                if (!visible() || HostDashboard.revisionFor(token) != revision) return@launch
                val top = decodeTop(config, key, width, height) ?: return@launch
                val bytes = recognize(top, stamp) ?: return@launch
                if (visible() && HostDashboard.revisionFor(token) == revision) {
                    HostDashboard.acceptClock(token, revision, bytes, stamp)
                    retryAt = SystemClock.elapsedRealtime() + 60_000L
                }
            } catch (_: Exception) {
                // Capture is optional. Never interrupt video or log any recognized text.
            } finally {
                working.set(false)
            }
        }
    }

    private fun recognize(top: Bitmap, stamp: Long): ByteArray? {
        val reader = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        val result = try {
            Tasks.await(reader.process(InputImage.fromBitmap(top, 0)), 5L, TimeUnit.SECONDS)
        } finally {
            reader.close()
        }
        val lines = result.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val rect = line.boundingBox ?: return@mapNotNull null
            ClockBounds.Line(line.text, ClockBounds.Box(rect.left, rect.top, rect.right, rect.bottom))
        }
        val date = Instant.ofEpochMilli(stamp).atZone(ZoneId.systemDefault()).toLocalDateTime()
        val b = ClockBounds.select(lines, top.width, top.height, date) ?: return null
        val crop = Bitmap.createBitmap(top, b.left, b.top, b.w, b.h)
        val scale = minOf(1.0, 480.0 / maxOf(b.w, b.h))
        val output = Bitmap.createScaledBitmap(crop, (b.w * scale).toInt(), (b.h * scale).toInt(), true)
        for (quality in listOf(87, 72, 55)) {
            val buffer = ByteArrayOutputStream()
            if (output.compress(Bitmap.CompressFormat.JPEG, quality, buffer) &&
                buffer.size() in 1..HostDashboard.MAX_CROP_BYTES) return buffer.toByteArray()
        }
        return null
    }

    private fun decodeTop(config: ByteArray, key: ByteArray, width: Int, height: Int): Bitmap? {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            fun queue(data: ByteArray, flags: Int): Boolean {
                val index = codec.dequeueInputBuffer(100_000L)
                if (index < 0) return false
                val input = codec.getInputBuffer(index) ?: return false
                input.clear()
                if (input.remaining() < data.size) return false
                input.put(data)
                codec.queueInputBuffer(index, 0, data.size, 0L, flags)
                return true
            }
            if (!queue(config, MediaCodec.BUFFER_FLAG_CODEC_CONFIG) ||
                !queue(key, MediaCodec.BUFFER_FLAG_KEY_FRAME or MediaCodec.BUFFER_FLAG_END_OF_STREAM)) return null
            val info = MediaCodec.BufferInfo()
            repeat(8) {
                val index = codec.dequeueOutputBuffer(info, 80_000L)
                if (index >= 0) {
                    try {
                        if (info.size > 0) return codec.getOutputImage(index)?.use { readTop(it) }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return null
                    } finally {
                        codec.releaseOutputBuffer(index, false)
                    }
                }
            }
            return null
        } finally {
            codec.release()
        }
    }

    private fun readTop(image: Image): Bitmap? {
        if (image.format != ImageFormat.YUV_420_888 || image.planes.size < 3) return null
        val bounds = image.cropRect
        if (bounds.width() >= bounds.height()) return null
        val skip = bounds.height() * 4 / 100
        val width = minOf(bounds.width(), 720)
        val height = (bounds.height() * 31 / 100 * width) / bounds.width()
        if (height !in 64..860) return null
        val planes = image.planes
        val buffers = planes.map { it.buffer }
        val offsets = buffers.map { it.position() }
        val rows = planes.map { it.rowStride }
        val steps = planes.map { it.pixelStride }
        fun value(i: Int, x: Int, y: Int) =
            buffers[i].get(offsets[i] + rows[i] * y + steps[i] * x).toInt() and 255
        val pixels = IntArray(width * height)
        for (row in 0 until height) {
            val y = bounds.top + skip + row * bounds.width() / width
            for (col in 0 until width) {
                val x = bounds.left + col * bounds.width() / width
                val luma = (value(0, x, y) - 16).coerceAtLeast(0) * 298 + 128
                val u = value(1, x / 2, y / 2) - 128
                val v = value(2, x / 2, y / 2) - 128
                val red = ((luma + 409 * v) shr 8).coerceIn(0, 255)
                val green = ((luma - 100 * u - 208 * v) shr 8).coerceIn(0, 255)
                val blue = ((luma + 516 * u) shr 8).coerceIn(0, 255)
                pixels[row * width + col] = (255 shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}
