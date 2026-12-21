package com.pocketlink.host

import com.pocketlink.host.rtc.HostConnection
import com.pocketlink.host.rtc.EarlyCandidates
import com.pocketlink.host.rtc.KeyguardSession
import com.pocketlink.host.rtc.StandbyRetry
import org.junit.Assert.*
import org.junit.Test

class HostConnectionTest {
    @Test fun candidatesWaitForRemoteSdpAndAreScopedToOneSession() {
        val buffer = EarlyCandidates<Int>()
        repeat(200) { assertNull(buffer.accept(it)) }
        assertEquals((0 until 128).toList(), buffer.ready())
        assertTrue(buffer.ready().isEmpty())
        assertEquals(300, buffer.accept(300))
        assertNull(EarlyCandidates<Int>().accept(301))
    }

    @Test fun networkInterruptionRevokesPendingWakeOnly() {
        val guard = KeyguardSession()
        guard.cancelIfPending()
        assertFalse(guard.cancelled)
        assertTrue(guard.claimWake("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"))
        guard.cancelIfPending()
        assertTrue(guard.cancelled)
        assertFalse(guard.claimDismissal("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"))
    }

    @Test fun delayedSetupAndCloseCannotReplaceTheNewSession() {
        val gate = HostConnection()
        val first = gate.begin("a")!!
        assertNull(gate.begin("a"))
        val second = gate.begin("b")!!
        assertFalse(gate.owns(first))
        assertFalse(gate.end(first))
        assertFalse(gate.matches("a"))
        assertFalse(gate.matches(null))
        assertTrue(gate.matches("b"))
        assertTrue(gate.end(second))
        assertFalse(gate.end(second))
        assertFalse(gate.matches(null))
    }

    @Test fun reusedIdGetsADifferentLifetime() {
        val gate = HostConnection()
        assertNull(gate.begin(" "))
        val old = gate.begin("a")!!
        gate.end(old)
        val fresh = gate.begin("a")!!
        assertFalse(gate.end(old))
        assertTrue(gate.owns(fresh))
    }

    @Test fun backoffBoundedAndResetAfterConfirmation() {
        val retry = StandbyRetry()
        assertEquals(listOf(2L, 4L, 8L, 16L, 30L, 30L), List(6) { retry.failure(503)!! / 1000 })
        retry.confirmed()
        assertEquals(2_000L, retry.failure())
    }

    @Test fun accessFailureOrReplacementMustNotStartRetryLoop() {
        for (status in listOf(401, 403, 404)) {
            val retry = StandbyRetry()
            assertNull(retry.failure(status))
            assertTrue(retry.blocked)
            assertNull(retry.failure())
        }
        assertNull(StandbyRetry().failure(close = 4001))
    }
}
