package io.github.mackweb.browser.engine

import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The user's proxy, for the whole app and every profile. Proxies that ask for a password are not supported. */
data class ProxySettings(val type: Type, val host: String, val port: Int, val bypass: List<String> = emptyList()) {
    enum class Type(val label: String, val scheme: String) { HTTP("HTTP", "http"), HTTPS("HTTPS", "https"), SOCKS("SOCKS5", "socks") }

    val address: String get() = if (':' in host) "[$host]:$port" else "$host:$port"
    /** The proxy rule as the WebView takes it. */
    val rule: String get() = "${type.scheme}://$address"

    /** Whether [target] (a host name) is reached directly: this device itself, or a host on the user's list. */
    fun bypasses(target: String): Boolean {
        val h = target.lowercase().trim('[', ']').trimEnd('.')
        if (h == "localhost" || h.endsWith(".localhost") || h == "::1" || h.startsWith("fe80:") || LOCAL_V4.matches(h)) return true // the WebView never proxies these
        return bypass.any { val e = it.trim('[', ']'); if (e.startsWith("*.")) h.endsWith(e.substring(1)) else h == e }
    }

    class Parsed(val settings: ProxySettings?, val error: String?)

    companion object {
        /** A load that failed at the proxy, not at the site, as WebView's net error names it. */
        fun isProxyError(description: String?): Boolean =
            description.orEmpty().uppercase().let { "ERR_PROXY_" in it || "ERR_TUNNEL_" in it || "ERR_SOCKS_CONNECTION_FAILED" in it }

        const val UNREACHABLE = "The proxy did not answer, or refused this connection. Check it in Settings, Privacy & Shields, Proxy."

        private val LOCAL_V4 = Regex("(127(\\.\\d{1,3}){3})|(169\\.254(\\.\\d{1,3}){2})")
        private val NAME = Regex("[a-z0-9_]([a-z0-9_-]{0,61}[a-z0-9_])?(\\.[a-z0-9_]([a-z0-9_-]{0,61}[a-z0-9_])?)*")
        private val V6 = Regex("\\[[0-9a-f.]*:[0-9a-f.]*:[0-9a-f:.]*]")
        private fun hostName(s: String) = s.length <= 253 && (NAME.matches(s) || V6.matches(s))

        /** Reads what the user typed: `host:port`, and the hosts to reach directly, separated by commas or spaces. */
        fun parse(type: Type, address: String, bypass: String): Parsed {
            fun no(why: String) = Parsed(null, why)
            var a = address.trim().lowercase().removeSuffix("/")
            if ("://" in a) {
                if (a.substringBefore("://") != type.scheme) return no("The address is for another kind of proxy. Leave out ${a.substringBefore("://")}://")
                a = a.substringAfter("://")
            }
            if ('@' in a) return no("Proxies that need a name and password are not supported.")
            val port = a.substringAfterLast(':', "").takeIf { p -> p.isNotEmpty() && p.all { it in '0'..'9' } && p.length <= 5 }?.toInt()
            val host = a.substringBeforeLast(':', "")
            if (port == null || port !in 1..65535 || !hostName(host)) return no("Enter the proxy as host:port, for example 192.168.1.10:8080.")
            val list = bypass.lowercase().split(',', ' ', '\n', ';').map { it.trim() }.filter { it.isNotEmpty() }
            list.firstOrNull { !hostName(it.removePrefix("*.")) }?.let { return no("\"${it.take(60)}\" is not a host. Use names such as router.lan or *.example.com.") }
            return Parsed(ProxySettings(type, host.trim('[', ']'), port, list.distinct()), null)
        }
    }
}

/**
 * Orbot, the Tor app of the Guardian Project. Since Orbot 17.9.6 no other app can start it (its `StartTorReceiver` was deleted), so
 * Mack only opens it, for the user to tap Start there, and uses the SOCKS port Orbot has by default.
 */
object Orbot {
    const val PACKAGE = "org.torproject.android"
    const val PAGE = "https://orbot.app/en/download/"
    /** Nothing is on the direct list: every host goes through Tor, except this device itself. */
    val PROXY = ProxySettings(ProxySettings.Type.SOCKS, "127.0.0.1", 9050)
}

/**
 * Every connection Mack opens itself (downloads, update and filter checks, icons, sync ...) is opened here, so that with a proxy on
 * none of them goes round it. The proxy is named on the connection itself: Android's HttpURLConnection tries a direct connection
 * when the proxies of the default [ProxySelector] all fail, but not when the connection carries its own.
 */
object NetRoute {
    private class State(val on: Boolean, val proxy: ProxySettings?)
    @Volatile private var state = State(false, null)
    private var systemSelector: ProxySelector? = null

