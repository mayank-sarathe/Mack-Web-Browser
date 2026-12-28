package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfSearchTest {
    private fun match(n: Int) = listOf(PdfRect(n.toFloat(), 0f, n + 1f, 1f))
    private fun matches(count: Int) = List(count) { match(it) }

    @Test fun textNeedsApi35OrAndroid12WithExtension13() {
        assertNull(PdfText.unavailable(35, 0))
        assertNull(PdfText.unavailable(36, 17))
        assertNull(PdfText.unavailable(31, 13))
        assertNull(PdfText.unavailable(34, 15))
        assertTrue(PdfText.unavailable(34, 12)!!.contains("Google Play system update"))
        assertTrue(PdfText.unavailable(31, 0)!!.contains("Google Play system update"))
        // Android 11: no way at all, whatever the number says.
        assertTrue(PdfText.unavailable(30, 0)!!.contains("Android 12"))
        assertNotNull(PdfText.unavailable(30, 99))
    }

    @Test fun pagesAreSearchedFromTheOneOnScreenAndThenFromTheStart() {
        val search = PdfSearch("a", 4, 2)
        val order = ArrayList<Int>()
        while (!search.done) { order += search.nextPage!!; search.add(emptyList()) }
        assertEquals(listOf(2, 3, 0, 1), order)
        assertEquals(0, search.total)
        assertEquals(0, search.activeNumber)
        assertFalse(search.move(true))
        assertTrue(search.active.isEmpty())
    }

    @Test fun theCurrentMatchKeepsItsPlaceWhenEarlierPagesAreFoundLater() {
        val search = PdfSearch("a", 3, 1)
        search.add(matches(2)) // page 1
        assertEquals(1, search.activePage)
        assertEquals(1, search.activeNumber)
        search.add(emptyList()) // page 2
        search.add(matches(3)) // page 0
        assertEquals(1, search.activePage)
        assertEquals(4, search.activeNumber)
        assertEquals(5, search.total)
    }

    @Test fun nextAndPreviousGoInDocumentOrderAndWrap() {
        val search = PdfSearch("a", 3, 0)
        search.add(matches(2)); search.add(emptyList()); search.add(matches(1))
        fun at() = search.activePage to search.activeNumber
        assertEquals(0 to 1, at())
        search.move(true); assertEquals(0 to 2, at())
        search.move(true); assertEquals(2 to 3, at())
        search.move(true); assertEquals(0 to 1, at())
        search.move(false); assertEquals(2 to 3, at())
        search.move(false); assertEquals(0 to 2, at())
        assertTrue(search.isActive(0, 1))
        assertFalse(search.isActive(0, 0))
        assertEquals(search.matchesOn(0)[1], search.active)
    }

    @Test fun theSearchStopsAtTheCap() {
        val search = PdfSearch("e", 100, 0)
        search.add(matches(PdfText.MAX_MATCHES - 1))
        assertFalse(search.capped)
        search.add(matches(50))
        assertTrue(search.capped)
        assertTrue(search.done)
        assertEquals(PdfText.MAX_MATCHES, search.total)
        search.add(matches(5))
        assertEquals(PdfText.MAX_MATCHES, search.total)
    }

    @Test fun matchesWithoutRectanglesAreNotCounted() {
        val search = PdfSearch("a", 1, 7) // a start past the end is brought inside
        search.add(listOf(emptyList(), match(1)))
        assertEquals(1, search.total)
    }

    @Test fun pointsAndScreenPositionsMapBothWays() {
        val sizes = listOf(100 to 200, 200 to 100)
        val layout = PdfLayout(sizes, 400f, 10f) // page 0: 0..800, page 1: 810..1010
        val placed = PdfPlacement(sizes, layout, zoom = 2f, scrollLeft = 50f, scrollTop = 100f)
        assertEquals(8f, placed.scale(0), 0f)
        assertEquals(4f, placed.scale(1), 0f)
        assertEquals(30f, placed.viewX(0, 10f), 0f)
        assertEquals(-20f, placed.viewY(0, 10f), 0f)
        assertEquals(1560f, placed.viewY(1, 10f), 0f) // 810 * 2 + 10 * 4 - 100
        assertEquals(PdfRect(-10f, 1520f, 30f, 1600f), placed.toView(1, PdfRect(10f, 0f, 20f, 20f)))
        assertEquals(10f to 10f, placed.pointOn(0, 30f, -20f))
        assertEquals(0f to 200f, placed.pointOn(0, -500f, 5000f)) // kept inside the page
        assertEquals(0, placed.pageAt(30f, 30f))
        assertEquals(1, placed.pageAt(30f, 1560f))
        assertNull(placed.pageAt(30f, 1510f)) // the gap
        assertNull(placed.pageAt(790f, 30f)) // beside the page
    }

    @Test fun onlyWebLinksAreFollowed() {
        assertTrue(PdfText.isWebLink("https://example.com/a"))
        assertTrue(PdfText.isWebLink("HTTP://example.com"))
        for (url in listOf("javascript:alert(1)", "file:///etc/hosts", "content://x", "intent://x", "mailto:a@b.c", "data:text/html,x", ""))
            assertFalse(url, PdfText.isWebLink(url))
    }
}
