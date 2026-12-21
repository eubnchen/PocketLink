package com.pocketlink.host.activation

import java.io.IOException
import java.io.InputStream

/** The shell always prints one terminated line, including when the file is missing.
 * Some wireless ADB streams deliver the payload but never a subsequent EOF. */
internal object ServerProbe {
    fun readDigest(input: InputStream): String? {
        val bytes = ByteArray(69) // PL: + 64 hex digits + CRLF
        var offset = 0
        while (offset < bytes.size) {
            val count = input.read(bytes, offset, bytes.size - offset)
            if (count <= 0) throw IOException("Incomplete server check")
            for (end in offset until offset + count) {
                if (bytes[end] != 10.toByte()) continue
                val reply = String(bytes, 0, end, Charsets.US_ASCII).removeSuffix("\r")
                if (reply == "PL:") return null
                if (reply.startsWith("PL:") && reply.length == 67) {
                    val digest = reply.substring(3)
                    if (digest.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return digest
                }
                throw IOException("Unexpected server check")
            }
            offset += count
        }
        throw IOException("Server check too long")
    }
}
