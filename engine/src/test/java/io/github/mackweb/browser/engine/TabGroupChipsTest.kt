package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabGroupChipsTest {
    private fun page(n: Int) = GroupPage("https://example.com/$n", "Page $n")

    @Test fun aPrivateOrBlankTabIsNeverKept() {
        assertTrue(SavedGroups.keeps("https://example.com/", private = false))
        assertTrue(SavedGroups.keeps("mack://settings", private = false))
        assertFalse(SavedGroups.keeps("https://example.com/", private = true))
        assertFalse(SavedGroups.keeps("mack://settings", private = true))
        assertFalse(SavedGroups.keeps(UrlPolicy.BLANK, private = false))
        assertFalse(SavedGroups.keeps("", private = false))
    }

    @Test fun closingAGroupKeepsItsPagesInOrderWithoutLosingOlderOnes() {
        assertEquals(listOf(page(1), page(2)), SavedGroups.remember(emptyList(), listOf(page(1), page(2))))
        assertEquals("an older page stays, one that was open again is not doubled", listOf(page(3), page(1), page(2)),
            SavedGroups.remember(listOf(page(1), page(2)), listOf(page(3), page(1))))
        assertEquals("two tabs on one address stay two", listOf(page(1), page(1)), SavedGroups.remember(emptyList(), listOf(page(1), page(1))))
        assertEquals(listOf(page(1)), SavedGroups.remember(listOf(page(1)), emptyList()))
        assertEquals(SavedGroups.LIMIT, SavedGroups.remember(emptyList(), (1..SavedGroups.LIMIT + 5).map { page(it) }).size)
    }

    @Test fun theLastTabClosedByHandLeavesAPageBehindOnlyWhenNothingElseIsKept() {
        assertEquals(listOf(page(1)), SavedGroups.closedOne(emptyList(), page(1), openAfter = 0))
        assertEquals(emptyList<GroupPage>(), SavedGroups.closedOne(emptyList(), page(1), openAfter = 2))
        assertEquals(listOf(page(2)), SavedGroups.closedOne(listOf(page(2)), page(1), openAfter = 0))
    }

    @Test fun aReopenedPageIsTakenOutOnce() {
        assertEquals(listOf(page(2), page(1)), SavedGroups.reopened(listOf(page(1), page(2), page(1)), page(1).url))
        assertEquals(listOf(page(1)), SavedGroups.reopened(listOf(page(1)), page(9).url))
    }

    @Test fun theDescriptionSaysWhatIsOpenAndWhatIsKept() {
        assertEquals("Tab group Work, 2 tabs open", SavedGroups.describe("Work", 2, 0))
        assertEquals("Tab group Work, 1 tab open, 2 saved pages", SavedGroups.describe("Work", 1, 2))
        assertEquals("Saved tab group Work, closed, 1 page", SavedGroups.describe("Work", 0, 1))
        assertEquals("Saved tab group Work, empty", SavedGroups.describe("Work", 0, 0))
    }

    // Tabs 2 and 3 are group 7, tab 5 is group 8.
    private val groups = mapOf(2 to 7, 3 to 7, 5 to 8)
    private val groupOf: (Int) -> Int? = { groups[it] }

    @Test fun collapsingTheGroupInUseGoesToTheNextTabNotHidden() {
        val ids = listOf(1, 2, 3, 4, 5)
        assertEquals(4, TabGroupMoves.leaveFor(ids, groupOf, { it == 7 }, 2))
        assertEquals("a collapsed group is passed over", 1, TabGroupMoves.leaveFor(ids.take(3) + 5, groupOf, { it == 7 || it == 8 }, 3))
        assertEquals("an expanded group is a fine place", 5, TabGroupMoves.leaveFor(listOf(2, 3, 5), groupOf, { it == 7 }, 3))
        assertNull("nothing else: a new tab", TabGroupMoves.leaveFor(listOf(2, 3), groupOf, { it == 7 }, 2))
    }

    @Test fun collapsingPrefersATabOfTheSameKind() {
        assertEquals(1, TabGroupMoves.leaveFor(listOf(1, 2, 3, 4), groupOf, { it == 7 }, 2, isPrivate = { it == 4 }))
        assertEquals(4, TabGroupMoves.leaveFor(listOf(2, 3, 4), groupOf, { it == 7 }, 2, isPrivate = { it == 4 }))
    }

    @Test fun aWholeGroupMovesPastOneTabOrOneGroup() {
        val ids = listOf(1, 2, 3, 4, 5)
        assertEquals(listOf(2, 3, 1, 4, 5), TabGroupMoves.move(ids, emptySet(), groupOf, 7, -1))
        assertEquals(listOf(1, 4, 2, 3, 5), TabGroupMoves.move(ids, emptySet(), groupOf, 7, 1))
        assertEquals(listOf(1, 2, 3, 5, 4), TabGroupMoves.move(ids, emptySet(), groupOf, 8, -1))
        assertEquals("past the group before it as one block", listOf(5, 2, 3), TabGroupMoves.move(listOf(2, 3, 5), emptySet(), groupOf, 8, -1))
        assertNull(TabGroupMoves.move(ids, emptySet(), groupOf, 8, 1))
        assertNull("nothing goes before the pinned tabs", TabGroupMoves.move(ids, setOf(1), groupOf, 7, -1))
        assertNull(TabGroupMoves.move(ids, emptySet(), groupOf, 99, 1))
    }

    @Test fun aDraggedGroupLandsBesideATabOrAWholeGroup() {
        val ids = listOf(1, 2, 3, 4, 5) // 1 alone, 2 and 3 in group 7, 4 and 5 as groupOf says
        assertEquals(listOf(2, 3, 1, 4, 5), TabGroupMoves.moveNextTo(ids, emptySet(), groupOf, 7, 1, false))
        assertEquals(listOf(1, 4, 2, 3, 5), TabGroupMoves.moveNextTo(ids, emptySet(), groupOf, 7, 4, true))
        assertNull("where it already is", TabGroupMoves.moveNextTo(ids, emptySet(), groupOf, 7, 1, true))
        assertNull("where it already is", TabGroupMoves.moveNextTo(ids, emptySet(), groupOf, 7, 4, false))
        assertNull("beside itself", TabGroupMoves.moveNextTo(ids, emptySet(), groupOf, 7, 2, true))
        assertNull("no such group", TabGroupMoves.moveNextTo(ids, emptySet(), groupOf, 99, 1, false))
    }

    @Test fun aDraggedGroupNeverSplitsAnotherOrPassesThePinnedTabs() {
        val two: (Int) -> Int? = { mapOf(1 to 1, 2 to 1, 3 to 2, 4 to 2)[it] }
        val ids = listOf(1, 2, 3, 4, 5)
        assertEquals("beside the second tab of a group is beside the group", listOf(3, 4, 1, 2, 5), TabGroupMoves.moveNextTo(ids, emptySet(), two, 2, 2, false))
        assertEquals(listOf(3, 4, 1, 2, 5), TabGroupMoves.moveNextTo(ids, emptySet(), two, 1, 3, true))
        assertNull(TabGroupMoves.moveNextTo(listOf(9, 1, 2), setOf(9), two, 1, 9, false))
        assertEquals(listOf(9, 3, 1, 2), TabGroupMoves.moveNextTo(listOf(9, 1, 2, 3), setOf(9), two, 1, 3, true))
    }

    @Test fun membersScatteredInTheListMoveTogether() {
        assertEquals(listOf(4, 2, 3, 1), TabGroupMoves.move(listOf(2, 4, 3, 1), emptySet(), groupOf, 7, 1))
    }

    @Test fun aGroupWithAPinnedTabIsNotMoved() {
        val ids = listOf(1, 2, 3)
        val group: (Int) -> Int? = { if (it == 3) null else 7 }
        assertNull(TabGroupMoves.moveNextTo(ids, setOf(1), group, 7, 3, true))
    }
}
