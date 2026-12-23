package com.pocketlink.host

import com.pocketlink.host.controller.BinaryControlEncoder
import com.pocketlink.host.controller.H264StreamReassembler
import com.pocketlink.host.controller.PairingParseResult
import com.pocketlink.host.controller.PairingUriParser
import com.pocketlink.host.crypto.HostIdentity
import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.rtc.BinaryControlFrame
import com.pocketlink.host.rtc.BinaryControlParser
import com.pocketlink.host.rtc.VideoPacketCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerProtocolTest {

    @Test
    fun pairingUriParserRoundTripsHostIdentity() {
        val secret = PairCrypto.base64UrlEncode(PairCrypto.randomBytes(32))
        val id = PairCrypto.randomHex(16)
        val identity = HostIdentity(
            deviceId = id,
            pairSecretB64Url = secret,
            deviceName = "Pixel 9 Pro",
            signalingUrl = "https://signal.example.workers.dev",
            accessPasscode = "p@ss+123"
        )
        val uri = PairCrypto.buildPairingUri(identity)
        val parsed = PairingUriParser.parse(uri)
        assertTrue(parsed is PairingParseResult.Success)
        val device = (parsed as PairingParseResult.Success).device
        assertEquals(id.lowercase(), device.id)
        assertEquals("Pixel 9 Pro", device.name)
        assertEquals("https://signal.example.workers.dev", device.signalingUrl)
        assertEquals(secret, device.pairSecretB64Url)
        assertEquals("p@ss+123", device.accessPasscode)

        // Derived keys must match host side bit-for-bit
        val hostKeys = PairCrypto.derivePairKeys(secret, id)
        val ctrlKeys = device.deriveKeys()
        assertEquals(hostKeys.roomId, ctrlKeys.roomId)
        assertArrayEquals(hostKeys.dcAuthKey, ctrlKeys.dcAuthKey)
        assertArrayEquals(hostKeys.sigE2eeKey, ctrlKeys.sigE2eeKey)
    }

    @Test
    fun pairingUriParserRejectsConfigAndInvalidUris() {
        assertTrue(PairingUriParser.parse("pocketlink://config?v=1&u=https://a.dev") is PairingParseResult.Error)
        assertTrue(PairingUriParser.parse("https://example.com") is PairingParseResult.Error)
        assertTrue(PairingUriParser.parse("pocketlink://pair?v=1&u=https://a.dev&d=short&k=abc") is PairingParseResult.Error)
    }

    @Test
    fun h264ReassemblerReconstructsMultiChunkKeyframeAndExtractsSpsPps() {
        val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1E, 0xAB.toByte())
        val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
        val idr = ByteArray(24_000) { i -> if (i == 0) 0x65 else (i and 0x7F).toByte() }

        val annexB = H264StreamReassembler.withStartCode(sps) +
            H264StreamReassembler.withStartCode(pps) +
            H264StreamReassembler.withStartCode(idr)

        val chunks = VideoPacketCodec.chunkFrame(
            frameId = 42,
            ptsMs = 1234,
            width = 1080,
            height = 2400,
            isConfig = false,
            isKeyFrame = true,
            payload = annexB
        )
        assertTrue(chunks.size >= 2)

        val reassembler = H264StreamReassembler()
        var assembled = null as com.pocketlink.host.controller.AssembledH264Frame?
        for (chunk in chunks) {
            assembled = reassembler.ingestChunk(chunk)
        }
        assertNotNull(assembled)
        val frame = assembled!!
        assertEquals(42, frame.frameId)
        assertEquals(1234, frame.ptsMs)
        assertEquals(1080, frame.width)
        assertEquals(2400, frame.height)
        assertTrue(frame.isKeyFrame)
        assertArrayEquals(sps, frame.sps)
        assertArrayEquals(pps, frame.pps)
        assertArrayEquals(annexB, frame.annexBData)
    }

    @Test
    fun binaryControlEncoderMatchesHostParserBitForBit() {
        val touchBytes = BinaryControlEncoder.encodeTouch(
            action = BinaryControlEncoder.TOUCH_MOVE,
            pointerId = 7,
            xNormalized = 0.5f,
            yNormalized = 0.25f,
            pressure = 0.8f
        )
        val parsedTouch = BinaryControlParser.parse(touchBytes) as BinaryControlFrame.Touch
        assertEquals(BinaryControlEncoder.TOUCH_MOVE, parsedTouch.action)
        assertEquals(7, parsedTouch.pointerId)
        assertTrue(parsedTouch.xNorm in 32767..32768)
        assertTrue(parsedTouch.yNorm in 16383..16384)

        val scrollBytes = BinaryControlEncoder.encodeScroll(0.5f, 0.5f, -1.5f, 2.25f)
        val parsedScroll = BinaryControlParser.parse(scrollBytes) as BinaryControlFrame.Scroll
        assertEquals(-1.5f, parsedScroll.hScroll, 0.0001f)
        assertEquals(2.25f, parsedScroll.vScroll, 0.0001f)
    }
}
