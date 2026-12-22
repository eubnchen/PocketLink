package com.pocketlink.host.scrcpy

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import kotlin.math.roundToInt

data class ScrcpyVideoConfig(
    val maxSize: Int = 1080,
    val bitrate: Int = 4_000_000,
    val maxFps: Int = 60,
    val iFrameIntervalSec: Int = 2,
    val powerOn: Boolean = true
)

object ScrcpyProtocol {
    const val DEFAULT_SERVER_PATH = "/data/local/tmp/pocketlink-scrcpy-server.jar"
    const val CODEC_ID_H264 = 0x68323634 // "h264"

    // Verified against Genymobile/scrcpy v5.1 Streamer.java
    const val PACKET_FLAG_SESSION = 1L shl 63
    const val PACKET_FLAG_CONFIG = 1L shl 62
    const val PACKET_FLAG_KEY_FRAME = 1L shl 61
    const val PTS_MASK = (1L shl 61) - 1L

    // Verified against Genymobile/scrcpy v5.1 ControlMessage.java
    const val TYPE_INJECT_KEYCODE = 0
    const val TYPE_INJECT_TEXT = 1
    const val TYPE_INJECT_TOUCH_EVENT = 2
    const val TYPE_INJECT_SCROLL_EVENT = 3
    const val TYPE_BACK_OR_SCREEN_ON = 4
    const val TYPE_SET_CLIPBOARD = 9
    const val TYPE_SET_DISPLAY_POWER = 10
    const val TYPE_ROTATE_DEVICE = 11
    const val TYPE_RESET_VIDEO = 17

    // Verified against Genymobile/scrcpy v5.1 DeviceMessage.java
    const val DEVICE_MSG_TYPE_CLIPBOARD = 0
    const val DEVICE_MSG_TYPE_ACK_CLIPBOARD = 1
    const val DEVICE_MSG_TYPE_UHID_OUTPUT = 2

    fun buildServerArgs(
        scidHex: String,
        scrcpyVersion: String,
        config: ScrcpyVideoConfig
    ): List<String> {
        return listOf(
            scrcpyVersion,
            "scid=$scidHex",
            "log_level=info",
            "video=true",
            "audio=false",
            "control=true",
            "video_codec=h264",
            "max_size=${config.maxSize.coerceIn(360, 2560)}",
            "video_bit_rate=${config.bitrate.coerceIn(500_000, 20_000_000)}",
            "max_fps=${config.maxFps.coerceIn(10, 120)}",
            "video_codec_options=i-frame-interval=${config.iFrameIntervalSec.coerceIn(1, 5)}",
            "tunnel_forward=true",
            "send_device_meta=true",
            "send_stream_meta=true",
            "send_frame_meta=true",
            "send_dummy_byte=true",
            "clipboard_autosync=true",
            "power_on=${config.powerOn}",
            "cleanup=false"
        )
    }

    fun buildShellCommand(
        serverJarPath: String,
        scidHex: String,
        scrcpyVersion: String,
        config: ScrcpyVideoConfig
    ): String {
        val args = buildServerArgs(scidHex, scrcpyVersion, config).joinToString(" ")
        return "CLASSPATH=$serverJarPath app_process / com.genymobile.scrcpy.Server $args"
    }
}

sealed interface ScrcpyVideoPacket {
    data class SessionMeta(
        val width: Int,
        val height: Int,
        val isClientResize: Boolean
    ) : ScrcpyVideoPacket

    data class Frame(
        val ptsUs: Long,
        val isConfig: Boolean,
        val isKeyFrame: Boolean,
        val data: ByteArray
    ) : ScrcpyVideoPacket
}

data class ScrcpyVideoHandshake(
    val deviceName: String,
    val codecId: Int
)

/**
 * Parses scrcpy-server v5.1 video socket output:
 * 1. 1B dummy byte + 64B UTF-8 device name + 4B codecId (send_stream_meta=true)
 * 2. Repeating 12B headers:
 *    - bit 63 set => SessionMeta (no payload bytes; carries width & height)
 *    - bit 63 clear => Frame (bit 62 CONFIG, bit 61 KEYFRAME, lower 61b PTS, 4B size + payload)
 */
