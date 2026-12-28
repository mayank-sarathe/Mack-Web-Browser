package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TabGroupScopeTest {
    private val groups = mapOf(2 to 10, 4 to 10, 5 to 11)
    private val ids = listOf(1, 2, 3, 4, 5)

    @Test fun aChosenGroupShowsOnlyItsTabs() {
        assertEquals(ids, TabGroupScope.visible(ids, { groups[it] }, null))
        assertEquals(listOf(2, 4), TabGroupScope.visible(ids, { groups[it] }, 10))
        assertEquals(emptyList<Int>(), TabGroupScope.visible(ids, { groups[it] }, 12))
    }

    @Test fun theChoiceFollowsTheTabInFront() {
        assertNull("All tabs stays", TabGroupScope.follow(null, 10))
        assertEquals(10, TabGroupScope.follow(10, 10))
        assertEquals("a tab of another group takes the choice with it", 11, TabGroupScope.follow(10, 11))
        assertNull("a tab of no group: All tabs", TabGroupScope.follow(10, null))
    }

    @Test fun choosingAGroupKeepsTheFrontTabElseTheOneUsedLast() {
        assertEquals(4, TabGroupScope.pick(listOf(2, 4), 4, listOf(2)))
        assertEquals(4, TabGroupScope.pick(listOf(2, 4), 1, listOf(1, 4, 2)))
        assertEquals("never used: the first", 2, TabGroupScope.pick(listOf(2, 4), 1, emptyList()))
        assertNull("an empty group gets a new tab", TabGroupScope.pick(emptyList(), 1, listOf(1)))
        assertEquals("a private tab only when nothing else is there", 2, TabGroupScope.pick(listOf(2, 4), null, listOf(4, 2)) { it == 4 })
        assertEquals(4, TabGroupScope.pick(listOf(4), null, listOf(4)) { it == 4 })
    }

    @Test fun nextAndPreviousStayInsideTheShownTabs() {
        assertEquals(4, TabGroupScope.neighbour(listOf(2, 4), 2, 1))
        assertEquals(2, TabGroupScope.neighbour(listOf(2, 4), 4, 1))
        assertEquals(4, TabGroupScope.neighbour(listOf(2, 4), 2, -1))
        assertNull("one tab: nowhere to go", TabGroupScope.neighbour(listOf(2), 2, 1))
        assertNull(TabGroupScope.neighbour(emptyList(), 2, 1))
        assertEquals(2, TabGroupScope.neighbour(listOf(2, 4), 9, 1))
        assertEquals(4, TabGroupScope.neighbour(listOf(2, 4), 9, -1))
    }

    @Test fun closingTheFrontTabStaysInTheGroup() {
        assertEquals(4, TabGroupScope.afterClose(listOf(2, 4), 2))
        assertEquals(2, TabGroupScope.afterClose(listOf(2, 4), 4))
        assertEquals(3, TabGroupScope.afterClose(listOf(1, 2, 3), 2))
        assertNull("the group's last tab", TabGroupScope.afterClose(listOf(2), 2))
    }

    @Test fun defaultNamesDoNotRepeat() {
        assertEquals("Group 1", TabGroupScope.defaultName(emptyList()))
        assertEquals("Group 2", TabGroupScope.defaultName(listOf("Group 1", "Work", "Group 3")))
    }
}
