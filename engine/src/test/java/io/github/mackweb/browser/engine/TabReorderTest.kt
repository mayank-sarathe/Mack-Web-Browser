package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.TabPanelList.Entry
import io.github.mackweb.browser.engine.TabReorder.Kind
import org.junit.Assert.*
import org.junit.Test

/** Drag to reorder: what a drop means and the tab order it leaves, without a view. */
class TabReorderTest {
    /** A little world of tabs: ids in saved order, pinned ids, tab to group, collapsed groups, the tab in use. */
    private class World(val ids: List<Int>, val pinned: Set<Int> = emptySet(), val groups: Map<Int, Int> = emptyMap(), val collapsed: Set<Int> = emptySet(), val current: Int? = null, val hidden: Set<Int> = emptySet()) {
        val groupOf: (Int) -> Int? = { groups[it] }
        val entries: List<Entry> get() = TabPanelList.build(ids.filter { it !in hidden }, pinned, groupOf, { it in collapsed }, current)
        fun index(tab: Int) = entries.indexOfFirst { (it is Entry.Tab && it.tabId == tab) || (it is Entry.Pinned && it.tabId == tab) }
        fun header(group: Int) = entries.indexOfFirst { it is Entry.Group && it.groupId == group }
        fun drop(drag: Int, over: Int, after: Boolean) = TabReorder.drop(entries, ids, pinned, groupOf, drag, over, after)
        fun onTab(drag: Int, target: Int, after: Boolean) = drop(drag, index(target), after)
        fun onHeader(drag: Int, group: Int, after: Boolean) = drop(drag, header(group), after)
        fun below(drag: Int) = drop(drag, entries.size, true)
        /** The world after [plan], to check that a second look agrees with the first. */
        fun after(drag: Int, plan: TabReorder.Plan) = World(plan.ids, pinned, if (plan.groupId == null) groups - drag else groups + (drag to plan.groupId!!), collapsed, current, hidden)
    }

    // ---- plain tabs ----
    @Test fun aTabDroppedOnTheUpperHalfOfAnotherGoesBeforeIt() = assertEquals(listOf(1, 4, 2, 3), World(listOf(1, 2, 3, 4)).onTab(4, 2, false)!!.ids)
    @Test fun aTabDroppedOnTheLowerHalfOfAnotherGoesAfterIt() = assertEquals(listOf(2, 3, 1, 4), World(listOf(1, 2, 3, 4)).onTab(1, 3, true)!!.ids)
    @Test fun aTabDroppedBelowEverythingGoesLast() = assertEquals(listOf(2, 3, 4, 1), World(listOf(1, 2, 3, 4)).below(1)!!.ids)
    @Test fun aTabDroppedOnItselfDoesNothing() { val w = World(listOf(1, 2, 3)); assertNull(w.onTab(2, 2, false)); assertNull(w.onTab(2, 2, true)) }
    @Test fun aDropThatLeavesTheOrderAsItWasDoesNothing() {
        val w = World(listOf(1, 2, 3))
        assertNull("after its upper neighbour", w.onTab(2, 1, true)); assertNull("before its lower neighbour", w.onTab(2, 3, false)); assertNull("the last tab, below everything", w.below(3))
    }
    @Test fun everyTabIsStillThereExactlyOnceAfterAnyDrop() {
        val w = World(listOf(1, 2, 3, 4, 5, 6, 7), pinned = setOf(1, 2), groups = mapOf(4 to 1, 6 to 1, 7 to 2), collapsed = setOf(2), current = 3)
        for (drag in w.ids) for (over in 0..w.entries.size) for (after in listOf(false, true)) {
            val p = w.drop(drag, over, after) ?: continue
            assertEquals("drag $drag over $over after $after", w.ids.sorted(), p.ids.sorted())
            assertEquals("pinned tabs stay first", listOf(1, 2), p.ids.take(2).sorted())
        }
    }
    @Test fun aTabThatIsNoLongerShownCannotBeDropped() { val w = World(listOf(1, 2, 3)); assertNull(TabReorder.drop(w.entries, w.ids, emptySet(), w.groupOf, 9, 0, false)) }
    @Test fun aTabClosedBetweenPlaceAndPlanIsNotBroughtBack() {
        val w = World(listOf(1, 2, 3)); val p = TabReorder.place(w.entries, 3, 0, false, w.groupOf)!!
        assertNull("the anchor closed", TabReorder.plan(listOf(2, 3), emptySet(), w.groupOf, 3, p)); assertNull("the dragged tab closed", TabReorder.plan(listOf(1, 2), emptySet(), w.groupOf, 3, p))
    }

