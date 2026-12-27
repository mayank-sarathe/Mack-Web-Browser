package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkFoldersTest {
    private fun f(id: String, parent: String = "", name: String = id, time: Long = 1) = BookmarkFolder(id, name, parent, time)
    private fun parentOf(l: List<BookmarkFolder>, id: String) = l.firstOrNull { it.id == id }?.parent
    private fun chain(n: Int) = (1..n).map { f("f%02d".format(it), if (it == 1) "" else "f%02d".format(it - 1)) }

    @Test fun orphanGoesToTopAndSelfParentIsCut() {
        val r = BookmarkFolders.normalize(listOf(f("a", "gone"), f("b", "b")))
        assertEquals("", parentOf(r, "a")); assertEquals("", parentOf(r, "b"))
    }

    @Test fun cycleIsCutTheSameWayInAnyOrder() {
        val l = listOf(f("a", "c"), f("b", "a"), f("c", "b"), f("d", "c"))
        val r = BookmarkFolders.normalize(l)
        assertEquals(r, BookmarkFolders.normalize(l.reversed()))
        assertEquals("", parentOf(r, "a")); assertEquals("a", parentOf(r, "b")); assertEquals("c", parentOf(r, "d"))
    }

    @Test fun depthIsLimited() {
        val r = BookmarkFolders.normalize(chain(12))
        assertEquals(BookmarkFolders.MAX_DEPTH, r.maxOf { BookmarkFolders.depth(r, it.id) })
        assertEquals(12, r.size)
        assertEquals(r, BookmarkFolders.normalize(r))
    }

    @Test fun countIsLimitedAndNewestKept() {
        val r = BookmarkFolders.normalize((1..250).map { f("i$it", time = it.toLong()) })
        assertEquals(BookmarkFolders.MAX_FOLDERS, r.size)
        assertNull(r.firstOrNull { it.id == "i50" }); assertTrue(r.any { it.id == "i51" })
    }

    @Test fun moveRules() {
        val l = listOf(f("a"), f("b", "a"), f("c"))
        assertFalse(BookmarkFolders.canMove(l, "a", "a")); assertFalse(BookmarkFolders.canMove(l, "a", "b"))
        assertTrue(BookmarkFolders.canMove(l, "a", "c")); assertTrue(BookmarkFolders.canMove(l, "b", ""))
        assertFalse(BookmarkFolders.canMove(l, "a", "nope"))
        val deep = chain(7) + f("x") + f("y", "x")
        assertFalse(BookmarkFolders.canMove(deep, "x", "f07")); assertTrue(BookmarkFolders.canMove(deep, "x", "f06"))
        assertFalse(BookmarkFolders.canCreate(chain(8), "f08")); assertTrue(BookmarkFolders.canCreate(chain(8), "f07"))
    }

    @Test fun subtreePathAndFlatten() {
        val l = listOf(f("b", name = "beta"), f("a", name = "Alpha"), f("c", "a"))
        assertEquals(setOf("a", "c"), BookmarkFolders.subtree(l, "a"))
        assertEquals(listOf("a", "c"), BookmarkFolders.path(l, "c").map { it.id })
        assertEquals(listOf("a" to 0, "c" to 1, "b" to 0), BookmarkFolders.flatten(l).map { it.first.id to it.second })
        assertEquals("", BookmarkFolders.resolve(l, "zz"))
    }

    @Test fun importReusesFoldersAndStopsAtTheDepthLimit() {
        var n = 0
        val first = BookmarkFolders.planImport(emptyList(), listOf(listOf("Work", "Docs"), listOf("Work"), emptyList()), { "n${n++}" }, 5)
        assertEquals(2, first.folders.size); assertEquals(listOf("n1", "n0", ""), first.ids)
        val again = BookmarkFolders.planImport(first.folders, listOf(listOf("Work", "Docs")), { "n${n++}" }, 6)
        assertEquals(first.folders, again.folders); assertEquals(listOf("n1"), again.ids)
        val deep = BookmarkFolders.planImport(emptyList(), listOf((1..12).map { "d$it" }), { "n${n++}" }, 1)
        assertEquals(BookmarkFolders.MAX_DEPTH, deep.folders.size); assertEquals(BookmarkFolders.MAX_DEPTH, BookmarkFolders.depth(deep.folders, deep.ids.single()))
    }
}
