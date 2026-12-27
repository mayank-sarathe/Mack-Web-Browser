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
    private val NETWORK = listOf("ERR_INTERNET_DISCONNECTED", "ERR_NAME_NOT_RESOLVED", "ERR_ADDRESS_UNREACHABLE", "ERR_NETWORK_CHANGED")

    /** False for a load error that plain HTTP would hit too (offline, unknown name), so it must not be blamed on HTTPS. */
    fun isHttpsFailure(description: String?): Boolean = description.orEmpty().uppercase().let { d -> NETWORK.none { it in d } }

    /**
     * The omnibox upgrades a typed `http://` address before any tab sees it. This gives the typed address back, so the tab applies its
     * own choices to it and can offer HTTP again if the HTTPS load fails. Everything else is returned as [resolved].
     */
    fun keepTypedHttp(typed: String, resolved: String): String {
        val t = typed.trim()
        return if (t.startsWith("http://", ignoreCase = true) && resolved == UrlPolicy.upgradeToHttps(t)) t else resolved
    }
}