    // ---- pinned tabs ----
    @Test fun pinnedTabsReorderAmongThemselves() {
        val w = World(listOf(1, 2, 3, 4, 5), pinned = setOf(1, 2, 3))
        assertEquals(listOf(3, 1, 2, 4, 5), w.onTab(3, 1, false)!!.ids); assertEquals(listOf(2, 1, 3, 4, 5), w.onTab(1, 2, true)!!.ids)
    }
    @Test fun aPinnedTabDraggedOutOfThePinnedTabsStaysPinnedAtTheirEnd() {
        val w = World(listOf(1, 2, 3, 4, 5), pinned = setOf(1, 2, 3))
        assertEquals(listOf(2, 3, 1, 4, 5), w.onTab(1, 5, true)!!.ids); assertEquals(listOf(2, 3, 1, 4, 5), w.below(1)!!.ids)
        assertNull("already the last pinned tab", w.onTab(3, 4, false))
    }
    @Test fun anUnpinnedTabCannotBeDroppedAmongThePinnedTabs() {
        val w = World(listOf(1, 2, 3, 4, 5), pinned = setOf(1, 2))
        assertEquals("it lands right after them", listOf(1, 2, 5, 3, 4), w.onTab(5, 1, false)!!.ids)
        assertEquals(listOf(1, 2, 5, 3, 4), w.onTab(5, 2, true)!!.ids)
        assertNull("already the first unpinned tab", w.onTab(3, 1, false))
    }
    @Test fun thePlacementOverThePinnedTabsPointsAtTheFirstUnpinnedOne() {
        val w = World(listOf(1, 2, 3, 4), pinned = setOf(1)); val p = TabReorder.place(w.entries, 4, 0, true, w.groupOf)!!
        assertEquals(Kind.BEFORE_TAB, p.kind); assertEquals(2, p.tabId); assertEquals(1, p.markerIndex); assertFalse(p.markerAfter)
    }
    @Test fun aPinnedTabKeepsItsGroupWhateverItIsDroppedOn() {
        val w = World(listOf(1, 2, 3, 4), pinned = setOf(1, 2), groups = mapOf(1 to 7, 3 to 7))
        assertEquals(7, w.onTab(1, 2, true)!!.groupId)
    }
    @Test fun onlyPinnedTabsAreTargetsForAPinnedTab() {
        val w = World(listOf(1, 2, 3, 4), pinned = setOf(1, 2), groups = mapOf(3 to 1))
        assertEquals(listOf(0, 1), TabReorder.eligible(w.entries, 1)); assertEquals(listOf(2, 3, 4), TabReorder.eligible(w.entries, 4))
    }

