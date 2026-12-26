package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.TabLayoutPolicy.Reason
import io.github.mackweb.browser.engine.TabLayoutPolicy.Request
import org.junit.Assert.*
import org.junit.Test

/** The tab layout rules: what the window really gets from the saved choice (design 3.6). */
class TabLayoutPolicyTest {
    private val widths = listOf(360, 559, 560, 599, 600, 639, 640, 655, 656, 700, 780, 839, 840, 1024, 1240, 1280, 1920)
    private val userWidths = listOf(120, 200, 240, 300, 400, 900)
    private fun side(w: Int, mode: TabPanelMode = TabPanelMode.EXPANDED, width: Int = 240, pos: TabBarPosition = TabBarPosition.SIDE_START, lib: Boolean = false, split: Boolean = false, desktop: Boolean = true) =
        TabLayoutPolicy.resolve(Request(desktop, w, pos, mode, width, lib, split))
    private fun all(block: (Request, TabLayoutPolicy.Decision) -> Unit) {
        for (desktop in listOf(true, false)) for (w in widths) for (p in TabBarPosition.entries) for (m in TabPanelMode.entries) for (uw in userWidths) for (lib in listOf(false, true)) for (split in listOf(false, true)) {
            val r = Request(desktop, w, p, m, uw, lib, split); block(r, TabLayoutPolicy.resolve(r))
        }
    }

    // ---- the worked examples of the design ----
    @Test fun aWideWindowGetsExactlyWhatWasChosen() {
        val d = side(1280)
        assertEquals(TabBarPosition.SIDE_START, d.position); assertEquals(TabPanelMode.EXPANDED, d.mode)
        assertEquals(240, d.panelWidthDp); assertEquals(1040, d.pageWidthDp); assertEquals(Reason.NONE, d.reason); assertFalse(d.strip); assertFalse(d.canFloat)
    }
    @Test fun theRightSideIsTheSameRuleOnTheOtherEdge() {
        val d = side(1280, pos = TabBarPosition.SIDE_END)
        assertEquals(TabBarPosition.SIDE_END, d.position); assertEquals(1040, d.pageWidthDp); assertTrue(d.libraryAtStart)
        assertFalse(side(1280).libraryAtStart)
    }
    @Test fun topStripIsUntouched() {
        val d = TabLayoutPolicy.resolve(Request(true, 1280, TabBarPosition.TOP))
        assertEquals(TabBarPosition.TOP, d.position); assertTrue(d.strip); assertFalse(d.panel); assertEquals(0, d.panelWidthDp); assertEquals(1280, d.pageWidthDp); assertEquals(Reason.NONE, d.reason)
    }
    @Test fun sevenHundredWideCompactsToTheRail() {
        val d = side(700)
        assertEquals(TabPanelMode.COMPACT, d.mode); assertEquals(56, d.panelWidthDp); assertEquals(644, d.pageWidthDp); assertEquals(Reason.COMPACTED_FOR_PAGE, d.reason)
        assertTrue(d.canFloat); assertEquals(240, d.openWidthDp)
    }
    @Test fun aSidewaysPhoneCompacts() { val d = side(780); assertEquals(TabPanelMode.COMPACT, d.mode); assertEquals(724, d.pageWidthDp) }
    @Test fun whenEvenTheRailDoesNotFitThePanelHides() {
        val d = side(640)
        assertEquals(TabBarPosition.SIDE_START, d.position); assertEquals(TabPanelMode.AUTO_HIDE, d.mode); assertEquals(0, d.panelWidthDp); assertEquals(640, d.pageWidthDp); assertEquals(Reason.HIDDEN_FOR_PAGE, d.reason)
        assertEquals(TabPanelMode.COMPACT, side(656).mode) // 656 - 56 = 600: the rail just fits
        assertEquals(TabPanelMode.AUTO_HIDE, side(655).mode)
    }
    @Test fun aChosenRailThatDoesNotFitHidesToo() { val d = side(640, TabPanelMode.COMPACT); assertEquals(TabPanelMode.AUTO_HIDE, d.mode); assertEquals(Reason.HIDDEN_FOR_PAGE, d.reason) }
    @Test fun autoHideIsNeverAnOverride() { for (w in widths.filter { it >= 600 }) { val d = side(w, TabPanelMode.AUTO_HIDE); assertEquals(TabPanelMode.AUTO_HIDE, d.mode); assertEquals(Reason.NONE, d.reason); assertEquals(w, d.pageWidthDp) } }
    @Test fun underSixHundredSideTabsAreRefused() {
        for (w in listOf(360, 559, 560, 599)) for (m in TabPanelMode.entries) for (p in listOf(TabBarPosition.SIDE_START, TabBarPosition.SIDE_END)) {
            val d = side(w, m, pos = p)
            assertEquals("$w $m", TabBarPosition.TOP, d.position); assertTrue(d.strip); assertEquals(Reason.WINDOW_TOO_NARROW, d.reason); assertEquals(w, d.pageWidthDp)
        }
        assertEquals(TabBarPosition.SIDE_START, side(600).position)
    }
    @Test fun thePhoneLayoutNeverGetsAStripOrAPanel() {
        for (w in widths) for (p in TabBarPosition.entries) for (m in TabPanelMode.entries) {
            val d = side(w, m, pos = p, desktop = false)
            assertFalse(d.panel); assertFalse(d.strip); assertEquals(0, d.panelWidthDp); assertEquals(w, d.pageWidthDp)
            assertEquals(if (p.isSide) Reason.PHONE_LAYOUT else Reason.NONE, d.reason)
        }
    }
    @Test fun splitViewKeepsEightHundred() {
        assertEquals(TabPanelMode.EXPANDED, side(1040, split = true).mode)                 // 1040 - 240 = 800
        val d = side(1039, split = true); assertEquals(TabPanelMode.COMPACT, d.mode); assertEquals(983, d.pageWidthDp)
        assertEquals(TabPanelMode.AUTO_HIDE, side(855, split = true).mode)                 // 855 - 56 < 800
        assertEquals(TabPanelMode.COMPACT, side(856, split = true).mode)
        assertEquals(TabPanelMode.EXPANDED, side(1039).mode)                               // without split the same window is fine
    }

