package io.github.mackdex.browser.engine

import java.util.Base64

/** A stand-in answer for a blocked request, from a `$redirect` filter (`noop.js`, `1x1.gif`, ...). */
class Replacement(val mime: String, val bytes: ByteArray) {
    companion object {
        const val MAX_BYTES = 2 * 1024 * 1024

        /** Parses `data:<mime>;base64,<payload>` as adblock-rust hands redirects out. Null for anything else, malformed base64 or a huge body. */
        fun fromDataUrl(url: String?): Replacement? {
            if (url == null || !url.startsWith("data:")) return null
            val comma = url.indexOf(',')
            if (comma < 0) return null
            val head = url.substring(5, comma)
            if (!head.endsWith(";base64")) return null
            val mime = head.removeSuffix(";base64").lowercase()
            if (!mime.matches(Regex("[a-z0-9.+-]+/[a-z0-9.+-]+"))) return null
            if (url.length - comma > MAX_BYTES * 4 / 3 + 8) return null
            return try { Replacement(mime, Base64.getDecoder().decode(url.substring(comma + 1))) } catch (_: IllegalArgumentException) { null }
        }
    }
}
