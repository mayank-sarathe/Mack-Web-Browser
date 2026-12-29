package io.github.mackweb.browser.engine

/**
 * One tab's side of HTTPS-only: the hosts the user chose "Continue once" for here, and the guard for a site that sends HTTPS back to HTTP.
 * Nothing is shared between tabs, so a choice made in one tab (or a private tab, or another profile) never reaches another. A profile's
 * "Always allow HTTP" list is asked through `always`. Pure JVM, used from the main thread only.
 */
class HttpsOnlyTab {
    private val once = HashSet<String>()
    private var bounceHost = ""
    private val bounces = ArrayList<Long>()

    private fun hostOf(url: String): String? =
        if (url.startsWith("http://", ignoreCase = true)) UrlPolicy.webHostOf(url)?.lowercase() else null

    /** "Continue once": this host, in this tab, for as long as the tab lives. */
    fun allowOnce(url: String) { hostOf(url)?.let { once += it } }

    fun allows(url: String, always: (String) -> Boolean): Boolean = hostOf(url)?.let { it in once || always(it) } == true

    /** [UrlPolicy.upgradeToHttps], unless the user chose HTTP for this host. */
    fun upgrade(url: String, always: (String) -> Boolean): String = if (allows(url, always)) url else UrlPolicy.upgradeToHttps(url)

    /**
     * Call when a redirect or a script (not a tap) asks for the plain-HTTP address [url] and it is about to be upgraded again. True
     * when this host has done so [LOOP_LIMIT] times within [LOOP_WINDOW_MS]: it sends HTTPS back to HTTP, and upgrading would never end.
     */
    fun isRedirectLoop(url: String, now: Long): Boolean {
        val host = hostOf(url) ?: return false
        if (host != bounceHost) { bounceHost = host; bounces.clear() }
        bounces.removeAll { now - it > LOOP_WINDOW_MS }
        bounces += now
        if (bounces.size < LOOP_LIMIT) return false
        bounces.clear() // "Try again" starts a fresh count
        return true
    }

    companion object {
        const val LOOP_LIMIT = 3
        const val LOOP_WINDOW_MS = 15_000L
    }
}

object HttpsOnly {
    private val NETWORK = listOf("ERR_INTERNET_DISCONNECTED", "ERR_NAME_NOT_RESOLVED", "ERR_ADDRESS_UNREACHABLE", "ERR_NETWORK_CHANGED",
        "ERR_PROXY_CONNECTION_FAILED", "ERR_TUNNEL_CONNECTION_FAILED", "ERR_SOCKS_CONNECTION_FAILED", // the user's proxy, not the site
        "ERR_SOCKS_CONNECTION_HOST_UNREACHABLE") // a SOCKS proxy could not reach the name, over HTTP it could not either

    /** False for a load error that plain HTTP would hit too (offline, unknown name), so it must not be blamed on HTTPS. */
    fun isHttpsFailure(description: String?): Boolean = description.orEmpty().uppercase().let { d -> NETWORK.none { it in d } }

    /** True when [typed] was a host with no scheme, so [resolved] is https only because Mack chose it. */
    fun isBareHost(typed: String, resolved: String): Boolean = resolved == "https://" + typed.trim()

    /** The same address as the engine writes it: scheme and host in any case, `/` for no path, no default port, no fragment. */
    fun sameAddress(a: String, b: String): Boolean = a.isNotEmpty() && canonical(a) == canonical(b)

    /** [sameAddress], http and https alike; false when [b] is null. */
    fun sameDocument(a: String, b: String?): Boolean {
        fun secure(u: String) = if (u.startsWith("http://", ignoreCase = true)) "https://" + u.substring(7) else u
        return b != null && sameAddress(secure(a), secure(b))
    }

    private val PARTS = Regex("^([a-zA-Z]+)://([^/?]*)(.*)$")
    private fun canonical(url: String): String {
        val whole = url.substringBefore('#')
        val (scheme, host, rest) = PARTS.find(whole)?.destructured ?: return whole
        val s = scheme.lowercase()
        val h = host.lowercase().removeSuffix(if (s == "https") ":443" else ":80")
        return "$s://$h" + if (rest.startsWith("/")) rest else "/$rest"
    }

    /**
     * The omnibox upgrades a typed `http://` address before any tab sees it. This gives the typed address back, so the tab applies its
     * own choices to it and can offer HTTP again if the HTTPS load fails. Everything else is returned as [resolved].
     */
    fun keepTypedHttp(typed: String, resolved: String): String {
        val t = typed.trim()
        return if (t.startsWith("http://", ignoreCase = true) && resolved == UrlPolicy.upgradeToHttps(t)) t else resolved
    }
}
