package io.github.mackdex.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolbarBudgetTest {
    // 9 buttons of 40 dp at 2x density = 80 px; omnibox minimum and menu already taken off by the caller.
    private val widths = List(9) { 80 }

    private fun visibleAt(widthDp: Int): Int {
        val px = widthDp * 2
        val reserved = 16 + 80 /*menu*/ + 2 * 330 /*omnibox minimum, measured text*/ 
        return ToolbarBudget.fit(px - reserved, widths).count { it }
    }

    @Test fun nothingIsLostBetweenSizes() {
        val counts = listOf(370, 450, 550, 700, 900, 1280).map { visibleAt(it) }
        assertEquals(counts.sorted(), counts)           // wider never shows fewer buttons
        assertTrue(counts.first() < 9)                  // phone width collapses some into the overflow
        assertEquals(9, counts.last())                  // tablet width shows all
    }

    @Test fun mostImportantStayFirst() {
        val fit = ToolbarBudget.fit(200, List(5) { 80 })
        assertEquals(listOf(true, true, false, false, false), fit)
    }

    @Test fun zeroSpaceHidesEverything() {
        assertTrue(ToolbarBudget.fit(0, widths).none { it })
    }
}
