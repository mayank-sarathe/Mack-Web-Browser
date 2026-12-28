package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.BookmarkIO
import io.github.mackweb.browser.engine.SyncState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkFolderStoreTest {
    private val prefs = MapPrefs()
    private val store = BrowserStore(prefs)

    @Test fun foldersAreSavedAndReadBack() {
        val work = store.addFolder("Work")!!
        val docs = store.addFolder("Docs", work.id)!!
        store.toggleBookmark("A", "https://a.test/", docs.id); store.toggleBookmark("B", "https://b.test/")
        val again = BrowserStore(prefs)
        assertEquals(store.folders(), again.folders())
        assertEquals(listOf("https://a.test/"), again.bookmarksIn(docs.id).map { it.url })
        assertEquals(listOf("https://b.test/"), again.bookmarksIn("").map { it.url })
    }

    @Test fun deletingAFolderTakesItsContentsAndRemembersThem() {
        val work = store.addFolder("Work")!!; val docs = store.addFolder("Docs", work.id)!!
        store.toggleBookmark("A", "https://a.test/", docs.id); store.toggleBookmark("B", "https://b.test/")
        store.deleteFolder(work.id)
        assertTrue(store.folders().isEmpty()); assertEquals(listOf("https://b.test/"), store.bookmarks().map { it.url })
        assertEquals(listOf("https://a.test/"), store.syncState().tombs.map { it.url })
        assertEquals(setOf(work.id, docs.id), store.syncState().folderTombs.map { it.url }.toSet())
    }

    @Test fun moveRenameAndRefusals() {
        val a = store.addFolder("A")!!; val b = store.addFolder("B", a.id)!!
        assertFalse(store.moveFolder(a.id, b.id)); assertTrue(store.moveFolder(b.id, ""))
        store.renameFolder(b.id, "  "); assertEquals("Folder", store.folders().single { it.id == b.id }.name)
        store.toggleBookmark("x", "https://x.test/"); store.moveBookmark("https://x.test/", b.id)
        assertEquals(b.id, store.bookmarks().single().folder)
        assertNull(store.addFolder("lost", "no-such-folder"))
    }

    @Test fun importKeepsFoldersAndExportWritesThem() {
        val marks = listOf(BookmarkIO.Node("A", "https://a.test/", listOf("Work")), BookmarkIO.Node("B", "https://b.test/"))
        assertEquals(2, store.importBookmarks(marks)); assertEquals(0, store.importBookmarks(marks))
        assertEquals(1, store.folders().size)
        assertEquals(marks.toSet(), BookmarkIO.parseTree(store.exportHtml()).toSet())
    }

    @Test fun moreThanTheOldCapFits() {
        var noRoom = 0
        store.importBookmarks((1..2100).map { BookmarkIO.Node("n$it", "https://n$it.test/") }) { noRoom = it }
        assertTrue("what did not fit is reported", noRoom >= 100)
        assertEquals(2000, store.bookmarks().size)
    }

    private class Drive : SyncRemote {
        val files = HashMap<String, String>()
        override fun download(token: String, file: String) = files[file]?.let(SyncCodec::decode) ?: SyncState.EMPTY
        override fun upload(token: String, file: String, data: String) { files[file] = data }
    }

    @Test fun syncWritesBothFilesAndAnOldDeviceCannotEraseFolders() {
        val drive = Drive()
        val work = store.addFolder("Work")!!; store.toggleBookmark("A", "https://a.test/", work.id)
        store.applySync(syncFiles(drive, "t", store.syncState()))
        val flat = drive.files.getValue("mackdex-sync-v1.json")
        assertFalse(flat.contains("folder")); assertFalse(flat.contains("\"f\"")); assertTrue(drive.files.getValue("mack-sync-v2.json").contains("Work"))
        // what 2.0.10 does: rewrite the flat file with its three fields only
        drive.files["mackdex-sync-v1.json"] = """{"v":1,"bookmarks":[{"t":"Renamed","u":"https://a.test/","w":${Long.MAX_VALUE}}],"tombs":[]}"""
        val other = BrowserStore(MapPrefs()); other.applySync(syncFiles(drive, "t", other.syncState()))
        assertEquals("Renamed", other.bookmarks().single().title); assertEquals(work.id, other.bookmarks().single().folder)
        assertEquals("Work", other.folders().single().name)
    }
    @Test fun theMaterialPageSeesTheRealTreeAndCanMoveBookmarks() {
        val api = ChromeBookmarksApi(StoreBookmarkBackend { store })
        val work = store.addFolder("Work")!!; store.toggleBookmark("A", "https://a.test/", work.id); store.toggleBookmark("B", "https://b.test/")
        fun bar() = api.tree().getJSONObject(0).getJSONArray("children").getJSONObject(0).getJSONArray("children")
        assertEquals("f:${work.id}", bar().getJSONObject(0).getString("id"))
        assertEquals("b:https://a.test/", bar().getJSONObject(0).getJSONArray("children").getJSONObject(0).getString("id"))
        api.call("move", org.json.JSONArray("""["b:https://b.test/",{"parentId":"f:${work.id}"}]"""))
        assertEquals(work.id, store.bookmarks().single { it.url == "https://b.test/" }.folder); assertEquals(1, bar().length())
    }

}