    @Test fun inATallWindowThePanelGivesWaySoTwoPanesStillFit() {
        // 1280 x 800: each pane needs 600 (three quarters of the height), so the page needs 1200. Beside a 240 dp panel it has 1040.
        val d = TabLayoutPolicy.resolve(Request(true, 1280, TabBarPosition.SIDE_START, split = true, splitPageMinDp = 1200))
        assertEquals(TabPanelMode.COMPACT, d.mode); assertEquals(1224, d.pageWidthDp); assertEquals(Reason.COMPACTED_FOR_PAGE, d.reason)
        // when even the rail leaves too little, the panel hides and the whole window is the page
        val h = TabLayoutPolicy.resolve(Request(true, 1280, TabBarPosition.SIDE_START, split = true, splitPageMinDp = 1260))
        assertEquals(TabPanelMode.AUTO_HIDE, h.mode); assertEquals(1280, h.pageWidthDp)
        // the need is only read in split view, and never lowers the 800 floor
        assertEquals(TabPanelMode.EXPANDED, TabLayoutPolicy.resolve(Request(true, 1280, TabBarPosition.SIDE_START, split = false, splitPageMinDp = 1200)).mode)
        assertEquals(TabPanelMode.COMPACT, TabLayoutPolicy.resolve(Request(true, 1000, TabBarPosition.SIDE_START, split = true, splitPageMinDp = 300)).mode)
    }

