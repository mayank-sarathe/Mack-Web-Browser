package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.BookmarkSync
import io.github.mackweb.browser.engine.ClearRange
import java.io.File
import org.json.JSONArray
import io.github.mackweb.browser.engine.HistoryRemoval
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One-entry removal and time ranges in history, editing a bookmark's address, and where the History page and clearing are plugged in. */
class HistoryAndBookmarkStoreTest {
    private val now = 1_000 * 3_600_000L
    private fun visit(name: String, time: Long) = """{"t":"$name","u":"https://$name.test/","w":$time}"""
    private fun prefs(vararg visits: String) = MapPrefs().apply { map["history"] = "[${visits.joinToString(",")}]" }
    private fun three() = prefs(visit("a", now - 60_000), visit("b", now - 2 * 3_600_000L), visit("c", now - 3 * 24 * 3_600_000L))
    private fun names(s: HistoryRepository) = s.history().map { it.title }

    private val cleared = BrowserStore.historyCleared
    private val ranges = BrowserStore.historyRangeCleared
    @After fun restoreHooks() { BrowserStore.historyCleared = cleared; BrowserStore.historyRangeCleared = ranges }

    @Test fun oneEntryIsRemovedAndCanBeUndone() {
        var told = 0; BrowserStore.historyCleared = { told++ }
        val p = three(); val store = BrowserStore(p)
        val removed = store.removeHistoryEntry("https://b.test/", now - 2 * 3_600_000L)!!
        assertEquals(listOf("a", "c"), names(BrowserStore(p))); assertEquals("icons are told", 1, told)
        assertTrue(store.restoreHistoryEntry(removed))
        assertEquals(listOf("a", "b", "c"), names(BrowserStore(p)))
        assertFalse("only once", store.restoreHistoryEntry(removed))
        assertNull(store.removeHistoryEntry("https://b.test/", 1))
    }

    @Test fun whatWasClearedDoesNotComeBackThroughUndo() {
        for (clear in listOf<(BrowserStore) -> Unit>({ it.clearHistory() }, { it.clearLastHour(now) }, { s -> s.removeHistory { true } }, { it.wipe() })) {
            val store = BrowserStore(three())
            val removed = store.removeHistoryEntry("https://c.test/", now - 3 * 24 * 3_600_000L)!!
            clear(store)
            assertFalse(store.canRestore(removed)); assertFalse(store.restoreHistoryEntry(removed))
            assertFalse("c" in names(store))
        }
    }

    @Test fun aRangeIsClearedAndTheClosedTabsAreTold() {
        val told = ArrayList<Pair<String, Long?>>()
        BrowserStore.historyRangeCleared = { suffix, window, _ -> told += suffix to window }
        val store = BrowserStore(three(), "_work")
        assertEquals(2, store.clearHistorySince(ClearRange.DAY.windowMs, now))
        assertEquals(listOf("c"), names(store))
        assertEquals(1, store.clearHistorySince(null, now)); assertTrue(store.history().isEmpty())
        assertEquals(listOf("_work" to ClearRange.DAY.windowMs, "_work" to null), told)
    }

    @Test fun oneBadStoredEntryDoesNotLoseTheRest() {
        val p = prefs(visit("a", 2), """{"t":"no address"}""", "7", visit("b", 1))
        p.map["bookmarks"] = """[{"u":"no title"},{"t":"Kept","u":"https://kept.test/"}]"""
        val store = BrowserStore(p)
        assertEquals(listOf("a", "b"), names(store)); assertEquals(listOf("Kept"), store.bookmarks().map { it.title })
        store.addHistory("New", "https://new.test/")
        assertEquals(listOf("New", "a", "b"), names(BrowserStore(p)))
        p.map["history"] = "not json"; assertTrue(BrowserStore(p).history().isEmpty())
    }

    // ---- a bookmark's address ----

    @Test fun changingTheAddressKeepsTheFolderAndThePlace() {
        val store = BrowserStore(MapPrefs())
        val work = store.addFolder("Work")!!
        store.toggleBookmark("Old", "https://old.test/", work.id); store.toggleBookmark("Top", "https://top.test/")
        val other = BrowserStore(MapPrefs()); other.applySync(store.syncState())
        Thread.sleep(2)
        assertTrue(store.changeBookmark("https://old.test/", "https://new.test/", "New"))
        assertEquals(listOf("https://top.test/", "https://new.test/"), store.bookmarks().map { it.url })
        assertEquals(work.id, store.bookmarks()[1].folder); assertEquals("New", store.bookmarks()[1].title)
        assertEquals(listOf("https://old.test/"), store.syncState().tombs.map { it.url })
        other.applySync(BookmarkSync.merge(other.syncState(), store.syncState()))
        assertEquals("the other device moves it too", listOf("https://new.test/"), other.bookmarksIn(work.id).map { it.url })
        assertFalse(other.isBookmarked("https://old.test/"))
        // And back again: the old deletion does not take it away.
        assertTrue(store.changeBookmark("https://new.test/", "https://old.test/", ""))
        assertEquals("https://old.test/", store.bookmarks()[1].title)
        assertEquals(listOf("https://new.test/"), store.syncState().tombs.map { it.url })
    }

