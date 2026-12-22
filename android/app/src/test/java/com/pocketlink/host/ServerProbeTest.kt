package com.pocketlink.host

import com.pocketlink.host.activation.RemoteStreamSlot
import com.pocketlink.host.activation.ServerProbe
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class ServerProbeTest {
    private val hash = "0aBC".repeat(16)

    @Test fun replyIsCompleteBeforePeerCloses() {
        for (ending in listOf("\n", "\r\n")) {
            for (size in listOf(1, 2, 9, 16, 68, 69)) {
                val peer = object : ByteArrayInputStream("PL:$hash$ending".toByteArray()) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        check(available() > 0) { "An extra read would wait forever for EOF" }
                        return super.read(b, off, minOf(size, len))
                    }
                }
                assertEquals(hash, ServerProbe.readDigest(peer))
            }
        }
    }

    @Test fun skipsLeadingShellOutputBeforeMarkerWithoutWaitingForEof() {
        val payload = "warning: linker unused\r\ninfo: ok\nPL:$hash\n"
        val peer = object : ByteArrayInputStream(payload.toByteArray()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                check(available() > 0) { "Must stop immediately after PL marker line" }
                return super.read(b, off, minOf(7, len))
            }
        }
        assertEquals(hash, ServerProbe.readDigest(peer))
    }

    @Test fun explicitMissingFileIsDistinctFromTruncatedOrUnexpectedOutput() {
        assertNull(ServerProbe.readDigest("PL:\n".byteInputStream()))
        assertNull(ServerProbe.readDigest("notice\nPL:\n".byteInputStream()))
        for (invalid in listOf("", "PL:", "PL:$hash", "PL:xx\n", "x".repeat(90), "x".repeat(2100), "PL:${"z".repeat(64)}\n")) {
            assertThrows(IOException::class.java) { ServerProbe.readDigest(invalid.byteInputStream()) }
        }
    }

    @Test(timeout = 5_000) fun timeoutReleasesSlotForNextSession() = runBlocking {
        val interrupted = CountDownLatch(1)
        val stalled = object : InputStream() {
            override fun read(): Int = try {
                Thread.sleep(15_000)
                -1
            } finally {
                interrupted.countDown()
            }
        }
        try {
            RemoteStreamSlot.use {
                withTimeout(500) { runInterruptible(Dispatchers.IO) { ServerProbe.readDigest(stalled) } }
            }
            fail("Missing timeout")
        } catch (_: TimeoutCancellationException) {
            assertTrue(interrupted.await(1, TimeUnit.SECONDS))
        }
        withTimeout(1_000) {
            RemoteStreamSlot.use { assertEquals(hash, ServerProbe.readDigest("PL:$hash\n".byteInputStream())) }
        }
    }
}