    // ---- the library (Bookmarks / History / Downloads) beside the tabs ----
    @Test fun tabsAndADockedLibraryBothFitOnTheOwnersTablet() { val d = side(1280, lib = true); assertTrue(d.libraryDocks); assertEquals(TabPanelMode.EXPANDED, d.mode); assertEquals(660, d.pageWidthDp) }
    @Test fun theMockupsLibraryCases() {
        var d = side(1240, lib = true); assertTrue(d.libraryDocks); assertEquals(620, d.pageWidthDp)
        d = side(1240, width = 300, lib = true); assertEquals(TabPanelMode.COMPACT, d.mode); assertTrue(d.libraryDocks); assertEquals(804, d.pageWidthDp); assertEquals(Reason.COMPACTED_FOR_LIBRARY, d.reason)
        d = side(1024, lib = true); assertFalse("the library goes over the page", d.libraryDocks); assertEquals(TabPanelMode.EXPANDED, d.mode); assertEquals(784, d.pageWidthDp); assertEquals(Reason.NONE, d.reason)
    }
    @Test fun aLibraryNeverDocksUnder840OrWithLessThan460OfPage() {
        assertFalse(side(839, lib = true).libraryDocks)
        val top = TabLayoutPolicy.resolve(Request(true, 839, TabBarPosition.TOP, libraryOpen = true)); assertFalse(top.libraryDocks); assertEquals(839, top.pageWidthDp)
        val wide = TabLayoutPolicy.resolve(Request(true, 840, TabBarPosition.TOP, libraryOpen = true)); assertTrue(wide.libraryDocks); assertEquals(460, wide.pageWidthDp)
    }

    // ---- properties over the whole table ----
    @Test fun thePageKeepsItsMinimumOrThePanelIsNotExpanded() = all { r, d ->
        val min = if (r.split) 800 else 600
        if (d.panel && d.mode == TabPanelMode.EXPANDED) assertTrue("$r -> $d", d.pageWidthDp >= min)
        if (d.panel && d.mode == TabPanelMode.COMPACT) assertTrue("$r -> $d", d.pageWidthDp >= min)
    }
    @Test fun underSixHundredTheResultIsAlwaysTheTop() = all { r, d -> if (r.windowWidthDp < 600) assertFalse("$r", d.panel) }
    @Test fun aSidePanelOnlyEverAppearsWhenOneWasChosen() = all { r, d -> if (d.panel) { assertTrue(r.desktop && r.position.isSide); assertEquals(r.position, d.position) } }
    @Test fun thePolicyNeverMakesThePanelBiggerThanChosen() = all { r, d -> if (d.panel) assertTrue("$r -> $d", d.mode.ordinal >= r.mode.ordinal) }
    @Test fun theWidthsAddUp() = all { r, d ->
        assertEquals("$r -> $d", r.windowWidthDp, d.pageWidthDp + d.panelWidthDp + (if (d.libraryDocks) 380 else 0))
        when { !d.panel -> assertEquals(0, d.panelWidthDp); d.mode == TabPanelMode.COMPACT -> assertEquals(56, d.panelWidthDp); d.mode == TabPanelMode.AUTO_HIDE -> assertEquals(0, d.panelWidthDp); else -> assertTrue(d.panelWidthDp in 200..400) }
        assertTrue(d.openWidthDp in 200..400)
    }
    @Test fun aReasonIsGivenExactlyWhenTheChoiceWasOverridden() = all { r, d ->
        val same = (d.position == r.position || (!r.position.isSide)) && (!d.panel || d.mode == r.mode)
        assertEquals("$r -> $d", !same, d.overridden)
        if (d.overridden) assertNotNull(d.reason.message)
    }
    @Test fun aWiderWindowNeverGivesAMoreReducedResult() {
        // rank: 0 = top by refusal, 1 = hidden, 2 = rail, 3 = expanded. Without a library (a docked library compacts the tabs on purpose).
        fun rank(d: TabLayoutPolicy.Decision) = if (!d.panel) 0 else 3 - d.mode.ordinal
        for (m in TabPanelMode.entries) for (uw in userWidths) for (split in listOf(false, true)) {
            var last = -1
            for (w in 300..2000 step 7) { val k = rank(side(w, m, uw, split = split)); assertTrue("$m $uw $w", k >= last); last = k }
        }
    }
    @Test fun nothingAboutTheSavedChoiceIsChangedByResolving() {
        val r = Request(true, 700, TabBarPosition.SIDE_END, TabPanelMode.EXPANDED, 320)
        val copy = r.copy(); TabLayoutPolicy.resolve(r); assertEquals(copy, r)
        // and a wider window gives the choice straight back
        val wide = TabLayoutPolicy.resolve(r.copy(windowWidthDp = 1280), TabLayoutPolicy.resolve(r))
        assertEquals(TabPanelMode.EXPANDED, wide.mode); assertEquals(320, wide.panelWidthDp); assertEquals(Reason.NONE, wide.reason)
    }

