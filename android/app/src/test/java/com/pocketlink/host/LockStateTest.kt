package com.pocketlink.host

import com.pocketlink.host.service.LockState
import org.junit.Assert.assertEquals
import org.junit.Test

class LockStateTest {
    @Test fun authenticationRequiresAConsistentLockReport() {
        assertEquals(LockState.AUTH_REQUIRED, LockState.read(true, true))
        assertEquals(LockState.UNKNOWN, LockState.read(true, false))
    }

    @Test fun ordinaryInputRequiresAnInteractiveOpenDevice() {
        for (state in LockState.values()) {
            assertEquals(false, state.allowsInput(false))
            assertEquals(state == LockState.OPEN, state.allowsInput(true))
        }
    }

    @Test fun trustedLockScreenIsNotTheSameAsOpen() {
        assertEquals(LockState.SHOWING, LockState.read(false, true))
        assertEquals(LockState.OPEN, LockState.read(false, false))
    }
}
