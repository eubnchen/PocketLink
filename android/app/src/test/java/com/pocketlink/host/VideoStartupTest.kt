package com.pocketlink.host

import com.pocketlink.host.rtc.VideoStartGate
import org.junit.Assert.*
import org.junit.Test

class VideoStartupTest {
    @Test fun receiverMustArmFeedOnceAfterVerification() {
        val gate = VideoStartGate()
        assertFalse(gate.receiverReady())
        assertFalse(gate.videoOpened())
        assertFalse(gate.authenticated(waitForReceiver = true))
        assertFalse(gate.authenticated(waitForReceiver = false))
        assertFalse(gate.started)
        assertTrue(gate.receiverReady())
        assertTrue(gate.started)
        assertFalse(gate.receiverReady())
        assertFalse(gate.videoOpened())
    }

    @Test fun eitherChannelMayOpenLast() {
        for (openFirst in listOf(true, false)) {
            val gate = VideoStartGate()
            assertFalse(gate.authenticated(waitForReceiver = true))
            if (openFirst) {
                assertFalse(gate.videoOpened())
                assertTrue(gate.receiverReady())
            } else {
                assertFalse(gate.receiverReady())
                assertTrue(gate.videoOpened())
            }
            assertFalse(gate.receiverReady())
            assertFalse(gate.videoOpened())
        }
    }

    @Test fun previousClientsDoNotNeedANewMessage() {
        for (openFirst in listOf(true, false)) {
            val gate = VideoStartGate()
            if (openFirst) assertFalse(gate.videoOpened())
            assertEquals(openFirst, gate.authenticated(waitForReceiver = false))
            assertEquals(!openFirst, gate.videoOpened())
            assertFalse(gate.receiverReady())
        }
    }
}