    // ---- hysteresis: a slow resize must not flicker ----
    @Test fun aCompactedPanelExpandsAgainOnlyWithFortyToSpare() {
        val req = Request(true, 839, TabBarPosition.SIDE_START)
        val small = TabLayoutPolicy.resolve(req); assertEquals(TabPanelMode.COMPACT, small.mode)
        assertEquals(TabPanelMode.EXPANDED, TabLayoutPolicy.resolve(req.copy(windowWidthDp = 840)).mode)            // fresh: 840 - 240 = 600 fits
        assertEquals(TabPanelMode.COMPACT, TabLayoutPolicy.resolve(req.copy(windowWidthDp = 840), small).mode)      // growing: wait
        assertEquals(TabPanelMode.COMPACT, TabLayoutPolicy.resolve(req.copy(windowWidthDp = 879), small).mode)
        assertEquals(TabPanelMode.EXPANDED, TabLayoutPolicy.resolve(req.copy(windowWidthDp = 880), small).mode)
    }
    @Test fun aHiddenPanelReturnsAsARailOnlyWithFortyToSpare() {
        val req = Request(true, 640, TabBarPosition.SIDE_START)
        val hidden = TabLayoutPolicy.resolve(req); assertEquals(TabPanelMode.AUTO_HIDE, hidden.mode)
        assertEquals(TabPanelMode.AUTO_HIDE, TabLayoutPolicy.resolve(req.copy(windowWidthDp = 660), hidden).mode)
        assertEquals(TabPanelMode.COMPACT, TabLayoutPolicy.resolve(req.copy(windowWidthDp = 696), hidden).mode)
        assertEquals(TabPanelMode.COMPACT, TabLayoutPolicy.resolve(req.copy(windowWidthDp = 660)).mode)
    }
    @Test fun aRefusedSidePanelReturnsOnlyAtSixForty() {
        val req = Request(true, 590, TabBarPosition.SIDE_START, TabPanelMode.AUTO_HIDE)
        val refused = TabLayoutPolicy.resolve(req); assertEquals(Reason.WINDOW_TOO_NARROW, refused.reason)
        assertFalse(TabLayoutPolicy.resolve(req.copy(windowWidthDp = 620), refused).panel)
        assertTrue(TabLayoutPolicy.resolve(req.copy(windowWidthDp = 640), refused).panel)
        assertTrue(TabLayoutPolicy.resolve(req.copy(windowWidthDp = 620)).panel)
    }
    @Test fun shrinkingIsNeverDelayed() {
        val req = Request(true, 1280, TabBarPosition.SIDE_START)
        val wide = TabLayoutPolicy.resolve(req)
        assertEquals(TabPanelMode.COMPACT, TabLayoutPolicy.resolve(req.copy(windowWidthDp = 839), wide).mode)
        assertFalse(TabLayoutPolicy.resolve(req.copy(windowWidthDp = 599), wide).panel)
    }
    @Test fun hysteresisNeverLetsThePageFallUnderItsMinimum() {
        for (m in TabPanelMode.entries) for (split in listOf(false, true)) {
            var prev: TabLayoutPolicy.Decision? = null
            for (w in (300..1400 step 3) + (1400 downTo 300 step 3)) {
                val d = TabLayoutPolicy.resolve(Request(true, w, TabBarPosition.SIDE_END, m, 260, split = split), prev)
                if (d.panel && d.mode != TabPanelMode.AUTO_HIDE) assertTrue("$w $d", d.pageWidthDp >= if (split) 800 else 600)
                if (w < 600) assertFalse(d.panel)
                prev = d
            }
        }
    }
    @Test fun leavingThePhoneLayoutCarriesNoHysteresis() {
        val phone = TabLayoutPolicy.resolve(Request(false, 400, TabBarPosition.SIDE_START))
        assertEquals(TabPanelMode.EXPANDED, TabLayoutPolicy.resolve(Request(true, 840, TabBarPosition.SIDE_START), phone).mode)
    }
}

