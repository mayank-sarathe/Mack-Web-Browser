package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class AddressBarPositionTest {
    @Test fun defaultsToBottomAndParsesSavedNames() {
        assertEquals(AddressBarPosition.SPLIT, AddressBarPosition.parse(null))
        assertEquals(AddressBarPosition.SPLIT, AddressBarPosition.parse("nonsense")); assertEquals(AddressBarPosition.BOTTOM, AddressBarPosition.parse("BOTTOM"))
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
        for (t in listOf("NEW_TAB", "GUEST", "HISTORY", "DOWNLOADS", "BOOKMARKS", "FIND", "DESKTOP_SITE", "SCREENSHOT", "PRINT", "SHIELDS", "CUSTOMIZE", "SETTINGS", "READER", "SCRIPTS", "DEVICES")) assertTrue(t, t in ids)
        assertTrue(MobileTile.rows.dropLast(1).all { it.size == MobileTile.COLUMNS }); assertTrue(MobileTile.rows.last().size <= MobileTile.COLUMNS)
        assertEquals(4, MobileTile.rows.size); assertEquals(15, MobileTile.entries.size)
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

class SheetColumnsTest {
    @Test fun theUsualColumnsWhileEveryWordFits() {
        assertEquals(6, SheetColumns.fit(listOf(6, 3, 2), 328, 4, 50f))
        assertEquals(4, SheetColumns.fit(listOf(4, 3, 2), 328, 4, 78f))
    }
    @Test fun fewerColumnsWhenAWordWouldBeCut() {
        assertEquals("Bookmark at a large text size", 3, SheetColumns.fit(listOf(6, 3, 2), 328, 4, 65f))
        assertEquals(3, SheetColumns.fit(listOf(4, 3, 2), 328, 4, 90f))
        assertEquals(2, SheetColumns.fit(listOf(4, 3, 2), 328, 4, 130f))
        assertEquals("nothing fits: the fewest offered", 2, SheetColumns.fit(listOf(4, 3, 2), 328, 4, 400f))
    }
}

class SheetActionsTest {
    @Test fun bookmarkAndShareOnlyOnRealPages() {
        assertTrue(SheetActions.canBookmarkOrShare("https://example.com/a", false))
        assertFalse(SheetActions.canBookmarkOrShare("mackdex://settings", false))
        assertFalse(SheetActions.canBookmarkOrShare("mackdex://about", false))
        assertFalse(SheetActions.canBookmarkOrShare(UrlPolicy.BLANK, false))
        assertFalse(SheetActions.canBookmarkOrShare("", false))
        assertFalse(SheetActions.canBookmarkOrShare(null, false))
        assertFalse(SheetActions.canBookmarkOrShare("https://example.com", true))
    }
}

class PullToRefreshPolicyTest {
    @Test fun normalPageOnlyAtTheTop() {
        assertTrue(PullToRefreshPolicy.allows("https://example.com/", true))
        assertFalse(PullToRefreshPolicy.allows("https://example.com/", false))
    }
    @Test fun neverOnMapsStartPageOrInternal() {
        for (u in listOf("https://www.google.com/maps/@12,77,14z", "https://maps.google.com/", "https://www.openstreetmap.org/#map=5/1/2", "https://maps.apple.com/", UrlPolicy.BLANK, "mackdex://settings", "mackdex://history", null))
            assertFalse(u.toString(), PullToRefreshPolicy.allows(u, true))
        assertTrue(PullToRefreshPolicy.allows("https://www.google.com/search?q=maps", true))
    }
}

class OmniboxSwipeTest {
    private val slop = 8f
    private fun c(dx: Float, dy: Float, vx: Float = 0f, vy: Float = 0f, top: Boolean = false) = OmniboxSwipe.classify(dx, dy, vx, vy, slop, top, 1000f)
    @Test fun smallMovementIsATap() { assertEquals(OmniboxGesture.TAP, c(3f, -4f)) }
    @Test fun shortSlowDragDoesNothing() { assertEquals(OmniboxGesture.NONE, c(40f, 5f)); assertEquals(OmniboxGesture.NONE, c(0f, -30f)) }
    @Test fun farHorizontalDragSwitchesTabs() {
        assertEquals(OmniboxGesture.NEXT_TAB, c(-300f, 10f)); assertEquals(OmniboxGesture.PREVIOUS_TAB, c(300f, -10f))
    }
    @Test fun flingSwitchesEvenWhenShort() { assertEquals(OmniboxGesture.NEXT_TAB, c(-60f, 0f, vx = -2000f)) }
    @Test fun bottomBarOpensGridOnSwipeUpOnly() {
        assertEquals(OmniboxGesture.OPEN_GRID, c(5f, -120f)); assertEquals(OmniboxGesture.NONE, c(5f, 120f))
    }
    @Test fun topBarOpensGridOnSwipeDownOnly() {
        assertEquals(OmniboxGesture.OPEN_GRID, c(5f, 120f, top = true)); assertEquals(OmniboxGesture.NONE, c(5f, -120f, top = true))
    }
    @Test fun dragDetectionNeedsMoreThanSlop() { assertFalse(OmniboxSwipe.isDrag(5f, 5f, slop)); assertTrue(OmniboxSwipe.isDrag(20f, 0f, slop)) }
}

class CardSwipeTest {
    @Test fun farSwipeClosesAnUnpinnedCardEitherWay() {
        assertTrue(CardSwipe.shouldClose(200f, 400f, false)); assertTrue(CardSwipe.shouldClose(-200f, 400f, false))
    }
    @Test fun shortSwipeSpringsBack() { assertFalse(CardSwipe.shouldClose(80f, 400f, false)) }
    @Test fun pinnedTabsNeverCloseBySwipe() { assertFalse(CardSwipe.shouldClose(399f, 400f, true)) }
    @Test fun undoBringsTheClosedTabBackWithItsPin() {
        val stack = ClosedTabStack()
        stack.push(ClosedTab("https://example.com/a", "A", pinned = false, scrollY = 120))
        val back = stack.pop()!!
        assertEquals("https://example.com/a", back.url); assertEquals(120, back.scrollY); assertTrue(stack.isEmpty())
        stack.push(ClosedTab(UrlPolicy.BLANK)); assertTrue(stack.isEmpty()) // Start Page tabs leave nothing to undo
    }
}

class PhoneLayoutTest {
    @Test fun touchChromeOrNarrowWindowIsSingleColumn() {
        assertTrue(PhoneLayout.singleColumn(1280f, true)); assertTrue(PhoneLayout.singleColumn(412f, false)); assertTrue(PhoneLayout.singleColumn(599.9f, false))
        assertFalse(PhoneLayout.singleColumn(600f, false)); assertFalse(PhoneLayout.singleColumn(1280f, false))
    }
}

class SinglePaneNavTest {
    @Test fun listThenDetailThenBack() {
        val n = SinglePaneNav(); assertTrue(n.isList); assertFalse(n.back())
        n.open("APPEARANCE"); assertEquals("APPEARANCE", n.current); assertFalse(n.isList)
        n.open("PROFILES"); assertEquals("PROFILES", n.current)
        assertTrue(n.back()); assertTrue(n.isList); assertFalse(n.back())
    }
    @Test fun fragmentFollowsSectionOpenAndBack() {
        val n = SinglePaneNav(); assertNull(n.fragment)
        n.open("PROFILES"); assertEquals("profiles", n.fragment)
        n.back(); assertNull(n.fragment)
    }
    @Test fun resetReturnsToTheList() { val n = SinglePaneNav(); n.open("ABOUT"); n.reset(); assertTrue(n.isList) }

    @Test fun addressBarPositionSplitBottomTopGiveThreeDifferentPhoneBars() {
        val split = AddressBarPosition.bars(AddressBarPosition.SPLIT, phone = true)
        val bottom = AddressBarPosition.bars(AddressBarPosition.BOTTOM, phone = true)
        val top = AddressBarPosition.bars(AddressBarPosition.TOP, phone = true)
        assertEquals(PhoneBars(split = true, barOnTop = true), split)      // top pill + five-button bottom bar
        assertEquals(PhoneBars(split = false, barOnTop = false), bottom)   // one bar at the bottom
        assertEquals(PhoneBars(split = false, barOnTop = true), top)       // one bar at the top
        assertEquals(3, setOf(split, bottom, top).size)
    }

    @Test fun desktopChromeIgnoresTheAddressBarPosition() {
        AddressBarPosition.entries.forEach { assertEquals(PhoneBars(false, false), AddressBarPosition.bars(it, phone = false)) }
    }

    @Test fun savedPositionParsesAndFallsBackToSplit() {
        assertEquals(AddressBarPosition.TOP, AddressBarPosition.parse("TOP"))
        assertEquals(AddressBarPosition.SPLIT, AddressBarPosition.parse(null))
        assertEquals(AddressBarPosition.SPLIT, AddressBarPosition.parse("legacy"))
    }
}
