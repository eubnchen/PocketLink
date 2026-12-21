package com.pocketlink.host.rtc

import com.pocketlink.host.service.LockState

/** One wake and at most one trusted system dismissal per authenticated connection.
 * Dispatch consumes the opportunity, even if a result never arrives. */
internal class KeyguardSession {
    private enum class Stage { FRESH, WAKE, DISMISS, CANCELLED }
    @Volatile private var stage = Stage.FRESH
    val cancelled get() = stage == Stage.CANCELLED

    @Synchronized fun cancel() { stage = Stage.CANCELLED }

    // A brief network gap must revoke in-flight actions without spending an unused attempt.
    @Synchronized fun cancelIfPending() {
        if (stage != Stage.FRESH) stage = Stage.CANCELLED
    }

    @Synchronized fun claimWake(request: String): Boolean {
        if (stage != Stage.FRESH || !valid(request)) return false
        stage = Stage.WAKE
        return true
    }

    @Synchronized fun claimDismissal(request: String): Boolean {
        if (stage == Stage.CANCELLED || stage == Stage.DISMISS || !valid(request)) return false
        stage = Stage.DISMISS
        return true
    }

    fun canWake(initial: LockState, current: LockState, screenOn: Boolean, ageMs: Long): Boolean =
        stage == Stage.WAKE && !screenOn && ageMs in 0L until 3_000L &&
            current == initial && (current == LockState.SHOWING || current == LockState.AUTH_REQUIRED)

    fun canDismiss(current: LockState, screenOn: Boolean, ageMs: Long): Boolean =
        stage == Stage.DISMISS && screenOn && ageMs in 0L until 3_000L && current == LockState.SHOWING

    private companion object {
        val requestId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        fun valid(value: String) = value.length == 36 && requestId.matches(value)
    }
}
