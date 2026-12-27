package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkFolderSyncTest {
    private fun b(u: String, t: Long, folder: String = "", moved: Long = 0, title: String = u) = SyncBookmark(title, u, t, folder, moved)
    private fun st(vararg m: SyncBookmark, folders: List<BookmarkFolder> = emptyList(), tombs: List<SyncTomb> = emptyList(), folderTombs: List<SyncTomb> = emptyList()) =
        SyncState(m.toList(), tombs, folders = folders, folderTombs = folderTombs)
    private val work = BookmarkFolder("w", "Work", "", 5)

    @Test fun oldDeviceRenameKeepsTheFolder() {
        val r = BookmarkSync.merge(st(b("a", 1, "w", 2), folders = listOf(work)), st(b("a", 9, title = "Renamed")))
        assertEquals(b("a", 9, "w", 2, "Renamed"), r.bookmarks.single())
    }

    @Test fun newestMoveWinsIncludingBackToTheTop() {
        val r = BookmarkSync.merge(st(b("a", 1, "w", 2), folders = listOf(work)), st(b("a", 1, "", 7), folders = listOf(work)))
        assertEquals("", r.bookmarks.single().folder)
    }

    @Test fun deleteOnOldDeviceRemovesTheFiledBookmark() {
        val r = BookmarkSync.merge(st(b("a", 1, "w", 2), folders = listOf(work)), st(tombs = listOf(SyncTomb("a", 8))))
        assertTrue(r.bookmarks.isEmpty())
    }

    @Test fun deletedFolderStaysDeletedAndItsStraysGoToTheTop() {
        val r = BookmarkSync.merge(st(b("late", 9, "w", 9), folders = listOf(work)), st(folderTombs = listOf(SyncTomb("w", 8))))
        assertTrue(r.folders.isEmpty()); assertEquals("", r.bookmarks.single().folder); assertEquals(1, r.folderTombs.size)
    }

    @Test fun laterRenameBeatsFolderDelete() {
        val r = BookmarkSync.merge(st(folders = listOf(work.copy(name = "New", time = 10))), st(folderTombs = listOf(SyncTomb("w", 8))))
        assertEquals("New", r.folders.single().name); assertTrue(r.folderTombs.isEmpty())
    }

    @Test fun mergeIsCommutativeAndIdempotent() {
        val x = st(b("a", 1, "w", 3), folders = listOf(work, BookmarkFolder("p", "P", "w", 2)))
        val y = st(b("a", 2), folders = listOf(work.copy(name = "Job", time = 6)), folderTombs = listOf(SyncTomb("p", 4)))
        val xy = BookmarkSync.merge(x, y)
        assertTrue(xy.sameContent(BookmarkSync.merge(y, x))); assertTrue(xy.sameContent(BookmarkSync.merge(xy, y)))
    }

    @Test fun flatFileHasNoFoldersAndFitsAnOldDevice() {
        val many = SyncState((1..400).map { b("u$it", it.toLong(), "w", 1) }, emptyList(), folders = listOf(work))
        val flat = BookmarkSync.flat(many)
        assertEquals(300, flat.bookmarks.size); assertEquals("u400", flat.bookmarks.first().url)
        assertTrue(flat.folders.isEmpty()); assertTrue(flat.bookmarks.all { it.folder == "" && it.moved == 0L })
    }

    @Test fun firstSyncUploadsBothFilesAndASecondOneNothing() {
        val local = st(b("a", 1, "w", 2), folders = listOf(work))
        val first = BookmarkSync.plan(local, SyncState.EMPTY, SyncState.EMPTY)
        assertNotNull(first.v1); assertNotNull(first.v2)
        val second = BookmarkSync.plan(first.merged, first.v1!!, first.v2!!)
        assertNull(second.v1); assertNull(second.v2)
    }

    /** A 2.0.10 device rewrites the flat file with only what it knows; folders survive, and its changes come in. */
    @Test fun anOldDeviceCannotEraseFolders() {
        val new = BookmarkSync.plan(st(b("a", 1, "w", 2), folders = listOf(work)), SyncState.EMPTY, SyncState.EMPTY)
        val old = SyncState(listOf(SyncBookmark("added", "c", 20)), listOf())
        val oldUpload = BookmarkSync.merge(old, new.v1!!, maxBookmarks = 300, maxTombs = 500)
        val next = BookmarkSync.plan(new.merged, oldUpload, new.v2!!)
        assertEquals("w", next.merged.bookmarks.single { it.url == "a" }.folder)
        assertEquals(setOf("a", "c"), next.merged.bookmarks.map { it.url }.toSet())
        assertEquals(1, next.merged.folders.size); assertNull(next.v1); assertNotNull(next.v2)
    }

    @Test fun anOldDeviceTrimmingTo300LosesNothingHere() {
        val mine = SyncState((1..1000).map { b("u$it", it.toLong()) }, emptyList())
        val first = BookmarkSync.plan(mine, SyncState.EMPTY, SyncState.EMPTY)
        val next = BookmarkSync.plan(first.merged, SyncState(first.v1!!.bookmarks.take(10), emptyList()), first.v2!!)
        assertEquals(1000, next.merged.bookmarks.size)
    }

    @Test fun devicesPickTheSameThreeHundredWhenTimesAreEqual() {
        val many = (1..400).map { b("u$it", 5) }
        val one = BookmarkSync.flat(SyncState(many, emptyList()))
        val other = BookmarkSync.flat(SyncState(many.reversed(), emptyList()))
        assertTrue(one.sameContent(other))
    }
}
