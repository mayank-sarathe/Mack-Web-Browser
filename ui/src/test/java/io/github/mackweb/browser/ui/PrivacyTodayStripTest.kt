package io.github.mackweb.browser.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The Classic Start Page's "Privacy Today" strip replaces the hero logo + wordmark; GPC is only shown because it is really sent. */
class PrivacyTodayStripTest {
    private val home = File("src/main/res/raw/home.html").readText()
    private val tab = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt").readText()

    @Test fun heroLogoAndWordmarkAreGoneFromTheStartPage() {
        assertFalse(home.contains("class=\"brand\""))
        assertTrue(home.contains("id=\"ptoday\""))
    }
    @Test fun stripHasLiveCountGpcAndDeviceChips() {
        for (id in listOf("blocked-text", "blocked", "gpc", "cam", "mic", "helper")) assertTrue(id, home.contains("id=\"$id\""))
        assertTrue(home.contains("No trackers or ads blocked yet today"))
        assertTrue(home.contains("1</b> tracker or ad blocked today"))
        // the chip labels are no longer typed into the page: they come from the shared Kotlin state (ChipStates), the same payload the Material You chips draw
        assertTrue(home.contains("chipsDraw(n.chips)"))
        assertFalse(home.contains("'Camera asks first'"))
        assertFalse("count must come from the status message, not be typed in", Regex("<b id=\"blocked\">[1-9]").containsMatchIn(home))
    }
    @Test fun gpcBadgeIsBackedByTheHeaderAndTheScriptProperty() {
        assertTrue(tab.contains("\"Sec-GPC\" to \"1\""))
        assertTrue(tab.contains("globalPrivacyControl"))
    }
}
