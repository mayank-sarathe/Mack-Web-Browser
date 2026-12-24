package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun phoneBarKeepsHomeProfileAndModeSwitchAt360dp() {
        // 360 dp bar: 16 padding, 12 pill margins, the 40 dp menu reserve and a 130 dp pill minimum leave room for Home, profile and the mode switch.
        val avail = 360 - 16 - 12 - 40 - 130
        assertEquals(listOf(true, true, true), ToolbarBudget.fit(avail, listOf(40, 40, 40)))
    }

    @Test fun desktopPillHoldsShieldsInsideSoTheBarOnlyLosesPillWidth() {
        // Shields (40) now lives in the pill: the same budget that counted it on the bar still decides whether it shows.
        assertEquals(listOf(true, false), ToolbarBudget.fit(60, listOf(40, 40)))
    }

    @Test fun idleReloadYieldsOnNarrowPhoneBars() {
        assertTrue(ToolbarBudget.hideIdleReload(true, 337)); assertTrue(ToolbarBudget.hideIdleReload(true, 412)); assertTrue(ToolbarBudget.hideIdleReload(true, 439))
        assertFalse(ToolbarBudget.hideIdleReload(true, 440)); assertFalse(ToolbarBudget.hideIdleReload(true, 540))
        assertTrue(ToolbarBudget.hideIdleReload(true, 360))   // Top and Bottom phone bars too
        assertFalse(ToolbarBudget.hideIdleReload(false, 360)) // the desktop bar keeps Reload
    }

    @Test fun homeDomainShieldsAndModeToggleSurviveAtPhoneWidthsWhileAvatarYieldsFirst() {
        // 337 dp and 360 dp: bar padding 12, pill margins 8, pill minimum (domain ~85 + lock 34 + logo 29 + 12 + Shields 40) = 200. Left: Home 40, mode toggle 40, avatar 40.
        for (w in listOf(337, 360, 412)) {
            val avail = w - 12 - 8 - 200
            val fit = ToolbarBudget.fit(avail, listOf(40, 40, 40)) // priority: Home, mode toggle, avatar
            assertTrue("Home at $w", fit[0]); assertTrue("mode toggle at $w", fit[1])
            if (!fit[2]) assertTrue("avatar yields last-in-order only", fit[0] && fit[1])
        }
        assertEquals(listOf(true, true, false), ToolbarBudget.fit(337 - 12 - 8 - 200, listOf(40, 40, 40)))
    }

    // ---- Phone bar slot order at the three reference widths (usable dp: 360 and 412 minus the shell's 23 dp edge, and 540) ----
    private val phoneIds = listOf("home", "desktop", "tabs", "profile")   // bar order is irrelevant: priority decides
    private fun phoneVisible(widthDp: Int): List<String> {
        val ordered = phoneIds.sortedBy { ToolbarBudget.phonePriority(it) }
        val avail = widthDp - 16 /*bar padding*/ - 40 /*menu*/ - 150 /*pill minimum: logo, lock, short domain, Shields*/
        val fit = ToolbarBudget.fit(avail, ordered.map { 40 })
        return ordered.filterIndexed { i, _ -> fit[i] }
    }

    @Test fun phoneSwitchAndHomeNeverDrop() {
        for (w in listOf(337, 389, 540)) assertTrue("at $w", phoneVisible(w).containsAll(listOf("desktop", "home")))
        assertEquals(listOf("desktop", "home"), phoneVisible(337).take(2))
    }

    @Test fun phoneProfileDropsBeforeTheTabCount() {
        assertEquals(listOf("desktop", "home"), phoneVisible(300))                 // very narrow: only the two essentials
        assertEquals(listOf("desktop", "home", "tabs"), phoneVisible(350))         // profile goes first
        assertEquals(listOf("desktop", "home", "tabs", "profile"), phoneVisible(540))
        assertEquals(phoneVisible(337).size <= phoneVisible(389).size, true)       // wider never shows fewer
        assertEquals(phoneVisible(389).size <= phoneVisible(540).size, true)
    }

    @Test fun phoneIdleReloadGoesFirstBelow440() {
        assertTrue(ToolbarBudget.hideIdleReload(true, 337)); assertTrue(ToolbarBudget.hideIdleReload(true, 389))
        assertFalse(ToolbarBudget.hideIdleReload(true, 540)); assertFalse(ToolbarBudget.hideIdleReload(false, 337))
    }

    @Test fun phonePriorityIsSwitchHomeThenRest() {
        assertTrue(ToolbarBudget.phonePriority("desktop") < ToolbarBudget.phonePriority("home"))
        assertTrue(ToolbarBudget.phonePriority("home") < ToolbarBudget.phonePriority("tabs"))
        assertEquals(ToolbarBudget.phonePriority("tabs"), ToolbarBudget.phonePriority("profile"))
    }
}
