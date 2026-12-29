package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Test

/** The phone grid is first built before it has a width, so its bottom bar must not decide its rows from `view.width`. */
class GridBarWiringTest {
    @Test fun theBottomBarUsesAWidthThatExistsOnTheFirstBuild() {
        val s = File("src/main/java/io/github/mackweb/browser/ui/MobileTabGrid.kt").readText()
        assertFalse(s.contains("view.width in 1 until"))
        assertFalse(s.contains("view.width >= dp(480)"))
    }
}