class TabPanelWidthTest {
    @Test fun theWidthIsClampedToTwoHundredAndFourHundred() {
        assertEquals(200, TabLayoutPolicy.clampWidth(120, 1280)); assertEquals(240, TabLayoutPolicy.clampWidth(240, 1280)); assertEquals(400, TabLayoutPolicy.clampWidth(900, 1280))
    }
    @Test fun neverMoreThanFortyPercentOfTheWindow() {
        assertEquals(280, TabLayoutPolicy.clampWidth(400, 700)); assertEquals(360, TabLayoutPolicy.clampWidth(400, 900)); assertEquals(400, TabLayoutPolicy.clampWidth(400, 1000))
        assertEquals("the minimum wins in a very narrow window", 200, TabLayoutPolicy.clampWidth(400, 300))
    }
    @Test fun draggingUnderOneFortySnapsToCompactAndKeepsTheSavedWidth() {
        assertEquals(TabLayoutPolicy.Resize(TabPanelMode.COMPACT, 320), TabLayoutPolicy.resize(139, 1280, 320))
        assertEquals(TabLayoutPolicy.Resize(TabPanelMode.COMPACT, 320), TabLayoutPolicy.resize(0, 1280, 320))
    }
    @Test fun draggingOutOfCompactGivesTheMinimum() {
        assertEquals(TabLayoutPolicy.Resize(TabPanelMode.EXPANDED, 200), TabLayoutPolicy.resize(140, 1280, 320))
        assertEquals(TabLayoutPolicy.Resize(TabPanelMode.EXPANDED, 200), TabLayoutPolicy.resize(180, 1280, 320))
    }
    @Test fun aDragSetsTheWidthUpToTheCap() {
        assertEquals(TabLayoutPolicy.Resize(TabPanelMode.EXPANDED, 320), TabLayoutPolicy.resize(320, 1280, 240))
        assertEquals(TabLayoutPolicy.Resize(TabPanelMode.EXPANDED, 400), TabLayoutPolicy.resize(900, 1280, 240))
    }
    @Test fun theShortcutsToggle() {
        assertEquals(TabPanelMode.COMPACT, TabLayoutPolicy.toggled(TabPanelMode.EXPANDED)); assertEquals(TabPanelMode.EXPANDED, TabLayoutPolicy.toggled(TabPanelMode.COMPACT)); assertEquals(TabPanelMode.AUTO_HIDE, TabLayoutPolicy.toggled(TabPanelMode.AUTO_HIDE))
        assertEquals(TabBarPosition.TOP, TabLayoutPolicy.toggledPosition(TabBarPosition.SIDE_END, TabBarPosition.SIDE_END))
        assertEquals(TabBarPosition.SIDE_END, TabLayoutPolicy.toggledPosition(TabBarPosition.TOP, TabBarPosition.SIDE_END))
        assertEquals("a bad saved side falls back to the start edge", TabBarPosition.SIDE_START, TabLayoutPolicy.toggledPosition(TabBarPosition.TOP, TabBarPosition.TOP))
    }
}