    // ---- groups ----
    @Test fun droppingOnATabOfAGroupJoinsThatGroup() {
        val w = World(listOf(1, 2, 3, 4), groups = mapOf(2 to 1, 3 to 1))
        val p = w.onTab(4, 2, true)!!; assertEquals(listOf(1, 2, 4, 3), p.ids); assertEquals(1, p.groupId)
        val q = w.onTab(1, 3, true)!!; assertEquals(listOf(2, 3, 1, 4), q.ids); assertEquals(1, q.groupId)
    }
    @Test fun droppingOnATabOutsideEveryGroupLeavesTheGroup() {
        val w = World(listOf(1, 2, 3, 4), groups = mapOf(2 to 1, 3 to 1))
        val p = w.onTab(2, 4, true)!!; assertEquals(listOf(1, 3, 4, 2), p.ids); assertNull(p.groupId)
        val q = w.onTab(3, 1, false)!!; assertEquals(listOf(3, 1, 2, 4), q.ids); assertNull(q.groupId)
    }
    @Test fun aTabMovesInsideItsOwnGroupAndStaysInIt() {
        val w = World(listOf(1, 2, 3, 4), groups = mapOf(1 to 1, 2 to 1, 3 to 1))
        val p = w.onTab(3, 1, false)!!; assertEquals(listOf(3, 1, 2, 4), p.ids); assertEquals(1, p.groupId)
    }
    @Test fun theLowerHalfOfAnOpenGroupsHeaderJoinsAtItsStart() {
        val w = World(listOf(1, 2, 3, 4), groups = mapOf(2 to 1, 3 to 1))
        val p = w.onHeader(4, 1, true)!!; assertEquals(listOf(1, 4, 2, 3), p.ids); assertEquals(1, p.groupId)
    }
    @Test fun theUpperHalfOfAHeaderPutsTheTabJustBeforeThatGroupAndOutsideIt() {
        val w = World(listOf(1, 2, 3, 4), groups = mapOf(2 to 1, 3 to 1))
        val p = w.onHeader(4, 1, false)!!; assertEquals(listOf(1, 4, 2, 3), p.ids); assertNull(p.groupId)
        val q = w.onHeader(3, 1, false)!!; assertEquals("a member leaves through the top", listOf(1, 3, 2, 4), q.ids); assertNull(q.groupId)
    }
    @Test fun aCollapsedGroupTakesTheTabAtItsEnd() {
        val w = World(listOf(1, 2, 3, 4), groups = mapOf(2 to 1, 3 to 1), collapsed = setOf(1))
        assertEquals("only the header is shown", 3, w.entries.size)
        val p = w.onHeader(4, 1, true)!!; assertEquals(listOf(1, 2, 3, 4), p.ids); assertEquals(1, p.groupId)
        val q = w.onHeader(1, 1, true)!!; assertEquals(listOf(2, 3, 1, 4), q.ids); assertEquals(1, q.groupId)
        assertEquals(Kind.GROUP_END, TabReorder.place(w.entries, 1, w.header(1), true, w.groupOf)!!.kind)
    }
    @Test fun aCollapsedGroupStillShowsTheTabInUseAndItCanBeDraggedOut() {
        val w = World(listOf(1, 2, 3, 4), groups = mapOf(2 to 1, 3 to 1), collapsed = setOf(1), current = 3)
        val p = w.onTab(3, 4, true)!!; assertEquals(listOf(1, 2, 4, 3), p.ids); assertNull(p.groupId)
    }
    @Test fun belowEverythingLeavesTheLastGroup() {
        val w = World(listOf(1, 2, 3), groups = mapOf(2 to 1, 3 to 1))
        val p = w.below(3)!!; assertEquals("same place, no longer in the group", listOf(1, 2, 3), p.ids); assertNull(p.groupId)
        val q = w.below(1)!!; assertEquals(listOf(2, 3, 1), q.ids); assertNull(q.groupId)
        val c = World(listOf(1, 2, 3), groups = mapOf(2 to 1, 3 to 1), collapsed = setOf(1))
        assertEquals("after a collapsed last group", listOf(2, 3, 1), c.below(1)!!.ids)
    }
    @Test fun theOnlyTabOfAGroupLeavesItWhereItStands() {
        val w = World(listOf(1, 2, 3), groups = mapOf(2 to 1))
        val up = w.onHeader(2, 1, false)!!; assertEquals(listOf(1, 2, 3), up.ids); assertNull(up.groupId)
        assertNull("dropped back into the group it alone makes up", w.onHeader(2, 1, true))
        val last = World(listOf(1, 2), groups = mapOf(2 to 1)).below(2)!!; assertEquals(listOf(1, 2), last.ids); assertNull(last.groupId)
    }
    @Test fun movingBetweenTwoGroups() {
        val w = World(listOf(1, 2, 3, 4, 5), groups = mapOf(1 to 1, 2 to 1, 4 to 2, 5 to 2))
        val p = w.onTab(1, 5, false)!!; assertEquals(listOf(2, 3, 4, 1, 5), p.ids); assertEquals(2, p.groupId)
    }
    @Test fun scatteredGroupMembersAreSavedTogetherAsTheyAreDrawn() {
        // 2 and 5 are one group but not neighbours in the saved list; the strip draws 5 right after 2.
        val w = World(listOf(1, 2, 3, 4, 5), groups = mapOf(2 to 1, 5 to 1))
        val p = w.onTab(4, 1, false)!!
        assertEquals(listOf(4, 1, 2, 5, 3), p.ids)
        assertEquals("what is saved is what is drawn", p.ids, TabGroupLogic.order(p.ids) { w.after(4, p).groups[it] })
    }
    @Test fun theOrderDrawnAfterADropIsTheOrderSaved() {
        val w = World(listOf(1, 2, 3, 4, 5, 6), pinned = setOf(1), groups = mapOf(3 to 1, 5 to 1, 6 to 2), current = 2)
        for (drag in w.ids) for (over in 0..w.entries.size) for (after in listOf(false, true)) {
            val p = w.drop(drag, over, after) ?: continue
            val then = w.after(drag, p)
            assertEquals("drag $drag over $over after $after", p.ids, TabPanelList.tabIds(then.entries))
        }
    }
    @Test fun theSameDropTwiceChangesNothingTheSecondTime() {
        val w = World(listOf(1, 2, 3, 4), groups = mapOf(2 to 1, 3 to 1)); val p = w.onTab(4, 2, true)!!
        assertNull(w.after(4, p).onTab(4, 2, true))
    }

