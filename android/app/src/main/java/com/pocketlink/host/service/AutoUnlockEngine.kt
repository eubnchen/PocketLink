package com.pocketlink.host.service

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import com.pocketlink.host.activation.ActivationManager
import com.pocketlink.host.crypto.AutoUnlockVault
import com.pocketlink.host.scrcpy.ScrcpyControlWriter
import kotlinx.coroutines.delay

enum class UnlockResultStatus(val wire: String) {
    UNLOCKED("unlocked"),
    ALREADY_UNLOCKED("already_unlocked"),
    NOT_CONFIGURED("not_configured"),
    REBOOT_LOCKED("reboot_locked"),
    ALREADY_ATTEMPTED("already_attempted"),
    BLOCKED_SIM_PIN("blocked_sim_pin"),
    BLOCKED_OVERLAY("blocked_overlay"),
    BLOCKED_WINDOW("blocked_window"),
    PIN_REJECTED("pin_rejected"),
    FAILED("failed")
}

data class UnlockExecutionResult(
    val status: UnlockResultStatus,
    val detail: String = "",
    val physicalScreenOff: Boolean = false
)

internal data class KeyStroke(val keyCode: Int, val metaState: Int = 0)

/**
 * Maps ASCII PIN / password characters to Android hardware keycodes for injection
 * into the verified SystemUI keyguard bouncer.
 */
internal object PinKeyMapper {
    private const val SHIFT = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON

    fun mapChar(ch: Char): KeyStroke? = when (ch) {
        in '0'..'9' -> KeyStroke(KeyEvent.KEYCODE_0 + (ch - '0'))
        in 'a'..'z' -> KeyStroke(KeyEvent.KEYCODE_A + (ch - 'a'))
        in 'A'..'Z' -> KeyStroke(KeyEvent.KEYCODE_A + (ch - 'A'), SHIFT)
        '-' -> KeyStroke(KeyEvent.KEYCODE_MINUS)
        '_' -> KeyStroke(KeyEvent.KEYCODE_MINUS, SHIFT)
        '=' -> KeyStroke(KeyEvent.KEYCODE_EQUALS)
        '+' -> KeyStroke(KeyEvent.KEYCODE_EQUALS, SHIFT)
        '.' -> KeyStroke(KeyEvent.KEYCODE_PERIOD)
        ',' -> KeyStroke(KeyEvent.KEYCODE_COMMA)
        '/' -> KeyStroke(KeyEvent.KEYCODE_SLASH)
        '?' -> KeyStroke(KeyEvent.KEYCODE_SLASH, SHIFT)
        ';' -> KeyStroke(KeyEvent.KEYCODE_SEMICOLON)
        ':' -> KeyStroke(KeyEvent.KEYCODE_SEMICOLON, SHIFT)
        '@' -> KeyStroke(KeyEvent.KEYCODE_2, SHIFT)
        '#' -> KeyStroke(KeyEvent.KEYCODE_3, SHIFT)
        '!' -> KeyStroke(KeyEvent.KEYCODE_1, SHIFT)
        '$' -> KeyStroke(KeyEvent.KEYCODE_4, SHIFT)
        '%' -> KeyStroke(KeyEvent.KEYCODE_5, SHIFT)
        '^' -> KeyStroke(KeyEvent.KEYCODE_6, SHIFT)
        '&' -> KeyStroke(KeyEvent.KEYCODE_7, SHIFT)
        '*' -> KeyStroke(KeyEvent.KEYCODE_8, SHIFT)
        '(' -> KeyStroke(KeyEvent.KEYCODE_9, SHIFT)
        ')' -> KeyStroke(KeyEvent.KEYCODE_0, SHIFT)
        else -> null
    }
}

/**
 * Executes a single guarded remote unlock sequence on Android after iPhone Face ID confirmation:
 * 1. Verifies user is unlocked (non-BFU), device is locked, and SIM is not requesting PIN/PUK.
 * 2. Wakes the display and swipes up to summon the keyguard bouncer.
 * 3. Invokes the UID 2000 UiAutomation helper (KeyguardUiHelper) to inspect interactive windows,
 *    reject SIM/pocket/call/third-party overlays, confirm dual-sample layout stability, and locate
 *    the exact screen coordinates of every digit button (0-9).
 * 4. Taps the verified digit buttons directly (works even on custom OEM numeric keypads that ignore
 *    KEYCODE_0..9) or injects keycodes on a verified alphanumeric SystemUI password field.
 */
