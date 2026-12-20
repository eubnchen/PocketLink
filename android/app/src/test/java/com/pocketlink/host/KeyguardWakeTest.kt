package com.pocketlink.host

import com.pocketlink.host.rtc.KeyguardSession
import com.pocketlink.host.service.LockState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyguardWakeTest {
    private val id = "01234567-89ab-4cde-8fab-0123456789ab"

    @Test fun onlyOneCanonicalRequestPerSession() {
        val wake = KeyguardSession()
        assertFalse(wake.claimWake(id.uppercase()))
        assertFalse(wake.claimWake("a".repeat(36)))
        assertFalse(wake.claimWake(id.dropLast(1)))
        assertTrue(wake.claimWake(id))
        assertFalse(wake.claimWake(id))
        assertFalse(wake.claimWake(id.dropLast(1) + "c"))
    }

    @Test fun dismissalIsOneShotEvenAfterWakeOrLostReply() {
        for (firstWake in listOf(false, true)) {
            val session = KeyguardSession()
            if (firstWake) assertTrue(session.claimWake(id))
            assertFalse(session.claimDismissal(id.uppercase()))
            assertFalse(session.claimDismissal("-".repeat(36)))
            assertTrue(session.claimDismissal(id))
            assertFalse(session.claimDismissal(id))
            assertFalse(session.claimDismissal(id.dropLast(1) + "c"))
            assertFalse(session.claimWake(id))
            assertFalse(session.canWake(LockState.SHOWING, LockState.SHOWING, false, 50))
        }
        assertTrue(KeyguardSession().claimDismissal(id))
    }

    @Test fun onlyAnInteractiveTrustedSwipeCanBeDismissed() {
        val session = KeyguardSession()
        assertFalse(session.canDismiss(LockState.SHOWING, true, 0L))
        assertTrue(session.claimDismissal(id))
        for (lock in LockState.values()) {
            assertFalse(session.canDismiss(lock, false, 0L))
            assertFalse(session.canDismiss(lock, true, -1L))
            assertFalse(session.canDismiss(lock, true, 3_000L))
            if (lock == LockState.SHOWING) assertTrue(session.canDismiss(lock, true, 2_999L))
            else assertFalse(session.canDismiss(lock, true, 0L))
        }
        session.cancel()
        assertFalse(session.canDismiss(LockState.SHOWING, true, 0L))
        assertFalse(KeyguardSession().apply { cancel() }.claimDismissal(id))
    }

    @Test fun concurrentDismissalsHaveOnlyOneWinner() {
        val session = KeyguardSession()
        val start = java.util.concurrent.CountDownLatch(1)
        val count = java.util.concurrent.atomic.AtomicInteger()
        val contenders = List(12) {
            kotlin.concurrent.thread {
                start.await()
                if (session.claimDismissal(id)) count.incrementAndGet()
            }
        }
        start.countDown()
        contenders.forEach { it.join() }
        org.junit.Assert.assertEquals(1, count.get())
    }

    @Test fun requiresSameKnownLockAndScreenOff() {
        val wake = KeyguardSession()
        assertTrue(wake.claimWake(id))
        for (lock in listOf(LockState.SHOWING, LockState.AUTH_REQUIRED)) {
            assertTrue(wake.canWake(lock, lock, false, 0))
            assertFalse(wake.canWake(lock, lock, true, 0))
            for (other in LockState.values().filter { it != lock }) {
                assertFalse(wake.canWake(lock, other, false, 0))
            }
        }
        for (lock in listOf(LockState.OPEN, LockState.UNKNOWN)) {
            assertFalse(wake.canWake(lock, lock, false, 0))
        }
    }

    @Test fun lateOrDisconnectedWritersCannotWake() {
        val wake = KeyguardSession()
        val lock = LockState.SHOWING
        assertFalse(wake.canWake(lock, lock, false, 0))
        assertTrue(wake.claimWake(id))
        assertTrue(wake.canWake(lock, lock, false, 2_999))
        assertFalse(wake.canWake(lock, lock, false, 3_000))
        wake.cancel()
        assertFalse(wake.canWake(lock, lock, false, 200))
        assertFalse(KeyguardSession().apply { cancel() }.claimWake(id))
    }
}