class ScrcpyVideoReader(rawInput: InputStream) {
    private val dis = DataInputStream(BufferedInputStream(rawInput, 64 * 1024))

    @Throws(IOException::class)
    fun readHandshake(): ScrcpyVideoHandshake {
        dis.readUnsignedByte() // dummy byte (0x00)
        val nameBuf = ByteArray(64)
        dis.readFully(nameBuf)
        val zeroIdx = nameBuf.indexOf(0)
        val nameLen = if (zeroIdx >= 0) zeroIdx else nameBuf.size
        val deviceName = String(nameBuf, 0, nameLen, StandardCharsets.UTF_8)

        val codecId = dis.readInt()
        if (codecId != ScrcpyProtocol.CODEC_ID_H264) {
            throw IOException("Unexpected scrcpy video codecId=0x${codecId.toString(16)}")
        }
        return ScrcpyVideoHandshake(deviceName = deviceName, codecId = codecId)
    }

    @Throws(IOException::class)
    fun readNextPacket(): ScrcpyVideoPacket? {
        val ptsAndFlags = try {
            dis.readLong()
        } catch (_: EOFException) {
            return null
        }

        if ((ptsAndFlags and ScrcpyProtocol.PACKET_FLAG_SESSION) != 0L) {
            val flagsWord = (ptsAndFlags ushr 32).toInt()
            val width = (ptsAndFlags and 0xFFFF_FFFFL).toInt()
            val height = dis.readInt()
            return ScrcpyVideoPacket.SessionMeta(
                width = width,
                height = height,
                isClientResize = (flagsWord and 1) != 0
            )
        }

        val packetSize = dis.readInt()
        if (packetSize < 0 || packetSize > 16 * 1024 * 1024) {
            throw IOException("Invalid scrcpy video packet size: $packetSize")
        }
        val payload = ByteArray(packetSize)
        dis.readFully(payload)

        val isConfig = (ptsAndFlags and ScrcpyProtocol.PACKET_FLAG_CONFIG) != 0L
        val isKeyFrame = (ptsAndFlags and ScrcpyProtocol.PACKET_FLAG_KEY_FRAME) != 0L
        val ptsUs = if (isConfig) 0L else (ptsAndFlags and ScrcpyProtocol.PTS_MASK)

        return ScrcpyVideoPacket.Frame(
            ptsUs = ptsUs,
            isConfig = isConfig,
            isKeyFrame = isKeyFrame,
            data = payload
        )
    }
}

/**
 * Serializes scrcpy-server v5.1 control messages matching ControlMessageReader.java byte-for-byte.
 */
class ScrcpyControlWriter(rawOutput: OutputStream) {
    private val dos = DataOutputStream(BufferedOutputStream(rawOutput, 4096))

    @Synchronized
    @Throws(IOException::class)
    fun injectKeycode(action: Int, keycode: Int, repeat: Int = 0, metaState: Int = 0) {
        dos.writeByte(ScrcpyProtocol.TYPE_INJECT_KEYCODE)
        dos.writeByte(action)
        dos.writeInt(keycode)
        dos.writeInt(repeat)
        dos.writeInt(metaState)
        dos.flush()
    }

    @Synchronized
    @Throws(IOException::class)
    fun injectText(text: String) {
        val raw = text.toByteArray(StandardCharsets.UTF_8)
        dos.writeByte(ScrcpyProtocol.TYPE_INJECT_TEXT)
        dos.writeInt(raw.size)
        dos.write(raw)
        dos.flush()
    }

    @Synchronized
    @Throws(IOException::class)
    fun injectTouch(
        action: Int,
        pointerId: Long,
        x: Int,
        y: Int,
        screenWidth: Int,
        screenHeight: Int,
        pressureU16: Int
    ) {
        dos.writeByte(ScrcpyProtocol.TYPE_INJECT_TOUCH_EVENT)
        dos.writeByte(action)
        dos.writeLong(pointerId)
        dos.writeInt(x)
        dos.writeInt(y)
        dos.writeShort(screenWidth and 0xFFFF)
        dos.writeShort(screenHeight and 0xFFFF)
        dos.writeShort(pressureU16 and 0xFFFF)
        dos.writeInt(0) // actionButton
        dos.writeInt(0) // buttons
        dos.flush()
    }

