package io.github.mackdex.browser.engine

import java.net.URLDecoder

/** A decoded `data:` URL. */
class DataUrl(val mime: String, val bytes: ByteArray) {
    companion object {
        /** Null when [url] is not a well-formed data URL. Supports `;base64` and percent-encoded payloads. */
        fun decode(url: String): DataUrl? {
            if (!url.startsWith("data:", ignoreCase = true)) return null
            val comma = url.indexOf(','); if (comma < 0) return null
            val meta = url.substring(5, comma).split(';')
            val mime = meta.firstOrNull()?.trim()?.lowercase().orEmpty().ifBlank { "text/plain" }
            val body = url.substring(comma + 1)
            val bytes = try {
                if (meta.any { it.trim().equals("base64", true) }) java.util.Base64.getDecoder().decode(percent(body).filter { !it.isWhitespace() })
                else percentBytes(body)
            } catch (_: Exception) { return null }
            return DataUrl(mime, bytes)
        }
        private fun percent(s: String) = if ('%' in s) URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") else s
        private fun percentBytes(s: String): ByteArray {
            val out = java.io.ByteArrayOutputStream(); var i = 0
            while (i < s.length) {
                val ch = s[i]
                if (ch == '%' && i + 3 <= s.length) {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (v != null) { out.write(v); i += 3; continue }
                }
                out.write(ch.toString().toByteArray(Charsets.UTF_8)); i++
            }
            return out.toByteArray()
        }
    }
}

/** Picks the file name a download is saved under: Content-Disposition first, then the URL path, then the MIME type. */
object DownloadNames {
    private val extByMime = mapOf(
        "application/pdf" to "pdf", "text/csv" to "csv", "text/plain" to "txt", "text/html" to "html", "application/json" to "json",
        "image/png" to "png", "image/jpeg" to "jpg", "image/gif" to "gif", "image/webp" to "webp", "image/svg+xml" to "svg",
        "application/zip" to "zip", "application/octet-stream" to "bin", "video/mp4" to "mp4", "video/webm" to "webm", "audio/mpeg" to "mp3",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
    )

    fun extensionFor(mime: String?): String? = mime?.substringBefore(';')?.trim()?.lowercase()?.let { extByMime[it] }

    fun sanitize(raw: String): String =
        raw.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().trimStart('.').take(120)

    fun resolve(url: String, contentDisposition: String?, mime: String?): String {
        var name = fromDisposition(contentDisposition)
        if (name.isNullOrBlank() && (url.startsWith("http://") || url.startsWith("https://"))) {
            name = url.substringBefore('#').substringBefore('?').substringAfterLast('/').let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
        }
        var clean = sanitize(name.orEmpty()).ifBlank { "download" }
        val ext = extensionFor(mime)
        if (ext != null && '.' !in clean) clean += ".$ext"
        return clean
    }

    private fun fromDisposition(cd: String?): String? {
        if (cd.isNullOrBlank()) return null
        Regex("filename\\*\\s*=\\s*([\\w-]+)''([^;]+)", RegexOption.IGNORE_CASE).find(cd)?.let { m ->
            return runCatching { URLDecoder.decode(m.groupValues[2].trim().replace("+", "%2B"), m.groupValues[1]) }.getOrNull()
        }
        Regex("filename\\s*=\\s*\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(cd)?.let { return it.groupValues[1] }
        Regex("filename\\s*=\\s*([^;\\s]+)", RegexOption.IGNORE_CASE).find(cd)?.let { return it.groupValues[1] }
        return null
    }
}

/** Human-readable sizes and rates for the downloads list. */
object ByteFormat {
    /** Decimal units (1 MB = 1,000,000 bytes): the same as Chrome, Android Settings and an ISP's advertised speed. */
    fun size(bytes: Long): String {
        if (bytes < 1000) return "$bytes B"
        val units = arrayOf("kB", "MB", "GB", "TB"); var v = bytes / 1000.0; var i = 0
        while (v >= 1000 && i < units.lastIndex) { v /= 1000; i++ }
        return (if (v >= 100) "%.0f" else if (v >= 10) "%.1f" else "%.2f").format(java.util.Locale.US, v) + " " + units[i]
    }
    fun rate(bytesPerSecond: Double) = if (bytesPerSecond < 1) "" else size(bytesPerSecond.toLong()) + "/s"
}

/**
 * Transfer speed over a sliding window (default 3 s) of (time, bytes) samples: total bytes in the window divided by the window's real length.
 * Unlike a smoothed average of 0.7 s slices it has no start-up lag and no systematic bias on a steady transfer, and it still follows a real slow-down within a few seconds.
 */
class SpeedMeter(private val windowMs: Long = 3_000) {
    private val t = ArrayDeque<Long>(); private val b = ArrayDeque<Long>()
    fun reset() { t.clear(); b.clear() }
    /** Records [bytes] (total done so far) at [nowMs]; returns bytes per second, 0.0 until two samples span at least 250 ms. */
    fun add(nowMs: Long, bytes: Long): Double {
        if (t.isNotEmpty() && bytes < b.last()) reset()
        t.addLast(nowMs); b.addLast(bytes)
        while (t.size > 2 && nowMs - t.first() > windowMs) { t.removeFirst(); b.removeFirst() }
        val dt = nowMs - t.first()
        return if (dt < 250) 0.0 else (bytes - b.first()) * 1000.0 / dt
    }
}
