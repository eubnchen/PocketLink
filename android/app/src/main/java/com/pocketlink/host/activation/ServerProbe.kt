package com.pocketlink.host.activation

import java.io.IOException
import java.io.InputStream

/**
 * The shell always prints one terminated `PL:` line, including when the file is missing.
 * Some wireless ADB streams deliver the payload without a subsequent EOF, and some shells
 * emit an informational/warning line before the marker.
 */
internal object ServerProbe {
    private const val MAX_TOTAL_BYTES = 2048
    private const val MAX_LINE_BYTES = 256

    fun readDigest(input: InputStream): String? {
        val chunk = ByteArray(128)
        val line = ByteArray(MAX_LINE_BYTES)
        var lineLen = 0
        var lineOverflow = false
        var totalBytes = 0

        while (totalBytes < MAX_TOTAL_BYTES) {
            val remaining = MAX_TOTAL_BYTES - totalBytes
            val count = input.read(chunk, 0, minOf(chunk.size, remaining))
            if (count <= 0) throw IOException("Incomplete server check")
            totalBytes += count
            for (i in 0 until count) {
                val b = chunk[i]
                if (b == 10.toByte()) {
                    if (!lineOverflow) {
                        val reply = String(line, 0, lineLen, Charsets.US_ASCII).removeSuffix("\r")
                        if (reply == "PL:") return null
                        if (reply.startsWith("PL:")) {
                            if (reply.length == 67) {
                                val digest = reply.substring(3)
                                if (digest.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                                    return digest
                                }
                            }
                            throw IOException("Unexpected server check")
                        }
                    }
                    lineLen = 0
                    lineOverflow = false
                } else if (lineLen < MAX_LINE_BYTES) {
                    line[lineLen++] = b
                } else {
                    lineOverflow = true
                }
            }
        }
        throw IOException("Server check too long")
    }
}
