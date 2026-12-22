package com.pocketlink.host.service

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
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
    val detail: String = ""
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
 * 1. Verifies user is unlocked (non-BFU) and device is actually locked.
 * 2. Wakes the display and probes UID 2000 window focus to reject SIM PIN, calls,
 *    pocket/anti-mistouch overlays, occluded screens, and non-SystemUI apps.
 * 3. Swipes up to summon the keyguard bouncer and re-verifies the window focus.
 * 4. Injects the locally encrypted credential at most once and verifies unlock state.
 */
internal class AutoUnlockEngine(
    private val context: Context,
    private val vault: AutoUnlockVault,
    private val activationManager: ActivationManager
) {
    companion object {
        private const val TAG = "PocketLinkUnlock"
        private const val SWIPE_POINTER_ID = 0x504C_0001L
    }

    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager

    suspend fun executeUnlock(
        backendId: String,
        getWriter: () -> ScrcpyControlWriter?,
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

        val writer = awaitWriter(getWriter, isSessionActive, timeoutMs = 4_000L)
            ?: return UnlockExecutionResult(UnlockResultStatus.FAILED, "no_writer")

        // 1. Wake the display and wait until interactive.
        if (!powerManager.isInteractive) {
            val woke = runCatching { synchronized(writer) { wake(writer) } }.isSuccess
            if (!woke) return UnlockExecutionResult(UnlockResultStatus.FAILED, "wake_failed")
            val wakeDeadline = SystemClock.elapsedRealtime() + 2_000L
            while (isSessionActive() && !powerManager.isInteractive &&
                SystemClock.elapsedRealtime() < wakeDeadline
            ) {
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

        // 2. First UID 2000 window verification BEFORE touching the screen.
        val preGuard = probeWindow(backendId)
        guardFailure(preGuard)?.let { return it }

        // 3. Swipe up to open the PIN bouncer (or dismiss swipe-only lock).
        val (width, height) = resolveDimensions(getDimensions)
        if (!performSwipeUp(writer, width, height, isSessionActive)) {
            return UnlockExecutionResult(UnlockResultStatus.FAILED, "swipe_failed")
        }
        delay(500L)

        if (!isSessionActive()) return UnlockExecutionResult(UnlockResultStatus.FAILED, "cancelled")
        val afterSwipeState = ScreenGuard.state(context)
        if (afterSwipeState == LockState.OPEN) {
            runCatching { writer.resetVideo() }
            return UnlockExecutionResult(UnlockResultStatus.UNLOCKED, "swipe_unlocked")
        }
        if (initialLock == LockState.SHOWING && afterSwipeState == LockState.SHOWING) {
            delay(300L)
            if (ScreenGuard.state(context) == LockState.OPEN) {
                runCatching { writer.resetVideo() }
                return UnlockExecutionResult(UnlockResultStatus.UNLOCKED, "swipe_unlocked")
            }
            return UnlockExecutionResult(UnlockResultStatus.FAILED, "swipe_still_locked")
        }
        if (afterSwipeState != LockState.AUTH_REQUIRED) {
            return UnlockExecutionResult(UnlockResultStatus.FAILED, "state_${afterSwipeState.wire}")
        }

        // 4. Second UID 2000 window verification right on the bouncer BEFORE injecting credential.
        val bouncerGuard = probeWindow(backendId)
        guardFailure(bouncerGuard)?.let { return it }

        // 5. Decrypt locally stored credential and inject once (buffers wiped in finally).
        val injected = vault.withDecryptedPin { pinChars ->
            injectCredential(writer, pinChars, isSessionActive)
        } ?: return UnlockExecutionResult(UnlockResultStatus.NOT_CONFIGURED, "decrypt_unavailable")

        if (!injected) {
            return UnlockExecutionResult(UnlockResultStatus.FAILED, "inject_failed")
        }

        // 6. Wait for auto-confirm numeric PINs (common on HyperOS 4/6-digit PINs).
        if (awaitUnlocked(isSessionActive, timeoutMs = 650L)) {
            runCatching { writer.resetVideo() }
            return UnlockExecutionResult(UnlockResultStatus.UNLOCKED, "auto_confirm")
        }

        // 7. If still locked (manual-confirm PIN or password), send one Enter key once.
        if (isSessionActive() && ScreenGuard.state(context) == LockState.AUTH_REQUIRED) {
            runCatching {
                synchronized(writer) {
                    writer.injectKeycode(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)
                    writer.injectKeycode(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)
                }
            }
            if (awaitUnlocked(isSessionActive, timeoutMs = 1_000L)) {
                runCatching { writer.resetVideo() }
                return UnlockExecutionResult(UnlockResultStatus.UNLOCKED, "enter_confirm")
            }
        }

        Log.w(TAG, "Auto-unlock finished but device remains locked (guard=${bouncerGuard.focusToken})")
        return UnlockExecutionResult(UnlockResultStatus.PIN_REJECTED, bouncerGuard.focusToken)
    }

    private suspend fun probeWindow(backendId: String): LockWindowReport {
        val output = runCatching {
            activationManager.runShellCommand(backendId, LockWindowGuard.SHELL_PROBE_COMMAND, 2_000L)
        }.getOrNull()
        val report = LockWindowGuard.evaluate(output)
        Log.i(TAG, "LockWindowGuard verdict=${report.verdict.wire} focus=${report.focusToken}")
        return report
    }

    private fun guardFailure(report: LockWindowReport): UnlockExecutionResult? = when (report.verdict) {
        LockWindowVerdict.ALLOW_KEYGUARD -> null
        LockWindowVerdict.BLOCKED_SIM_PIN ->
            UnlockExecutionResult(UnlockResultStatus.BLOCKED_SIM_PIN, report.focusToken)
        LockWindowVerdict.BLOCKED_OVERLAY ->
            UnlockExecutionResult(UnlockResultStatus.BLOCKED_OVERLAY, report.focusToken)
        LockWindowVerdict.BLOCKED_OCCLUDED, LockWindowVerdict.BLOCKED_UNTRUSTED_WINDOW ->
            UnlockExecutionResult(UnlockResultStatus.BLOCKED_WINDOW, report.focusToken)
        LockWindowVerdict.PROBE_UNAVAILABLE ->
            UnlockExecutionResult(UnlockResultStatus.FAILED, "probe_unavailable")
    }

    private suspend fun awaitWriter(
        getWriter: () -> ScrcpyControlWriter?,
        isSessionActive: () -> Boolean,
        timeoutMs: Long
    ): ScrcpyControlWriter? {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (isSessionActive() && SystemClock.elapsedRealtime() < deadline) {
            getWriter()?.let { return it }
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
        val metrics = context.resources.displayMetrics
        return metrics.widthPixels.coerceAtLeast(720) to metrics.heightPixels.coerceAtLeast(1280)
    }

    private suspend fun performSwipeUp(
        writer: ScrcpyControlWriter,
        width: Int,
        height: Int,
        isSessionActive: () -> Boolean
    ): Boolean = runCatching {
        val x = width / 2
        val startY = (height * 0.78f).toInt().coerceIn(1, height - 1)
        val endY = (height * 0.28f).toInt().coerceIn(1, height - 1)
        synchronized(writer) {
            writer.injectTouch(MotionEvent.ACTION_DOWN, SWIPE_POINTER_ID, x, startY, width, height, 0xFFFF)
        }
        val steps = 8
        for (i in 1..steps) {
            if (!isSessionActive()) {
                synchronized(writer) {
                    writer.injectTouch(MotionEvent.ACTION_CANCEL, SWIPE_POINTER_ID, x, endY, width, height, 0)
                }
                return@runCatching false
            }
            delay(20L)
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

    private fun injectCredential(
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