    @Synchronized
    @Throws(IOException::class)
    fun injectScroll(
        x: Int,
        y: Int,
        screenWidth: Int,
        screenHeight: Int,
        hScroll: Float,
        vScroll: Float
    ) {
        // scrcpy i16FixedPoint maps [-16, 16] into signed 16-bit [-32768, 32767]
        fun toI16Fixed(v: Float): Int {
            val scaled = ((v.coerceIn(-16f, 16f) / 16f) * 32767f).roundToInt()
            return scaled.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
        }
        dos.writeByte(ScrcpyProtocol.TYPE_INJECT_SCROLL_EVENT)
        dos.writeInt(x)
        dos.writeInt(y)
        dos.writeShort(screenWidth and 0xFFFF)
        dos.writeShort(screenHeight and 0xFFFF)
        dos.writeShort(toI16Fixed(hScroll))
        dos.writeShort(toI16Fixed(vScroll))
        dos.writeInt(0) // buttons
        dos.flush()
    }

    @Synchronized
    @Throws(IOException::class)
    fun backOrScreenOn(action: Int) {
        dos.writeByte(ScrcpyProtocol.TYPE_BACK_OR_SCREEN_ON)
        dos.writeByte(action)
        dos.flush()
    }

    @Synchronized
    @Throws(IOException::class)
    fun setClipboard(sequence: Long, paste: Boolean, text: String) {
        val raw = text.toByteArray(StandardCharsets.UTF_8)
        dos.writeByte(ScrcpyProtocol.TYPE_SET_CLIPBOARD)
        dos.writeLong(sequence)
        dos.writeByte(if (paste) 1 else 0)
        dos.writeInt(raw.size)
        dos.write(raw)
        dos.flush()
    }

    @Synchronized
    @Throws(IOException::class)
    fun setDisplayPower(on: Boolean) {
        dos.writeByte(ScrcpyProtocol.TYPE_SET_DISPLAY_POWER)
        dos.writeByte(if (on) 1 else 0)
        dos.flush()
    }

    @Synchronized
    @Throws(IOException::class)
    fun rotateDevice() {
        dos.writeByte(ScrcpyProtocol.TYPE_ROTATE_DEVICE)
        dos.flush()
    }

    @Synchronized
    @Throws(IOException::class)
    fun resetVideo() {
        dos.writeByte(ScrcpyProtocol.TYPE_RESET_VIDEO)
        dos.flush()
    }
}

sealed interface ScrcpyDeviceMessage {
    data class Clipboard(val text: String) : ScrcpyDeviceMessage
    data class AckClipboard(val sequence: Long) : ScrcpyDeviceMessage
    data class UhidOutput(val id: Int, val data: ByteArray) : ScrcpyDeviceMessage
}

class ScrcpyDeviceMessageReader(rawInput: InputStream) {
    private val dis = DataInputStream(BufferedInputStream(rawInput, 8192))

    @Throws(IOException::class)
    fun readNext(): ScrcpyDeviceMessage? {
        val type = try {
            dis.readUnsignedByte()
        } catch (_: EOFException) {
            return null
        }

        return when (type) {
            ScrcpyProtocol.DEVICE_MSG_TYPE_CLIPBOARD -> {
                val len = dis.readInt()
                if (len < 0 || len > 512 * 1024) throw IOException("Invalid clipboard len: $len")
                val buf = ByteArray(len)
                dis.readFully(buf)
                ScrcpyDeviceMessage.Clipboard(String(buf, StandardCharsets.UTF_8))
            }
            ScrcpyProtocol.DEVICE_MSG_TYPE_ACK_CLIPBOARD -> {
                ScrcpyDeviceMessage.AckClipboard(dis.readLong())
            }
            ScrcpyProtocol.DEVICE_MSG_TYPE_UHID_OUTPUT -> {
                val id = dis.readUnsignedShort()
                val len = dis.readUnsignedShort()
                val buf = ByteArray(len)
                dis.readFully(buf)
                ScrcpyDeviceMessage.UhidOutput(id, buf)
            }
            else -> throw IOException("Unknown scrcpy DeviceMessage type: $type")
        }
    }
}
