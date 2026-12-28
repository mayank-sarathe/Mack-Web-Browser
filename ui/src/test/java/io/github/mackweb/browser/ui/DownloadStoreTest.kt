package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.BookmarkIO
import io.github.mackweb.browser.engine.Profiles
import org.junit.Assert.*
import org.junit.Test

/** Download records, who may see a private one, and what a full bookmark list does. */
class DownloadStoreTest {
    private fun row(id: Long, state: String) = BrowserStore.Download(id, "f$id", "https://x.example/$id", state = state)

    @Test fun onlyFinishedRowsAreDroppedToKeepTheListShort() {
        val store = BrowserStore(MapPrefs())
        store.putDownload(row(1, "RUNNING")); store.putDownload(row(2, "PAUSED")); store.putDownload(row(3, "QUEUED"))
        for (id in 4L..60L) store.putDownload(row(id, "COMPLETED"))
        val ids = store.downloads().map { it.id }
        assertEquals(50, ids.size)
        assertTrue(ids.containsAll(listOf(1L, 2L, 3L, 60L)))
        assertFalse("the oldest finished one goes", 4L in ids)
    }

    @Test fun aListOfUnfinishedRowsGrowsRatherThanLoseOne() {
        val store = BrowserStore(MapPrefs())
        for (id in 1L..55L) store.putDownload(row(id, "PAUSED"))
        assertEquals(55, store.downloads().size)
    }

    @Test fun twoStoresOfOneProfileDoNotWriteEachOthersRowsAway() {
        val prefs = MapPrefs()
        val first = BrowserStore(prefs); first.putDownload(row(1, "RUNNING"))
        val second = BrowserStore(prefs); second.putDownload(row(2, "RUNNING"))
        first.putDownload(row(1, "COMPLETED"))
        assertEquals(listOf(2L, 1L), BrowserStore(prefs).downloads().map { it.id })
        second.removeDownload(2)
        assertEquals(listOf(1L), first.downloads().map { it.id })
        second.wipe()
        assertTrue(first.downloads().isEmpty())
    }

    @Test fun aFullBookmarkListSaysWhatItDropped() {
        val store = BrowserStore(MapPrefs()); val dropped = ArrayList<String>()
        store.onBookmarkDropped = { dropped += it }
        store.importBookmarks((1..2000).map { BookmarkIO.Node("page $it", "https://x.example/$it", emptyList()) })
        assertTrue(dropped.isEmpty())
        store.toggleBookmark("one more", "https://x.example/more")
        assertEquals(listOf("page 2000"), dropped)
        assertEquals(2000, store.bookmarks().size)
    }

    @Test fun aPrivateDownloadIsListedOnlyWithItsOwnPrivateTabInFront() {
        val mine = Profiles.privateFor("default")
        fun visible(frontPrivate: Boolean, front: String?, guest: Boolean = false, profile: String = mine) = DownloadScope.visible(true, profile, frontPrivate, front, guest)
        assertTrue(visible(true, mine))
        assertFalse("a normal tab", visible(false, "default"))
        assertFalse("no tab to show: locked", visible(false, null))
        assertFalse("another profile's private tab", visible(true, Profiles.privateFor("p_ab")))
        assertFalse("a Guest", visible(true, Profiles.PRIVATE, guest = true))
        assertTrue("a Guest's own Downloads page", visible(false, "default", guest = true, profile = Profiles.PRIVATE))
        assertTrue(DownloadScope.visible(false, "default", false, "default", false))
    }

    @Test fun aPrivateSessionEndsWithItsLastTabUnlessTheLockMayHoldOne() {
        val mine = Profiles.privateFor("default")
        assertTrue(DownloadScope.sessionOver(mine, emptySet(), guestWindow = false, lockOn = false))
        assertFalse(DownloadScope.sessionOver(mine, setOf(mine), guestWindow = false, lockOn = false))
        assertFalse(DownloadScope.sessionOver(mine, emptySet(), guestWindow = false, lockOn = true))
        assertFalse("a Guest with no tab but its Downloads page", DownloadScope.sessionOver(Profiles.PRIVATE, emptySet(), guestWindow = true, lockOn = false))
        assertTrue("Guest was left", DownloadScope.sessionOver(Profiles.PRIVATE, emptySet(), guestWindow = false, lockOn = true))
    }

    @Test fun recordsOfAProfileLiveInItsOwnFile() {
        assertEquals("", DownloadScope.suffix("default"))
        assertEquals("_ab12", DownloadScope.suffix("p_ab12"))
    }
}
