package io.github.mackweb.browser.engine

import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URLDecoder

/**
 * A request Mack makes itself for something a page points to ("Share image", "Download link"). Redirects are followed by hand:
 * each hop gets the cookies of its own address and no other, and only the page's origin as Referer ([HttpHops]). Automatic
 * redirects would carry the first host's cookies to wherever it points. Blocking: not for the main thread.
 */
class PageFetch(
    private val userAgent: String, private val page: String?, private val cookies: (String) -> String?,
    private val timeoutMs: Int = 15_000, private val totalMs: Long = 60_000,
) {
    /** What a server says about a file before it is downloaded. [url] is where the redirects ended. */
    class Info(val url: String, val disposition: String?, val mime: String?, val length: Long)

    /** A refusal the user can be told as it is. */
    class Refused(message: String) : IOException(message)

    private fun <T> follow(url: String, method: String, accept: String, use: (HttpURLConnection, String) -> T): T {
        var at = url
        repeat(MAX_HOPS + 1) {
            val c = HttpHops.open(at)
            try {
                c.instanceFollowRedirects = false; c.useCaches = false
                c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
                c.requestMethod = method
                c.setRequestProperty("User-Agent", userAgent)
                c.setRequestProperty("Accept", accept)
                cookies(at)?.takeIf { it.isNotEmpty() }?.let { c.setRequestProperty("Cookie", it) }
                HttpHops.referer(page, at)?.let { c.setRequestProperty("Referer", it) }
                val code = c.responseCode
                if (code !in REDIRECTS) {
                    if (code !in 200..299) throw IOException("HTTP $code")
                    return use(c, at)
                }
                at = HttpHops.next(at, c.getHeaderField("Location") ?: throw IOException("Redirect without an address"))
            } finally { c.disconnect() }
        }
        throw IOException("Too many redirects")
    }

    /** The headers of [url], or null when the server would not say: the download then goes by the address alone. */
    fun head(url: String): Info? = try {
        follow(url, "HEAD", "*/*") { c, at -> Info(at, c.getHeaderField("Content-Disposition"), c.contentType, c.getHeaderFieldLong("Content-Length", -1)) }
    } catch (_: IOException) { null } catch (_: RuntimeException) { null }

    /**
     * Writes the image at [url] to [out] and returns its type. Anything that is not an `image/...` answer or is larger than [cap]
     * bytes is refused. [stop] ends a fetch nobody waits for any more.
     */
    fun image(url: String, out: OutputStream, cap: Long = ImageShare.MAX_BYTES, stop: () -> Boolean = { false }): String {
        val until = System.nanoTime() + totalMs * 1_000_000
        return follow(url, "GET", "image/avif,image/webp,image/*,*/*;q=0.8") { c, _ ->
            val mime = ImageShare.imageMime(c.contentType) ?: throw Refused("That address is not an image")
            if (c.getHeaderFieldLong("Content-Length", -1) > cap) throw Refused(ImageShare.TOO_LARGE)
            val buffer = ByteArray(32 * 1024)
            var total = 0L
            c.inputStream.use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > cap) throw Refused(ImageShare.TOO_LARGE)
                    if (stop()) throw IOException("Cancelled")
                    if (System.nanoTime() > until) throw IOException("Timed out")
                    out.write(buffer, 0, n)
                }
            }
            if (total == 0L) throw Refused("The image is empty")
            mime
        }
    }

    companion object {
        private const val MAX_HOPS = 10
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}

/** The rules of "Share image". */
object ImageShare {
    const val MAX_BYTES = 20L * 1024 * 1024
    const val TOO_LARGE = "This image is too large to share (over 20 MB)"
    private val IMAGE = Regex("image/[a-z0-9][a-z0-9.+-]{0,60}")
    private val EXTENSIONS = mapOf(
        "image/jpeg" to "jpg", "image/jpg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp", "image/svg+xml" to "svg",
        "image/bmp" to "bmp", "image/avif" to "avif", "image/heic" to "heic", "image/x-icon" to "ico", "image/vnd.microsoft.icon" to "ico",
    )

    /**
     * The cookie jar "Share image" may read. In a tab that blocks third-party cookies, only a host on the same site as [page] gets
     * its cookies. [PageFetch] asks for every address it goes to, so a redirect to another site carries none either.
     */
    fun cookies(page: String?, blockThirdParty: Boolean, jar: (String) -> String?): (String) -> String? {
        if (!blockThirdParty) return jar
        val site = siteOfUrl(page)
        return { url -> if (site != null && siteOfUrl(url) == site) jar(url) else null }
    }

    private fun siteOfUrl(url: String?): String? = UrlPolicy.hostOf(url).takeIf { it.isNotEmpty() }?.let(SiteForget::siteOf)

    /** The image type a Content-Type names, or null when it names anything else. */
    fun imageMime(contentType: String?): String? = contentType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { IMAGE.matches(it) }

    /**
     * The name the shared copy gets: the last part of a web address, made harmless, with the extension of what the bytes were
     * served as (the receiving app reads the type from it). Never a path, never empty.
     */
    fun fileName(url: String, mime: String): String {
        val last = if (url.startsWith("http", true)) url.substringBefore('#').substringBefore('?').substringAfterLast('/') else ""
        val decoded = runCatching { URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last)
        // Invisible and direction-changing characters would let a name read as something it is not.
        val visible = decoded.filter { it.category != CharCategory.FORMAT && it.category != CharCategory.CONTROL }
        val stem = visible.substringBeforeLast('.').take(60).filter { !it.isSurrogate() }
        return FileNames.sanitize(stem, "image") + "." + (EXTENSIONS[mime] ?: "img")
    }

    /** A `data:` image, or null when it is not one or is larger than [cap]. The length is checked before anything is decoded. */
    fun fromData(url: String, cap: Long = MAX_BYTES): DataUrl? {
        if (!url.startsWith("data:image/", true) || url.length > cap * 3 + 1024) return null // percent-encoding is at most three characters a byte
        val data = DataUrl.decode(url) ?: return null
        return data.takeIf { imageMime(it.mime) != null && it.bytes.isNotEmpty() && it.bytes.size <= cap }
    }
}

/** "Download link": the name a server gives the file, also when it only shows in where the redirects ended. */
object LinkDownload {
    fun disposition(url: String, info: PageFetch.Info?): String? {
        val said = info?.disposition
        if (info == null || said?.contains("filename", true) == true || info.url == url) return said
        val name = DownloadNames.resolve(info.url, null, null).replace("\"", "_")
        return "attachment; filename=\"$name\""
    }
}
