package com.pocketlink.host.service

import kotlin.math.abs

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

    private val nodeTagRegex = Regex("<node\\s+([^>]+?)/?>")
    private val attrRegex = Regex("([a-zA-Z0-9_-]+)=\"([^\"]*)\"")
    private val boundsRegex = Regex("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]")

    fun isLayoutStable(
        first: Map<Char, KeypadPoint>,
        second: Map<Char, KeypadPoint>,
        maxDriftPx: Int = 8
    ): Boolean {
        for (d in '0'..'9') {
            val p1 = first[d] ?: return false
            val p2 = second[d] ?: return false
            if (abs(p1.x - p2.x) > maxDriftPx || abs(p1.y - p2.y) > maxDriftPx) {
                return false
            }
        }
        return true
    }

    /**
     * Parses `uiautomator dump` XML output with the same fail-closed SIM/overlay/SystemUI
     * guards as KeyguardUiHelper, used as a fallback when app_process UiAutomation is restricted.
     */
    fun parseUiAutomatorXml(xml: String?, screenWidth: Int, screenHeight: Int): KeyguardUiProbeResult {
        if (xml.isNullOrBlank() || !xml.contains("<node")) {
            return KeyguardUiProbeResult.HelperError("xml_empty")
        }
        val digits = HashMap<Char, KeypadPoint>(10)
        var enterButton: KeypadPoint? = null
        var hasPasswordField = false
        var primaryPkg = ""
        val seenPackages = LinkedHashSet<String>()
        var maxRight = screenWidth
        var maxBottom = screenHeight

        for (match in nodeTagRegex.findAll(xml)) {
            val attrs = HashMap<String, String>(12)
            for (attr in attrRegex.findAll(match.groupValues[1])) {
                attrs[attr.groupValues[1]] = decodeXmlEntities(attr.groupValues[2])
            }
            val pkg = attrs["package"].orEmpty().trim()
            val text = attrs["text"].orEmpty().trim()
            val desc = attrs["content-desc"].orEmpty().trim()
            val viewId = attrs["resource-id"].orEmpty().trim()
            val cls = attrs["class"].orEmpty().trim()
            val clickable = attrs["clickable"] == "true"
            val isPwd = attrs["password"] == "true"

            if (pkg.isNotEmpty() && seenPackages.size < 4) seenPackages.add(pkg)

            if (matchesSimBlocked(text) || matchesSimBlocked(desc) || matchesSimBlocked(viewId)) {
                return KeyguardUiProbeResult.BlockedSimPin("xml_sim")
            }
            if (matchesOverlayBlocked(text) || matchesOverlayBlocked(desc) || matchesOverlayBlocked(viewId)) {
                return KeyguardUiProbeResult.BlockedOverlay("xml_overlay")
            }

            if (!isTrustedSystemPackage(pkg)) continue

            val b = boundsRegex.find(attrs["bounds"].orEmpty())
            if (b != null) {
                val left = b.groupValues[1].toIntOrNull() ?: continue
                val top = b.groupValues[2].toIntOrNull() ?: continue
                val right = b.groupValues[3].toIntOrNull() ?: continue
                val bottom = b.groupValues[4].toIntOrNull() ?: continue
                if (right > maxRight) maxRight = right
                if (bottom > maxBottom) maxBottom = bottom
                val w = right - left
                val h = bottom - top
                val halfScreen = if (maxRight > 0) maxRight / 2 else Int.MAX_VALUE
                if (left >= 0 && top >= 0 && w >= 24 && h >= 24 && w <= halfScreen) {
                    val digit = parseDigitViewId(viewId)
                        ?: parseDigitLabel(desc)
                        ?: parseDigitLabel(text)
                    if (digit != null && !digits.containsKey(digit) && (clickable || parseDigitViewId(viewId) != null || cls.endsWith("Button") || cls.endsWith("TextView"))) {
                        digits[digit] = KeypadPoint((left + right) / 2, (top + bottom) / 2)
                        if (primaryPkg.isEmpty()) primaryPkg = pkg
                    } else if (enterButton == null && isEnterButton(text, desc, viewId, clickable)) {
                        enterButton = KeypadPoint((left + right) / 2, (top + bottom) / 2)
                    }
                }
            }

            if (isPwd || cls.endsWith("EditText")) {
                hasPasswordField = true
                if (primaryPkg.isEmpty()) primaryPkg = pkg
            }
        }

        if (digits.size == 10) {
            return KeyguardUiProbeResult.KeypadReady(
                screenWidth = maxRight,
                screenHeight = maxBottom,
                pkg = primaryPkg.ifEmpty { "com.android.systemui" },
                digits = digits,
                enterButton = enterButton
            )
        }
        if (hasPasswordField) {
            return KeyguardUiProbeResult.PasswordField(primaryPkg.ifEmpty { "com.android.systemui" })
        }
        return KeyguardUiProbeResult.NoKeypad(
            detail = "xml_digits_${digits.size}",
            pkgs = seenPackages.joinToString(",")
        )
    }

    private fun decodeXmlEntities(raw: String): String {
        if (!raw.contains('&')) return raw
        return raw
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#10;", "\n")
    }

    private fun isTrustedSystemPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return lower == "com.android.systemui"
            || lower == "android"
            || lower.startsWith("com.miui.keyguard")
            || lower.startsWith("com.xiaomi.keyguard")
            || lower.startsWith("com.miui.aod")
            || lower.startsWith("com.oplus.keyguard")
            || lower.startsWith("com.oplus.aod")
            || lower.startsWith("com.oplus.securitykeyboard")
            || lower.startsWith("com.coloros.keyguard")
            || lower.startsWith("com.coloros.aod")
            || lower.startsWith("com.coloros.securitykeyboard")
            || lower.startsWith("com.heytap.pictorial")
            || lower.startsWith("com.vivo.keyguard")
            || lower.startsWith("com.iqoo.keyguard")
            || lower.startsWith("com.huawei.keyguard")
            || lower.startsWith("com.hihonor.keyguard")
            || lower.startsWith("com.samsung.android.app.aodservice")
    }

    private fun matchesSimBlocked(s: String): Boolean {
        if (s.isEmpty()) return false
        val lower = s.lowercase()
        return lower.contains("sim_pin") || lower.contains("sim_puk")
            || lower.contains("simpin") || lower.contains("simpuk")
            || lower.contains("keyguard_sim") || lower.contains("sim卡")
            || lower.contains("puk码") || lower.contains("puk code")
            || lower.contains("sim pin")
    }

    private fun matchesOverlayBlocked(s: String): Boolean {
        if (s.isEmpty()) return false
        val lower = s.lowercase()
        return lower.contains("防误触") || lower.contains("请勿遮挡")
            || lower.contains("antimistouch") || lower.contains("mistouch")
            || lower.contains("pocket_mode") || lower.contains("pocketmode")
            || lower.contains("incall") || lower.contains("正在通话")
    }

    private fun parseDigitViewId(viewId: String): Char? {
        if (viewId.isEmpty()) return null
        val lower = viewId.lowercase()
        val localId = lower.substringAfterLast('/')
        if (localId.contains("clock") || localId.contains("time") || localId.contains("date")
            || localId.contains("battery") || localId.contains("hour") || localId.contains("min")
            || localId.contains("sec") || localId.contains("notification") || localId.contains("sim")
        ) {
            return null
        }
        if (localId.length in 4..20) {
            val last = localId.last()
            if (last in '0'..'9') {
                val prefix = localId.dropLast(1)
                if (prefix.endsWith("key") || prefix.endsWith("key_")
                    || prefix.endsWith("digit") || prefix.endsWith("digit_")
                    || prefix.endsWith("num") || prefix.endsWith("num_")
                    || prefix.endsWith("number") || prefix.endsWith("number_")
                    || prefix.endsWith("numeric") || prefix.endsWith("numeric_")
                    || prefix.endsWith("btn") || prefix.endsWith("btn_")
                    || prefix.endsWith("pin") || prefix.endsWith("pin_")
                ) {
                    return last
                }
            }
        }
        val normalized = localId.removePrefix("key_").removePrefix("pin_")
        return when (normalized) {
            "zero" -> '0'
            "one" -> '1'
            "two" -> '2'
            "three" -> '3'
            "four" -> '4'
            "five" -> '5'
            "six" -> '6'
            "seven" -> '7'
            "eight" -> '8'
            "nine" -> '9'
            else -> null
        }
    }

    private fun parseDigitLabel(raw: String): Char? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        if (s.length == 1) return if (s[0] in '0'..'9') s[0] else null
        val first = s[0]
        if (first in '0'..'9' && s.length <= 8) {
            val rest = s.substring(1).trim()
            if (rest.isNotEmpty() && rest.length <= 5 && rest.all { it in 'A'..'Z' || it in 'a'..'z' || it == '+' }) {
                return first
            }
        }
        return null
    }

    private fun isEnterButton(text: String, desc: String, viewId: String, clickable: Boolean): Boolean {
        if (!clickable) return false
        val lowerId = viewId.lowercase()
        val lowerDesc = desc.lowercase()
        val lowerText = text.lowercase()
        return lowerId.contains("key_enter") || lowerId.contains("btn_confirm") || lowerId.contains("confirm")
            || lowerDesc == "enter" || lowerDesc == "ok" || lowerDesc == "confirm"
            || lowerDesc.contains("确定") || lowerDesc.contains("完成") || lowerDesc.contains("确认")
            || lowerText == "ok" || lowerText == "确定" || lowerText == "完成"
    }
}
