package com.pocketlink.host

import com.pocketlink.host.crypto.PairCrypto
import com.pocketlink.host.rtc.SignalingHealthChecker.verifyAccess
import com.pocketlink.host.rtc.authenticateHost
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class SignalingHealthTest {
    @Test fun checkAccessBeforeAndAfterHostRegistration() {
        verifyAccess(404, """{"error":"ROOM_NOT_BOUND"}""")
        verifyAccess(200, """{"iceServers":[{"urls":["stun:example.org"]}]}""")
        assertTrue(runCatching { verifyAccess(404, """{"error":"NOT_FOUND"}""") }.isFailure)
        assertTrue(runCatching { verifyAccess(200, """{"iceServers":[]}""") }.isFailure)
        assertTrue(runCatching { verifyAccess(200, "not JSON") }.isFailure)
        val denied = runCatching { verifyAccess(403, "denied") }.exceptionOrNull()
        assertTrue(denied?.message.orEmpty().contains("口令"))
    }

    @Test fun onlyWebSocketBindsTheRoom() {
        val keys = PairCrypto.derivePairKeys(PairCrypto.base64UrlEncode(ByteArray(32)), "1".repeat(32))
        fun request(action: String, pass: String) = Request.Builder().url("https://example.org")
            .authenticateHost(keys, action, pass).build()
        val probe = request("ice", "demo")
        assertNull(probe.header("X-PL-Bind"))
        assertEquals("demo", probe.header("X-PL-Pass"))
        assertEquals(PairCrypto.signWorkerRequest(keys.workerToken, "ice", keys.roomId, "host",
            probe.header("X-PL-Ts")!!.toLong(), probe.header("X-PL-Nonce")!!), probe.header("X-PL-Sig"))
        val socket = request("ws", "")
        assertEquals(keys.workerTokenB64Url, socket.header("X-PL-Bind"))
        assertNull(socket.header("X-PL-Pass"))
    }
}
