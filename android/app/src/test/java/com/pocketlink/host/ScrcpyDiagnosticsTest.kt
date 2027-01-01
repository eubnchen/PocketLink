package com.pocketlink.host

import com.pocketlink.host.activation.ScrcpyDiagnosticCode
import com.pocketlink.host.activation.ScrcpyDiagnostics
import com.pocketlink.host.activation.ScrcpyStartException
import java.io.IOException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class ScrcpyDiagnosticsTest {
    @Test fun classifiesServerLogLinesIntoAllowlistedCodes() {
        assertEquals(
            ScrcpyDiagnosticCode.PERMISSION_DENIED,
            ScrcpyDiagnostics.classifyLines(listOf("java.lang.SecurityException: INJECT_EVENTS denied"))
        )
        assertEquals(
            ScrcpyDiagnosticCode.ENCODER_ERROR,
            ScrcpyDiagnostics.classifyLines(listOf("ERROR: MediaCodec configure failed"))
        )
        assertEquals(
            ScrcpyDiagnosticCode.DISPLAY_ERROR,
            ScrcpyDiagnostics.classifyLines(listOf("Could not create VirtualDisplay surface"))
        )
        assertEquals(
            ScrcpyDiagnosticCode.SCRCPY_EXITED,
            ScrcpyDiagnostics.classifyLines(listOf("unexpected termination"))
        )
        assertEquals(
            ScrcpyDiagnosticCode.SCRCPY_EXITED,
            ScrcpyDiagnostics.classifyLines(emptyList())
        )
    }

    @Test fun preservesExplicitStartExceptionAndMapsTimeouts() {
        val explicit = ScrcpyStartException(ScrcpyDiagnosticCode.ADB_OPEN_TIMEOUT, "open timed out")
        assertEquals(ScrcpyDiagnosticCode.ADB_OPEN_TIMEOUT, ScrcpyDiagnostics.classifyException(explicit))

        assertEquals(
            ScrcpyDiagnosticCode.ADB_WIFI_DISABLED,
            ScrcpyDiagnostics.classifyException(IllegalStateException("被控端「无线调试」开关已关闭"))
        )
        assertEquals(
            ScrcpyDiagnosticCode.ADB_NOT_CONNECTED,
            ScrcpyDiagnostics.classifyException(IllegalStateException("无线调试未连接，请先开启无线调试并完成配对"))
        )
        assertEquals(
            ScrcpyDiagnosticCode.ACTIVATION_REQUIRED,
            ScrcpyDiagnostics.classifyException(IllegalStateException("未激活：请先激活"))
        )
        assertEquals(
            ScrcpyDiagnosticCode.JAR_VERIFY_FAILED,
            ScrcpyDiagnostics.classifyException(IOException("Server verification failed"))
        )

        var timeoutErr: TimeoutCancellationException? = null
        try {
            runBlocking { withTimeout(1) { kotlinx.coroutines.delay(100) } }
        } catch (e: TimeoutCancellationException) {
            timeoutErr = e
        }
        assertEquals(
            ScrcpyDiagnosticCode.STARTUP_TIMEOUT,
            ScrcpyDiagnostics.classifyException(requireNotNull(timeoutErr))
        )
    }
}