    @Test fun anAddressThatIsAlreadyBookmarkedIsRefusedAndNothingChanges() {
        val store = BrowserStore(MapPrefs())
        val work = store.addFolder("Work")!!
        store.toggleBookmark("A", "https://a.test/", work.id); store.toggleBookmark("B", "https://b.test/")
        val before = store.bookmarks()
        assertFalse(store.changeBookmark("https://a.test/", "https://b.test/", "A"))
        assertFalse(store.changeBookmark("https://none.test/", "https://c.test/", "A"))
        val api = ChromeBookmarksApi(StoreBookmarkBackend { store })
        val reply = org.json.JSONObject(api.handle("""{"id":1,"op":"update","args":["b:https://a.test/",{"url":"https://b.test/","title":"Z"}]}"""))
        assertFalse(reply.getBoolean("ok")); assertTrue(reply.getString("error").contains("already bookmarked"))
        assertEquals(before, store.bookmarks()); assertTrue(store.syncState().tombs.isEmpty())
    }

    @Test fun thePageEditsAnAddressInPlace() {
        val store = BrowserStore(MapPrefs())
        val work = store.addFolder("Work")!!; store.toggleBookmark("A", "https://a.test/", work.id)
        val node = ChromeBookmarksApi(StoreBookmarkBackend { store }).call("update", JSONArray("""["b:https://a.test/",{"url":"https://z.test/"}]""")) as org.json.JSONObject
        assertEquals("f:${work.id}", node.getString("parentId")); assertEquals("A", node.getString("title"))
        assertNotNull(store.bookmarks().single { it.url == "https://z.test/" })
    }

    // ---- where it is plugged in ----

    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    @Test fun clearingTouchesOnlyTheCurrentProfile() {
        val menu = read("MainMenu.kt")
        assertFalse(menu.contains("clearBrowsingData"))
        assertTrue(menu.contains("setOf(session.profiles.engineProfile(), tabs.privateProfile()).forEach(engine::clearProfileData)"))
        assertTrue(read("ClearDataDialog.kt").contains("R.string.clear_site_data_hint"))
        assertTrue(StringResources.en("clear_site_data_hint").startsWith("Always all time"))
        assertFalse(read("SettingsPage.kt").contains("in every profile"))
    }

    @Test fun closedTabsAreListedAboveHistoryAndNeverPrivateOnes() {
        val panel = read("SidebarPanels.kt").substringAfter("class HistoryPanel(")
        assertTrue(panel.indexOf("recentlyClosed(body") in 0 until panel.indexOf("R.string.history_empty"))
        assertTrue(read("TabController.kt").contains("if (tab.isPrivate || profiles.isGuest || tab is InternalTab) return"))
        val component = read("BrowserComponent.kt")
        assertTrue(component.contains("BrowserStore.historyRangeCleared = {"))
        assertEquals("both History pages get the list", 2, Regex("[ {]historyPanel\\((it|panelEnv)\\)").findAll(component).count())
    }

    @Test fun everyDeletionSaysWhoseHistoryLostWhat() {
        val before = BrowserStore.historyRemoved
        val told = ArrayList<Pair<String, HistoryRemoval>>()
        BrowserStore.historyRemoved = { suffix, removal -> told += suffix to removal }
        try {
            val store = BrowserStore(three(), "_work")
            store.removeHistoryEntry("https://b.test/", now - 2 * 3_600_000L)
            store.removeHistory { it.contains("c.test") }
            store.clearLastHour(now)
            store.clearHistory()
            store.wipe()
        } finally { BrowserStore.historyRemoved = before }
        assertTrue(told.all { it.first == "_work" })
        val (visit, site, range) = told.map { it.second }
        assertEquals("https://b.test/", (visit as HistoryRemoval.Visit).url)
        assertTrue((site as HistoryRemoval.Addresses).covers("https://c.test/"))
        assertEquals(3_600_000L, (range as HistoryRemoval.Since).windowMs)
        assertEquals(listOf(HistoryRemoval.All, HistoryRemoval.All), told.drop(3).map { it.second })
    }
}
