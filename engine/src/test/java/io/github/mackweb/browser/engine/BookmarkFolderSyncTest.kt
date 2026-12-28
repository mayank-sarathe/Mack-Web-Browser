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

    // ---- folders of one name made apart ----
    private fun f(id: String, name: String, time: Long, parent: String = "") = BookmarkFolder(id, name, parent, time)
    private fun places(s: SyncState) = s.bookmarks.associate { it.url to it.folder }

    private val mine = st(b("one", 3, "a", 3), folders = listOf(f("a", "Work", 1), f("a2", "Docs", 2, "a")))
    private val theirs = st(b("two", 4, "b", 4), b("three", 5, "b2", 5), folders = listOf(f("b", "Work", 2), f("b2", "Docs", 4, "b")))

    @Test fun theSameFolderMadeOnTwoDevicesIsOne() {
        val r = BookmarkSync.merge(st(b("one", 3, "a", 3), folders = listOf(f("a", "Work", 1))), st(b("two", 4, "b", 4), folders = listOf(f("b", " Work ", 2))))
        assertEquals("the older one stays", listOf("a"), r.folders.map { it.id })
        assertEquals(mapOf("one" to "a", "two" to "a"), places(r))
        assertTrue("the other id is not deleted, only replaced", r.folderTombs.isEmpty())
    }

    @Test fun equalAgeGoesToTheSmallerId() {
        val r = BookmarkSync.merge(st(folders = listOf(f("z", "Work", 1))), st(folders = listOf(f("b", "Work", 1))))
        assertEquals("b", r.folders.single().id)
    }

    @Test fun foldersInsideThemAreMatchedToo() {
        val r = BookmarkSync.merge(mine, theirs)
        assertEquals(setOf("a", "a2"), r.folders.map { it.id }.toSet())
        assertEquals("a", r.folders.single { it.id == "a2" }.parent)
        assertEquals(mapOf("one" to "a", "two" to "a", "three" to "a2"), places(r))
    }

    @Test fun joiningIsCommutativeAndStable() {
        val r = BookmarkSync.merge(mine, theirs)
        assertTrue(r.sameContent(BookmarkSync.merge(theirs, mine)))
        assertTrue(r.sameContent(BookmarkSync.merge(r, mine)))
        assertTrue(r.sameContent(BookmarkSync.merge(r, theirs)))
        assertTrue(r.sameContent(BookmarkSync.merge(theirs, r)))
        assertTrue(r.sameContent(BookmarkSync.merge(r, r)))
    }

    /** DriveSync merges what is on the device with the merged state once more before writing it. */
    @Test fun theSecondMergeAfterAnUploadGivesTheSameIds() {
        for (local in listOf(mine, theirs)) {
            val merged = BookmarkSync.plan(local, SyncState.EMPTY, if (local === mine) theirs else mine).merged
            val applied = BookmarkSync.merge(local, merged)
            assertEquals(merged.folders.map { it.id }, applied.folders.map { it.id })
            assertEquals(places(merged), places(applied))
        }
    }

    @Test fun aFolderDeletedAndMadeAgainKeepsItsContents() {
        val after = st(b("kept", 12, "new", 12), folders = listOf(f("new", "Work", 11)), folderTombs = listOf(SyncTomb("old", 10)), tombs = listOf(SyncTomb("gone", 10)))
        val stale = st(b("gone", 2, "old", 2), folders = listOf(f("old", "Work", 1)))
        for (r in listOf(BookmarkSync.merge(after, stale), BookmarkSync.merge(stale, after))) {
            assertEquals(listOf("new"), r.folders.map { it.id })
            assertEquals(mapOf("kept" to "new"), places(r))
        }
    }

    @Test fun twoFoldersOfOneNameMadeOnOneDeviceStayTwo() {
        val two = st(folders = listOf(f("a", "Work", 1), f("c", "Work", 2)))
        assertEquals(2, BookmarkSync.merge(two, SyncState.EMPTY).folders.size)
        assertEquals(2, BookmarkSync.merge(two, two).folders.size)
        val one = st(folders = listOf(f("b", "Work", 3)))
        val r = BookmarkSync.merge(two, one)
        assertEquals("only one pair joins", setOf("a", "c"), r.folders.map { it.id }.toSet())
        assertTrue(r.sameContent(BookmarkSync.merge(r, one))); assertTrue(r.sameContent(BookmarkSync.merge(r, two)))
    }

    @Test fun sameNameInAnotherPlaceStaysApart() {
        val r = BookmarkSync.merge(st(folders = listOf(f("p", "P", 1), f("a", "Work", 2, "p"))), st(folders = listOf(f("b", "Work", 3))))
        assertEquals(setOf("p", "a", "b"), r.folders.map { it.id }.toSet())
    }

    @Test fun threeDevicesAgreeInAnyOrder() {
        val x = st(b("x", 1, "a", 1), folders = listOf(f("a", "Work", 1)))
        val y = st(b("y", 2, "b", 2), folders = listOf(f("b", "Work", 2)))
        val z = st(b("z", 3, "c", 3), folders = listOf(f("c", "Work", 3)))
        val orders = listOf(listOf(x, y, z), listOf(y, z, x), listOf(z, x, y), listOf(z, y, x))
        for (order in orders) {
            val r = order.reduce { acc, s -> BookmarkSync.merge(acc, s) }
            assertEquals(listOf("a"), r.folders.map { it.id })
            assertEquals(mapOf("x" to "a", "y" to "a", "z" to "a"), places(r))
        }
    }

    @Test fun aDeviceStillHoldingTheReplacedFolderCannotPullBookmarksBackIntoIt() {
        val stale = st(b("two", 4, "b", 4), folders = listOf(f("b", "Work", 2)))
        val joined = BookmarkSync.merge(st(b("one", 3, "a", 3), folders = listOf(f("a", "Work", 1))), stale)
        val renamed = joined.copy(folders = joined.folders.map { it.copy(name = "Job", time = 100) })
        val r = BookmarkSync.merge(renamed, stale)
        assertEquals(mapOf("one" to "a", "two" to "a"), places(r))
    }

    @Test fun devicesPickTheSameThreeHundredWhenTimesAreEqual() {
        val many = (1..400).map { b("u$it", 5) }
        val one = BookmarkSync.flat(SyncState(many, emptyList()))
        val other = BookmarkSync.flat(SyncState(many.reversed(), emptyList()))
        assertTrue(one.sameContent(other))
    }
}
