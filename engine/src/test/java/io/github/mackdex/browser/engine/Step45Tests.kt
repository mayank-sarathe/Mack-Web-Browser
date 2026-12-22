package io.github.mackdex.browser.engine

import org.junit.Assert.*
import org.junit.Test

class InternalPagesTest {
    @Test fun parsesEveryInternalAddress() {
        assertEquals(InternalPage.SETTINGS, InternalPage.parse("mackdex://settings"))
        assertEquals(InternalPage.ABOUT, InternalPage.parse("MACKDEX://About/"))
        assertEquals(InternalPage.DOWNLOADS, InternalPage.parse("mackdex://downloads?x=1"))
        assertEquals(InternalPage.HISTORY, InternalPage.parse("mackdex://history#top"))
        assertEquals(InternalPage.BOOKMARKS, InternalPage.parse(" mackdex://bookmarks "))
        assertEquals("mackdex://settings", InternalPage.SETTINGS.url)
    }
    @Test fun refusesEverythingElse() {
        assertNull(InternalPage.parse("https://settings"))
        assertNull(InternalPage.parse("mackdex://nothing"))
        assertNull(InternalPage.parse("mackdex://settingsx"))
        assertNull(InternalPage.parse(null))
        assertFalse(InternalPage.isInternal("about:blank"))
    }
    @Test fun sectionIsTheFirstPathSegment() {
        assertEquals("appearance", InternalPage.section("mackdex://settings/appearance"))
        assertNull(InternalPage.section("mackdex://settings"))
        assertNull(InternalPage.section("https://x/y"))
    }
    @Test fun reusesAnOpenInternalTab() {
        val tabs = listOf(TabRef(1, "https://a.example"), TabRef(2, "mackdex://history"), TabRef(3, "https://b.example"))
        assertEquals(InternalPlan.Switch(2), InternalRouting.plan(tabs, 3, InternalPage.HISTORY))
    }
    @Test fun opensNextToTheActiveTab() {
        val tabs = listOf(TabRef(1, "https://a.example"), TabRef(2, "https://b.example"), TabRef(3, "https://c.example"))
        assertEquals(InternalPlan.Open(2), InternalRouting.plan(tabs, 2, InternalPage.SETTINGS))
        assertEquals(InternalPlan.Open(3), InternalRouting.plan(tabs, 99, InternalPage.SETTINGS))
        assertEquals(InternalPlan.Open(0), InternalRouting.plan(emptyList(), null, InternalPage.ABOUT))
    }
    @Test fun differentPagesDoNotShareATab() {
        val tabs = listOf(TabRef(1, "mackdex://settings"))
        assertEquals(InternalPlan.Open(1), InternalRouting.plan(tabs, 1, InternalPage.DOWNLOADS))
    }
}

class BookmarksBarBudgetTest {
    @Test fun everythingFitsNoOverflow() = assertEquals(3, BookmarksBarBudget.visibleCount(listOf(100, 100, 100), 320, 30, 6))
    @Test fun reservesRoomForTheChevron() {
        // 4 chips need 418. With the chevron (30 + gap 6) three chips (312) fit in 360, but not in 320.
        assertEquals(3, BookmarksBarBudget.visibleCount(listOf(100, 100, 100, 100), 360, 30, 6))
        assertEquals(2, BookmarksBarBudget.visibleCount(listOf(100, 100, 100, 100), 320, 30, 6))
    }
    @Test fun chevronCostsOneChip() = assertEquals(2, BookmarksBarBudget.visibleCount(listOf(100, 100, 100, 100), 300, 30, 6))
    @Test fun nothingFitsMeansEverythingOverflows() = assertEquals(0, BookmarksBarBudget.visibleCount(listOf(200, 200), 100, 30, 6))
    @Test fun emptyBar() = assertEquals(0, BookmarksBarBudget.visibleCount(emptyList(), 500, 30, 6))
    @Test fun widerBarShowsMore() {
        val w = List(10) { 90 }
        val narrow = BookmarksBarBudget.visibleCount(w, 300, 30, 6); val wide = BookmarksBarBudget.visibleCount(w, 700, 30, 6)
        assertTrue(wide > narrow); assertEquals(10, BookmarksBarBudget.visibleCount(w, 10 * 90 + 9 * 6, 30, 6))
    }
}

