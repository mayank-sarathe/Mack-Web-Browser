package io.github.mackweb.browser.shields

import io.github.mackweb.browser.engine.FilterHttp
import io.github.mackweb.browser.engine.HttpReply
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Plain `HttpURLConnection` GET with `If-None-Match` / `If-Modified-Since`. Follows at most 5 redirects itself and refuses any hop that is
 * not HTTPS. Sends no cookies and no identifying headers beyond a fixed generic User-Agent.
 */
class HttpsFilterHttp : FilterHttp {
    override fun get(url: String, etag: String?, lastModified: String?): HttpReply {
        var u = url
        repeat(6) {
            if (!u.startsWith("https://")) throw IOException("not HTTPS: refusing $u")
            val c = io.github.mackweb.browser.engine.NetRoute.open(URL(u))
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "MackWebBrowser-FilterUpdate")
            c.setRequestProperty("Accept", "text/plain,*/*;q=0.5")
            etag?.let { c.setRequestProperty("If-None-Match", it) }
            lastModified?.let { c.setRequestProperty("If-Modified-Since", it) }
            val code = c.responseCode
            if (code in 301..308 && code != 304) {
                val loc = c.getHeaderField("Location") ?: throw IOException("redirect without Location")
                c.disconnect()
                u = URL(URL(u), loc).toString()
                return@repeat
            }
            return HttpReply(code, u, c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"), c.contentLengthLong, if (code == 200) c.inputStream else null)
        }
        throw IOException("too many redirects")
    }
}
