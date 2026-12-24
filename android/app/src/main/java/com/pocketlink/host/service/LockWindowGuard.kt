package com.pocketlink.host.service

enum class LockWindowVerdict(val wire: String) {
    ALLOW_KEYGUARD("allow_keyguard"),
    BLOCKED_SIM_PIN("blocked_sim_pin"),
    BLOCKED_OVERLAY("blocked_overlay"),
    BLOCKED_OCCLUDED("blocked_occluded"),
    BLOCKED_UNTRUSTED_WINDOW("blocked_window"),
    PROBE_UNAVAILABLE("probe_unavailable")
}

data class LockWindowReport(
    val verdict: LockWindowVerdict,
    val focusToken: String
)

/**
 * Evaluates UID 2000 window-manager and SIM state output before any automatic unlock input.
 * Rejects SIM PIN/PUK, incoming calls, pocket/anti-mistouch overlays, occluded lockscreens,
 * and non-SystemUI third-party foreground windows.
 */
internal object LockWindowGuard {
    const val PROBE_END_MARKER = "__PL_END__"

    const val SHELL_PROBE_COMMAND =
        "printf 'SIM=%s\\n' \"$(getprop gsm.sim.state 2>/dev/null)\"; " +
            "dumpsys window displays 2>/dev/null | grep -E 'mCurrentFocus=|mFocusedApp=' | head -n 8; " +
            "dumpsys window policy 2>/dev/null | grep -E 'showing=|isStatusBarKeyguard=|mAwake=|occluded=' | head -n 8; " +
            "printf '$PROBE_END_MARKER\\n'"

    private val dangerousOverlayKeywords = listOf(
        "simpin",
        "simpuk",
        "sim_pin",
        "sim_puk",
        "incall",
        "dialer",
        "pocket",
        "antimistouch",
        "mistouch",
        "proximity",
        "touchguard"
    )

    private val trustedKeyguardKeywords = listOf(
        "com.android.systemui",
        "notificationshade",
        "statusbar",
        "keyguard",
        "bouncer",
        "lockscreen",
        "miui.keyguard",
        "xiaomi.keyguard",
        "oplus.keyguard",
        "coloros.keyguard",
        "opluskeyguard",
        "colorkeyguard",
        "oplus.aod",
        "coloros.aod",
        "heytap.pictorial",
        "securitykeyboard",
        "vivo.keyguard",
        "huawei.keyguard",
        "hihonor.keyguard",
        "samsung.android.app.aod",
        "systemui"
    )

    fun evaluate(rawOutput: String?): LockWindowReport {
        if (rawOutput.isNullOrBlank()) {
            return LockWindowReport(LockWindowVerdict.PROBE_UNAVAILABLE, "empty")
        }
        val lines = rawOutput.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != PROBE_END_MARKER }
            .toList()
        if (lines.isEmpty()) {
            return LockWindowReport(LockWindowVerdict.PROBE_UNAVAILABLE, "empty")
        }

        // 1. SIM PIN / PUK state takes absolute priority.
        val simLine = lines.firstOrNull { it.startsWith("SIM=") }
        if (simLine != null) {
            val upper = simLine.uppercase()
            if (upper.contains("PIN_REQUIRED") || upper.contains("PUK_REQUIRED")) {
                return LockWindowReport(LockWindowVerdict.BLOCKED_SIM_PIN, "sim_pin")
            }
        }

        // 2. Reject keyguard occluded by camera/call/third-party activity.
        val occluded = lines.any { line ->
            val lower = line.lowercase()
            lower.contains("occluded=true") || lower.contains("keyguardoccluded=true")
        }
        if (occluded) {
            return LockWindowReport(LockWindowVerdict.BLOCKED_OCCLUDED, "occluded")
        }

        // 3. Inspect mCurrentFocus window(s) — actual input target.
        val focusLines = lines.filter { it.contains("mCurrentFocus=") }
        if (focusLines.isEmpty()) {
            return LockWindowReport(LockWindowVerdict.PROBE_UNAVAILABLE, "no_focus_line")
        }

        val nonNullTargets = focusLines.mapNotNull { extractFocusWindow(it) }
            .filterNot { it.equals("null", ignoreCase = true) }

        if (nonNullTargets.isEmpty()) {
            // Immediately after display wakeup Android can briefly report mCurrentFocus=null
            // while KeyguardManager still confirms the device is securely locked.
            return LockWindowReport(LockWindowVerdict.ALLOW_KEYGUARD, "null")
        }

        for (target in nonNullTargets) {
            val lower = target.lowercase()
            val token = sanitizeFocusToken(target)
            if (dangerousOverlayKeywords.any { lower.contains(it) }) {
                return LockWindowReport(LockWindowVerdict.BLOCKED_OVERLAY, token)
            }
            if (trustedKeyguardKeywords.none { lower.contains(it) }) {
                return LockWindowReport(LockWindowVerdict.BLOCKED_UNTRUSTED_WINDOW, token)
            }
        }

        return LockWindowReport(LockWindowVerdict.ALLOW_KEYGUARD, sanitizeFocusToken(nonNullTargets.first()))
    }

    private fun extractFocusWindow(line: String): String? {
        val idx = line.indexOf("mCurrentFocus=")
        if (idx < 0) return null
        val rest = line.substring(idx + "mCurrentFocus=".length).trim()
        if (rest.isEmpty() || rest.startsWith("null", ignoreCase = true)) return "null"
        // Typical format: Window{abc1234 u0 NotificationShade} or Window{abc1234 u0 com.android.systemui/...}
        val inner = rest.substringAfter("{", rest).substringBefore("}", rest).trim()
        val parts = inner.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return parts.lastOrNull() ?: inner
    }

    private fun sanitizeFocusToken(raw: String): String {
        val sb = StringBuilder(32)
        for (ch in raw) {
            if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '.' || ch == '_' || ch == '-' || ch == ':') {
                sb.append(ch)
                if (sb.length >= 32) break
            }
        }
        return sb.toString().ifEmpty { "window" }
    }
}
