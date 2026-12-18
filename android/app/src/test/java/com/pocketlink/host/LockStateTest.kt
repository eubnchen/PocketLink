package com.pocketlink.host

import com.pocketlink.host.service.LockState
import org.junit.Assert.assertEquals
import org.junit.Test

class LockStateTest {
    @Test fun authenticationAlwaysTakesPrecedenceOverVisibility() {
        assertEquals(LockState.AUTH_REQUIRED, LockState.read(true, true))
        assertEquals(LockState.AUTH_REQUIRED, LockState.read(true, false))
    }

    @Test fun trustedLockScreenIsNotTheSameAsOpen() {
        assertEquals(LockState.SHOWING, LockState.read(false, true))
        assertEquals(LockState.OPEN, LockState.read(false, false))
    }
}