class TabLayoutTypesTest {
    @Test fun unknownNamesFallBackToTheDefaults() {
        assertEquals(TabBarPosition.TOP, TabBarPosition.parse(null)); assertEquals(TabBarPosition.TOP, TabBarPosition.parse("LEFT")); assertEquals(TabBarPosition.SIDE_END, TabBarPosition.parse("SIDE_END"))
        assertEquals(TabPanelMode.EXPANDED, TabPanelMode.parse(null)); assertEquals(TabPanelMode.EXPANDED, TabPanelMode.parse("nope")); assertEquals(TabPanelMode.AUTO_HIDE, TabPanelMode.parse("AUTO_HIDE"))
        assertEquals(TabBarPosition.SIDE_START, TabBarPosition.parseSide("TOP")); assertEquals(TabBarPosition.SIDE_END, TabBarPosition.parseSide("SIDE_END"))
    }
    @Test fun theLabelAlwaysNamesTheSideTheEyeSees() {
        assertEquals("Left", TabBarPosition.SIDE_START.label()); assertEquals("Right", TabBarPosition.SIDE_END.label())
        assertEquals("Right", TabBarPosition.SIDE_START.label(rtl = true)); assertEquals("Left", TabBarPosition.SIDE_END.label(rtl = true))
        assertEquals("Top strip", TabBarPosition.TOP.label(rtl = true))
        assertEquals("Tabs on the left", TabBarPosition.SIDE_START.sentence()); assertEquals("Tabs on the right", TabBarPosition.SIDE_START.sentence(true)); assertEquals("Tabs on top", TabBarPosition.TOP.sentence())
    }
    @Test fun everyModeAndReasonReadsAsPlainEnglish() {
        TabPanelMode.entries.forEach { assertTrue(it.label.isNotBlank() && it.hint.endsWith(".")) }
        TabLayoutPolicy.Reason.entries.filter { it != TabLayoutPolicy.Reason.NONE }.forEach { assertTrue(it.name, it.message!!.endsWith(".")) }
        assertNull(TabLayoutPolicy.Reason.NONE.message)
    }
}

class TabLayoutMigrationTest {
    private fun m(stored: String? = null, had: Boolean = true, v: Boolean, c: Boolean) = TabLayoutMigration.fromLegacy(stored, had, v, c)
    @Test fun verticalTabsBecomeTheStartSide() = assertEquals(TabLayoutMigration.Saved(TabBarPosition.SIDE_START, TabPanelMode.EXPANDED, 240), m(v = true, c = false))
    @Test fun aCollapsedRailBecomesCompact() = assertEquals(TabLayoutMigration.Saved(TabBarPosition.SIDE_START, TabPanelMode.COMPACT, 240), m(v = true, c = true))
    @Test fun horizontalTabsStayOnTop() = assertEquals(TabLayoutMigration.Saved(TabBarPosition.TOP, TabPanelMode.EXPANDED, 240), m(v = false, c = false))
    @Test fun aCollapsedFlagWithoutVerticalTabsMeansNothing() = assertEquals(TabLayoutMigration.Saved(TabBarPosition.TOP, TabPanelMode.EXPANDED, 240), m(v = false, c = true))
    @Test fun theNewKeyWins() { for (v in listOf(true, false)) for (c in listOf(true, false)) for (s in listOf("TOP", "SIDE_END", "garbage")) assertNull(m(s, true, v, c)) }
    @Test fun aFreshInstallWritesNothing() = assertNull(m(null, had = false, v = false, c = false))
}

