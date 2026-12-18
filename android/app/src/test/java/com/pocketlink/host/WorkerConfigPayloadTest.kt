package com.pocketlink.host

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.pocketlink.host.ui.WorkerConfigPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkerConfigPayloadTest {
    private val prefix = "pocketlink://config?v=1&u="
    private val server = "https%3A%2F%2Frelay.example.org"

    @Test
    fun readsWorkerConfigFromQrCode() {
        val text = "$prefix$server&p=A%26B%3D"
        val size = 400
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) 0xff000000.toInt() else -1 }
        val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(size, size, pixels)))
        val config = requireNotNull(WorkerConfigPayload.parse(QRCodeReader().decode(image).text))
        assertEquals("https://relay.example.org", config.url)
        assertEquals("A&B=", config.passcode)
    }

    @Test
    fun decodesEachValueOnceAndPreservesPasscodeDelimiters() {
        val config = requireNotNull(
            WorkerConfigPayload.parse("  $prefix$server%3A8443%2F&p=A%26B%3DC%23%2B+%252F\n")
        )
        assertEquals("https://relay.example.org:8443", config.url)
        assertEquals("A&B=C#++%2F", config.passcode)
    }

    @Test
    fun absentPasscodeClearsPreviousServersPasscode() {
        val config = requireNotNull(WorkerConfigPayload.parse("$prefix$server"))
        assertEquals("", config.passcode)
    }

    @Test
    fun rejectsDeviceCodesAndAmbiguousConfiguration() {
        val valid = "$prefix$server&p=demo"
        listOf(
            valid.replace("://config", "://pair"),
            valid.replace("://config", "://config@other"),
            valid.replace("v=1", "v=2"),
            valid + "&u=$server",
            valid + "&p=more",
            valid + "&k=deviceKey",
            valid + "#fragment",
            valid + "%0Ainjected",
            valid + "%ZZ",
            valid + "%FF",
            valid + "x".repeat(4096)
        ).forEach { assertNull(WorkerConfigPayload.parse(it)) }
    }

    @Test
    fun rejectsInsecureUrlsAndNonRootWorkerAddresses() {
        listOf(
            "http://relay.example.org",
            "https://user@relay.example.org",
            "https://relay.example.org:65536",
            "https://relay.example.org/health",
            "https://relay.example.org%3Fother=123",
            "https://relay.example.org%23fragment",
            "https:///no-host"
        ).forEach { assertNull(WorkerConfigPayload.parse(prefix + it)) }
    }
}
