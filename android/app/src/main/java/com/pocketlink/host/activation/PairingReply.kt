package com.pocketlink.host.activation

internal class PairingReply(val port: Int, val code: String) {
    companion object {
        private val manual = Regex("""([0-9]{1,5})(?:[ 　]+|[ 　]*[:：,，][ 　]*)([0-9]{6})""")

        fun parse(input: String, discoveredPort: Int?): PairingReply? {
            if (input.length > 64) return null
            val text = input.trim()
            val reply = when {
                text.length == 6 && text.all { it in '0'..'9' } ->
                    PairingReply(discoveredPort ?: return null, text)
                // A numeric keypad may not offer a space. Only allow a fixed 5 + 6 split.
                text.length == 11 && text.all { it in '0'..'9' } ->
                    PairingReply(text.take(5).toInt(), text.takeLast(6))
                else -> {
                    val (port, code) = manual.matchEntire(text)?.destructured ?: return null
                    PairingReply(port.toInt(), code)
                }
            }
            return reply.takeIf { it.port in 1..65535 }
        }
    }
}
