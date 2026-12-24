package io.github.mackweb.browser.ui

import io.github.mackweb.browser.ui.TabDividers.Kind.*
import io.github.mackweb.browser.ui.TabDividers.shouldShowDividerAfter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabDividersTest {
    private fun tabs(n: Int) = List(n) { TAB } + OTHER // the strip ends with the new-tab button
    private fun gaps(kinds: List<TabDividers.Kind>, active: Int, hot: Int = -1) = kinds.indices.filter { shouldShowDividerAfter(it, kinds, active, hot) }

    @Test fun oneOrTwoTabsNeverShowADivider() {
        assertEquals(emptyList<Int>(), gaps(tabs(1), 0))
        assertEquals(emptyList<Int>(), gaps(tabs(2), 0))
        assertEquals(emptyList<Int>(), gaps(tabs(2), 1))
    }
    @Test fun threeTabsShowOneDividerAwayFromActive() {
        assertEquals(listOf(1), gaps(tabs(3), 0))
        assertEquals(emptyList<Int>(), gaps(tabs(3), 1))
        assertEquals(listOf(0), gaps(tabs(3), 2))
    }
    @Test fun activeTabIsNeverTouchedOnEitherSide() {
        for (n in intArrayOf(6, 12)) for (a in 0 until n) {
            val g = gaps(tabs(n), a)
            assertFalse("before active $a of $n", (a - 1) in g); assertFalse("after active $a of $n", a in g)
            assertEquals(n - 1 - (if (a == 0 || a == n - 1) 1 else 2), g.size)
        }
    }
    @Test fun hoveredOrPressedTabHidesBothNeighbours() {
        val g = gaps(tabs(6), active = 0, hot = 3)
        assertFalse(2 in g); assertFalse(3 in g); assertTrue(1 in g); assertTrue(4 in g)
    }
    @Test fun neverAtTheNewTabButtonOrAGroupPill() {
        val k = listOf(TAB, TAB, GROUP_HEADER, TAB, TAB, OTHER)
        assertEquals(listOf(0, 3), gaps(k, active = -1))
        assertFalse(shouldShowDividerAfter(4, k, -1)) // last tab, then the + button
        assertFalse(shouldShowDividerAfter(1, k, -1)) // tab then group pill
    }
    @Test fun outOfRangeIsFalse() {
        assertFalse(shouldShowDividerAfter(-1, tabs(4), 0)); assertFalse(shouldShowDividerAfter(10, tabs(4), 0))
    }
}
