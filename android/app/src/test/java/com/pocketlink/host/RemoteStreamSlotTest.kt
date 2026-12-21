package com.pocketlink.host

import com.pocketlink.host.activation.RemoteStreamSlot
import com.pocketlink.host.activation.ScrcpySessionHandle
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class RemoteStreamSlotTest {
    @Test fun replacementWaitsForBackendShutdownEvenAfterReaderReturns() = runBlocking {
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val count = AtomicInteger()
        val readEnded = CompletableDeferred<Unit>()
        val running = CompletableDeferred<Unit>()
        val nextStarted = CompletableDeferred<Unit>()
        val handle = ScrcpySessionHandle("test", "demo", ByteArrayInputStream(byteArrayOf()),
            ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream()) {
            entered.countDown()
            check(finish.await(5, TimeUnit.SECONDS))
            count.incrementAndGet()
        }
        withTimeout(10_000) {
            val reader = launch(Dispatchers.IO) {
                RemoteStreamSlot.use {
                    running.complete(Unit)
                    readEnded.await()
                    handle.close()
                    assertEquals(1, count.get())
                }
            }
            running.await()
            val stopping = launch(Dispatchers.IO) { handle.close() }
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                readEnded.complete(Unit)
                launch(start = CoroutineStart.UNDISPATCHED) {
                    RemoteStreamSlot.use {
                        assertEquals(1, count.get())
                        nextStarted.complete(Unit)
                    }
                }
                assertFalse(nextStarted.isCompleted)
            } finally {
                finish.countDown()
            }
            reader.join()
            stopping.join()
            nextStarted.await()
            handle.close()
            assertEquals(1, count.get())
        }
    }

    @Test fun cancelledQueuedRestartNeverStartsItsOwnServer() = runBlocking {
        val starts = AtomicInteger()
        RemoteStreamSlot.use {
            val waiting = launch(start = CoroutineStart.UNDISPATCHED) {
                RemoteStreamSlot.use { starts.incrementAndGet() }
            }
            waiting.cancel()
            waiting.join()
        }
        RemoteStreamSlot.use { starts.incrementAndGet() }
        assertEquals(1, starts.get())
    }
}