    // ---- workspaces, private tabs, the tab in use, split view ----
    @Test fun tabsHiddenByAWorkspaceKeepTheirPlaces() {
        val w = World(listOf(1, 2, 3, 4, 5), hidden = setOf(2, 4))
        assertEquals("1, 3 and 5 are shown; 5 goes before 3", listOf(1, 2, 5, 3, 4), w.onTab(5, 3, false)!!.ids)
        assertEquals("below everything shown is right after the last shown tab", listOf(2, 3, 4, 5, 1), w.below(1)!!.ids)
    }
    @Test fun privateTabsMoveLikeAnyOtherAndTheSavedListSkipsThemInOrder() {
        val private = setOf(2, 4)
        val p = World(listOf(1, 2, 3, 4, 5)).onTab(4, 1, false)!!
        assertEquals(listOf(4, 1, 2, 3, 5), p.ids)
        assertEquals("the session keeps the others in their new order", listOf(1, 3, 5), p.ids.filter { it !in private })
        val q = World(listOf(1, 2, 3, 4, 5)).onTab(5, 2, false)!!
        assertEquals(listOf(1, 5, 3), q.ids.filter { it !in private })
    }
    @Test fun aPlanNamesOnlyTheOrderAndTheGroupSoTheTabInUseAndTheSplitPairAreUntouched() {
        // The model keeps `current` and `split` by tab, not by index: a plan has nothing that could change them.
        val p = World(listOf(1, 2, 3), current = 2).onTab(2, 3, true)!!
        assertEquals(listOf(1, 3, 2), p.ids); assertNull(p.groupId)
    }

