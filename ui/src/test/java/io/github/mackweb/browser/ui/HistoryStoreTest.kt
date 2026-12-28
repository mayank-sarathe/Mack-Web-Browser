package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.HistoryLimits
import io.github.mackweb.browser.engine.VisitStorage
import io.github.mackweb.browser.engine.MemoryHistory
import io.github.mackweb.browser.engine.Visit
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [BrowserStore] over a history storage of its own, as the app uses it with the database. */
class HistoryStoreTest {
    private val now = 1_000 * 3_600_000L
    private fun visits(n: Int) = (n downTo 1).map { Visit("Page $it", "https://p.test/$it", now - (n - it) * 1_000L) }
    private fun store(prefs: MapPrefs, storage: VisitStorage) = BrowserStore(prefs, "", { storage })

    @Test fun theListSavedByAnEarlierVersionLoads() {
        val p = MapPrefs(hashMapOf("history" to """[{"t":"A","u":"https://a.test/","w":2},{"t":"B","u":"https://b.test/"}]"""))
        assertEquals(listOf(BrowserStore.Entry("A", "https://a.test/", 2), BrowserStore.Entry("B", "https://b.test/", 0)), BrowserStore(p).history())
    }

    @Test fun historyIsNotOpenedForBookmarksOrDownloads() {
        var opened = 0
        val s = BrowserStore(MapPrefs(), "", { opened++; MemoryHistory() })
        s.bookmarks(); s.downloads(); s.toggleBookmark("A", "https://a.test/")
        assertEquals(0, opened)
        s.history(); s.historyCount()
        assertEquals(1, opened)
    }

    @Test fun moreThanOnePageIsCountedAndSearched() {
        val s = store(MapPrefs(), MemoryHistory(visits(3_000)))
        assertEquals(HistoryLimits.SHOWN, s.history().size)
        assertEquals(3_000, s.historyCount())
        assertEquals("Page 1", s.searchHistory("page", 10, 2_999).single().title)
        assertEquals(1, s.searchHistory("p.test/1234", 10).size)
        assertEquals(3_000, s.iconUrls().size)
        assertEquals(3_000, s.historyCountSince(3_600_000L, now))
        assertEquals(3_000, s.clearHistorySince(null, now)); assertEquals(0, s.historyCount())
    }

    @Test fun nothingOfHistoryIsWrittenToThePreferences() {
        val p = MapPrefs(); val s = store(p, MemoryHistory())
        s.addHistory("", "https://a.test/")
        assertEquals("a missing title is the address", "https://a.test/", s.history().single().title)
        assertFalse(p.contains("history"))
    }

    @Test fun whatAnotherStoreOfTheProfileClearedCannotBeUndone() {
        val shared = MemoryHistory(visits(3))
        val one = store(MapPrefs(), shared); val two = store(MapPrefs(), shared)
        val removed = one.removeHistoryEntry("https://p.test/2", now - 1_000)!!
        assertEquals(1, removed.index); assertTrue(one.canRestore(removed))
        two.clearHistory()
        assertFalse(one.canRestore(removed)); assertFalse(one.restoreHistoryEntry(removed))
        assertEquals(0, one.historyCount())
    }

    @Test fun anOldListThatCouldNotBeReadGoesWhenHistoryIsRemoved() {
        for (remove in listOf<(BrowserStore) -> Unit>({ it.clearHistory() }, { it.clearHistorySince(1_000, now) }, { s -> s.removeHistory { false } }, { it.wipe() })) {
            val p = MapPrefs(hashMapOf("history_unreadable" to "garbage"))
            remove(store(p, MemoryHistory()))
            assertFalse(p.contains("history_unreadable"))
        }
    }

    @Test fun wipingDeletesTheStorageAndWritesNothingBack() {
        var deleted = 0; var writes = 0
        val p = MapPrefs(); val s = store(p, MemoryHistory(visits(2), onChange = { writes++ }, onClear = { deleted++ }))
        s.wipe()
        assertEquals(1, deleted); assertEquals(0, writes); assertTrue(p.map.isEmpty()); assertTrue(s.history().isEmpty())
    }

    // ---- where it is plugged in ----

    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    @Test fun suggestionsSearchAllOfHistoryAndThePanelDrawsAPageAtATime() {
        assertTrue(read("BrowserComponent.kt").contains("HistorySource({ q -> profileSession.store.searchHistory(q,"))
        val panel = read("SidebarPanels.kt").substringAfter("class HistoryPanel(").substringBefore("class DownloadsPanel(")
        assertTrue(panel.contains("from.searchHistory(query, limit)")); assertFalse(panel.contains("store.history()"))
    }

    @Test fun theDatabaseIsNotSharedWithTheGuestAndOverwritesWhatItRemoves() {
        val s = read("SqliteHistory.kt")
        assertTrue(s.contains("if (suffix == GUEST_SUFFIX) return MemoryHistory("))
        assertTrue(s.contains("secure_delete=ON") && s.contains("wal_checkpoint(TRUNCATE)") && s.contains("app.deleteDatabase(name)"))
    }
}
