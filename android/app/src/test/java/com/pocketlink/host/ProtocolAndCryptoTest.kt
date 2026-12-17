package com.pocketlink.host

import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.rtc.BinaryControlFrame
import com.pocketlink.host.rtc.BinaryControlParser
import com.pocketlink.host.rtc.VideoPacketCodec
import com.pocketlink.host.scrcpy.ScrcpyControlWriter
import com.pocketlink.host.scrcpy.ScrcpyDeviceMessage
import com.pocketlink.host.scrcpy.ScrcpyDeviceMessageReader
import com.pocketlink.host.scrcpy.ScrcpyProtocol
import com.pocketlink.host.scrcpy.ScrcpyVideoPacket
import com.pocketlink.host.scrcpy.ScrcpyVideoReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class ProtocolAndCryptoTest {
    @Test
    fun hkdfGoldenVectorsMatchSignalingWorkerAndIos() {
        val deviceId = "00112233445566778899aabbccddeeff"
        val secretB64Url = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"

        val keys = PairCrypto.derivePairKeys(secretB64Url, deviceId)
        assertEquals("876abb16aaa46eb42b9f93f06fd15650", keys.roomId)
        assertEquals(
            "aca31e5f29ba2cea43363177675da7f8a54228cd29648ce84186201068843c48",
            PairCrypto.hexEncode(keys.workerToken)
        )
        assertEquals("rKMeXym6LOpDNjF3Z12n-KVCKM0pZIzoQYYgEGiEPEg", keys.workerTokenB64Url)
        assertEquals(
            "d905192f04a5877e4fb4af727eebd7a79e83f701397fdc2733ef2f8725a6b507",
            PairCrypto.hexEncode(keys.sigE2eeKey)
        )
        assertEquals(
            "6a7b4cbf52a8f0e48cc99f3a973fd26e01f99f2ff1a3120b798dc04a21d3f587",
            PairCrypto.hexEncode(keys.dcAuthKey)
        )
    }

    @Test
    fun signalingE2eeRoundTripAndAadCheck() {
        val keys = PairCrypto.derivePairKeys(
            "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8",
            "00112233445566778899aabbccddeeff"
        )
        val plaintext = """{"kind":"offer","sdp":"v=0\r\na=fingerprint:sha-256 AA:BB"}"""
        val enc = PairCrypto.encryptSignaling(keys.sigE2eeKey, keys.roomId, "sess-42", plaintext)
        val dec = PairCrypto.decryptSignaling(keys.sigE2eeKey, keys.roomId, "sess-42", enc.ivB64Url, enc.ctB64Url)
        assertEquals(plaintext, dec)

        var threw = false
        try {
            PairCrypto.decryptSignaling(keys.sigE2eeKey, keys.roomId, "wrong-sess", enc.ivB64Url, enc.ctB64Url)
        } catch (_: Exception) {
            threw = true
        }
        assertTrue("Tampered sessionId AAD must fail AES-GCM authentication", threw)
    }

    @Test
    fun scrcpyV51VideoStreamReadsSessionMetaConfigAndKeyframe() {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)

        // 1B dummy + 64B device name + 4B codecId
        dos.writeByte(0)
        val name = ByteArray(64)
        "Redmi K90".toByteArray(StandardCharsets.UTF_8).copyInto(name)
        dos.write(name)
        dos.writeInt(ScrcpyProtocol.CODEC_ID_H264)

        // 12B SessionMeta packet (bit 63 set, no payload bytes)
        dos.writeInt((ScrcpyProtocol.PACKET_FLAG_SESSION ushr 32).toInt())
        dos.writeInt(1080)
        dos.writeInt(2400)

        // Config packet (bit 62 set)
        val spsPps = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0, 0, 0, 1, 0x68, 0xCE.toByte())
        dos.writeLong(ScrcpyProtocol.PACKET_FLAG_CONFIG)
        dos.writeInt(spsPps.size)
        dos.write(spsPps)

        // Keyframe packet (bit 61 set + pts=12345us)
        val idr = byteArrayOf(0, 0, 0, 1, 0x65, 0x88.toByte(), 0x01)
        dos.writeLong(ScrcpyProtocol.PACKET_FLAG_KEY_FRAME or 12345L)
        dos.writeInt(idr.size)
        dos.write(idr)
        dos.flush()

        val reader = ScrcpyVideoReader(ByteArrayInputStream(baos.toByteArray()))
        val hs = reader.readHandshake()
        assertEquals("Redmi K90", hs.deviceName)
        assertEquals(ScrcpyProtocol.CODEC_ID_H264, hs.codecId)

        val p1 = reader.readNextPacket() as ScrcpyVideoPacket.SessionMeta
        assertEquals(1080, p1.width)
        assertEquals(2400, p1.height)
        assertFalse(p1.isClientResize)

        val p2 = reader.readNextPacket() as ScrcpyVideoPacket.Frame
        assertTrue(p2.isConfig)
        assertFalse(p2.isKeyFrame)
        assertArrayEquals(spsPps, p2.data)

        val p3 = reader.readNextPacket() as ScrcpyVideoPacket.Frame
        assertFalse(p3.isConfig)
        assertTrue(p3.isKeyFrame)
        assertEquals(12345L, p3.ptsUs)
        assertArrayEquals(idr, p3.data)
    }

    @Test
    fun scrcpyV51ControlWriterMatchesExactByteLayout() {
        val baos = ByteArrayOutputStream()
        val writer = ScrcpyControlWriter(baos)

        writer.injectTouch(
            action = 0,
            pointerId = 7L,
            x = 540,
            y = 1200,
            screenWidth = 1080,
            screenHeight = 2400,
            pressureU16 = 0xFFFF
        )
        writer.setClipboard(sequence = 99L, paste = true, text = "你好")
        writer.setDisplayPower(on = false)
        writer.resetVideo()

        val dis = DataInputStream(ByteArrayInputStream(baos.toByteArray()))

        // Touch: 32 bytes
        assertEquals(ScrcpyProtocol.TYPE_INJECT_TOUCH_EVENT, dis.readUnsignedByte())
        assertEquals(0, dis.readUnsignedByte())
        assertEquals(7L, dis.readLong())
        assertEquals(540, dis.readInt())
        assertEquals(1200, dis.readInt())
        assertEquals(1080, dis.readUnsignedShort())
        assertEquals(2400, dis.readUnsignedShort())
        assertEquals(0xFFFF, dis.readUnsignedShort())
        assertEquals(0, dis.readInt())
        assertEquals(0, dis.readInt())

        // Clipboard (Chinese UTF-8 = 6 bytes)
        assertEquals(ScrcpyProtocol.TYPE_SET_CLIPBOARD, dis.readUnsignedByte())
        assertEquals(99L, dis.readLong())
        assertEquals(1, dis.readUnsignedByte())
        val clipLen = dis.readInt()
        assertEquals(6, clipLen)
        val clipBytes = ByteArray(clipLen)
        dis.readFully(clipBytes)
        assertEquals("你好", String(clipBytes, StandardCharsets.UTF_8))

        // Display power off
        assertEquals(ScrcpyProtocol.TYPE_SET_DISPLAY_POWER, dis.readUnsignedByte())
        assertEquals(0, dis.readUnsignedByte())

        // Reset video (type 17)
        assertEquals(ScrcpyProtocol.TYPE_RESET_VIDEO, dis.readUnsignedByte())
    }

    @Test
    fun scrcpyDeviceClipboardMessageParsesUtf8() {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        val text = "来自 Redmi K90 的剪贴板"
        val raw = text.toByteArray(StandardCharsets.UTF_8)
        dos.writeByte(ScrcpyProtocol.DEVICE_MSG_TYPE_CLIPBOARD)
        dos.writeInt(raw.size)
        dos.write(raw)
        dos.flush()

        val reader = ScrcpyDeviceMessageReader(ByteArrayInputStream(baos.toByteArray()))
        val msg = reader.readNext() as ScrcpyDeviceMessage.Clipboard
        assertEquals(text, msg.text)
    }

    @Test
    fun videoChunkerAndBinaryTouchParser() {
        val payload = ByteArray(35_000) { (it and 0xFF).toByte() }
        val chunks = VideoPacketCodec.chunkFrame(
            frameId = 42,
            ptsMs = 1001,
            width = 1080,
            height = 2400,
            isConfig = false,
            isKeyFrame = true,
            payload = payload
        )
        assertEquals(3, chunks.size)

        val h0 = ByteBuffer.wrap(chunks[0]).order(ByteOrder.BIG_ENDIAN)
        assertEquals(VideoPacketCodec.VERSION, h0.get())
        assertEquals((VideoPacketCodec.FLAG_KEYFRAME or VideoPacketCodec.FLAG_FIRST).toByte(), h0.get())
        assertEquals(0.toShort(), h0.short)
        assertEquals(3.toShort(), h0.short)
        assertEquals(1080.toShort(), h0.short)
        assertEquals(2400.toShort(), h0.short)
        assertEquals(0.toShort(), h0.short)
        assertEquals(42, h0.int)
        assertEquals(1001, h0.int)

        val touchBuf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
            .put(BinaryControlParser.TYPE_TOUCH)
            .put(2.toByte())
            .putInt(1)
            .putShort(32768.toShort())
            .putShort(65535.toShort())
            .putShort(0xFFFF.toShort())
            .putInt(0)
            .array()
        val parsed = BinaryControlParser.parse(touchBuf) as BinaryControlFrame.Touch
        assertEquals(2, parsed.action)
        assertEquals(1, parsed.pointerId)
        assertEquals(32768, parsed.xNorm)
        assertEquals(65535, parsed.yNorm)
        assertEquals(65535, parsed.pressureU16)
    }
}