class TabOrderMoveTest {
    private val ids = listOf(1, 2, 3, 4, 5); private val pinned = setOf(1, 2)
    @Test fun aTabMovesOnePlace() { assertEquals(listOf(1, 2, 4, 3, 5), TabOrder.move(ids, pinned, 4, -1)); assertEquals(listOf(1, 2, 3, 5, 4), TabOrder.move(ids, pinned, 4, 1)) }
    @Test fun aTabNeverEntersThePinnedBlock() { assertSame(ids, TabOrder.move(ids, pinned, 3, -1)); assertEquals(listOf(1, 2, 4, 5, 3), TabOrder.move(ids, pinned, 3, 99)) }
    @Test fun aPinnedTabNeverLeavesIt() { assertSame(ids, TabOrder.move(ids, pinned, 2, 1)); assertEquals(listOf(2, 1, 3, 4, 5), TabOrder.move(ids, pinned, 2, -1)); assertEquals(listOf(2, 1, 3, 4, 5), TabOrder.move(ids, pinned, 1, 9)) }
    @Test fun theEndsAndUnknownIdsAreIdentity() { assertSame(ids, TabOrder.move(ids, pinned, 5, 1)); assertSame(ids, TabOrder.move(ids, pinned, 1, -1)); assertSame(ids, TabOrder.move(ids, pinned, 42, 1)); assertSame(ids, TabOrder.move(ids, pinned, 4, 0)) }
    @Test fun nothingIsLostOrDuplicated() { for (id in ids) for (s in -6..6) assertEquals(ids.sorted(), TabOrder.move(ids, pinned, id, s).sorted()) }
}

class TabListFilterTest {
    @Test fun anEmptyQueryMatchesEverything() { assertTrue(TabListFilter.matches("A", "https://a.example", "")); assertTrue(TabListFilter.matches("", "", "   ")) }
    @Test fun titleAndAddressAreBothSearchedWhateverTheCase() {
        assertTrue(TabListFilter.matches("Hotel booking", "https://trip.example/x", "HOTEL")); assertTrue(TabListFilter.matches("Hotel booking", "https://trip.example/x", "trip.ex"))
        assertFalse(TabListFilter.matches("Hotel booking", "https://trip.example/x", "flight"))
    }
    @Test fun everyWordMustMatch() { assertTrue(TabListFilter.matches("Quarterly plan", "https://docs.example", "plan docs")); assertFalse(TabListFilter.matches("Quarterly plan", "https://docs.example", "plan mail")) }
}

class TabPanelListTest {
    private val groups = mapOf(3 to 1, 4 to 1, 6 to 2)
    private fun build(ids: List<Int> = (1..7).toList(), pinned: Set<Int> = setOf(1), collapsed: Set<Int> = emptySet(), current: Int? = null, query: String = "", match: Set<Int>? = null) =
        TabPanelList.build(ids, pinned, { groups[it] }, { it in collapsed }, current, query) { match == null || it in match }
    private fun P(id: Int) = TabPanelList.Entry.Pinned(id); private fun G(id: Int, n: Int, c: Boolean = false) = TabPanelList.Entry.Group(id, n, c); private fun T(id: Int, g: Int? = null) = TabPanelList.Entry.Tab(id, g)

