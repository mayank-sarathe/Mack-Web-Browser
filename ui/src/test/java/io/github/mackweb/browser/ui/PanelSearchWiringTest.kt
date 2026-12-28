package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Typing in a panel's search: a long redraw makes the keyboard drop letters, so redraws stay rare and small. */
class PanelSearchWiringTest {
    private fun read(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    @Test fun theListIsRedrawnWhenTypingPausesNotForEveryLetter() {
        val sidebar = read("Sidebar.kt")
        assertFalse(sidebar.contains("query = q.trim(); renderBody()"))
        assertTrue(sidebar.substringAfter("private fun search(typed: String)").substringBefore("\n    }").contains("body.postDelayed(redraw, TYPING_PAUSE_MS)"))
    }

    @Test fun historyDrawsAShortListWhileSearching() {
        assertTrue(read("SidebarPanels.kt").contains("limit = if (query.isEmpty()) PAGE else MATCHES"))
    }

    @Test fun anArrivingSiteIconDoesNotRedrawThePanel() {
        assertFalse(read("BrowserComponent.kt").substringAfter("favicons.onIcon = {").substringBefore("\n").contains("renderPanel"))
    }
}
