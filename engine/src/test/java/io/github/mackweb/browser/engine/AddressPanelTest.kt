package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressPanelTest {
    private fun page(url: String, time: Long = 0L, title: String = "") = PageEntry(title, url, time)

    @Test fun shownOnlyWhileFocusedAndNothingIsTyped() {
        assertTrue(AddressPanel.shown(focused = true, typed = false, textEmpty = false, enginePicked = false)) // the page's address, selected
        assertTrue(AddressPanel.shown(focused = true, typed = false, textEmpty = true, enginePicked = false))
        assertTrue(AddressPanel.shown(focused = true, typed = true, textEmpty = true, enginePicked = false))   // emptied again
        assertFalse(AddressPanel.shown(focused = true, typed = true, textEmpty = false, enginePicked = false))
        assertFalse(AddressPanel.shown(focused = false, typed = false, textEmpty = true, enginePicked = false))
        assertFalse(AddressPanel.shown(focused = true, typed = true, textEmpty = true, enginePicked = true))
    }

    @Test fun theCurrentPageRowIsForWebPagesOnly() {
        assertEquals(AddressPanel.CurrentPage("News", "https://example.com/a"), AddressPanel.currentPage("https://example.com/a", "News"))
        assertEquals("example.com", AddressPanel.currentPage("http://www.example.com/a", " ")?.title)
        for (url in listOf(UrlPolicy.BLANK, UrlPolicy.BLANK_PAGE, "mack://settings", "data:text/html,x", "")) assertNull(url, AddressPanel.currentPage(url, "t"))
    }

    @Test fun theClipboardRowComesFromTheDescriptionAlone() {
        assertEquals(AddressPanel.Clip.LINK, AddressPanel.clip(hasText = true, sensitive = false, linkScore = 0.9f))
        assertEquals(AddressPanel.Clip.TEXT, AddressPanel.clip(hasText = true, sensitive = false, linkScore = 0.1f))
        assertEquals(AddressPanel.Clip.TEXT, AddressPanel.clip(hasText = true, sensitive = false, linkScore = null))
        assertNull(AddressPanel.clip(hasText = false, sensitive = false, linkScore = 1f))
        assertNull(AddressPanel.clip(hasText = true, sensitive = true, linkScore = 1f))
    }

    @Test fun sitesAreOnePerHostMostVisitedFirst() {
        val bookmarks = listOf(page("https://www.docs.example/deep/page", title = "Deep"), page("https://docs.example/", title = "Docs"), page("https://quiet.example/", title = "Quiet"))
        val history = List(5) { page("https://often.example/x?i=$it", 100L + it) } + List(2) { page("https://docs.example/y", 50L) } + page("https://once.example/", 900L)
        val sites = AddressPanel.sites(bookmarks, history)
        assertEquals(listOf("often.example", "Docs", "Quiet"), sites.map { it.title })
        assertEquals("https://often.example/", sites[0].url)
        assertEquals("https://docs.example/", sites[1].url)
    }

    @Test fun sitesAreLimitedAndOnlyWebAddresses() {
        val many = List(30) { page("https://site$it.example/", it.toLong()) }
        assertEquals(AddressPanel.MAX_SITES, AddressPanel.sites(many, emptyList()).size)
        assertEquals("https://site29.example/", AddressPanel.sites(many, emptyList()).first().url)
        assertTrue(AddressPanel.sites(listOf(page("javascript:alert(1)"), page("mack://settings")), emptyList()).isEmpty())
    }

    @Test fun aPrivateTabIsGivenBookmarksOnlyAndHistoryIsNotRead() {
        var read = false
        val content = AddressPanel.content(
            "https://example.com/", "Example", privateTab = true, clip = AddressPanel.Clip.LINK,
            bookmarks = { listOf(page("https://kept.example/", title = "Kept")) },
            history = { read = true; List(9) { page("https://seen.example/", it.toLong()) } },
        )
        assertFalse(read)
        assertEquals(listOf("Kept"), content.sites.map { it.title })
        assertEquals("https://example.com/", content.page?.url)
    }

    @Test fun aBlankTabHasNoPageRowAndAnEmptyPanelSaysSo() {
        val content = AddressPanel.content(UrlPolicy.BLANK, "", privateTab = false, clip = null, bookmarks = { emptyList() }, history = { emptyList() }, clipStamp = 7L)
        assertNull(content.page)
        assertEquals(0L, content.clipStamp)
        assertTrue(content.isEmpty)
    }
}
