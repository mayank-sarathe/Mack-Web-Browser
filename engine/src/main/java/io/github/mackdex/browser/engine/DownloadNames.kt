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
    fun size(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB"); var v = bytes / 1024.0; var i = 0
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        return (if (v >= 100) "%.0f" else if (v >= 10) "%.1f" else "%.2f").format(java.util.Locale.US, v) + " " + units[i]
    }
    fun rate(bytesPerSecond: Double) = if (bytesPerSecond < 1) "" else size(bytesPerSecond.toLong()) + "/s"
}
