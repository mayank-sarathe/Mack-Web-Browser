package io.github.mackdex.browser.engine

import org.junit.Assert.*
import org.junit.Test

class AddressBarPositionTest {
    @Test fun defaultsToBottomAndParsesSavedNames() {
        assertEquals(AddressBarPosition.BOTTOM, AddressBarPosition.parse(null))
        assertEquals(AddressBarPosition.BOTTOM, AddressBarPosition.parse("nonsense"))
        assertEquals(AddressBarPosition.TOP, AddressBarPosition.parse("TOP"))
        for (p in AddressBarPosition.entries) assertEquals(p, AddressBarPosition.parse(p.name)) // what LayoutPrefs saves reads back
    }
}

class ScrollChromeBehaviorTest {
    private fun b() = ScrollChromeBehavior(hideAfterPx = 48f, showAfterPx = 24f)

    @Test fun tinyScrollsNeverHide() {
        val b = b()
        repeat(40) { assertNull(b.onScroll(-1f, atTop = false, atBottom = false, pinned = false)) }   // 40 px in total, below 48
        assertFalse(b.hidden)
    }
    @Test fun scrollingDownFarEnoughHidesOnce() {
        val b = b()
        assertNull(b.onScroll(-30f, false, false, false))
        assertEquals(true, b.onScroll(-30f, false, false, false))
        assertTrue(b.hidden)
        assertNull(b.onScroll(-30f, false, false, false)) // no repeated event while hidden
    }
    @Test fun scrollingBackUpRevealsAfterTheShortThreshold() {
        val b = b(); b.onScroll(-60f, false, false, false)
        assertNull(b.onScroll(20f, false, false, false))
        assertEquals(false, b.onScroll(10f, false, false, false))
        assertFalse(b.hidden)
    }
    @Test fun aReversalRestartsTheCount() {
        val b = b()
        b.onScroll(-40f, false, false, false)
        b.onScroll(10f, false, false, false)                 // direction change: the 40 px are forgotten
        assertNull(b.onScroll(-40f, false, false, false))    // 40 again, still below 48
        assertFalse(b.hidden)
    }
    @Test fun topOfThePageAndPinnedPagesAlwaysShowTheBar() {
        val b = b(); b.onScroll(-100f, false, false, false); assertTrue(b.hidden)
        assertEquals(false, b.onScroll(-5f, atTop = true, atBottom = false, pinned = false))
        b.onScroll(-100f, false, false, false); assertTrue(b.hidden)
        assertEquals(false, b.onScroll(-5f, atTop = false, atBottom = false, pinned = true))
        assertNull(b.onScroll(-100f, false, false, true))    // pinned: never hides
        assertFalse(b.hidden)
    }
    @Test fun reachingThePageBottomRevealsIt() {
        val b = b(); b.onScroll(-100f, false, false, false)
        assertEquals(false, b.onScroll(-2f, atTop = false, atBottom = true, pinned = false))
    }
}

class MobileMenuModelTest {
    @Test fun everyRequiredTileIsThereOnceInFourColumns() {
        val ids = MobileTile.entries.map { it.name }
        assertEquals(ids.size, ids.toSet().size)
        for (t in listOf("NEW_TAB", "GUEST", "HISTORY", "DOWNLOADS", "BOOKMARKS", "FIND", "DESKTOP_SITE", "SCREENSHOT", "PRINT", "SHIELDS", "CUSTOMIZE", "SETTINGS")) assertTrue(t, t in ids)
        assertTrue(MobileTile.rows.all { it.size == MobileTile.COLUMNS })
        assertEquals(3, MobileTile.rows.size)
    }
    @Test fun utilityRowAndTabPillCoverTheSpec() {
        assertEquals(listOf("BACK", "FORWARD", "RELOAD", "BOOKMARK", "SHARE", "SUPPORT"), MobileUtility.entries.map { it.name })
        assertEquals(listOf("New tab", "New Guest tab", "Close current tab"), TabPillAction.entries.map { it.label })
    }
    @Test fun everyTileAndUtilityHasAnIconAndLabel() {
        assertTrue(MobileTile.entries.all { it.icon.isNotBlank() && it.label.isNotBlank() })
        assertTrue(MobileUtility.entries.all { it.icon.isNotBlank() && it.label.isNotBlank() })
    }
}
