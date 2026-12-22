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

    private fun sc(vararg i: SyncBookmark, tombs: List<SyncTomb> = emptyList()) = SyncState(emptyList(), emptyList(), SyncSet(i.toList(), tombs))

    @Test fun shortcutsKeepLocalOrderAndAppendRemoteOnes() {
        val r = BookmarkSync.merge(sc(b("a", 1), b("b", 2)), sc(b("c", 9), b("a", 1)))
        assertEquals(listOf("a", "b", "c"), r.shortcuts.items.map { it.url })
    }

    @Test fun shortcutDeleteAndRenamePropagate() {
        val r = BookmarkSync.merge(sc(b("a", 1, "Old"), b("b", 1)), sc(b("a", 5, "New"), tombs = listOf(SyncTomb("b", 7))))
        assertEquals(listOf("New"), r.shortcuts.items.map { it.title })
    }

    @Test fun shortcutsAreCapped() {
        val many = (1..40).map { b("u$it", it.toLong()) }
        assertEquals(BookmarkSync.MAX_SHORTCUTS, BookmarkSync.merge(SyncState(emptyList(), emptyList(), SyncSet(many, emptyList())), SyncState.EMPTY).shortcuts.items.size)
    }

    @Test fun sameContentIgnoresOrder() {
        assertTrue(sc(b("a", 1), b("b", 2)).sameContent(sc(b("b", 2), b("a", 1))))
        assertTrue(!sc(b("a", 1)).sameContent(sc(b("a", 2))))
    }

    @Test fun oldRemoteWithoutShortcutsKeepsLocalTiles() {
        val r = BookmarkSync.merge(sc(b("a", 3)), SyncState(listOf(b("x", 1)), emptyList()))
        assertEquals(listOf("a"), r.shortcuts.items.map { it.url }); assertEquals(listOf("x"), r.bookmarks.map { it.url })
    }
}
