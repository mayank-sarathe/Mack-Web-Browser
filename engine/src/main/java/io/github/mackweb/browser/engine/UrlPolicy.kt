package io.github.mackweb.browser.engine

import java.net.URI

/** Which URLs the browser will navigate to, and how typed text becomes a URL. Pure JVM so it is unit-tested. */
object UrlPolicy {
    const val SEARCH_TEMPLATE = "https://duckduckgo.com/?q="
    /** The Start Page tab (a new tab or Home): the browser draws its own page over this address. */
    const val BLANK = "about:blank"
    /** What typing `about:blank` opens: a truly empty page. The fragment keeps it apart from [BLANK], which shows the Start Page. */
    const val BLANK_PAGE = "about:blank#blank"

    private val DANGEROUS = Regex("^\\s*(javascript|data|file|content|intent|blob|view-source|vbscript|filesystem):", RegexOption.IGNORE_CASE)
    private val HAS_HTTP_SCHEME = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)
    private val HOST_LIKE = Regex("^([\\w-]+\\.)+[a-zA-Z]{2,}(:\\d{1,5})?([/?#]\\S*)?$")
    private val IPV4 = Regex("^(\\d{1,3}\\.){3}\\d{1,3}(:\\d{1,5})?([/?#]\\S*)?$")
    private val LOCALHOST = Regex("^localhost(:\\d{1,5})?([/?#]\\S*)?$", RegexOption.IGNORE_CASE)

    /** Only web pages (and about:blank) may be loaded. Everything else (intent:, file:, javascript: ...) is refused. */
    fun isNavigable(url: String): Boolean {
        if (url == BLANK || url == BLANK_PAGE) return true
        val scheme = try { URI(url).scheme?.lowercase() } catch (_: Exception) { return false }
        return scheme == "https" || scheme == "http"
    }

    /** Loopback only. LAN addresses are not exempt: they get https like everything else (error page offers an escape). */
    fun isLoopback(host: String): Boolean =
        host.equals("localhost", true) || host.endsWith(".localhost", true) || host == "::1" || host == "[::1]" || host.startsWith("127.")

    /** Plain http becomes https, except for loopback. Anything else is returned unchanged. */
    fun upgradeToHttps(url: String): String {
        if (!url.startsWith("http://", ignoreCase = true)) return url
        val host = try { URI(url).host } catch (_: Exception) { null } ?: return url
        return if (isLoopback(host)) url else "https://" + url.substring("http://".length)
    }

    fun isSecure(url: String): Boolean = url.startsWith("https://", ignoreCase = true)

    /** Turn omnibox text into a URL: a web address, or a search. Never produces a non-web scheme. */
    fun resolveInput(input: String): String = resolveInput(input, null, emptyList())

    /** As above, but searches go to [engine] (default DuckDuckGo) and `@keyword query` goes to the engine that owns the keyword. */
    fun resolveInput(input: String, engine: SearchEngine?, engines: List<SearchEngine>): String {
        val text = input.trim()
        if (text.isEmpty()) return BLANK
        if (text.equals(BLANK, true) || text.equals(BLANK_PAGE, true)) return BLANK_PAGE   // never a web search for "about:blank"
        SearchEngines.parseBang(text, engines)?.let { return if (it.query.isEmpty()) BLANK else it.engine.urlFor(it.query) }
        if (InternalPage.parse(text) != null) return text   // the browser's own pages: the UI opens them as tabs
        if (DANGEROUS.containsMatchIn(text)) return search(text, engine)
        if (HAS_HTTP_SCHEME.matches(text)) return upgradeToHttps(text)
        if (LOCALHOST.matches(text) || (IPV4.matches(text) && text.startsWith("127."))) return "http://$text"
        if (IPV4.matches(text)) return "https://$text"
        if (HOST_LIKE.matches(text)) return "https://$text"
        return search(text, engine)
    }

    private fun search(text: String, engine: SearchEngine?) =
        engine?.urlFor(text) ?: (SEARCH_TEMPLATE + java.net.URLEncoder.encode(text, "UTF-8"))
}
