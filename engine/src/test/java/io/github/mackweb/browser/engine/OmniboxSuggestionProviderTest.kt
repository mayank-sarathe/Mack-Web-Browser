package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test
import io.github.mackweb.browser.engine.Suggestion.Kind

class OmniboxSuggestionProviderTest {
    private val day = 86_400_000L
    private val now = 1_000 * day
    private val tabs = OpenTabsSource { listOf(OpenTab(7, "Docs - Kotlin", "https://kotlinlang.org/docs/"), OpenTab(8, "Inbox", "https://mail.example.com/")) }
    private val bookmarks = BookmarkSource { listOf(PageEntry("Kotlin Playground", "https://play.kotlinlang.org/"), PageEntry("Weather", "https://weather.example.com/")) }
    private fun history(vararg e: PageEntry) = HistorySource({ e.toList() }, { now })
    private class Fixed(override val id: String, val out: List<Suggestion>) : SuggestionSource { override fun suggest(query: String, limit: Int) = out.take(limit) }

    @Test fun openTabComesFirstAndCarriesItsId() {
        val p = OmniboxSuggestionProvider(listOf(tabs, bookmarks, history(PageEntry("Kotlin news", "https://news.example.com/kotlin", now))))
        p.prepare(); val r = p.suggest("kotlin")
        assertEquals(Kind.TAB, r[0].kind); assertEquals(7, r[0].tabId)
        assertEquals(listOf(Kind.TAB, Kind.BOOKMARK, Kind.HISTORY), r.map { it.kind })
    }
    @Test fun samePageIsListedOnceUnderItsStrongestKind() {
        val p = OmniboxSuggestionProvider(listOf(tabs, history(PageEntry("Docs - Kotlin", "https://kotlinlang.org/docs/", now)), BookmarkSource { listOf(PageEntry("Docs - Kotlin", "https://kotlinlang.org/docs/")) }))
        p.prepare(); val r = p.suggest("kotlin")
        assertEquals(1, r.count { it.url == "https://kotlinlang.org/docs/" }); assertEquals(Kind.TAB, r.first { it.url == "https://kotlinlang.org/docs/" }.kind)
    }
    @Test fun historyIsRankedByFrequencyAndRecency() {
        val h = history(
            PageEntry("Shop old", "https://shop.example.com/old", now - 200 * day),
            PageEntry("Shop daily", "https://shop.example.com/daily", now - day), PageEntry("Shop daily", "https://shop.example.com/daily", now - 2 * day), PageEntry("Shop daily", "https://shop.example.com/daily", now - 3 * day),
            PageEntry("Shop once", "https://shop.example.com/once", now - 5 * day))
        assertEquals(listOf("https://shop.example.com/daily", "https://shop.example.com/once", "https://shop.example.com/old"), h.suggest("shop", 5).map { it.url })
    }
    @Test fun prefixMatchBeatsSubstringMatch() {
        val b = BookmarkSource { listOf(PageEntry("Learn about Rust", "https://a.example.com/"), PageEntry("Rust book", "https://doc.rust-lang.org/book/")) }
        assertEquals("Rust book", b.suggest("rust", 5).first().text)
    }
    @Test fun everyWordMustMatch() {
        val b = BookmarkSource { listOf(PageEntry("Kotlin Playground", "https://play.kotlinlang.org/")) }
        assertEquals(1, b.suggest("kotlin play", 5).size); assertTrue(b.suggest("kotlin java", 5).isEmpty())
    }
    @Test fun searchSuggestionsGoBelowLocalMatchesAndKeepReservedSlots() {
        val many = (1..10).map { PageEntry("Kotlin $it", "https://k.example.com/$it") }
        val search = Fixed("search", listOf("kotlin", "kotlin tutorial", "kotlin vs java", "kotlin android").map { Suggestion(it) })
        val r = OmniboxSuggestionProvider(listOf(BookmarkSource { many }), search).suggest("kotlin", limit = 8)
        assertEquals(8, r.size); assertEquals(5, r.count { it.kind == Kind.BOOKMARK }); assertEquals(3, r.count { it.kind == Kind.SEARCH })
        assertTrue(r.indexOfFirst { it.kind == Kind.SEARCH } > r.indexOfLast { it.kind == Kind.BOOKMARK })
    }
    @Test fun aPrivateTabOrAGuestNeverAsksTheSearchSource() {
        val asked = ArrayList<String>()
        val search = object : SuggestionSource { override val id = "search"; override fun suggest(query: String, limit: Int) = listOf(Suggestion("kotlin tutorial")).also { asked += query } }
        val p = OmniboxSuggestionProvider(listOf(bookmarks), search)
        val r = p.suggest("kotlin", remoteAllowed = RemoteSuggestions.allowed(privateTab = true, guest = false))
        p.suggest("kotlin", remoteAllowed = RemoteSuggestions.allowed(privateTab = false, guest = true))
        assertTrue(asked.isEmpty())
        assertEquals(listOf(Kind.BOOKMARK), r.map { it.kind }) // what is on the device still matches
        p.suggest("kotlin", remoteAllowed = RemoteSuggestions.allowed(privateTab = false, guest = false))
        assertEquals(listOf("kotlin"), asked)
    }
    @Test fun withoutSearchLocalMatchesFillTheList() {
        val many = (1..10).map { PageEntry("Kotlin $it", "https://k.example.com/$it") }
        assertEquals(8, OmniboxSuggestionProvider(listOf(BookmarkSource { many })).suggest("kotlin", 8).size)
    }
    @Test fun atKeywordShowsEnginePills() {
        val p = OmniboxSuggestionProvider(emptyList(), engines = EngineKeywordSource { SearchEngines.BUILT_IN })
        val r = p.suggest("@g"); assertTrue(r.all { it.kind == Kind.ENGINE }); assertEquals("google", r.first().engineId)
        assertTrue(p.suggest("@b").any { it.engineId == "brave" })
        assertTrue(p.suggest("@g hello").isEmpty())
    }
    @Test fun aFailingSourceDoesNotBreakTheList() {
        val boom = object : SuggestionSource { override val id = "x"; override fun suggest(query: String, limit: Int): List<Suggestion> = throw IllegalStateException() }
        assertEquals(1, OmniboxSuggestionProvider(listOf(boom, bookmarks)).suggest("weather").size)
    }
    @Test fun tabSourceUsesTheSnapshotTakenInPrepare() {
        var live = listOf(OpenTab(1, "A page", "https://a.example.com/")); val s = OpenTabsSource { live }
        s.prepare(); live = emptyList(); assertEquals(1, s.suggest("page", 5).size)
        s.prepare(); assertTrue(s.suggest("page", 5).isEmpty())
    }
}
