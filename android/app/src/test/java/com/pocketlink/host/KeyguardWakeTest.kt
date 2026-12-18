package com.pocketlink.host

import com.pocketlink.host.rtc.KeyguardWake
import com.pocketlink.host.service.LockState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyguardWakeTest {
    private val id = "01234567-89ab-4cde-8fab-0123456789ab"

    @Test fun onlyOneCanonicalRequestPerSession() {
        val wake = KeyguardWake()
        assertFalse(wake.claim(id.uppercase()))
        assertFalse(wake.claim("a".repeat(36)))
        assertFalse(wake.claim(id.dropLast(1)))
        assertTrue(wake.claim(id))
        assertFalse(wake.claim(id))
        assertFalse(wake.claim(id.dropLast(1) + "c"))
    }

    @Test fun requiresSameKnownLockAndScreenOff() {
        val wake = KeyguardWake()
        assertTrue(wake.claim(id))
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
        val wake = KeyguardWake()
        val lock = LockState.SHOWING
        assertFalse(wake.canWake(lock, lock, false, 0))
        assertTrue(wake.claim(id))
        assertTrue(wake.canWake(lock, lock, false, 2_999))
        assertFalse(wake.canWake(lock, lock, false, 3_000))
        wake.cancel()
        assertFalse(wake.canWake(lock, lock, false, 200))
        assertFalse(KeyguardWake().apply { cancel() }.claim(id))
    }
}
