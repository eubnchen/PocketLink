package com.pocketlink.host.service

internal enum class LockState(val wire: String) {
    AUTH_REQUIRED("auth_required"), SHOWING("showing"), OPEN("open"), UNKNOWN("unknown");

    // A screen timeout can precede keyguard activation. Android interactivity
    // is independent of the controller's option to blank only the physical panel.
    fun allowsInput(interactive: Boolean) = this == OPEN && interactive

    companion object {
        fun read(needsAuthentication: Boolean, keyguardShowing: Boolean) = when {
            // Authentication can be required for a profile or during a UI transition.
            // An invisible keyguard must neither prompt on the controller nor allow input.
            needsAuthentication && !keyguardShowing -> UNKNOWN
            needsAuthentication -> AUTH_REQUIRED
            keyguardShowing -> SHOWING
            else -> OPEN
        }
    }
}
