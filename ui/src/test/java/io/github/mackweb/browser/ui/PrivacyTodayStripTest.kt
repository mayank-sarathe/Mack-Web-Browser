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
        for (id in listOf("hp", "hn", "hl", "pa", "pm", "pt", "eye", "gpc", "helper", "turbo", "conn", "cpop", "lanes", "go")) assertTrue(id, home.contains("id=\"$id\""))
        assertTrue(home.contains("blocked today") && home.contains(" all-time") && home.contains("Shields history"))
        assertFalse("the wordy helper sentence is gone", home.contains("Private by default"))
        assertTrue(home.contains("Turbo Downloads") && home.contains("page:downloads") && home.contains("dl:threads:"))
        assertTrue(home.contains("chipsDraw(n.chips)") && home.contains("turbo(n.turbo,n.hero)"))
        assertFalse("count must come from the payload, not be typed in", Regex("id=\"hn\">[1-9]").containsMatchIn(home))
    }
    @Test fun theJoinWithALinkBarIsGoneAndTheSearchBoxDoesItsJob() {
        assertFalse(home.contains("id=\"join\"") || home.contains("id=\"paste\"") || home.contains("id=\"link\"") || home.contains("Join with a link") || home.contains("Paste a meeting link"))
        assertTrue(home.contains("function linkKind") && home.contains("meetHosts") && home.contains("'Join'"))
        // the host list in the page is exactly the Kotlin list
        val inPage = Regex("""var MH=\[([^\]]*)\]""").find(home)!!.groupValues[1].split(',').map { it.trim().trim('\'') }
        assertEquals(io.github.mackweb.browser.engine.MeetingServices.HOSTS, inPage)
        val inMy = Regex("""var MH = \[([^\]]*)\]""").find(File("src/main/assets/material-you/scripts/my-mackdex.js").readText())!!.groupValues[1].split(',').map { it.trim().trim('"') }
        assertEquals(io.github.mackweb.browser.engine.MeetingServices.HOSTS, inMy)
    }
    @Test fun meetingsAreOneRowThatScrollsNeverWrapping() {
        assertTrue(home.contains(".mrow{display:flex;flex-wrap:nowrap") && home.contains("overflow-x:auto") && home.contains("scroll-snap-type:x proximity"))
        assertEquals(7, Regex("""class="mt" href""").findAll(home).count())
        assertFalse(home.contains("<div class=\"grid\">\n    <a class=\"tile\" href=\"https://meet"))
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
    @Test fun turboPillSitsAboveTheChipsTouchArea() = assertTrue(home.contains(".uc .cpill{position:relative;z-index:1;"))   // the chip's 44 dp ::after must not swallow taps meant for the Connections pill
    @Test fun classicHasPhoneTabletAndShortLandscapeLayers() {
        assertTrue(home.contains("@media (min-width:600px){") && home.contains(":root.m .stats3{display:flex;justify-content:center"))   // tablet: roomier, one centred column
        assertTrue(home.contains("@media (max-height:480px)"))                                                                           // phone on its side
        assertTrue(home.contains(":root.m .stats3{display:grid;grid-template-columns:repeat(3,minmax(0,1fr))"))                           // phone: three equal columns, no overlap
        assertTrue(home.contains(".mwrap{width:100%;box-sizing:border-box"))                                                              // rows can never widen the page
    }
    @Test fun materialYouHasTabletAndShortLandscapeLayers() {
        val css = File("src/main/assets/material-you/my-mackdex.css").readText(); val js = File("src/main/assets/material-you/scripts/my-mackdex.js").readText()
        // a short landscape page (a phone on its side): no clock, the stack centred between the corner columns
        assertTrue(css.contains("html.mdx-wide.mdx-short #leftDiv { display: none !important; }") && js.contains("if (short) { rcw = Math.min(rcw, W - 340); rcr = Math.round((W - rcw) / 2); }"))
        assertTrue(js.contains("root.style.setProperty(\"--mdx-clock\", left < 400 || H < 470 ? \"196\" : \"240\");"))   // tablets: a smaller clock when its column is narrow
        assertTrue(css.contains("#mackdexStatsSlot { position: relative; z-index: 2; width: 100%; }"))                      // the trio, search and meetings share one width
    }
    @Test fun startPageSearchBoxesNeverCapitaliseOrAutocorrect() {
        val my = File("src/main/assets/material-you/index.html").readText()
        for (tag in listOf(Regex("""<input id="q"[^>]*>""").find(home)!!.value, Regex("""<input id="searchQ"[^>]*>""").find(my)!!.value))
            assertTrue(tag, tag.contains("autocapitalize=\"none\"") && tag.contains("autocorrect=\"off\"") && tag.contains("spellcheck=\"false\""))
    }
    @Test fun settingsCopyNoLongerPromisesShortcuts() {
        val st = File("src/main/java/io/github/mackweb/browser/ui/SettingsPage.kt").readText()
        assertTrue(st.contains("Classic: the Mack start page with Privacy stats, Turbo and meetings.") && !st.contains("with shortcuts and meetings") && !st.contains("Bookmarks and shortcuts load icons"))
    }
    @Test fun theIdleWarmWebViewHandlesRendererLoss() {
        val src = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewEngine.kt").readText()
        val warm = src.substringAfter("WarmSlot<android.webkit.WebView>(").substringBefore("destroy =")
        assertTrue(warm.contains("webViewClient") && warm.contains("onRenderProcessGone") && warm.contains("= true"))
    }
}
