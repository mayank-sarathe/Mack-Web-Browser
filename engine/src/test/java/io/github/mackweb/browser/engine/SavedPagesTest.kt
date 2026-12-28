package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedPagesTest {
    private fun page(id: String, url: String = "https://example.com/$id", title: String = "Page $id") = SavedPage(id, url, title, 1000, 10)

    @Test fun onlyNormalWebPagesCanBeSaved() {
        assertTrue(SavedPages.canSave("https://example.com/a", false, false, false))
        assertFalse(SavedPages.canSave("https://example.com/a", false, true, false))
        assertFalse(SavedPages.canSave("https://example.com/a", false, false, true))
        assertFalse(SavedPages.canSave("https://example.com/a", true, false, false))
        assertFalse(SavedPages.canSave("mack://saved", false, false, false))
        assertFalse(SavedPages.canSave("about:blank", false, false, false))
    }

    @Test fun newestFirstAndOneCopyPerAddress() {
        val one = SavedPages.add(emptyList(), page("a"))!!
        val two = SavedPages.add(one, page("b"))!!
        assertEquals(listOf("b", "a"), two.map { it.id })
        assertEquals(listOf("c", "b"), SavedPages.add(two, page("c", url = "https://example.com/a"))!!.map { it.id })
    }

    @Test fun aFullListRefusesNewAddressesButUpdatesOldOnes() {
        val full = (1..SavedPages.MAX).map { page("p$it") }
        assertNull(SavedPages.add(full, page("new")))
        assertEquals(SavedPages.MAX, SavedPages.add(full, page("again", url = full[5].url))!!.size)
    }

    @Test fun theIndexReadsBackWhatItWrote() {
        val pages = listOf(page("a", "https://example.com/?q=a%20b&x=1#f", "Tabs\tand\nlines, 100% + ünï"), page("b", title = ""))
        assertEquals(pages, SavedPages.decode(SavedPages.encode(pages)))
        assertEquals(emptyList<SavedPage>(), SavedPages.decode(null))
        assertEquals(emptyList<SavedPage>(), SavedPages.decode(""))
    }

    @Test fun badLinesAreDropped() {
        val good = SavedPages.encode(listOf(page("a")))
        val bad = listOf("../x\t1\t1\tu\tt", "b\tnot\t1\tu\tt", "b\t1\t1\t%zz\tt", "short").joinToString("\n")
        assertEquals(listOf("a"), SavedPages.decode("$bad\n$good\n$good").map { it.id })
    }

    @Test fun idsAreUniqueAndSafeAsFileNames() {
        val first = SavedPages.newId(36, emptyList())
        assertEquals("10", first)
        assertEquals("11", SavedPages.newId(36, listOf(first)))
        assertEquals("10.mht", SavedPages.fileName(first))
    }

    @Test(expected = IllegalArgumentException::class) fun anIdCannotLeaveTheFolder() { SavedPages.fileName("../x") }

    @Test fun onlyOldUnknownFilesAreSwept() {
        val now = 10 * SavedPages.SWEEP_AGE_MS
        val files = mapOf("a.mht" to 0L, "gone.mht" to 0L, "writing.mht" to now - 1000)
        assertEquals(listOf("gone.mht"), SavedPages.leftovers(files, listOf(page("a")), now))
    }

    @Test fun searchLooksAtTitleAndAddress() {
        val pages = listOf(page("a", title = "Rust book"), page("b", url = "https://kotlinlang.org/"))
        assertEquals(listOf("a"), SavedPages.search(pages, "rust").map { it.id })
        assertEquals(listOf("b"), SavedPages.search(pages, "KOTLIN").map { it.id })
        assertEquals(2, SavedPages.search(pages, " ").size)
    }

    @Test fun theViewerReadsNoOtherFile() {
        val archive = "file:///data/app/files/saved_pages/a.mht"
        assertTrue(SavedPages.viewerMayRead(archive, archive))
        assertTrue(SavedPages.viewerMayRead("$archive#part", archive))
        assertFalse(SavedPages.viewerMayRead("file:///data/app/files/saved_pages/b.mht", archive))
        assertFalse(SavedPages.viewerMayRead("FILE:///etc/hosts", archive))
        assertFalse(SavedPages.viewerMayRead("content://provider/x", archive))
        assertTrue(SavedPages.viewerMayRead("https://example.com/a.png", archive))
    }
}
