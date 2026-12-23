package com.pocketlink.host.controller

import com.pocketlink.host.rtc.BinaryControlParser
import com.pocketlink.host.rtc.VideoPacketCodec
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

data class AssembledH264Frame(
    val frameId: Int,
    val ptsMs: Int,
    val width: Int,
    val height: Int,
    val isConfig: Boolean,
    val isKeyFrame: Boolean,
    val sps: ByteArray?,
    val pps: ByteArray?,
    val annexBData: ByteArray
)

/**
 * Reassembles 16 KiB WebRTC DataChannel video chunks (VideoPacketCodec 20-byte header)
 * into complete H.264 Annex-B access units ready for Android MediaCodec hardware decoding.
 */
class H264StreamReassembler {
    private var activeFrameId: Int? = null
    private var expectedChunks = 0
    private var nextChunkIdx = 0
    private val buffer = ByteArrayOutputStream(64 * 1024)

    var latestSps: ByteArray? = null
        private set
    var latestPps: ByteArray? = null
        private set
    var latestWidth: Int = 0
        private set
    var latestHeight: Int = 0
        private set

    fun reset() {
        activeFrameId = null
        expectedChunks = 0
        nextChunkIdx = 0
        buffer.reset()
    }

    fun ingestChunk(packet: ByteArray): AssembledH264Frame? {
        if (packet.size < VideoPacketCodec.HEADER_BYTES) return null
        val buf = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        val version = buf.get()
        if (version != VideoPacketCodec.VERSION) return null

        val flags = buf.get().toInt() and 0xFF
        val chunkIdx = buf.short.toInt() and 0xFFFF
        val chunkCount = buf.short.toInt() and 0xFFFF
        val width = buf.short.toInt() and 0xFFFF
        val height = buf.short.toInt() and 0xFFFF
        buf.short // reserved
        val frameId = buf.int
        val ptsMs = buf.int

        if (chunkCount <= 0 || chunkIdx >= chunkCount) return null
        if (width > 0 && height > 0) {
            latestWidth = width
            latestHeight = height
        }

        val payloadLen = packet.size - VideoPacketCodec.HEADER_BYTES
        if (chunkIdx == 0) {
            activeFrameId = frameId
            expectedChunks = chunkCount
            nextChunkIdx = 1
            buffer.reset()
            if (payloadLen > 0) buffer.write(packet, VideoPacketCodec.HEADER_BYTES, payloadLen)
        } else {
            if (activeFrameId != frameId || chunkIdx != nextChunkIdx || chunkCount != expectedChunks) {
                reset()
                return null
            }
            if (payloadLen > 0) buffer.write(packet, VideoPacketCodec.HEADER_BYTES, payloadLen)
            nextChunkIdx++
        }

        if (nextChunkIdx != expectedChunks) return null

        val annexB = buffer.toByteArray()
        reset()

        val isConfig = (flags and VideoPacketCodec.FLAG_CONFIG) != 0
        var isKeyFrame = (flags and VideoPacketCodec.FLAG_KEYFRAME) != 0
        var sps: ByteArray? = null
        var pps: ByteArray? = null

        for (nalu in splitAnnexBNalUnits(annexB)) {
            if (nalu.isEmpty()) continue
            when (nalu[0].toInt() and 0x1F) {
                7 -> {
                    sps = nalu
                    latestSps = nalu
                }
                8 -> {
                    pps = nalu
                    latestPps = nalu
                }
                5 -> isKeyFrame = true
            }
        }

        return AssembledH264Frame(
            frameId = frameId,
            ptsMs = ptsMs,
            width = latestWidth,
            height = latestHeight,
            isConfig = isConfig,
            isKeyFrame = isKeyFrame,
            sps = sps,
            pps = pps,
            annexBData = annexB
        )
    }

    companion object {
        /** Splits an Annex-B byte stream (3-byte or 4-byte start codes) into raw NAL units. */
        fun splitAnnexBNalUnits(data: ByteArray): List<ByteArray> {
            val starts = ArrayList<Int>(6)
            val lengths = ArrayList<Int>(6)
            var i = 0
            val n = data.size
            while (i + 3 <= n) {
                if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                    if (data[i + 2] == 1.toByte()) {
                        starts.add(i)
                        lengths.add(3)
                        i += 3
                        continue
                    } else if (i + 3 < n && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) {
                        starts.add(i)
                        lengths.add(4)
                        i += 4
                        continue
                    }
                }
                i++
            }
            if (starts.isEmpty()) return if (data.isNotEmpty()) listOf(data) else emptyList()
            val out = ArrayList<ByteArray>(starts.size)
            for (idx in starts.indices) {
                val bodyStart = starts[idx] + lengths[idx]
                val bodyEnd = if (idx + 1 < starts.size) starts[idx + 1] else n
                if (bodyEnd > bodyStart) {
                    out.add(data.copyOfRange(bodyStart, bodyEnd))
                }
            }
            return out
        }

        fun withStartCode(nalu: ByteArray): ByteArray {
            val out = ByteArray(4 + nalu.size)
            out[0] = 0
            out[1] = 0
            out[2] = 0
            out[3] = 1
            System.arraycopy(nalu, 0, out, 4, nalu.size)
            return out
        }
    }
}

/**
 * Encodes binary touch and scroll frames matching BinaryControlParser & iOS ControlFrameEncoder bit-for-bit.
 */
object BinaryControlEncoder {
    const val TOUCH_DOWN = 0
    const val TOUCH_UP = 1
    const val TOUCH_MOVE = 2
    const val TOUCH_CANCEL = 3

    fun encodeTouch(
        action: Int,
        pointerId: Int,
        xNormalized: Float,
        yNormalized: Float,
        pressure: Float? = null
    ): ByteArray {
        val xU16 = (xNormalized.coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)
        val yU16 = (yNormalized.coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)
        val pVal = pressure ?: if (action == TOUCH_UP || action == TOUCH_CANCEL) 0f else 1f
        val pU16 = (pVal.coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)

        val out = ByteArray(16)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buf.put(BinaryControlParser.TYPE_TOUCH)
        buf.put((action and 0xFF).toByte())
        buf.putInt(pointerId)
        buf.putShort(xU16.toShort())
        buf.putShort(yU16.toShort())
        buf.putShort(pU16.toShort())
        buf.putInt(0)
        return out
    }

    fun encodeScroll(
        xNormalized: Float,
        yNormalized: Float,
        hScroll: Float,
        vScroll: Float
    ): ByteArray {
        val xU16 = (xNormalized.coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)
        val yU16 = (yNormalized.coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)

        val out = ByteArray(14)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buf.put(BinaryControlParser.TYPE_SCROLL)
        buf.put(0)
        buf.putShort(xU16.toShort())
        buf.putShort(yU16.toShort())
        buf.putFloat(hScroll)
        buf.putFloat(vScroll)
        return out
    }
}
