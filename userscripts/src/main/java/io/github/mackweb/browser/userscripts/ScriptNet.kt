package io.github.mackweb.browser.userscripts

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import io.github.mackweb.browser.engine.NetRoute
import java.net.InetAddress
import java.net.URL

/**
 * The only network access of userscripts: installing, updating, `@require` and `GM_xmlhttpRequest`. Https on the default port, a public
 * host name, no cookies, and every redirect hop is checked like the first request. A name that resolves to the local network is refused;
 * should it change between that check and the connection, TLS still needs a certificate for the public name before anything is sent.
 */
object ScriptNet {
    private val NAME = Regex("^([a-z0-9_-]+\\.)+[a-z][a-z0-9-]*[a-z0-9]$")
    private val LOCAL_SUFFIXES = listOf("local", "localhost", "localdomain", "internal", "intranet", "lan", "home", "arpa", "test", "invalid", "example", "onion")

    /** A host name of the public internet: two labels or more, not an address, not a name reserved for local use. */
    fun publicName(host: String): Boolean = host.length <= 253 && NAME.matches(host) && host.substringAfterLast('.') !in LOCAL_SUFFIXES

    /** The host of an https address that may be fetched at all, or null. */
    fun hostOf(url: String): String? {
        val u = try { java.net.URI(url.substringBefore('#')) } catch (_: Exception) { return null }
        if (!"https".equals(u.scheme, true) || u.rawUserInfo != null || (u.port != -1 && u.port != 443)) return null
        return u.host?.lowercase()?.removeSuffix(".")?.takeIf { publicName(it) }
    }

    /** True when [url] may be requested by a script that was approved for [connects]. */
    fun connectAllowed(url: String, connects: List<String>): Boolean {
        val host = hostOf(url) ?: return false
        return connects.any { host == it || host.endsWith(".$it") }
    }

    /** True when a tapped link looks like a script to install. */
    fun isScriptLink(url: String): Boolean = hostOf(url) != null && url.substringBefore('#').substringBefore('?').endsWith(".user.js", ignoreCase = true)

    fun publicAddress(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
        val b = a.address.map { it.toInt() and 0xff }
        if (a is Inet4Address) return publicV4(b[0], b[1], b[2])
        if (a !is Inet6Address) return false
        if (b[0] and 0xfe == 0xfc) return false // unique local
        // NAT64 (64:ff9b::/96) and 6to4 (2002::/16) carry an IPv4 address: that one must be public too.
        if (b[0] == 0 && b[1] == 0x64 && b[2] == 0xff && b[3] == 0x9b) return b.subList(4, 12).all { it == 0 } && publicV4(b[12], b[13], b[14])
        if (b[0] == 0x20 && b[1] == 0x02) return publicV4(b[2], b[3], b[4])
        return b[0] and 0xe0 == 0x20 // global unicast
    }

    private fun publicV4(x: Int, y: Int, z: Int): Boolean = !(x == 0 || x == 10 || x == 127 || x >= 224 || (x == 100 && y in 64..127) || (x == 169 && y == 254) ||
        (x == 172 && y in 16..31) || (x == 192 && y == 168) || (x == 192 && y == 0 && z == 0) || (x == 198 && y in 18..19))

    class Request(val url: String, val method: String = "GET", val headers: Map<String, String> = emptyMap(), val body: String? = null, val timeoutMs: Int = 20_000)

    class Response(val status: Int, val statusText: String, val finalUrl: String, val headers: String, val bytes: ByteArray)

    class Refused(message: String) : IOException(message)

    /** Lets another thread give a request up. */
    class Cancel { @Volatile var cancelled = false; private set; @Volatile internal var connection: HttpURLConnection? = null; fun cancel() { cancelled = true; connection?.disconnect() } }

    val METHODS = setOf("GET", "HEAD", "POST", "PUT", "DELETE")
    private val FORBIDDEN = setOf("cookie", "cookie2", "host", "connection", "content-length", "transfer-encoding", "accept-encoding", "origin", "upgrade", "via", "te", "trailer", "expect", "keep-alive")
    private const val AGENT = "MackWebBrowser-Userscript"
    private const val MAX_REDIRECTS = 5

    class Fetcher(
        private val resolve: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) },
        private val open: (URL) -> HttpURLConnection = NetRoute::open,
    ) {
        /** Throws [IOException] ([Refused] when a rule says no). [allowed] is asked about the first address and every redirect. */
        fun fetch(request: Request, maxBytes: Int, cancel: Cancel = Cancel(), allowed: (String) -> Boolean): Response {
            var url = request.url
            var method = request.method.uppercase()
            var body = request.body
            var headers = request.headers.filterKeys { k -> val n = k.trim().lowercase(); n !in FORBIDDEN && !n.startsWith("proxy-") && !n.startsWith("sec-") }
            if (method !in METHODS) throw Refused("Method not supported")
            repeat(MAX_REDIRECTS + 1) {
                if (cancel.cancelled) throw IOException("Cancelled")
                val host = hostOf(url)
                if (host == null || !allowed(url)) throw Refused("Not an address this script may use")
                // The address check below looks the name up on this device, outside the proxy.
                if (NetRoute.proxied(host)) throw Refused("Userscript downloads and requests are off while a proxy is on")
                val addresses = resolve(host)
                if (addresses.isEmpty() || addresses.any { !publicAddress(it) }) throw Refused("That name points into the local network")
                val c = open(URL(url.substringBefore('#')))
                cancel.connection = c
                try {
                    c.instanceFollowRedirects = false
                    c.useCaches = false
                    c.connectTimeout = request.timeoutMs; c.readTimeout = request.timeoutMs
                    c.requestMethod = method
                    c.setRequestProperty("User-Agent", AGENT)
                    for ((k, v) in headers) if (k.none { it <= ' ' || it == ':' } && v.none { it == '\r' || it == '\n' }) c.setRequestProperty(k, v)
                    val sent = body?.takeIf { method != "GET" && method != "HEAD" }
                    if (sent != null) { c.doOutput = true; c.outputStream.use { it.write(sent.toByteArray()) } }
                    val status = c.responseCode
                    val next = if (status in intArrayOf(301, 302, 303, 307, 308)) c.getHeaderField("Location") else null
                    if (next != null) {
                        val to = URL(URL(url), next).toString()
                        if (status <= 303 && method != "HEAD") { method = "GET"; body = null }
                        if (hostOf(to) != host) headers = emptyMap() // what was meant for one server is not handed to another
                        url = to
                        return@repeat
                    }
                    val stream = if (status >= 400) c.errorStream else c.inputStream
                    val out = ByteArrayOutputStream()
                    stream?.use { s ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = s.read(buf); if (n < 0) break
                            if (cancel.cancelled) throw IOException("Cancelled")
                            if (out.size() + n > maxBytes) throw Refused("The answer is too large")
                            out.write(buf, 0, n)
                        }
                    }
                    val lines = StringBuilder()
                    for ((k, v) in c.headerFields.orEmpty()) if (k != null && !k.equals("set-cookie", true) && !k.equals("set-cookie2", true)) lines.append(k.lowercase()).append(": ").append(v.joinToString(", ")).append("\r\n")
                    return Response(status, c.responseMessage.orEmpty(), url, lines.toString(), out.toByteArray())
                } finally {
                    cancel.connection = null
                    c.disconnect()
                }
            }
            throw Refused("Too many redirects")
        }
    }
}
