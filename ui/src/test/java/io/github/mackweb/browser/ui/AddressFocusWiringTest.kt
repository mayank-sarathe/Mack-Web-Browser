package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressFocusWiringTest {
    /** Ctrl+L in a bar that already has the focus must select what is there, or the next words are added to the old ones. */
    @Test fun askingForTheFocusedBarAgainSelectsItsText() {
        val omnibox = File("src/main/java/io/github/mackweb/browser/ui/Omnibox.kt").readText()
        val focus = omnibox.substringAfter("    fun focus() {").substringBefore("\n    }")
        assertTrue(focus.contains("val had = omnibox.hasFocus()"))
        assertTrue(focus.indexOf("requestFocus()") < focus.indexOf("if (had) selectAddress()"))
    }

    /** The field's own text carries its watchers: cutting it for drawing would report typing on every draw. */
    @Test fun theDrawnEllipsisIsCutFromPlainText() {
        val omnibox = File("src/main/java/io/github/mackweb/browser/ui/Omnibox.kt").readText()
        val cuts = Regex("TextUtils\\.ellipsize\\(([^,]+),").findAll(omnibox).map { it.groupValues[1] }.toList()
        assertTrue(cuts.isNotEmpty())
        assertTrue(cuts.all { it.endsWith(".toString()") })
    }
}
