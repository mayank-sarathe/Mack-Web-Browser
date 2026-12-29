package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** [SplitPanes.layout] runs after every layout pass, so anything it writes unchanged would ask for the next pass for ever. */
class SplitPanesWiringTest {
    private val source = File("src/main/java/io/github/mackweb/browser/ui/SplitPanes.kt").readText()

    @Test fun layoutParamsAreWrittenOnlyThroughTheCheckedPlace() {
        assertEquals("one write, inside place()", 1, Regex("\\.layoutParams = ").findAll(source).count())
        assertTrue(source.contains("old.topMargin == top && old.gravity == gravity) return"))
    }

    /** Both are added to the page area after the pages, so they are above them already, and under the panels opened over the page. */
    @Test fun theDividerIsNeverRaisedOverThePanels() {
        assertTrue(!source.contains("bringToFront("))
        val view = File("src/main/java/io/github/mackweb/browser/ui/BrowserView.kt").readText()
        assertTrue(view.indexOf("body.addView(c.pages") < view.indexOf("body.addView(c.split.divider"))
        assertTrue(view.indexOf("body.addView(c.split.marker") < view.indexOf("body.addView(c.sidebar.root"))
    }

    /** A timer that redrew the toolbar every tick restarted a button's ripple each time: a dozen frames a second, for nothing. */
    @Test fun theIdleTickerLeavesTheToolbarAlone() {
        val dir = "src/main/java/io/github/mackweb/browser/ui/"
        assertTrue(File(dir + "BrowserView.kt").readText().contains("if (seen != lastBlocked) { lastBlocked = seen; refreshToolbar(false) }"))
        val refresh = File(dir + "Toolbar.kt").readText().substringAfter("fun refresh(tab: EngineTab").substringBefore("fun setDownloads")
        assertTrue(!refresh.contains("pressFeedback("))
    }
}