    /** [on] with no [proxy] (a saved setting that cannot be read) lets nothing out. */
    @Synchronized fun use(on: Boolean, proxy: ProxySettings?) {
        val was = state.on
        state = State(on, proxy)
        // Only a backstop, for a redirect away from a bypassed host and for code that does not come through [open].
        if (on && proxy != null) { if (!was) systemSelector = ProxySelector.getDefault(); ProxySelector.setDefault(Selector(proxy)) }
        else if (was) systemSelector?.let { ProxySelector.setDefault(it) }
    }

    /** True when a request to [host] has to go through the proxy (or, with an unusable one, nowhere). */
    fun proxied(host: String): Boolean = state.let { it.on && it.proxy?.bypasses(host) != true }

    fun open(url: URL): HttpURLConnection {
        val s = state
        if (!s.on) return url.openConnection() as HttpURLConnection
        val p = s.proxy ?: throw IOException("The proxy setting cannot be used")
        if (p.bypasses(url.host.orEmpty())) return url.openConnection() as HttpURLConnection
        // Java has no TLS connection to a proxy, so there is no way to send this one through it.
        if (p.type == ProxySettings.Type.HTTPS) throw IOException("Not available with an HTTPS proxy")
        return url.openConnection(javaProxy(p)) as HttpURLConnection
    }

    private fun javaProxy(p: ProxySettings) =
        Proxy(if (p.type == ProxySettings.Type.SOCKS) Proxy.Type.SOCKS else Proxy.Type.HTTP, InetSocketAddress.createUnresolved(p.host, p.port))

    private class Selector(private val p: ProxySettings) : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val web = uri?.scheme.equals("http", true) || uri?.scheme.equals("https", true)
            return listOf(if (!web || p.bypasses(uri?.host.orEmpty())) Proxy.NO_PROXY else javaProxy(p))
        }
        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {}
    }
}

/**
 * Keeps the WebView on the user's proxy, and fails closed: while the setting is on its way, or cannot be applied, [mayConnect]
 * holds page requests back. [apply] and [flush] are called on the main thread, and so are the platform's answers.
 */
class ProxyGate(private val platform: Platform) {
    interface Platform {
        val supported: Boolean
        fun set(proxy: ProxySettings, done: () -> Unit)
        /** An override that uses no proxy at all, not even the system's. */
        fun direct(done: () -> Unit)
        /** No override: the WebView follows the system again. */
        fun clear(done: () -> Unit)
    }

    @Volatile private var wanted: ProxySettings? = null
    @Volatile private var unusable = false
    @Volatile private var pending: CountDownLatch? = null
    private var overridden = false

    /** [on] with no [proxy]: the saved setting cannot be read, so nothing loads. */
    fun apply(on: Boolean, proxy: ProxySettings?) {
        wanted = proxy.takeIf { on }
        unusable = on && (proxy == null || !platform.supported)
        val p = wanted
        if (unusable) return
        if (p != null) step { done -> overridden = true; platform.set(p, done) }
        else if (overridden) step { done -> overridden = false; platform.clear(done) }
    }

    /** True once the setting is in place. Waits up to [waitMs] for that: never call it on the main thread while one is pending. */
    fun mayConnect(waitMs: Long = 10_000): Boolean {
        while (true) {
            val p = pending ?: return !unusable
            if (!p.await(waitMs, TimeUnit.MILLISECONDS)) return false
        }
    }

    /** [mayConnect] without waiting. */
    val ready: Boolean get() = pending == null && !unusable

    /**
     * Makes the network stack drop its pooled connections by changing the override and changing it back, then calls [then]. With a
     * proxy on, the change in between is to a closed port on this device, never to a direct connection.
     */
    fun flush(then: () -> Unit) {
        if (!platform.supported || unusable) { then(); return }
        val restore = {
            val now = wanted // read again: the user may have changed it meanwhile
            if (now != null) step(then) { done -> overridden = true; platform.set(now, done) }
            else step(then) { done -> overridden = false; platform.clear(done) }
        }
        if (wanted != null) step(restore) { done -> platform.set(NOWHERE, done) }
        else step(restore) { done -> overridden = true; platform.direct(done) }
    }

    private fun step(then: () -> Unit = {}, change: (() -> Unit) -> Unit) {
        val latch = CountDownLatch(1)
        pending = latch
        fun finish() {
            if (pending === latch) pending = null
            latch.countDown()
        }
        try {
            change { then(); finish() } // [then] may start the next step: waiters move on to that one
        } catch (_: Exception) {
            unusable = wanted != null
            finish(); then()
        }
    }

    private companion object { val NOWHERE = ProxySettings(ProxySettings.Type.HTTP, "127.0.0.1", 9) } // a port no app can listen on
}
