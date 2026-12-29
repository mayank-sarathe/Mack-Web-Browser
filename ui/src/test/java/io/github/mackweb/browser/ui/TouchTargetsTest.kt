package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The controls that are drawn smaller than 48 dp: what a finger can reach of them, and what it must not take from their neighbours. */
class TouchTargetsTest {
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    // ---- a tab's close and sound buttons; sizes in dp, as the chip lays them out ----
    private val close = 40
    private val audio = 32
    private val dot = 13

    /** What is left to each part of a tab after the reach is applied. */
    private class Laid(val tab: Int, val sound: Int, val close: Int, val closeRight: Int)

    private fun lay(width: Int, endPad: Int, gap: Int, sound: Boolean, withDot: Boolean): Laid {
        val dotW = if (withDot) dot else 0
        val r = TabChipTargets.of(width, width + minOf(0, gap), endPad, close, if (sound) audio else 0, dotW, 48)
        val closeLeft = width - endPad - close - r.closeStart
        val closeRight = width - endPad + r.closeEnd
        val soundLeft = width - endPad - close - dotW - audio - r.audioStart
        val soundRight = minOf(width - endPad - close - dotW + r.audioEnd, closeLeft) // the close button lies on top
        return Laid(if (sound) soundLeft else closeLeft, if (sound) soundRight - soundLeft else 0, closeRight - closeLeft, closeRight)
    }

    /** end padding and gap: macOS, Windows 11, Windows 10, ChromeOS (whose tabs overlap). */
    private val looks = listOf(2 to 6, 2 to 2, 2 to 0, 10 to -10)

    @Test fun aSilentTabsCloseButtonIsFullWidthAtTheNarrowestTab() {
        val laid = lay(96, 2, 6, sound = false, withDot = false)
        assertEquals(48, laid.close)
        assertEquals("the tab keeps 48 dp to be selected by", 48, laid.tab)
    }

    @Test fun aWideTabGivesBothButtonsTheirFullWidth() {
        for ((endPad, gap) in looks) for (withDot in listOf(false, true)) {
            val laid = lay(154, endPad, gap, sound = true, withDot = withDot)
            assertEquals("close $endPad $withDot", 48, laid.close)
            assertEquals("sound $endPad $withDot", 48, laid.sound)
            assertTrue(laid.tab >= 48)
        }
        assertEquals(48, lay(144, 2, 6, sound = true, withDot = false).sound)
    }

    @Test fun theTabAndItsNeighboursLoseNothingTheyNeedAtAnyWidth() {
        for ((endPad, gap) in looks) for (sound in listOf(false, true)) for (withDot in listOf(false, true)) for (width in 96..220) {
            val laid = lay(width, endPad, gap, sound, withDot)
            val at = "$width $endPad $gap $sound $withDot"
            val before = width - endPad - close - (if (sound) audio + (if (withDot) dot else 0) else 0)
            assertTrue("$at: ${laid.tab} left to select the tab", laid.tab >= minOf(48, before))
            assertTrue("$at: close ${laid.close}", laid.close in close..48)
            if (sound) assertTrue("$at: sound ${laid.sound}", laid.sound >= audio)
            assertTrue("$at: under the next tab", laid.closeRight <= maxOf(width + minOf(0, gap), width - endPad))
        }
    }

    @Test fun theButtonsAreLaidOutOverTheWholeTabWithoutMovingWhatTheyDraw() {
        val chips = read("TabChips.kt")
        assertTrue(chips.contains("TabChipTargets.of("))
        assertTrue("height: the margins undo the tab's padding", chips.contains("topMargin = -above; bottomMargin = -gap"))
        assertTrue("width: every added dp is padded back", chips.contains("width + start + end") && chips.contains("v.setPaddingRelative(pad + start, above, pad + end, gap)"))
        assertTrue("the close button is added after the sound button, so it is on top", chips.indexOf("addButton(close,") > chips.indexOf("addButton(it,"))
        assertTrue(chips.contains("R.string.close_tab_named") && chips.contains("R.string.tab_muted"))
    }