    // ---- the pointer ----
    private fun rows(vararg tops: Int, height: Int = 40) = tops.mapIndexed { i, t -> TabReorder.Box(i, 0, t, 200, t + height) }
    @Test fun aRowsUpperHalfIsBeforeItAndItsLowerHalfAfter() {
        val b = rows(0, 42, 84)
        assertEquals(TabReorder.Hit(1, false), TabReorder.hitLinear(b, 50, true, 3)); assertEquals(TabReorder.Hit(1, true), TabReorder.hitLinear(b, 70, true, 3))
        assertEquals("exactly the middle counts as the lower half", TabReorder.Hit(0, true), TabReorder.hitLinear(b, 20, true, 3))
    }
    @Test fun aboveTheFirstRowIsBeforeItAndBelowTheLastIsPastTheEnd() {
        val b = rows(10, 52)
        assertEquals(TabReorder.Hit(0, false), TabReorder.hitLinear(b, -30, true, 2)); assertEquals(TabReorder.Hit(2, true), TabReorder.hitLinear(b, 500, true, 2))
    }
    @Test fun theGapBetweenTwoRowsIsBeforeTheNextOne() = assertEquals(TabReorder.Hit(1, false), TabReorder.hitLinear(rows(0, 42), 41, true, 2))
    @Test fun chipsInARowUseTheOtherAxis() {
        val b = listOf(TabReorder.Box(3, 0, 0, 100, 30), TabReorder.Box(4, 100, 0, 200, 30))
        assertEquals(TabReorder.Hit(4, false), TabReorder.hitLinear(b, 120, false, 9)); assertEquals(TabReorder.Hit(3, true), TabReorder.hitLinear(b, 60, false, 9))
        assertEquals(TabReorder.Hit(9, true), TabReorder.hitLinear(b, 260, false, 9))
    }
    @Test fun noRowsNoHit() { assertNull(TabReorder.hitLinear(emptyList(), 5, true, 0)); assertNull(TabReorder.hitGrid(emptyList(), 5, 5, false)) }
    @Test fun aTileIsHitByItsNearestCentreAndMirrorsRightToLeft() {
        val b = listOf(TabReorder.Box(0, 0, 0, 44, 44), TabReorder.Box(1, 50, 0, 94, 44), TabReorder.Box(2, 0, 50, 44, 94))
        assertEquals(TabReorder.Hit(1, false), TabReorder.hitGrid(b, 55, 10, false)); assertEquals(TabReorder.Hit(1, true), TabReorder.hitGrid(b, 90, 10, false))
        assertEquals(TabReorder.Hit(2, true), TabReorder.hitGrid(b, 30, 80, false)); assertEquals(TabReorder.Hit(1, true), TabReorder.hitGrid(b, 55, 10, true))
    }

    @Test fun tilesInOneColumnSplitTopAndBottom() {
        val b = listOf(TabReorder.Box(0, 4, 0, 52, 48), TabReorder.Box(1, 4, 54, 52, 102))
        assertTrue(TabReorder.oneColumn(b)); assertFalse(TabReorder.oneColumn(b.take(1)))
        assertEquals(TabReorder.Hit(1, false), TabReorder.hitGrid(b, 50, 60, false)); assertEquals(TabReorder.Hit(1, true), TabReorder.hitGrid(b, 6, 95, true))
    }

    // ---- scrolling while holding a tab ----
    @Test fun theListDoesNotScrollWhileThePointerIsInTheMiddle() = assertEquals(0, TabReorder.edgeScroll(300, 0, 600, 48, 24))
    @Test fun itScrollsFasterTheCloserThePointerIsToAnEdge() {
        val slow = TabReorder.edgeScroll(560, 0, 600, 48, 24); val fast = TabReorder.edgeScroll(598, 0, 600, 48, 24)
        assertTrue(slow in 1 until fast); assertEquals("never past the top speed, even beyond the edge", 24, TabReorder.edgeScroll(900, 0, 600, 48, 24))
        assertTrue(TabReorder.edgeScroll(10, 0, 600, 48, 24) < 0); assertEquals(-24, TabReorder.edgeScroll(-50, 0, 600, 48, 24))
    }
    @Test fun aListTooShortForTwoEdgeZonesNeverScrolls() = assertEquals(0, TabReorder.edgeScroll(5, 0, 80, 48, 24))

    // ---- the phone's switcher ----
    @Test fun thePhoneShowsCardsUntilTheUserPicksTheList() {
        assertEquals(PhoneTabView.CARDS, PhoneTabView.parse(null)); assertEquals(PhoneTabView.CARDS, PhoneTabView.parse("nonsense")); assertEquals(PhoneTabView.LIST, PhoneTabView.parse("LIST"))
    }
}
