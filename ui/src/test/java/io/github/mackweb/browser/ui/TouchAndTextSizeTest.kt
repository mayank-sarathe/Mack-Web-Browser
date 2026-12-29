package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.Contrast
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Touch targets on the phone, labels at large sizes, initials that can be read, and dragging a group's chip. */
class TouchAndTextSizeTest {
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    @Test fun aWhiteInitialReachesTextContrastOnEveryProfileColour() {
        for (c in ProfileRepository.COLORS) {
            val fill = monogramFill(c)
            assertTrue("${Integer.toHexString(c)}: ${Contrast.ratio(-1, fill)}", Contrast.ratio(-1, fill) >= Contrast.TEXT)
        }
        for (name in listOf("Kit.kt", "Toolbar.kt")) assertTrue(name, read(name).contains("monogramFill(color)"))
    }

    @Test fun theLogoAndTheLockAreFullTargetsInThePhonesPill() {
        val o = read("Omnibox.kt")
        assertTrue(o.contains("addView(engineLead, LayoutParams(dp(48), dp(48)))"))
        val phone = o.substringAfter("private fun applyPhoneLeading(").substringBefore("\n    }")
        assertEquals("both are 48 dp wide", 1, Regex("width = dp\\(48\\); marginEnd").findAll(phone).count())
        assertTrue("the lock takes the touch where it lies over the address", phone.contains("security.translationZ = if (compact) 1f else 0f"))
        assertTrue(read("Toolbar.kt").contains("it.marginStart = dp(if (on) 0 else 6)"))
    }

    /** 1080 px at about 500 dpi is a 345 dp window, where the pill had too little room for "localhost" (61.3 dp at 15 sp). */
    @Test fun theMicStaysAndTheAddressIsNeverCutThroughALetter() {
        val o = read("Omnibox.kt")
        assertTrue("nothing but the setting, the text and a private tab hides the mic", Regex("micButton\\.isVisible = [^\n]*isPrivate != false\\)\n").containsMatchIn(o))
        val overlap = Regex("LOCK_OVERLAP_DP = (\\d+)").find(o)!!.groupValues[1].toInt()
        assertTrue("the lock leaves the first letters to the address", overlap <= 8)
        val room = 345 - 96 /*profile, mode switch*/ - 48 /*logo*/ - (48 - overlap) /*lock*/ - 48 /*mic*/ - 48 /*Shields*/
        assertTrue("$room", room >= 62)
        assertTrue("the field's own padding is given up", o.contains("omnibox.setPadding(pad, omnibox.paddingTop, pad, omnibox.paddingBottom)"))
        assertTrue("a site loses its middle, not its end", o.contains("if (typed) TextUtils.TruncateAt.MIDDLE else TextUtils.TruncateAt.END"))
    }

    @Test fun aWhiteLetterReachesTextContrastOnEverySiteColour() {
        val fills = (0..99).map { siteColor("site$it.example") }.toSet()
        assertEquals(6, fills.size)
        for (fill in fills) assertTrue("${Integer.toHexString(fill)}: ${Contrast.ratio(-1, fill)}", Contrast.ratio(-1, fill) >= Contrast.TEXT)
        assertTrue(read("TabChips.kt").contains("fun iconColor(host: String): Int = siteColor(host)"))
    }

    @Test fun theMenuSheetsLabelsAreNotCut() {
        val sheet = read("MobileMenuSheet.kt")
        assertTrue(sheet.contains("columns(MobileUtility.entries.map { it.words(context) }"))
        assertTrue(sheet.contains("columns(MobileTile.entries.map { it.words(context) }"))
        assertTrue(sheet.contains("lines = 2"))
        assertTrue("the theme's words may wrap", sheet.contains("themeRow.minimumHeight = dp(48)"))
    }

    @Test fun theDeveloperPanelsFiltersAndRowsAreFullTargets() {
        val chips = read("DevCore.kt").substringAfter("fun chips(").substringBefore("return hscroll(row)")
        assertTrue(chips.contains("minHeight = kit.dp(48)") && chips.contains("minWidth = kit.dp(48)"))
        for (name in listOf("DevPanelsB.kt", "DevPanelsC.kt")) assertFalse(name, read(name).contains("minimumHeight = kit.dp(44)"))
    }

    @Test fun aGroupsChipInTheStripDragsTheGroupAndStillOpensItsMenu() {
        val strip = read("TabStripView.kt")
        assertTrue(strip.contains("drag.attachGroup(h, gid)"))
        assertTrue(strip.contains("chips.groupMenu(it, anchor)"))
        val drag = read("TabDragController.kt")
        assertTrue(drag.contains("actions.dropGroup(group, target.first, target.second)"))
        assertEquals(4, TabDragController.groupOfKey(TabDragController.groupKey(4)))
        for (tab in listOf(-1, 0, 1, Int.MAX_VALUE)) assertEquals(null, TabDragController.groupOfKey(tab))
    }
}
