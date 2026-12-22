package com.pocketlink.host.service

internal data class KeypadPoint(val x: Int, val y: Int)

internal sealed interface KeyguardUiProbeResult {
    data class KeypadReady(
        val screenWidth: Int,
        val screenHeight: Int,
        val pkg: String,
        val digits: Map<Char, KeypadPoint>,
        val enterButton: KeypadPoint?
    ) : KeyguardUiProbeResult

    data class PasswordField(val pkg: String) : KeyguardUiProbeResult
    data class BlockedSimPin(val detail: String) : KeyguardUiProbeResult
    data class BlockedOverlay(val detail: String) : KeyguardUiProbeResult
    data class NoKeypad(val detail: String, val pkgs: String) : KeyguardUiProbeResult
    data class HelperError(val detail: String) : KeyguardUiProbeResult
}

internal object KeyguardUiProbeParser {
    fun parse(rawOutput: String?): KeyguardUiProbeResult {
        if (rawOutput.isNullOrBlank()) {
            return KeyguardUiProbeResult.HelperError("empty_output")
        }
        val fields = HashMap<String, String>()
        for (rawLine in rawOutput.lineSequence()) {
            val line = rawLine.trim()
            if (line == "__PL_END__") break
            val eq = line.indexOf('=')
            if (eq > 0) {
                val key = line.substring(0, eq).trim()
                val value = line.substring(eq + 1).trim()
                fields[key] = value
            }
        }
        val status = fields["STATUS"] ?: return KeyguardUiProbeResult.HelperError("no_status")
        val detail = fields["DETAIL"].orEmpty()
        val pkg = fields["PKG"].orEmpty()
        val pkgs = fields["PKGS"].orEmpty()

        return when (status) {
            "BLOCKED_SIM_PIN" -> KeyguardUiProbeResult.BlockedSimPin(detail.ifEmpty { "sim_pin" })
            "BLOCKED_OVERLAY" -> KeyguardUiProbeResult.BlockedOverlay(detail.ifEmpty { "overlay" })
            "PASSWORD_FIELD" -> KeyguardUiProbeResult.PasswordField(pkg.ifEmpty { detail })
            "KEYPAD_READY" -> {
                val (sw, sh) = parseSize(fields["SCREEN"])
                val digits = parseDigits(fields["DIGITS"])
                if (digits.size != 10) {
                    KeyguardUiProbeResult.HelperError("incomplete_digits_${digits.size}")
                } else {
                    KeyguardUiProbeResult.KeypadReady(
                        screenWidth = sw,
                        screenHeight = sh,
                        pkg = pkg,
                        digits = digits,
                        enterButton = parsePoint(fields["ENTER"])
                    )
                }
            }
            "NO_KEYPAD", "UNSTABLE" -> KeyguardUiProbeResult.NoKeypad(
                detail = if (status == "UNSTABLE") "unstable_$detail" else detail.ifEmpty { "no_keypad" },
                pkgs = pkgs
            )
            else -> KeyguardUiProbeResult.HelperError(detail.ifEmpty { status.lowercase() })
        }
    }

    private fun parseSize(raw: String?): Pair<Int, Int> {
        if (raw.isNullOrBlank()) return 0 to 0
        val parts = raw.split('x')
        if (parts.size != 2) return 0 to 0
        return (parts[0].toIntOrNull() ?: 0) to (parts[1].toIntOrNull() ?: 0)
    }

    private fun parsePoint(raw: String?): KeypadPoint? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split(',')
        if (parts.size != 2) return null
        val x = parts[0].toIntOrNull() ?: return null
        val y = parts[1].toIntOrNull() ?: return null
        if (x < 0 || y < 0) return null
        return KeypadPoint(x, y)
    }

    private fun parseDigits(raw: String?): Map<Char, KeypadPoint> {
        if (raw.isNullOrBlank()) return emptyMap()
        val map = HashMap<Char, KeypadPoint>(10)
        for (entry in raw.split(';')) {
            val colon = entry.indexOf(':')
            if (colon != 1) continue
            val digit = entry[0]
            if (digit !in '0'..'9') continue
            val pt = parsePoint(entry.substring(2)) ?: continue
            map[digit] = pt
        }
        return map
    }
}
