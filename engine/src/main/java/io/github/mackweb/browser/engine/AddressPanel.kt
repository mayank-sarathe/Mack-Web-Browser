package io.github.mackweb.browser.engine

/**
 * The panel by a focused address bar that has not been typed in: the current page (Share, Copy, Edit), what was copied, and a row
 * of bookmarked and often visited sites. This decides what is in it; the UI only draws it.
 */
object AddressPanel {
    const val MAX_SITES = 8
    /** A bookmark ranks like a site visited this many more times. */
    private const val BOOKMARK_WEIGHT = 3
    /** A site that is not bookmarked needs this many visits to count as a frequent one. */
    private const val MIN_VISITS = 2
    private const val LINK_SCORE = 0.5f

    data class CurrentPage(val title: String, val url: String)
    data class Site(val title: String, val url: String)
    enum class Clip(val label: String) { LINK("Link that you copied"), TEXT("Text that you copied") }
    /** [clipStamp] changes when something else is copied, so text already shown is not kept for it. */
    data class Content(val page: CurrentPage?, val clip: Clip?, val sites: List<Site>, val clipStamp: Long = 0L) {
        val isEmpty get() = page == null && clip == null && sites.isEmpty()
    }

    /**
     * Shown while the bar is focused and nothing has been typed: the page's own address does not count, and emptying the bar
     * brings the panel back. A search engine picked for this one search ([enginePicked]) closes it.
     */
    fun shown(focused: Boolean, typed: Boolean, textEmpty: Boolean, enginePicked: Boolean) = focused && !enginePicked && (!typed || textEmpty)

    /** The row for the page being read: web pages only, so none on the Start Page, a blank tab or a `mack://` page. */
    fun currentPage(url: String, title: String): CurrentPage? = if (!isWeb(url)) null else CurrentPage(title.ifBlank { host(url) }, url)

    /**
     * What the clipboard row says, from the clip's description alone (its contents are not read for this). Nothing for a clip that
     * is not text or is marked as sensitive. [linkScore] is Android's own guess that it is a web address, null when it has none.
     */
    fun clip(hasText: Boolean, sensitive: Boolean, linkScore: Float?): Clip? = when {
        !hasText || sensitive -> null
        linkScore != null && linkScore > LINK_SCORE -> Clip.LINK
        else -> Clip.TEXT
    }

    /**
     * One tile per site: bookmarks and often visited sites together, most visited first (a bookmark counting for a few visits),
     * then the most recent. A site with a bookmark opens the bookmark (the shortest address when it has several).
     */
    fun sites(bookmarks: List<PageEntry>, history: List<PageEntry>, limit: Int = MAX_SITES): List<Site> {
        class Ranked(val site: Site, val score: Int, val time: Long)
        val visits = history.filter { isWeb(it.url) }.groupBy { host(it.url) }
        val marked = bookmarks.filter { isWeb(it.url) }.groupBy { host(it.url) }
        val fromBookmarks = marked.map { (host, list) ->
            val b = list.minBy { it.url.length }
            val seen = visits[host].orEmpty()
            Ranked(Site(b.title.ifBlank { host }, b.url), seen.size + BOOKMARK_WEIGHT, seen.maxOfOrNull { it.time } ?: b.time)
        }
        val frequent = visits.filter { (host, list) -> host !in marked && list.size >= MIN_VISITS }.map { (host, list) ->
            val latest = list.maxBy { it.time }
            Ranked(Site(host, origin(latest.url)), list.size, latest.time)
        }
        return (fromBookmarks + frequent).sortedWith(compareByDescending<Ranked> { it.score }.thenByDescending { it.time }).take(limit).map { it.site }
    }

    /**
     * Everything the panel shows for the tab in front. A private tab is given bookmarks only: [history] is not even read. In a Guest
     * session both lists are the Guest's own, gone when it ends.
     */
    fun content(
        url: String, title: String, privateTab: Boolean, clip: Clip?, bookmarks: () -> List<PageEntry>, history: () -> List<PageEntry>, clipStamp: Long = 0L,
    ) = Content(currentPage(url, title), clip, sites(bookmarks(), if (privateTab) emptyList() else history()), if (clip == null) 0L else clipStamp)

    private fun isWeb(url: String) = url.startsWith("https://", true) || url.startsWith("http://", true)

    private fun authority(url: String) = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')

    private fun host(url: String) = authority(url).lowercase().removePrefix("www.")

    private fun origin(url: String) = url.substringBefore("://") + "://" + authority(url) + "/"
}
