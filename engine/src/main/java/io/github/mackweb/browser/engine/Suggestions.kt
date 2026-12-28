package io.github.mackweb.browser.engine

import kotlin.math.ln

/** One line in the omnibox drop-down. A [url] opens directly; otherwise [text] is searched or resolved like typed text. */
data class Suggestion(
    val text: String, val subtitle: String? = null, val kind: Kind = Kind.SEARCH, val url: String? = null,
    val tabId: Int? = null, val engineId: String? = null,
) {
    enum class Kind { SEARCH, HISTORY, BOOKMARK, TAB, URL, ENGINE }
}

/** A provider of omnibox suggestions. Called off the main thread, so it may block (the search source goes to the network). */
interface SuggestionSource {
    val id: String
    /** Runs on the main thread just before [suggest], so a source can snapshot state that is not thread-safe. */
    fun prepare() {}
    fun suggest(query: String, limit: Int): List<Suggestion>
}

data class PageEntry(val title: String, val url: String, val time: Long = 0L)
data class OpenTab(val id: Int, val title: String, val url: String)

/** How well [query] matches a page: 0 = not at all. All words must appear in the title or address. */
object Match {
    fun score(query: String, title: String, url: String): Int {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return 0
        val host = url.lowercase().substringAfter("://").removePrefix("www.").substringBefore('/')
        val t = title.lowercase(); val u = url.lowercase()
        var total = 0
        for (w in words) {
            total += when {
                host.startsWith(w) || t.startsWith(w) -> 100
                host.contains(".$w") || t.split(Regex("[^a-z0-9]+")).any { it.startsWith(w) } -> 70
                host.contains(w) -> 50
                t.contains(w) || u.contains(w) -> 30
                else -> return 0
            }
        }
        return total / words.size
    }
}

class OpenTabsSource(private val snapshotOnMain: () -> List<OpenTab>) : SuggestionSource {
    override val id = "tabs"
    @Volatile private var tabs: List<OpenTab> = emptyList()
    override fun prepare() { tabs = snapshotOnMain() }
    override fun suggest(query: String, limit: Int) = tabs.map { it to Match.score(query, it.title, it.url) }.filter { it.second > 0 }
        .sortedByDescending { it.second }.take(limit).map { (t, _) -> Suggestion(t.title.ifBlank { t.url }, domain(t.url), Suggestion.Kind.TAB, t.url, tabId = t.id) }
}

class BookmarkSource(private val entries: () -> List<PageEntry>) : SuggestionSource {
    override val id = "bookmarks"
    override fun suggest(query: String, limit: Int) = entries().map { it to Match.score(query, it.title, it.url) }.filter { it.second > 0 }
        .sortedByDescending { it.second }.take(limit).map { (e, _) -> Suggestion(e.title.ifBlank { e.url }, domain(e.url), Suggestion.Kind.BOOKMARK, e.url) }
}

/** History ranked by match, then how often and how recently the page was visited. [entries] may narrow itself to the query. */
class HistorySource(private val entries: (query: String) -> List<PageEntry>, private val now: () -> Long = System::currentTimeMillis) : SuggestionSource {
    override val id = "history"
    override fun suggest(query: String, limit: Int): List<Suggestion> {
        if (query.isBlank()) return emptyList()
        val byUrl = entries(query).groupBy { it.url }
        val t0 = now()
        return byUrl.mapNotNull { (url, visits) ->
            val latest = visits.maxBy { it.time }
            val m = Match.score(query, latest.title, url); if (m == 0) return@mapNotNull null
            val ageDays = ((t0 - latest.time).coerceAtLeast(0) / 86_400_000.0)
            val recency = 30.0 / (1.0 + ageDays)                  // 30 today, 15 a day ago, ~4 a week ago
            val frequency = 12.0 * ln(1.0 + visits.size)           // 8 for 1 visit... 25 for 7
            latest to (m + recency + frequency)
        }.sortedByDescending { it.second }.take(limit).map { (e, _) -> Suggestion(e.title.ifBlank { e.url }, domain(e.url), Suggestion.Kind.HISTORY, e.url) }
    }
}

/** `@g`, `@b`, custom keywords: shows the engines whose keyword starts with what was typed. */
class EngineKeywordSource(private val engines: () -> List<SearchEngine>) : SuggestionSource {
    override val id = "engines"
    override fun suggest(query: String, limit: Int): List<Suggestion> {
        val q = query.trim().lowercase()
        if (!q.startsWith("@") || q.contains(' ')) return emptyList()
        return engines().filter { it.keyword.lowercase().startsWith(q) }.take(limit).map { Suggestion(it.keyword, "Search ${it.name}", Suggestion.Kind.ENGINE, engineId = it.id) }
    }
}

internal fun domain(url: String) = url.substringAfter("://").removePrefix("www.").substringBefore('/').substringBefore('?')

/**
 * What is typed goes to a suggestion server only from a normal tab: never from a private tab or a Guest. [guest] is asked for too,
 * because the browser's own pages are not private tabs even in a Guest session.
 */
object RemoteSuggestions {
    fun allowed(privateTab: Boolean, guest: Boolean) = !privateTab && !guest
}

/**
 * Combines the sources into one ranked drop-down: open tabs ("Switch to tab"), bookmarks, history, then (when on) search suggestions.
 * The same page is listed once, under its strongest kind. Local matches leave room for [searchSlots] search lines.
 */
class OmniboxSuggestionProvider(private val local: List<SuggestionSource>, private val search: SuggestionSource? = null, private val engines: SuggestionSource? = null) {
    fun prepare() { local.forEach { it.prepare() }; search?.prepare(); engines?.prepare() }

    /** [remoteAllowed] false: the search source is not asked at all ([RemoteSuggestions]); tabs, bookmarks and history still match. */
    fun suggest(query: String, limit: Int = 8, searchSlots: Int = 3, remoteAllowed: Boolean = true): List<Suggestion> {
        engines?.suggest(query, limit)?.takeIf { it.isNotEmpty() }?.let { return it }
        val rank = mapOf(Suggestion.Kind.TAB to 0, Suggestion.Kind.BOOKMARK to 1, Suggestion.Kind.HISTORY to 2)
        val seen = HashSet<String>()
        val remote = search?.takeIf { remoteAllowed }?.let { runCatching { it.suggest(query, limit) }.getOrDefault(emptyList()) }.orEmpty()
        val reserve = if (remote.isEmpty()) 0 else minOf(searchSlots, remote.size)
        val localHits = local.flatMap { s -> runCatching { s.suggest(query, limit) }.getOrDefault(emptyList()) }
            .sortedBy { rank[it.kind] ?: 9 }.filter { seen.add(it.url ?: it.text) }.take(limit - reserve)
        return localHits + remote.filter { seen.add(it.text) }.take(limit - localHits.size)
    }
}
