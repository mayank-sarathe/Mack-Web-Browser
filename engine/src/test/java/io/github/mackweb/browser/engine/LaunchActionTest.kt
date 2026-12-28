package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LaunchActionTest {
    @Test fun eachActionReadsBack() {
        assertEquals(listOf("NEW_TAB", "NEW_PRIVATE", "SEARCH", "VOICE", "SCAN"), LaunchAction.entries.map { it.name })
        for (a in LaunchAction.entries) assertEquals(a, LaunchAction.parse(a.action))
    }

    @Test fun anythingElseMeansNothing() {
        for (a in listOf(null, "", "NEW_TAB", "search", "android.intent.action.VIEW", "android.intent.action.MAIN", IncomingIntent.ACTION_OPEN_TEXT,
            "io.github.mackweb.browser.action.new_tab", "io.github.mackweb.browser.action.NEW_TAB ", "io.github.mackweb.browser.action.SCAN?url=file:///x", "javascript:alert(1)"))
            assertNull(a.toString(), LaunchAction.parse(a))
    }
}

class SearchWidgetShapeTest {
    @Test fun theMicStaysAndTheQrButtonAndHintJoinAsItGetsWider() {
        assertEquals(SearchWidgetShape(showScan = false, showHint = false), SearchWidgetShape.forWidth(110))
        assertEquals(SearchWidgetShape(showScan = true, showHint = false), SearchWidgetShape.forWidth(160))
        assertEquals(SearchWidgetShape(showScan = true, showHint = true), SearchWidgetShape.forWidth(250))
    }

    @Test fun anUnknownWidthIsTheFullBar() = assertEquals(SearchWidgetShape(showScan = true, showHint = true), SearchWidgetShape.forWidth(0))

    @Test fun noCameraNoQrButton() {
        for (w in listOf(0) + SearchWidgetShape.WIDTHS_DP + 500) assertEquals(false, SearchWidgetShape.forWidth(w, camera = false).showScan)
    }

    /** Each width given to Android draws a different bar, smallest first. */
    @Test fun oneWidthForEachShape() {
        assertEquals(SearchWidgetShape.WIDTHS_DP.sorted(), SearchWidgetShape.WIDTHS_DP)
        assertEquals(SearchWidgetShape.WIDTHS_DP.size, SearchWidgetShape.WIDTHS_DP.map { SearchWidgetShape.forWidth(it) }.toSet().size)
    }
}