internal class AutoUnlockEngine(
    private val context: Context,
    private val vault: AutoUnlockVault,
    private val activationManager: ActivationManager
) {
    companion object {
        private const val TAG = "PocketLinkUnlock"
        private const val SWIPE_POINTER_ID = 0x504C_0001L
        private const val TAP_POINTER_ID = 0x504C_0002L
        private const val SIM_STATE_CMD = "printf 'SIM=%s\\n__PL_END__\\n' \"$(getprop gsm.sim.state 2>/dev/null)\""
        private const val SHELL_WAKE_CMD = "input keyevent 224 2>/dev/null; printf '\\n__PL_END__\\n'"
        private const val UI_DUMP_CMD =
            "uiautomator dump /data/local/tmp/pl_ui.xml >/dev/null 2>&1 && cat /data/local/tmp/pl_ui.xml 2>/dev/null; rm -f /data/local/tmp/pl_ui.xml; printf '\\n__PL_END__\\n'"
    }

    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager

    suspend fun executeUnlock(
        getBackendId: () -> String,
        getWriter: () -> ScrcpyControlWriter?,
        getStreamFailure: () -> String?,
        getDimensions: () -> Pair<Int, Int>,
        isSessionActive: () -> Boolean,
        wake: (ScrcpyControlWriter) -> Unit
    ): UnlockExecutionResult {
        if (userManager?.isUserUnlocked == false) {
            return UnlockExecutionResult(UnlockResultStatus.REBOOT_LOCKED, "bfu")
        }

        val initialLock = ScreenGuard.state(context)
        if (initialLock == LockState.OPEN) {
            return UnlockExecutionResult(UnlockResultStatus.ALREADY_UNLOCKED)
        }
        if (initialLock == LockState.UNKNOWN) {
            return UnlockExecutionResult(UnlockResultStatus.FAILED, "lock_unknown")
        }
        if (initialLock == LockState.AUTH_REQUIRED && !vault.isReady()) {
            return UnlockExecutionResult(UnlockResultStatus.NOT_CONFIGURED)
        }

        val writer = awaitWriter(getWriter, getStreamFailure, isSessionActive, timeoutMs = 12_000L)
            ?: return UnlockExecutionResult(
                UnlockResultStatus.FAILED,
                getStreamFailure()?.let { "no_writer_$it" } ?: "no_writer"
            )
        val backendId = getBackendId()

        val wantStealth = vault.isStealthScreenOff()
        var stealthActive = false

        // 1. Wake the display and wait until interactive.
        if (!powerManager.isInteractive) {
            val woke = runCatching {
                synchronized(writer) {
                    if (wantStealth) {
                        // Wake logically without forcing physical backlight on first.
                        writer.injectKeycode(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_WAKEUP)
                        writer.injectKeycode(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_WAKEUP)
                    } else {
                        wake(writer)
                    }
                }
            }.isSuccess
            if (!woke) return UnlockExecutionResult(UnlockResultStatus.FAILED, "wake_failed")
            val wakeStart = SystemClock.elapsedRealtime()
            val wakeDeadline = wakeStart + 2_400L
            var shellWakeTried = false
            while (isSessionActive() && !powerManager.isInteractive &&
                SystemClock.elapsedRealtime() < wakeDeadline
            ) {
                if (!shellWakeTried && SystemClock.elapsedRealtime() - wakeStart >= 900L) {
                    shellWakeTried = true
                    runCatching { activationManager.runShellCommand(backendId, SHELL_WAKE_CMD, 1_200L) }
                }
                delay(50L)
            }
            if (!powerManager.isInteractive) {
                return UnlockExecutionResult(UnlockResultStatus.FAILED, "wake_timeout")
            }
            delay(260L)
        }

        if (!isSessionActive()) return UnlockExecutionResult(UnlockResultStatus.FAILED, "cancelled")
        if (ScreenGuard.state(context) == LockState.OPEN) {
            runCatching { writer.resetVideo() }
            return UnlockExecutionResult(UnlockResultStatus.UNLOCKED, "after_wake")
        }

        // Optional stealth mode: turn off the physical OLED panel while keeping Android interactive
        // so onlookers cannot see any keyguard swipe or PIN key highlight.
        if (wantStealth) {
            val turnedOff = runCatching { synchronized(writer) { writer.setDisplayPower(false) } }.isSuccess
            if (turnedOff) {
                delay(120L)
                if (powerManager.isInteractive) {
                    stealthActive = true
                } else {
                    // OEM put the device back to sleep; immediately recover on lit screen (0 PIN attempts spent).
                    Log.w(TAG, "Stealth display power-off caused sleep; falling back to standard lit unlock")
                    runCatching { synchronized(writer) { wake(writer) } }
                    val recoverDeadline = SystemClock.elapsedRealtime() + 1_800L
                    while (isSessionActive() && !powerManager.isInteractive &&
                        SystemClock.elapsedRealtime() < recoverDeadline
                    ) {
                        delay(50L)
                    }
                    delay(260L)
                }
            }
        }

        // 2. Fast SIM PIN/PUK property guard before touching the screen.
        if (isSimPinRequired(backendId)) {
            if (stealthActive) runCatching { synchronized(writer) { writer.setDisplayPower(true) } }
            return UnlockExecutionResult(UnlockResultStatus.BLOCKED_SIM_PIN, "sim_prop")
        }

        // 3. Summon the PIN bouncer (up to 2 upward swipes; uses zero PIN attempts).
        val (width, height) = resolveDimensions(getDimensions)
        var probe: KeyguardUiProbeResult = probeKeyguardUi(backendId)

        for (swipeAttempt in 0..1) {
            if (!isSessionActive()) return UnlockExecutionResult(UnlockResultStatus.FAILED, "cancelled")
            if (ScreenGuard.state(context) == LockState.OPEN) {
                runCatching { writer.resetVideo() }
                return UnlockExecutionResult(
                    UnlockResultStatus.UNLOCKED,
                    if (stealthActive) "stealth_before_input" else "unlocked_before_input",
                    physicalScreenOff = stealthActive
                )
            }
            when (probe) {
                is KeyguardUiProbeResult.BlockedSimPin -> {
                    if (stealthActive) runCatching { synchronized(writer) { writer.setDisplayPower(true) } }
                    return UnlockExecutionResult(UnlockResultStatus.BLOCKED_SIM_PIN, probe.detail)
                }
                is KeyguardUiProbeResult.BlockedOverlay -> {
                    if (stealthActive) runCatching { synchronized(writer) { writer.setDisplayPower(true) } }
                    return UnlockExecutionResult(UnlockResultStatus.BLOCKED_OVERLAY, probe.detail)
                }
                is KeyguardUiProbeResult.KeypadReady,
                is KeyguardUiProbeResult.PasswordField -> break
                else -> {
                    val startFrac = if (swipeAttempt == 0) 0.84f else 0.88f
                    val endFrac = if (swipeAttempt == 0) 0.20f else 0.16f
                    val stepDelay = if (swipeAttempt == 0) 24L else 28L
                    if (!performSwipeUp(writer, width, height, startFrac, endFrac, stepDelay, isSessionActive)) {
                        return UnlockExecutionResult(UnlockResultStatus.FAILED, "swipe_failed")
                    }
                    delay(if (swipeAttempt == 0) 500L else 600L)
                    if (ScreenGuard.state(context) == LockState.OPEN) {
                        runCatching { writer.resetVideo() }
                        return UnlockExecutionResult(
                            UnlockResultStatus.UNLOCKED,
                            if (stealthActive) "stealth_swipe" else "swipe_unlocked",
                            physicalScreenOff = stealthActive
                        )
                    }
                    if (initialLock == LockState.SHOWING) {
                        if (awaitUnlocked(isSessionActive, timeoutMs = 500L)) {
                            runCatching { writer.resetVideo() }
                            return UnlockExecutionResult(
                                UnlockResultStatus.UNLOCKED,
                                if (stealthActive) "stealth_swipe" else "swipe_unlocked",
                                physicalScreenOff = stealthActive
                            )
                        }
                        if (swipeAttempt == 1) {
                            return UnlockExecutionResult(UnlockResultStatus.FAILED, "swipe_still_locked")
                        }
                        continue
                    }
                    probe = probeKeyguardUi(backendId)
                    // Zero-PIN-attempt fallback: if stealth screen-off blocked the swipe on this ROM,
                    // turn the physical display back on before the second swipe attempt.
                    if (swipeAttempt == 0 && stealthActive &&
                        probe !is KeyguardUiProbeResult.KeypadReady &&
                        probe !is KeyguardUiProbeResult.PasswordField &&
                        probe !is KeyguardUiProbeResult.BlockedSimPin &&
                        probe !is KeyguardUiProbeResult.BlockedOverlay
                    ) {
                        Log.w(TAG, "Stealth swipe did not reveal keypad ($probe); falling back to lit screen")
                        stealthActive = false
                        runCatching { synchronized(writer) { writer.setDisplayPower(true) } }
                        delay(220L)
                    }
                }
            }
        }

        if (!isSessionActive()) return UnlockExecutionResult(UnlockResultStatus.FAILED, "cancelled")
        if (ScreenGuard.state(context) == LockState.OPEN) {
            runCatching { writer.resetVideo() }
            return UnlockExecutionResult(
                UnlockResultStatus.UNLOCKED,
                if (stealthActive) "stealth_bouncer" else "unlocked_on_bouncer",
                physicalScreenOff = stealthActive
            )
        }

        // 4. Execute a single credential entry based on verified UI structure.
        return when (val finalProbe = probe) {
            is KeyguardUiProbeResult.BlockedSimPin -> {
                if (stealthActive) runCatching { synchronized(writer) { writer.setDisplayPower(true) } }
                UnlockExecutionResult(UnlockResultStatus.BLOCKED_SIM_PIN, finalProbe.detail)
            }
            is KeyguardUiProbeResult.BlockedOverlay -> {
                if (stealthActive) runCatching { synchronized(writer) { writer.setDisplayPower(true) } }
                UnlockExecutionResult(UnlockResultStatus.BLOCKED_OVERLAY, finalProbe.detail)
            }
            is KeyguardUiProbeResult.KeypadReady ->
                unlockWithVerifiedKeypad(writer, width, height, finalProbe, stealthActive, isSessionActive)
            is KeyguardUiProbeResult.PasswordField ->
                unlockWithKeycodes(writer, finalProbe.pkg, stealthActive, isSessionActive)
            is KeyguardUiProbeResult.NoKeypad -> {
                if (stealthActive) runCatching { synchronized(writer) { writer.setDisplayPower(true) } }
                UnlockExecutionResult(
                    UnlockResultStatus.FAILED,
                    "no_keypad_${finalProbe.detail}_${finalProbe.pkgs.take(18)}"
                )
            }
            is KeyguardUiProbeResult.HelperError -> {
                if (stealthActive) runCatching { synchronized(writer) { writer.setDisplayPower(true) } }
                UnlockExecutionResult(UnlockResultStatus.FAILED, "ui_${finalProbe.detail}")
            }
        }
    }

    private suspend fun unlockWithVerifiedKeypad(
        writer: ScrcpyControlWriter,
        videoWidth: Int,
        videoHeight: Int,
        keypad: KeyguardUiProbeResult.KeypadReady,
        stealthActive: Boolean,
        isSessionActive: () -> Boolean
    ): UnlockExecutionResult {
        val (fullPhysW, fullPhysH) = resolvePhysicalDimensions()
        val physW = maxOf(fullPhysW, keypad.screenWidth)
        val physH = maxOf(fullPhysH, keypad.screenHeight)

        val modeResult = vault.withDecryptedPin { pinChars ->
            val allDigits = pinChars.all { it in '0'..'9' }
            if (allDigits) {
                tapDigits(writer, pinChars, keypad, physW, physH, videoWidth, videoHeight, isSessionActive)
            } else {
                injectCredentialKeycodes(writer, pinChars, isSessionActive)
            }
        } ?: return UnlockExecutionResult(UnlockResultStatus.NOT_CONFIGURED, "decrypt_unavailable")

        if (!modeResult) {
            if (stealthActive) runCatching { synchronized(writer) { writer.setDisplayPower(true) } }
            return UnlockExecutionResult(UnlockResultStatus.FAILED, "tap_failed")
        }

        val prefix = if (stealthActive) "stealth_" else "keypad_"

        // Auto-confirm numeric PINs (standard on 4/6-digit HyperOS lockscreens).
        if (awaitUnlocked(isSessionActive, timeoutMs = 800L)) {
            runCatching { writer.resetVideo() }
            return UnlockExecutionResult(
                UnlockResultStatus.UNLOCKED,
                "${prefix}auto",
                physicalScreenOff = stealthActive
            )
        }

        // Manual-confirm PINs: tap the verified confirm/OK button once, else send one Enter.
        if (isSessionActive() && ScreenGuard.state(context) == LockState.AUTH_REQUIRED) {
            val enter = keypad.enterButton
            if (enter != null) {
                tapPoint(writer, enter, physW, physH, videoWidth, videoHeight)
            } else {
                runCatching {
                    synchronized(writer) {
                        writer.injectKeycode(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)
                        writer.injectKeycode(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)
                    }
                }
            }
            if (awaitUnlocked(isSessionActive, timeoutMs = 1_100L)) {
                runCatching { writer.resetVideo() }
                return UnlockExecutionResult(
                    UnlockResultStatus.UNLOCKED,
                    "${prefix}confirm",
                    physicalScreenOff = stealthActive
                )
            }
        }

        if (stealthActive) runCatching { synchronized(writer) { writer.setDisplayPower(true) } }
        Log.w(TAG, "Keypad auto-unlock finished but device remains locked (pkg=${keypad.pkg}, stealth=$stealthActive)")
        return UnlockExecutionResult(UnlockResultStatus.PIN_REJECTED, "${prefix}${keypad.pkg}")
    }

    private suspend fun unlockWithKeycodes(
        writer: ScrcpyControlWriter,
        pkg: String,
        stealthActive: Boolean,
        isSessionActive: () -> Boolean
    ): UnlockExecutionResult {
        val injected = vault.withDecryptedPin { pinChars ->
            injectCredentialKeycodes(writer, pinChars, isSessionActive)
        } ?: return UnlockExecutionResult(UnlockResultStatus.NOT_CONFIGURED, "decrypt_unavailable")

        if (!injected) {
            if (stealthActive) runCatching { synchronized(writer) { writer.setDisplayPower(true) } }
            return UnlockExecutionResult(UnlockResultStatus.FAILED, "inject_failed")
        }
        val prefix = if (stealthActive) "stealth_key_" else "key_"
        if (awaitUnlocked(isSessionActive, timeoutMs = 650L)) {
            runCatching { writer.resetVideo() }
            return UnlockExecutionResult(
                UnlockResultStatus.UNLOCKED,
                "${prefix}auto",
                physicalScreenOff = stealthActive
            )
        }
        if (isSessionActive() && ScreenGuard.state(context) == LockState.AUTH_REQUIRED) {
            runCatching {
                synchronized(writer) {
                    writer.injectKeycode(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)
                    writer.injectKeycode(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)
                }
            }
            if (awaitUnlocked(isSessionActive, timeoutMs = 1_000L)) {
                runCatching { writer.resetVideo() }
                return UnlockExecutionResult(
                    UnlockResultStatus.UNLOCKED,
                    "${prefix}enter",
                    physicalScreenOff = stealthActive
                )
            }
        }
        if (stealthActive) runCatching { synchronized(writer) { writer.setDisplayPower(true) } }
        return UnlockExecutionResult(
            UnlockResultStatus.PIN_REJECTED,
            if (stealthActive) "stealth_pwd_$pkg" else "pwd_$pkg"
        )
    }

    private suspend fun isSimPinRequired(backendId: String): Boolean {
        val out = runCatching {
            activationManager.runShellCommand(backendId, SIM_STATE_CMD, 1_500L)
        }.getOrNull().orEmpty().uppercase()
        return out.contains("PIN_REQUIRED") || out.contains("PUK_REQUIRED")
    }

    private suspend fun probeKeyguardUi(backendId: String): KeyguardUiProbeResult {
        val apkPath = context.applicationInfo.sourceDir
        if (!apkPath.isNullOrBlank()) {
            val escaped = apkPath.replace("'", "'\\''")
            val cmd = "CLASSPATH='$escaped' app_process / com.pocketlink.host.shell.KeyguardUiHelper 2>&1; printf '\\n__PL_END__\\n'"
            val output = runCatching {
                activationManager.runShellCommand(backendId, cmd, 4_500L)
            }.getOrNull()
            val parsed = KeyguardUiProbeParser.parse(output)
            Log.i(TAG, "KeyguardUiHelper result=$parsed")
            if (parsed !is KeyguardUiProbeResult.HelperError) {
                return parsed
            }
            Log.w(TAG, "KeyguardUiHelper failed (${parsed.detail}), falling back to uiautomator dump")
        }
        return probeViaUiAutomatorDump(backendId)
    }

    private suspend fun probeViaUiAutomatorDump(backendId: String): KeyguardUiProbeResult {
        val (physW, physH) = resolvePhysicalDimensions()
        val firstXml = runCatching {
            activationManager.runShellCommand(backendId, UI_DUMP_CMD, 4_000L)
        }.getOrNull()
        val first = KeyguardUiProbeParser.parseUiAutomatorXml(firstXml, physW, physH)
        if (first !is KeyguardUiProbeResult.KeypadReady) {
            Log.i(TAG, "UiAutomator fallback result=$first")
            return first
        }
        delay(140L)
        val secondXml = runCatching {
            activationManager.runShellCommand(backendId, UI_DUMP_CMD, 4_000L)
        }.getOrNull()
        val second = KeyguardUiProbeParser.parseUiAutomatorXml(secondXml, physW, physH)
        if (second !is KeyguardUiProbeResult.KeypadReady) {
            return second
        }
        if (!KeyguardUiProbeParser.isLayoutStable(first.digits, second.digits)) {
            return KeyguardUiProbeResult.NoKeypad("xml_unstable", second.pkg)
        }
        Log.i(TAG, "UiAutomator fallback verified stable keypad pkg=${second.pkg}")
        return second
    }

    private suspend fun awaitWriter(
        getWriter: () -> ScrcpyControlWriter?,
        getStreamFailure: () -> String?,
        isSessionActive: () -> Boolean,
        timeoutMs: Long
    ): ScrcpyControlWriter? {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (isSessionActive() && SystemClock.elapsedRealtime() < deadline) {
            getWriter()?.let { return it }
            if (getStreamFailure() != null) return null
            delay(50L)
        }
        return null
    }

    private suspend fun awaitUnlocked(isSessionActive: () -> Boolean, timeoutMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (isSessionActive() && SystemClock.elapsedRealtime() < deadline) {
            if (ScreenGuard.state(context) == LockState.OPEN) return true
            delay(50L)
        }
        return ScreenGuard.state(context) == LockState.OPEN
    }

    private fun resolveDimensions(getDimensions: () -> Pair<Int, Int>): Pair<Int, Int> {
        val (w, h) = getDimensions()
        if (w >= 200 && h >= 200) return w to h
        return resolvePhysicalDimensions()
    }

    private fun resolvePhysicalDimensions(): Pair<Int, Int> {
        val bounds = runCatching { windowManager?.maximumWindowMetrics?.bounds }.getOrNull()
        if (bounds != null && bounds.width() >= 200 && bounds.height() >= 200) {
            return bounds.width() to bounds.height()
        }
        val metrics = context.resources.displayMetrics
        return metrics.widthPixels.coerceAtLeast(720) to metrics.heightPixels.coerceAtLeast(1280)
    }

    private suspend fun performSwipeUp(
        writer: ScrcpyControlWriter,
        width: Int,
        height: Int,
        startFrac: Float,
        endFrac: Float,
        stepDelayMs: Long,
        isSessionActive: () -> Boolean
    ): Boolean = runCatching {
        val x = width / 2
        val startY = (height * startFrac).toInt().coerceIn(1, height - 1)
        val endY = (height * endFrac).toInt().coerceIn(1, height - 1)
        synchronized(writer) {
            writer.injectTouch(MotionEvent.ACTION_DOWN, SWIPE_POINTER_ID, x, startY, width, height, 0xFFFF)
        }
        val steps = 10
        for (i in 1..steps) {
            if (!isSessionActive()) {
                synchronized(writer) {
                    writer.injectTouch(MotionEvent.ACTION_CANCEL, SWIPE_POINTER_ID, x, endY, width, height, 0)
                }
                return@runCatching false
            }
            delay(stepDelayMs)
            val y = startY + ((endY - startY) * i) / steps
            synchronized(writer) {
                writer.injectTouch(MotionEvent.ACTION_MOVE, SWIPE_POINTER_ID, x, y, width, height, 0xFFFF)
            }
        }
        delay(20L)
        synchronized(writer) {
            writer.injectTouch(MotionEvent.ACTION_UP, SWIPE_POINTER_ID, x, endY, width, height, 0)
        }
        true
    }.getOrDefault(false)

    private fun tapDigits(
        writer: ScrcpyControlWriter,
        pinChars: CharArray,
        keypad: KeyguardUiProbeResult.KeypadReady,
        physW: Int,
        physH: Int,
        videoW: Int,
        videoH: Int,
        isSessionActive: () -> Boolean
    ): Boolean = runCatching {
        for (ch in pinChars) {
            if (!isSessionActive()) return@runCatching false
            if (ScreenGuard.state(context) == LockState.OPEN) return@runCatching true
            val pt = keypad.digits[ch] ?: return@runCatching false
            if (!tapPoint(writer, pt, physW, physH, videoW, videoH)) return@runCatching false
            Thread.sleep(68L)
        }
        true
    }.getOrDefault(false)

    private fun tapPoint(
        writer: ScrcpyControlWriter,
        pt: KeypadPoint,
        physW: Int,
        physH: Int,
        videoW: Int,
        videoH: Int
    ): Boolean = runCatching {
        val sx = ((pt.x.toLong() * videoW) / physW.coerceAtLeast(1)).toInt().coerceIn(0, videoW - 1)
        val sy = ((pt.y.toLong() * videoH) / physH.coerceAtLeast(1)).toInt().coerceIn(0, videoH - 1)
        synchronized(writer) {
            writer.injectTouch(MotionEvent.ACTION_DOWN, TAP_POINTER_ID, sx, sy, videoW, videoH, 0xFFFF)
        }
        Thread.sleep(24L)
        synchronized(writer) {
            writer.injectTouch(MotionEvent.ACTION_UP, TAP_POINTER_ID, sx, sy, videoW, videoH, 0)
        }
        true
    }.getOrDefault(false)

    private fun injectCredentialKeycodes(
        writer: ScrcpyControlWriter,
        pinChars: CharArray,
        isSessionActive: () -> Boolean
    ): Boolean = runCatching {
        for (ch in pinChars) {
            if (!isSessionActive()) return@runCatching false
            if (ScreenGuard.state(context) == LockState.OPEN) return@runCatching true
            val stroke = PinKeyMapper.mapChar(ch)
            synchronized(writer) {
                if (stroke != null) {
                    writer.injectKeycode(KeyEvent.ACTION_DOWN, stroke.keyCode, 0, stroke.metaState)
                    writer.injectKeycode(KeyEvent.ACTION_UP, stroke.keyCode, 0, stroke.metaState)
                } else {
                    writer.injectText(ch.toString())
                }
            }
            Thread.sleep(55L)
        }
        true
    }.getOrDefault(false)
}
