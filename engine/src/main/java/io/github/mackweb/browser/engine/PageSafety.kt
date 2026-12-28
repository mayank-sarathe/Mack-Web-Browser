package io.github.mackweb.browser.engine

/** Small rules the engine applies between a page and the browser. Pure JVM so they are unit-tested. */

/** Profiles that could not be removed because they were loaded: they are removed at the next start, before anything loads them. */
object ProfileSweep {
    /** Tries [delete] for every name of [pending] that still [existing]s; returns the names that are still there and must be tried again. */
    fun run(pending: Set<String>, existing: Collection<String>, delete: (String) -> Boolean): Set<String> =
        pending.filterTo(LinkedHashSet()) { it != Profiles.DEFAULT && it in existing && !runCatching { delete(it) }.getOrDefault(false) }
}

/**
 * The links of Mack's own warning pages ("Continue once", "Go back" ...). Each shown page gets a random token, so knowing the
 * address of such a link is not enough to have the browser follow it.
 */
object WarningLinks {
    fun newToken(): String = java.util.UUID.randomUUID().toString().replace("-", "")
    fun href(scheme: String, token: String, payload: String = ""): String = "$scheme:$token:$payload"
    /** What follows the token in [link], when it is a [scheme] link of the page that was given [token]; null otherwise. */
    fun payload(link: String, scheme: String, token: String?): String? {
        if (token.isNullOrEmpty()) return null
        val head = href(scheme, token)
        return if (link.startsWith(head, ignoreCase = true)) link.substring(head.length) else null
    }
}

/** The bundled Start Page is served from the app's files under a web address. Web content may neither open it nor read those files. */
object StartPageAssets {
    const val HOST = "appassets.androidplatform.net"
    /** The only folder a tab is ever given. */
    const val PREFIX = HomePageTarget.ORIGIN + "/assets/material-you/"

    fun isAssetHost(url: String): Boolean = UrlPolicy.hostOf(url) == HOST

    /**
     * Whether a request may be answered from the app's files. [referer] is the request's own header; [pageUrl] the address of the
     * page the tab is loading, which decides when there is no Referer. Another site's page sends its own Referer or has its own address.
     */
    fun mayServe(url: String, mainFrame: Boolean, method: String, referer: String?, pageUrl: String?): Boolean {
        if (!url.startsWith(PREFIX)) return false
        val path = url.substringBefore('#').substringBefore('?').lowercase()
        if (".." in path || "%2e" in path) return false
        if (mainFrame && method != "GET") return false
        if (!referer.isNullOrEmpty()) return referer.startsWith(HomePageTarget.ORIGIN + "/")
        return mainFrame || pageUrl == null || pageUrl.startsWith(PREFIX)
    }
}

/** Scripts the browser hands to a page, and navigations it repeats for a page. */
object PageGuard {
    /** [js] made to do nothing when the page has moved to another host since it was chosen for [pageUrl]. */
    fun forPage(pageUrl: String?, js: String): String {
        if (pageUrl == null || !isWeb(pageUrl)) return js
        val host = UrlPolicy.webHostOf(pageUrl)?.lowercase() ?: return js
        return "if(location.hostname==='${host.replace("\\", "\\\\").replace("'", "\\'")}'){\n$js\n}"
    }

    private val ORIGIN = Regex("^(https?://[^/?#]+)", RegexOption.IGNORE_CASE)
    private fun isWeb(url: String) = url.startsWith("https://", true) || url.startsWith("http://", true)

    fun sameOrigin(a: String, b: String): Boolean {
        val x = ORIGIN.find(a)?.value ?: return false
        return x.equals(ORIGIN.find(b)?.value, ignoreCase = true)
    }

    /**
     * Whether a navigation the page at [from] started, and the browser rewrote to [to], must be asked for by the page itself: it goes
     * to another origin, and a load started by the app would be sent like a typed address, SameSite=Strict cookies included.
     */
    fun reissueInPage(from: String, to: String): Boolean =
        isWeb(from) && isWeb(to) && !StartPageAssets.isAssetHost(from) && UrlPolicy.hostOf(from) != "browser.mackdex.invalid" && !sameOrigin(from, to)
}

/**
 * A page that keeps opening `alert()`, `confirm()` or `prompt()`: after [FREE] of them the dialog offers to stop the rest.
 * Counted per site in one tab, so reloading does not start the count again.
 */
class DialogLimit {
    enum class Action { SYSTEM, OFFER_STOP, SUPPRESS }
    private var host = ""
    private var shown = 0
    var stopped = false
        private set

    fun onPage(newHost: String) { if (newHost != host) { host = newHost; shown = 0; stopped = false } }
    fun next(): Action = if (stopped) Action.SUPPRESS else if (++shown <= FREE) Action.SYSTEM else Action.OFFER_STOP
    fun stop() { stopped = true }

    companion object { const val FREE = 2 }
}

/** The developer tools' network capture as a document-start script. It is installed only while the tools are open. */
object DevCapture {
    /** [script] for the main frame only (the tools read no other), and never on the browser's own Start Pages. */
    fun guarded(script: String): String =
        "(function(){if(window.top!==window)return;var h=location.hostname;if(h==='${StartPageAssets.HOST}'||h==='browser.mackdex.invalid')return;\n$script\n})();"
}

/** A request made by a service worker belongs to no tab. */
object ServiceWorkerRules {
    /** The page to judge the request against, or null to let it through: a document request is never blocked. */
    fun source(headers: Map<String, String>): String? {
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.takeIf { it.isNotBlank() && it != "null" }
        if (header("Accept")?.contains("text/html") == true) return null
        return header("Referer") ?: header("Origin")
    }
}
