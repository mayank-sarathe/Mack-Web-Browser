package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageEntryPointsTest {
    @Test fun onlyRealWebPages() {
        assertTrue(PageEntryPoints.isWebPage("https://example.com/", false))
        assertFalse(PageEntryPoints.isWebPage("https://example.com/", true))
        for (u in listOf(null, "about:blank", "mack://history", "file:///a")) assertFalse(u, PageEntryPoints.isWebPage(u, false))
    }

    @Test fun privateAndGuestPagesNeverReachTheLauncher() {
        assertTrue(PageEntryPoints.canAddToHome("https://example.com/", false, private = false, guest = false))
        assertFalse(PageEntryPoints.canAddToHome("https://example.com/", false, private = true, guest = false))
        assertFalse(PageEntryPoints.canAddToHome("https://example.com/", false, private = false, guest = true))
    }

    @Test fun nameAndId() {
        assertEquals("example.com", PageEntryPoints.shortcutName("  ", "https://www.example.com/a"))
        assertEquals("Mail", PageEntryPoints.shortcutName(" Mail ", "https://example.com/"))
        assertEquals(40, PageEntryPoints.shortcutName("x".repeat(90), "https://example.com/").length)
        assertEquals(PageEntryPoints.shortcutId("https://a.com/"), PageEntryPoints.shortcutId("https://a.com/"))
        assertNotEquals(PageEntryPoints.shortcutId("https://a.com/1"), PageEntryPoints.shortcutId("https://a.com/2"))
    }
}
