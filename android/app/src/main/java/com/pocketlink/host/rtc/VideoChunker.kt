package com.pocketlink.host.rtc

import java.nio.ByteBuffer
import java.nio.ByteOrder

object VideoPacketCodec {
    const val VERSION: Byte = 0x01
    const val HEADER_BYTES = 20
    const val MAX_CHUNK_PAYLOAD = 16_000

    const val FLAG_CONFIG = 0x01
    const val FLAG_KEYFRAME = 0x02
    const val FLAG_FIRST = 0x04
    const val FLAG_LAST = 0x08

    /**
     * Splits an H.264 access unit (Annex-B) into <= 16 KiB chunks with 20-byte big-endian headers.
     */
    fun chunkFrame(
        frameId: Int,
        ptsMs: Int,
        width: Int,
        height: Int,
        isConfig: Boolean,
        isKeyFrame: Boolean,
        payload: ByteArray
    ): List<ByteArray> {
        val totalChunks = if (payload.isEmpty()) {
            1
        } else {
            (payload.size + MAX_CHUNK_PAYLOAD - 1) / MAX_CHUNK_PAYLOAD
        }
        require(totalChunks <= 0xFFFF) { "Frame too large: $totalChunks chunks" }

        val out = ArrayList<ByteArray>(totalChunks)
        for (idx in 0 until totalChunks) {
            val offset = idx * MAX_CHUNK_PAYLOAD
            val len = minOf(MAX_CHUNK_PAYLOAD, payload.size - offset).coerceAtLeast(0)
            var flags = 0
            if (isConfig) flags = flags or FLAG_CONFIG
            if (isKeyFrame) flags = flags or FLAG_KEYFRAME
            if (idx == 0) flags = flags or FLAG_FIRST
            if (idx == totalChunks - 1) flags = flags or FLAG_LAST

            val packet = ByteArray(HEADER_BYTES + len)
            val buf = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
            buf.put(VERSION)
            buf.put(flags.toByte())
            buf.putShort(idx.toShort())
            buf.putShort(totalChunks.toShort())
            buf.putShort((width and 0xFFFF).toShort())
            buf.putShort((height and 0xFFFF).toShort())
            buf.putShort(0) // reserved
            buf.putInt(frameId)
            buf.putInt(ptsMs)
            if (len > 0) {
                System.arraycopy(payload, offset, packet, HEADER_BYTES, len)
            }
            out.add(packet)
        }
        return out
    }
}

sealed interface BinaryControlFrame {
    data class Touch(
        val action: Int,
        val pointerId: Int,
        val xNorm: Int,
        val yNorm: Int,
        val pressureU16: Int
    ) : BinaryControlFrame

    data class Scroll(
        val xNorm: Int,
        val yNorm: Int,
        val hScroll: Float,
        val vScroll: Float
    ) : BinaryControlFrame
}

object BinaryControlParser {
    const val TYPE_TOUCH: Byte = 0x01
    const val TYPE_SCROLL: Byte = 0x02

    fun parse(bytes: ByteArray): BinaryControlFrame? {
        if (bytes.isEmpty()) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return when (buf.get()) {
            TYPE_TOUCH -> {
                if (bytes.size < 16) return null
                val action = buf.get().toInt() and 0xFF
                val pointerId = buf.int
                val xNorm = buf.short.toInt() and 0xFFFF
                val yNorm = buf.short.toInt() and 0xFFFF
                val pressure = buf.short.toInt() and 0xFFFF
                BinaryControlFrame.Touch(action, pointerId, xNorm, yNorm, pressure)
            }
            TYPE_SCROLL -> {
                if (bytes.size < 14) return null
                buf.get() // reserved
                val xNorm = buf.short.toInt() and 0xFFFF
                val yNorm = buf.short.toInt() and 0xFFFF
                val hScroll = buf.float
                val vScroll = buf.float
                BinaryControlFrame.Scroll(xNorm, yNorm, hScroll, vScroll)
            }
            else -> null
        }
    }
}
