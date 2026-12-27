package io.github.mackweb.browser.engine

/**
 * What another app may hand to Mack besides a link: shared text, "Search with Mack" on selected text and a web search.
 * The result is always an http(s) address (a page or a search), so nothing outside Mack can open a `mack://` page or
 * load any other scheme. It opens in a normal tab.
 */
object IncomingIntent {
    enum class Source { SHARE, SELECTION, SEARCH }

    /** Sent by the app's entry activity to the browser, with [EXTRA_TEXT] and [EXTRA_SOURCE]. Any app can send it, so both are checked again here. */
    const val ACTION_OPEN_TEXT = "io.github.mackweb.browser.action.OPEN_TEXT"
    const val EXTRA_TEXT = "io.github.mackweb.browser.extra.TEXT"
    const val EXTRA_SOURCE = "io.github.mackweb.browser.extra.SOURCE"

    private const val MAX_TEXT = 8000
    private const val MAX_QUERY = 2000
    private val LINK = Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE)

    class Request(val source: Source, val text: String)

    /** Reads an incoming intent: [shared] is EXTRA_TEXT, [selected] EXTRA_PROCESS_TEXT, [query] SearchManager.QUERY. Null when there is nothing to open. */
    fun read(action: String?, shared: CharSequence?, selected: CharSequence?, query: CharSequence?): Request? {
        val (source, raw) = when (action) {
            "android.intent.action.SEND" -> Source.SHARE to shared
            "android.intent.action.PROCESS_TEXT" -> Source.SELECTION to selected
            "android.intent.action.WEB_SEARCH" -> Source.SEARCH to query
            else -> return null
        }
        return clean(raw)?.let { Request(source, it) }
    }

    /**
     * The address to open for [text]; [source] is a [Source] name. Null when there is no text. A plain `http://` address stays as it
     * was written: the tab upgrades it itself, so it can offer HTTP again and honour "Always allow HTTP".
     */
    fun target(source: String?, text: CharSequence?, engine: SearchEngine, engines: List<SearchEngine>): String? {
        val t = clean(text) ?: return null
        // A shared page usually arrives as "Title https://..." : the link is what was shared. Selected or searched text is taken whole.
        if (source == Source.SHARE.name) firstLink(t)?.let { return it }
        val url = HttpsOnly.keepTypedHttp(t, UrlPolicy.resolveInput(t, engine, engines))
        return if (isWeb(url)) url else engine.urlFor(t.take(MAX_QUERY))
    }

    private fun isWeb(url: String) = (url.startsWith("https://", true) || url.startsWith("http://", true)) && url.length <= MAX_TEXT && UrlPolicy.isNavigable(url)

    private fun clean(text: CharSequence?): String? =
        text?.take(MAX_TEXT)?.map { if (it.isISOControl()) ' ' else it }?.joinToString("")?.trim()?.ifEmpty { null }

    private fun firstLink(text: String): String? = LINK.findAll(text).map { trimLink(it.value) }.firstOrNull { UrlPolicy.hostOf(it).isNotEmpty() && isWeb(it) }

    /** Drops the punctuation of the sentence around a link. A closing bracket stays when the address itself opened it. */
    private fun trimLink(link: String): String {
        var s = link
        while (s.isNotEmpty()) {
            val c = s.last()
            val open = when (c) { ')' -> '('; ']' -> '['; '}' -> '{'; else -> null }
            if (c in ".,;:!?'" || (open != null && s.count { it == c } > s.count { it == open })) s = s.dropLast(1) else break
        }
        return s
    }
}
