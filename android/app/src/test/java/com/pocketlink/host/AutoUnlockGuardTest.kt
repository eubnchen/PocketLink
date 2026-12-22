package com.pocketlink.host

import android.view.KeyEvent
import com.pocketlink.host.crypto.AutoUnlockPinValidator
import com.pocketlink.host.service.KeyguardUiProbeParser
import com.pocketlink.host.service.KeyguardUiProbeResult
import com.pocketlink.host.service.LockWindowGuard
import com.pocketlink.host.service.LockWindowVerdict
import com.pocketlink.host.service.NotificationCountParser
import com.pocketlink.host.service.PinKeyMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun parsesKeyguardUiHelperOutputAndBlocksUnsafeStates() {
        val ready = """
            STATUS=KEYPAD_READY
            SCREEN=1220x2712
            PKG=com.android.systemui
            DIGITS=0:610,2210;1:305,1520;2:610,1520;3:915,1520;4:305,1750;5:610,1750;6:915,1750;7:305,1980;8:610,1980;9:915,1980
            ENTER=915,2210
            __PL_END__
        """.trimIndent()
        val parsed = KeyguardUiProbeParser.parse(ready)
        assertTrue(parsed is KeyguardUiProbeResult.KeypadReady)
        val keypad = parsed as KeyguardUiProbeResult.KeypadReady
        assertEquals(1220, keypad.screenWidth)
        assertEquals(2712, keypad.screenHeight)
        assertEquals(10, keypad.digits.size)
        assertEquals(610, keypad.digits['2']?.x)
        assertEquals(2210, keypad.enterButton?.y)

        val sim = KeyguardUiProbeParser.parse("STATUS=BLOCKED_SIM_PIN\nDETAIL=sim_node\n__PL_END__")
        assertTrue(sim is KeyguardUiProbeResult.BlockedSimPin)

        val overlay = KeyguardUiProbeParser.parse("STATUS=BLOCKED_OVERLAY\nDETAIL=mistouch\n__PL_END__")
        assertTrue(overlay is KeyguardUiProbeResult.BlockedOverlay)
    }

    @Test fun parsesUiAutomatorFallbackXmlAndEnforcesSafetyGuards() {
        val xml = buildString {
            append("<hierarchy rotation=\"0\">")
            for (d in 0..9) {
                val x = (d % 3) * 300 + 100
                val y = (d / 3) * 200 + 1400
                append("<node package=\"com.android.systemui\" class=\"android.widget.Button\" resource-id=\"com.android.systemui:id/miui_key_$d\" text=\"$d\" content-desc=\"$d\" clickable=\"true\" bounds=\"[$x,$y][${x + 180},${y + 160}]\"/>")
            }
            append("<node package=\"com.android.systemui\" class=\"android.widget.ImageButton\" resource-id=\"com.android.systemui:id/key_enter\" content-desc=\"确定\" clickable=\"true\" bounds=\"[700,2000][880,2160]\"/>")
            append("</hierarchy>")
        }
        val parsed = KeyguardUiProbeParser.parseUiAutomatorXml(xml, 1280, 2772)
        assertTrue(parsed is KeyguardUiProbeResult.KeypadReady)
        val keypad = parsed as KeyguardUiProbeResult.KeypadReady
        assertEquals(10, keypad.digits.size)
        assertEquals(190, keypad.digits['0']?.x)
        assertEquals(790, keypad.enterButton?.x)
        assertTrue(KeyguardUiProbeParser.isLayoutStable(keypad.digits, keypad.digits))

        val simXml = "<hierarchy><node package=\"com.android.systemui\" text=\"请输入 SIM卡 PIN 码\" bounds=\"[0,0][1080,2400]\"/></hierarchy>"
        assertTrue(KeyguardUiProbeParser.parseUiAutomatorXml(simXml, 1080, 2400) is KeyguardUiProbeResult.BlockedSimPin)

        val overlayXml = "<hierarchy><node package=\"com.android.systemui\" text=\"防误触模式，请勿遮挡屏幕上方\" bounds=\"[0,0][1080,2400]\"/></hierarchy>"
        assertTrue(KeyguardUiProbeParser.parseUiAutomatorXml(overlayXml, 1080, 2400) is KeyguardUiProbeResult.BlockedOverlay)

        val untrustedXml = "<hierarchy><node package=\"com.eg.android.AlipayGphone\" text=\"1\" clickable=\"true\" bounds=\"[100,1400][280,1560]\"/></hierarchy>"
        assertTrue(KeyguardUiProbeParser.parseUiAutomatorXml(untrustedXml, 1080, 2400) is KeyguardUiProbeResult.NoKeypad)
    }

    @Test fun estimatesCollapsedWeChatNotificationCountsAccurately() {
        assertEquals(1, NotificationCountParser.estimateCount(0, 0, 0, "微信", "你好", null))
        assertEquals(3, NotificationCountParser.estimateCount(0, 0, 0, "张三", "[3条] 张三: 在吗", null))
        assertEquals(5, NotificationCountParser.estimateCount(0, 0, 0, "微信", "2个联系人发来5条消息", null))
        assertEquals(4, NotificationCountParser.estimateCount(4, 0, 0, "微信", "新消息", null))
        assertEquals(6, NotificationCountParser.estimateCount(1, 6, 2, "微信", "新消息", null))
    }
}