    @Test fun pinnedTilesFirstThenGroupsAtTheirFirstTab() = assertEquals(listOf(P(1), T(2), G(1, 2), T(3, 1), T(4, 1), T(5), G(2, 1), T(6, 2), T(7)), build())
    @Test fun aCollapsedGroupShowsOnlyItsHeader() = assertEquals(listOf(P(1), T(2), G(1, 2, true), T(5), G(2, 1), T(6, 2), T(7)), build(collapsed = setOf(1)))
    @Test fun theTabInUseStaysVisibleInACollapsedGroup() = assertEquals(listOf(P(1), T(2), G(1, 2, true), T(4, 1), T(5), G(2, 1), T(6, 2), T(7)), build(collapsed = setOf(1), current = 4))
    @Test fun aFilterShowsAMatchInsideACollapsedGroup() = assertEquals(listOf(G(1, 1), T(4, 1)), build(collapsed = setOf(1), query = "hotel", match = setOf(4)))
    @Test fun aFilterKeepsMatchingPinnedTilesAndDropsEmptyGroups() = assertEquals(listOf(P(1), T(7)), build(query = "x", match = setOf(1, 7)))
    @Test fun aPinnedTabIsNeverListedInsideAGroup() = assertEquals(listOf(P(3), T(1), T(2), G(1, 1), T(4, 1)), TabPanelList.build(listOf(3, 1, 2, 4), setOf(3), { groups[it] }, { false }, null))
    @Test fun oneTab() = assertEquals(listOf(T(9)), build(ids = listOf(9), pinned = emptySet()))
    @Test fun noMatchIsAnEmptyList() = assertEquals(emptyList<TabPanelList.Entry>(), build(query = "zzz", match = emptySet()))
    @Test fun theKeyboardWalksTilesThenRows() = assertEquals(listOf(1, 2, 3, 4, 5, 6, 7), TabPanelList.tabIds(build()))
    @Test fun theSearchFieldShowsPastEightTabsOrWhenAsked() {
        assertFalse(TabPanelList.showsSearch(1, false, "")); assertFalse(TabPanelList.showsSearch(8, false, "")); assertTrue(TabPanelList.showsSearch(9, false, ""))
        assertTrue(TabPanelList.showsSearch(1, true, "")); assertTrue("a filter in use is never hidden", TabPanelList.showsSearch(2, false, "a"))
    }
    @Test fun theCountShowsTheLimit() { assertEquals("7 of 12 tabs", TabPanelList.countLabel(7, 12)); assertEquals("1 of 12 tabs", TabPanelList.countLabel(1, 12)); assertEquals("12 of 12 tabs", TabPanelList.countLabel(12, 12)); assertEquals("a mack:// page opened past the limit", "13 tabs", TabPanelList.countLabel(13, 12)) }
}

class TabListNavTest {
    private fun n(size: Int, i: Int, k: TabListNav.Key) = TabListNav.next(size, i, k)
    @Test fun downAndUpMoveOneStopAndSkipNothing() { assertEquals(listOf(1, 2, 3, 4), (0..3).map { n(5, it, TabListNav.Key.DOWN) }); assertEquals(listOf(0, 1, 2, 3), (1..4).map { n(5, it, TabListNav.Key.UP) }) }
    @Test fun itStopsAtTheEnds() { assertEquals(4, n(5, 4, TabListNav.Key.DOWN)); assertEquals(0, n(5, 0, TabListNav.Key.UP)) }
    @Test fun homeAndEnd() { assertEquals(0, n(5, 3, TabListNav.Key.HOME)); assertEquals(4, n(5, 1, TabListNav.Key.END)) }
    @Test fun withNothingFocusedDownStartsAtTheTopAndUpAtTheBottom() { assertEquals(0, n(5, -1, TabListNav.Key.DOWN)); assertEquals(4, n(5, -1, TabListNav.Key.UP)) }
    @Test fun anEmptyListHasNoStop() { TabListNav.Key.entries.forEach { assertEquals(-1, n(0, 0, it)) } }
    @Test fun oneStopStaysPut() { TabListNav.Key.entries.forEach { assertEquals(0, n(1, 0, it)) } }
    @Test fun leftCollapsesAndRightExpandsMirroredInRtl() {
        assertEquals(true, TabListNav.collapseFor(left = true, rtl = false, collapsed = false)); assertEquals(false, TabListNav.collapseFor(left = false, rtl = false, collapsed = true))
        assertNull(TabListNav.collapseFor(left = true, rtl = false, collapsed = true)); assertNull(TabListNav.collapseFor(left = false, rtl = false, collapsed = false))
        assertEquals(true, TabListNav.collapseFor(left = false, rtl = true, collapsed = false)); assertEquals(false, TabListNav.collapseFor(left = true, rtl = true, collapsed = true))
    }
}
