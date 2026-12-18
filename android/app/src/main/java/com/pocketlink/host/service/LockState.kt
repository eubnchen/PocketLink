package com.pocketlink.host.service

internal enum class LockState(val wire: String) {
    AUTH_REQUIRED("auth_required"), SHOWING("showing"), OPEN("open"), UNKNOWN("unknown");

    companion object {
        fun read(needsAuthentication: Boolean, keyguardShowing: Boolean) = when {
            needsAuthentication -> AUTH_REQUIRED
            keyguardShowing -> SHOWING
            else -> OPEN
        }
    }
}
