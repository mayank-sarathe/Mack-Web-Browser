package io.github.mackweb.browser.engine

/** How the phone address bar shows a page while it is not being edited: just the site, like "example.com". */
object AddressDisplay {
    /** The host without scheme, `www.`, port, path or query; null when the address should be shown as it is (not an http(s) page, internal pages, IP-less odd input). */
    fun compact(url: String): String? {
        val m = Regex("^https?://([^/?#]+)", RegexOption.IGNORE_CASE).find(url.trim()) ?: return null
        var host = m.groupValues[1].substringAfterLast('@').lowercase()
        if (host.startsWith("[")) return null // IPv6 literals are clearer in full
        host = host.substringBefore(':').removePrefix("www.")
        return host.takeIf { it.isNotEmpty() && '.' in it || it == "localhost" }
    }

    /** What the bar shows: the compact site while unfocused and compact display is on, the full address otherwise. */
    fun text(url: String, compactOn: Boolean, focused: Boolean): String = if (url == UrlPolicy.BLANK_PAGE) UrlPolicy.BLANK else if (compactOn && !focused) compact(url) ?: url else url
}
