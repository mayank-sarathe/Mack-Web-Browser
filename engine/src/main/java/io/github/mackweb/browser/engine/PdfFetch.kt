package io.github.mackweb.browser.engine

import java.io.IOException
import java.io.OutputStream

/**
 * Fetches one PDF for the viewer into a stream the caller owns. Redirects are followed by hand, so each host gets only its own
 * cookies. [run] blocks and is true only for a complete file that is a PDF and no larger than [maxBytes].
 */
class PdfFetch(
    private val url: String, private val userAgent: String?, private val cookies: (String) -> String?,
    private val referer: String?, private val maxBytes: Long = PdfRouting.MAX_BYTES,
) {
    @Volatile var canceled = false

    fun run(out: OutputStream): Boolean {
        var current = url
        try {
            repeat(MAX_REDIRECTS + 1) {
                if (canceled) return false
                val conn = HttpHops.open(current)
                try {
                    conn.instanceFollowRedirects = false; conn.connectTimeout = 15_000; conn.readTimeout = 20_000
                    userAgent?.let { conn.setRequestProperty("User-Agent", it) }
                    HttpHops.referer(referer, current)?.let { conn.setRequestProperty("Referer", it) }
                    cookies(current)?.let { conn.setRequestProperty("Cookie", it) }
                    conn.setRequestProperty("Accept-Encoding", "identity")
                    val code = conn.responseCode
                    val location = conn.getHeaderField("Location")
                    if (code in 300..399 && location != null) { current = HttpHops.next(current, location); return@repeat }
                    val expected = conn.getHeaderFieldLong("Content-Length", -1L)
                    if (code != 200 || expected > maxBytes) return false
                    conn.inputStream.use { input ->
                        val buffer = ByteArray(32 * 1024)
                        // The start is collected first, so a page that is not a PDF is dropped before anything is written.
                        var held = 0
                        while (held < 1024) { val n = input.read(buffer, held, buffer.size - held); if (n < 0) break; held += n }
                        if (!PdfRouting.isPdf(buffer, held)) return false
                        var total = 0L
                        var n = held
                        while (n >= 0) {
                            total += n
                            if (canceled || total > maxBytes) return false
                            out.write(buffer, 0, n)
                            n = input.read(buffer)
                        }
                        return expected < 0 || total == expected
                    }
                } finally { conn.disconnect() }
            }
            return false
        } catch (_: IOException) { return false }
    }

    private companion object { const val MAX_REDIRECTS = 5 }
}
