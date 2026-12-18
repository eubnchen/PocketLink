package com.pocketlink.host

import com.pocketlink.host.activation.PairingReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingReplyTest {
    @Test
    fun codeAloneRequiresAValidDiscoveredPortAndPreservesZeros() {
        val reply = requireNotNull(PairingReply.parse(" 001234 ", 43210))
        assertEquals(43210, reply.port)
        assertEquals("001234", reply.code)
        for (port in listOf(null, -1, 0, 65536)) {
            assertNull(PairingReply.parse("001234", port))
        }
    }

    @Test
    fun explicitPortWorksWithoutDiscoveryAndOverridesAnOldPort() {
        for (separator in listOf(" ", "　", ":", "：", ",", "，", " ：　", "")) {
            for (discovered in listOf(null, 45678)) {
                val reply = requireNotNull(PairingReply.parse(" 43210${separator}001234 ", discovered))
                assertEquals(43210, reply.port)
                assertEquals("001234", reply.code)
            }
        }
    }

    @Test
    fun acceptsPortLimitsAndRejectsInvalidPortsEvenWithDiscovery() {
        assertEquals(1, PairingReply.parse("1 123456", null)?.port)
        assertEquals(65535, PairingReply.parse("65535123456", null)?.port)
        for (input in listOf("0 123456", "00000123456", "-1 123456", "65536 123456", "65536123456", "123456 123456")) {
            assertNull(PairingReply.parse(input, 43210))
        }
    }

    @Test
    fun rejectsAmbiguousNonAsciiAndOverlongInput() {
        for (input in listOf(
            "", "12345", "1234567", "1234567890", "123456789012", "123 456",
            "１２３４５６", "12345a", "43210 １２３４５６", "４３２１０ 123456",
            "43210 12345", "43210 1234567", "43210::123456", "43210 123456 extra",
            "127.0.0.1:43210 123456", "43210\n123456", " ".repeat(65) + "123456"
        )) {
            assertNull(PairingReply.parse(input, 43210))
        }
    }
}
