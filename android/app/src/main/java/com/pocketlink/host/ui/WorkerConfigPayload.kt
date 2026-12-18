package com.pocketlink.host.ui

import java.net.URI
import java.net.URLDecoder

/** A server configuration is not a device pairing. Never import device credentials here. */
internal class WorkerConfigPayload private constructor(val url: String, val passcode: String) {
    companion object {
        fun parse(input: String): WorkerConfigPayload? {
            if (input.length > 4096) return null
            return try {
                val uri = URI.create(input.trim())
                if (uri.scheme != "pocketlink" || uri.rawAuthority != "config" ||
                    uri.rawPath != "" || uri.rawFragment != null
                ) return null

                val fields = mutableMapOf<String, String>()
                for (entry in (uri.rawQuery ?: return null).split('&')) {
                    val key = entry.substringBefore('=')
                    if ('=' !in entry || key !in setOf("v", "u", "p") || key in fields) return null
                    // A URI query is not a form. A literal '+' is part of the passcode.
                    val value = entry.substringAfter('=').replace("+", "%2B")
                    fields[key] = URLDecoder.decode(value, "UTF-8")
                }
                if (fields["v"] != "1") return null

                val base = URI.create(fields["u"] ?: return null)
                if (base.scheme != "https" || base.host.isNullOrBlank() || base.rawUserInfo != null ||
                    base.rawPath !in listOf("", "/") || base.rawQuery != null || base.rawFragment != null ||
                    base.rawAuthority.endsWith(':') || (base.port != -1 && base.port !in 1..65535)
                ) return null

                // Both clients send this field as a single HTTP header.
                val passcode = fields["p"].orEmpty()
                if (passcode != passcode.trim() || passcode.any { it !in ' '..'~' }) return null
                WorkerConfigPayload("https://" + base.rawAuthority, passcode)
            } catch (_: IllegalArgumentException) {
                // URI parser messages can contain the complete input, including the passcode.
                null
            }
        }
    }
}
