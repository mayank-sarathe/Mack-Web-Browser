package io.github.mackdex.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkSyncTest {
    private fun b(u: String, t: Long, title: String = u) = SyncBookmark(title, u, t)
    private fun st(vararg m: SyncBookmark, tombs: List<SyncTomb> = emptyList()) = SyncState(m.toList(), tombs)

    @Test fun unionOfBothDevices() {
        val r = BookmarkSync.merge(st(b("a", 1)), st(b("b", 2)))
        assertEquals(setOf("a", "b"), r.bookmarks.map { it.url }.toSet())
    }

    @Test fun newerRenameWins() {
        val r = BookmarkSync.merge(st(b("a", 1, "old")), st(b("a", 5, "new")))
        assertEquals("new", r.bookmarks.single().title)
    }

    @Test fun newerDeleteBeatsOlderAdd() {
        val r = BookmarkSync.merge(st(b("a", 1)), st(tombs = listOf(SyncTomb("a", 9))))
        assertTrue(r.bookmarks.isEmpty())
        assertEquals(1, r.tombs.size)
    }

    @Test fun newerAddBeatsOlderDeleteAndDropsTomb() {
        val r = BookmarkSync.merge(st(b("a", 9)), st(tombs = listOf(SyncTomb("a", 3))))
        assertEquals("a", r.bookmarks.single().url)
        assertTrue(r.tombs.isEmpty())
    }

    @Test fun tieKeepsTheBookmark() {
        val r = BookmarkSync.merge(st(b("a", 5)), st(tombs = listOf(SyncTomb("a", 5))))
        assertEquals(1, r.bookmarks.size)
    }

    @Test fun legacyUntimedBookmarkLosesToAnyDelete() {
        val r = BookmarkSync.merge(st(b("a", 0)), st(tombs = listOf(SyncTomb("a", 1))))
        assertTrue(r.bookmarks.isEmpty())
    }

    @Test fun mergeIsCommutativeAndIdempotent() {
        val x = st(b("a", 1), b("c", 4), tombs = listOf(SyncTomb("d", 2)))
        val y = st(b("b", 2), b("a", 3, "A"), tombs = listOf(SyncTomb("c", 6)))
        val xy = BookmarkSync.merge(x, y); val yx = BookmarkSync.merge(y, x)
        assertEquals(xy.bookmarks.toSet(), yx.bookmarks.toSet())
        assertEquals(xy.tombs.toSet(), yx.tombs.toSet())
        assertEquals(xy, BookmarkSync.merge(xy, y))
    }

    @Test fun capsKeepTheNewest() {
        val many = (1..10).map { b("u$it", it.toLong()) }
        val r = BookmarkSync.merge(SyncState(many, emptyList()), SyncState.EMPTY, maxBookmarks = 3)
        assertEquals(listOf("u10", "u9", "u8"), r.bookmarks.map { it.url })
    }

    @Test fun emptyMergeIsEmpty() { assertEquals(SyncState.EMPTY, BookmarkSync.merge(SyncState.EMPTY, SyncState.EMPTY)) }
}