class NewTabPrefsTest {
    private class Mem : KeyValue { val m = HashMap<String, String>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value } }

    @Test fun extraProfilesAreBlockedWhenTheWebViewCannotIsolateThem() {
        assertNull(ProfilePolicy.createBlockedReason(true))
        assertTrue(ProfilePolicy.createBlockedReason(false)!!.contains("cannot keep profiles apart"))
    }

    @Test fun forgetRemovesEveryKeyOfOneProfileOnly() {
        val kv = Mem(); val p = NewTabPrefs(kv)
        p.setPalette("a", Palettes.all.first().id); p.setShortcuts("a", listOf(Shortcut("X", "https://x.test/")), 1L); p.setShortcuts("a", emptyList(), 2L)
        p.setShortcuts("b", listOf(Shortcut("Y", "https://y.test/")), 1L)
        p.forget("a")
        assertTrue(kv.m.keys.none { it.endsWith("_a") }); assertTrue(kv.m.keys.any { it.endsWith("_b") })
    }

    @Test fun shortcutEditsAreStampedForSync() {
        val p = NewTabPrefs(Mem())
        p.setShortcuts("a", listOf(Shortcut("One", "https://one.test"), Shortcut("Two", "https://two.test")), now = 100)
        p.setShortcuts("a", listOf(Shortcut("One", "https://one.test"), Shortcut("Two!", "https://two.test")), now = 200)
        p.setShortcuts("a", listOf(Shortcut("Two!", "https://two.test")), now = 300)
        val s = p.shortcutSync("a")
        assertEquals(listOf("https://two.test" to 200L), s.items.map { it.url to it.time })
        assertEquals(listOf("https://one.test" to 300L), s.tombs.map { it.url to it.time })
        p.setShortcuts("a", listOf(Shortcut("One", "https://one.test"), Shortcut("Two!", "https://two.test")), now = 400)
        assertTrue(p.shortcutSync("a").tombs.isEmpty())
    }

    @Test fun appliedShortcutSyncRoundTripsAndStaysPerProfile() {
        val p = NewTabPrefs(Mem())
        p.applyShortcutSync("a", SyncSet(listOf(SyncBookmark("X", "https://x.test", 5)), listOf(SyncTomb("https://y.test", 6))))
        assertEquals(listOf(Shortcut("X", "https://x.test")), p.shortcuts("a"))
        assertEquals(5L, p.shortcutSync("a").items.single().time); assertEquals(6L, p.shortcutSync("a").tombs.single().time)
        assertTrue(p.shortcuts("b").isEmpty())
    }

    @Test fun paletteIsStoredPerProfile() {
        val p = NewTabPrefs(Mem())
        assertEquals(Palettes.DEFAULT_ID, p.palette("a").id)
        p.setPalette("a", "emerald"); p.setPalette("b", "violet")
        assertEquals("emerald", p.palette("a").id); assertEquals("violet", p.palette("b").id)
        assertEquals(Palettes.DEFAULT_ID, p.palette("c").id)
    }
    @Test fun survivesANewInstanceOverTheSameStorage() {
        val kv = Mem(); NewTabPrefs(kv).setPalette("work", "coral")
        assertEquals("coral", NewTabPrefs(kv).palette("work").id)
    }
    @Test fun unknownPaletteFallsBackToDefault() { val p = NewTabPrefs(Mem()); p.setPalette("a", "nope"); assertEquals(Palettes.DEFAULT_ID, p.palette("a").id) }
    @Test fun sevenCuratedPalettesWithUniqueIds() { assertEquals(7, Palettes.all.size); assertEquals(7, Palettes.all.map { it.id }.toSet().size) }
    @Test fun backgroundAndGradientPerProfile() {
        val p = NewTabPrefs(Mem())
        assertEquals(NewTabBackground.CLEAN, p.background("a"))
        p.setBackground("a", NewTabBackground.GRADIENT); p.setGradient("a", 99)
        assertEquals(NewTabBackground.GRADIENT, p.background("a")); assertEquals(NewTabPrefs.GRADIENTS - 1, p.gradient("a"))
        assertEquals(NewTabBackground.CLEAN, p.background("b"))
    }
    @Test fun shortcutsRoundTripAndStaySeparate() {
        val p = NewTabPrefs(Mem())
        p.setShortcuts("a", listOf(Shortcut("Docs", "https://docs.example"), Shortcut("Bad\tName\n", "https://x.example/?q=1")))
        assertEquals(listOf(Shortcut("Docs", "https://docs.example"), Shortcut("Bad Name", "https://x.example/?q=1")), p.shortcuts("a"))
        assertTrue(p.shortcuts("b").isEmpty())
    }
    @Test fun corruptShortcutLinesAreSkipped() = assertEquals(listOf(Shortcut("A", "https://a.example")), NewTabPrefs.decode("garbage\nA\thttps://a.example\n\t\n"))
}

class BookmarksBarModeTest {
    @Test fun visibilityPerMode() {
        assertTrue(BookmarksBarMode.ALWAYS.showsOn(false)); assertTrue(BookmarksBarMode.ALWAYS.showsOn(true))
        assertFalse(BookmarksBarMode.NEW_TAB.showsOn(false)); assertTrue(BookmarksBarMode.NEW_TAB.showsOn(true))
        assertFalse(BookmarksBarMode.HIDE.showsOn(true))
    }
    @Test fun toggleSwitchesWhatYouSee() {
        assertEquals(BookmarksBarMode.HIDE, BookmarksBarMode.ALWAYS.toggled(visibleNow = true))
        assertEquals(BookmarksBarMode.ALWAYS, BookmarksBarMode.HIDE.toggled(visibleNow = false))
        assertEquals(BookmarksBarMode.ALWAYS, BookmarksBarMode.NEW_TAB.toggled(visibleNow = false))
        assertEquals(BookmarksBarMode.HIDE, BookmarksBarMode.NEW_TAB.toggled(visibleNow = true))
    }
}
