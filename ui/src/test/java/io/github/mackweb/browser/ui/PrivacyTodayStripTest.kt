package io.github.mackweb.browser.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The Classic Start Page hero: Tier 1 (privacy + GPC and MackDex tiles) and Tier 2 (Turbo Downloads). GPC is only shown because it is really sent. */
class PrivacyTodayStripTest {
    private val home = File("src/main/res/raw/home.html").readText()
    private val tab = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt").readText()

    @Test fun heroLogoAndWordmarkAreGoneFromTheStartPage() {
        assertFalse(home.contains("class=\"brand\""))
        assertTrue(home.contains("id=\"hero\""))
    }
    @Test fun heroHasTheCountTheTwoStatusTilesAndTheTurboCard() {
        for (id in listOf("hp", "hn", "hl", "hs", "gpc", "helper", "turbo", "conn", "cpop", "lanes")) assertTrue(id, home.contains("id=\"$id\""))
        assertTrue(home.contains("tracker or ad blocked today") && home.contains("trackers & ads blocked today"))
        assertTrue(home.contains("All-time: ")) // the desktop layout shows All-time too
        assertTrue(home.contains("Turbo Downloads") && home.contains("page:downloads") && home.contains("dl:threads:"))
        assertTrue(home.contains("chipsDraw(n.chips)") && home.contains("turbo(n.turbo,n.hero)"))
        assertFalse("count must come from the payload, not be typed in", Regex("id=\"hn\">[1-9]").containsMatchIn(home))
    }
    @Test fun cameraAndMicrophoneChipsAreGone() {
        for (id in listOf("cam", "mic")) assertFalse(id, home.contains("id=\"$id\""))
        assertFalse(home.contains("chip:camera") || home.contains("chip:mic") || home.contains("Camera asks first") || home.contains("Microphone"))
    }
    @Test fun heroUsesNoRemoteAssets() {
        val hero = home.substringAfter("<section class=\"hero\"").substringBefore("</section>")
        assertFalse(Regex("(src|href)=\"https?://|url\\(https?:|@import|@font-face").containsMatchIn(hero))
        assertTrue(home.contains("prefers-reduced-motion"))
    }
    @Test fun gpcBadgeIsBackedByTheHeaderAndTheScriptProperty() {
        assertTrue(tab.contains("\"Sec-GPC\" to \"1\""))
        assertTrue(tab.contains("globalPrivacyControl"))
    }
}