    @Test fun theCloseButtonIsWhollyOnTheTabAtEveryWidth() {
        for ((endPad, gap) in looks) for (sound in listOf(false, true)) for (withDot in listOf(false, true)) for (width in 96..220) {
            val startPad = if (endPad == 10) 20 else 12 // ChromeOS insets both ends
            val shows = TabChipTargets.shows(width - startPad - 26 - close - endPad, if (sound) audio else 0, if (withDot) dot else 0)
            val used = startPad + 26 + (if (shows.sound) audio else 0) + (if (shows.dot) dot else 0) + close + endPad
            assertTrue("$width $endPad $gap $sound $withDot needs $used", used <= width)
        }
    }

    @Test fun theSoundButtonGivesWayBeforeTheWorkspaceDot() {
        assertEquals(ChipShows(sound = true, dot = true), TabChipTargets.shows(45, audio, dot))
        assertEquals(ChipShows(sound = false, dot = true), TabChipTargets.shows(44, audio, dot))
        assertEquals(ChipShows(sound = true, dot = false), TabChipTargets.shows(32, audio, 0))
        assertEquals(ChipShows(sound = false, dot = false), TabChipTargets.shows(12, audio, dot))
        val chips = read("TabChips.kt")
        assertTrue(chips.contains("val sound = audio?.takeIf { shows.sound }") && chips.contains("dot.isVisible = shows.dot"))
        assertTrue("a screen reader can still mute", chips.contains("R.string.mute_or_unmute"))
        assertTrue("and so can the tab's menu", chips.contains("m.itemId == 12 -> actions.toggleMute(tab)"))
    }

    // ---- the thin resize handles ----
    private fun drag(inReach: Boolean = true) = HandleDrag(slop = 8, longPressMs = 500).apply { down(100f, 100f, 0, inReach) }

    @Test fun aDragAlongTheHandleIsTakenAndStaysTaken() {
        val d = drag()
        assertFalse("within the slop it is still a tap", d.move(105f, 101f, 10, horizontal = true))
        assertTrue(d.move(120f, 102f, 20, horizontal = true))
        assertTrue(d.move(120f, 300f, 2000, horizontal = true))
        assertTrue(drag().move(101f, 80f, 10, horizontal = false))
    }

    @Test fun aScrollALongPressAndAPressOutOfReachStayWithThePage() {
        val scroll = drag()
        assertFalse(scroll.move(103f, 130f, 10, horizontal = true))
        assertFalse("a scroll that turns is still a scroll", scroll.move(200f, 135f, 20, horizontal = true))
        assertFalse(scroll.watching)
        assertFalse(drag().move(140f, 100f, 600, horizontal = true))
        assertFalse(drag(inReach = false).move(140f, 100f, 10, horizontal = true))
        assertFalse(drag().apply { cancel() }.move(140f, 100f, 10, horizontal = true))
    }

    @Test fun theSplitDividerAndTheDeveloperToolsAreTakenHoldOfFromBesideThem() {
        val split = read("SplitPanes.kt")
        assertTrue(split.contains("pages.nearGrip = ") && split.contains("pages.onGripDrag = "))
        assertEquals("24 dp each way from the grip", 2, Regex("<= dp\\(24\\)").findAll(split).count())
        val tools = read("DevTools.kt")
        assertTrue(tools.contains("Dock.BOTTOM -> y >= kit.dp(14) && y <= kit.dp(48)"))
        assertTrue(tools.contains("Dock.MAX -> false"))
        assertTrue(tools.contains("\"Drag to resize developer tools\""))
        assertTrue("a mouse points at the handle itself", read("TouchTargets.kt").contains("TOOL_TYPE_MOUSE && inReach()"))
    }

    @Test fun theElementTreesArrowTakesTheIndentAndTheRowsHeight() {
        val tree = read("DevPanelsA.kt").substringAfter("fun draw(n: N, depth: Int)").substringBefore("draw(r, 0)")
        assertTrue(tree.contains("topMargin = -c.rowPad; bottomMargin = -c.rowPad"))
        assertTrue("a node without children has no arrow to press", tree.substringAfter("if (has) {").substringBefore("} else line.addView(caret)").contains("caret.setOnClickListener"))
    }
}
