package com.pocketlink.host

import android.view.KeyEvent
import com.pocketlink.host.crypto.AutoUnlockPinValidator
import com.pocketlink.host.service.LockWindowGuard
import com.pocketlink.host.service.LockWindowVerdict
import com.pocketlink.host.service.PinKeyMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AutoUnlockGuardTest {
    @Test fun validatesPinLengthAndAsciiCharacters() {
        assertNull(AutoUnlockPinValidator.validate("1234"))
        assertNull(AutoUnlockPinValidator.validate("246810"))
        assertNull(AutoUnlockPinValidator.validate("Ab12!@#"))
        assertNotNull(AutoUnlockPinValidator.validate("123"))
        assertNotNull(AutoUnlockPinValidator.validate("12345678901234567"))
        assertNotNull(AutoUnlockPinValidator.validate("12 34"))
        assertNotNull(AutoUnlockPinValidator.validate("密码1234"))
    }

    @Test fun allowsTrustedSystemUiLockscreenAndBouncerWindows() {
        val sample = """
            SIM=READY
              mCurrentFocus=Window{a1b2c3 u0 NotificationShade}
              mFocusedApp=ActivityRecord{999 u0 com.tencent.mm/.ui.LauncherUI}
              showing=true
              occluded=false
            __PL_END__
        """.trimIndent()
        val report = LockWindowGuard.evaluate(sample)
        assertEquals(LockWindowVerdict.ALLOW_KEYGUARD, report.verdict)
        assertEquals("NotificationShade", report.focusToken)
    }

    @Test fun blocksSimPinAntiMistouchOccludedAndThirdPartyWindows() {
        val simPin = """
            SIM=PIN_REQUIRED
              mCurrentFocus=Window{1 u0 NotificationShade}
            __PL_END__
        """.trimIndent()
        assertEquals(LockWindowVerdict.BLOCKED_SIM_PIN, LockWindowGuard.evaluate(simPin).verdict)

        val antiMistouch = """
            SIM=READY
              mCurrentFocus=Window{2 u0 com.android.systemui/MiuiAntiMistouchView}
            __PL_END__
        """.trimIndent()
        assertEquals(LockWindowVerdict.BLOCKED_OVERLAY, LockWindowGuard.evaluate(antiMistouch).verdict)

        val occluded = """
            SIM=READY
              mCurrentFocus=Window{3 u0 NotificationShade}
              occluded=true
            __PL_END__
        """.trimIndent()
        assertEquals(LockWindowVerdict.BLOCKED_OCCLUDED, LockWindowGuard.evaluate(occluded).verdict)

        val paymentApp = """
            SIM=READY
              mCurrentFocus=Window{4 u0 com.eg.android.AlipayGphone/.PayActivity}
            __PL_END__
        """.trimIndent()
        assertEquals(LockWindowVerdict.BLOCKED_UNTRUSTED_WINDOW, LockWindowGuard.evaluate(paymentApp).verdict)

        assertEquals(LockWindowVerdict.PROBE_UNAVAILABLE, LockWindowGuard.evaluate("").verdict)
    }

    @Test fun mapsDigitsAndMixedCaseAsciiKeystrokes() {
        assertEquals(KeyEvent.KEYCODE_0, PinKeyMapper.mapChar('0')?.keyCode)
        assertEquals(KeyEvent.KEYCODE_9, PinKeyMapper.mapChar('9')?.keyCode)
        assertEquals(0, PinKeyMapper.mapChar('a')?.metaState)
        assertEquals(KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON, PinKeyMapper.mapChar('A')?.metaState)
    }
}
