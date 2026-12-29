package io.github.mackweb.browser.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The Classic Start Page ("Open Sky"): the logo, the search box, the meetings row and the Mack today panel (Shields, Turbo, GPC and MackDex). GPC is only shown because it is really sent. */
class PrivacyTodayStripTest {
    private val home = File("src/main/res/raw/home.html").readText()
    private val tab = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt").readText()

    @Test fun theLogoIsTheRealOneInjectedAsADataUrlNeverDrawnOrLettered() {
        // "Open Sky" brings the logo back at the top of the page: the real brand_logo_clear.webp, put in by HomePage.kt like the developer photo
        assertTrue(home.contains("var LOGO='{{logo}}'") && home.contains("<img class=\"mlogo\""))
        val hp = File("src/main/java/io/github/mackweb/browser/ui/HomePage.kt").readText()
        assertTrue(hp.contains("withPhoto.replace(\"{{logo}}\"") && hp.contains("R.drawable.brand_logo_clear") && hp.contains("data:image/webp;base64,"))
        assertTrue(File("src/main/res/drawable-nodpi/brand_logo_clear.webp").length() in 1..60_000)
        val head = home.substringAfter("<div id=\"head\">").substringBefore("<form class=\"search")
        assertFalse("no drawn M: the head holds no SVG", head.contains("<svg")); assertFalse(home.contains("class=\"brand\""))
        assertFalse("no lettered tile stands in for a project, a favorite or a search engine", home.contains("art letter") || home.contains("[0]||'?').toUpperCase()") || home.contains("name.charAt(0)"))
    }
    @Test fun mackTodayHasTheCountsTheBarsTheTurboSelectorAndTheTwoStatusRows() {
        for (id in listOf("today", "n-today", "hl", "n-all", "n-data", "n-time", "days", "eye", "sh-hist", "tseg", "tsub", "t-sh", "t-tu", "t-sc", "sc-meet", "gpc", "helper", "go", "line", "shelf", "logo")) assertTrue(id, home.contains("id=\"$id\""))
        assertTrue(home.contains("blocked today") && home.contains(" all-time") && home.contains("Shields history"))
        assertFalse("the wordy helper sentence is gone", home.contains("Private by default"))
        assertTrue(home.contains("Turbo downloads") && home.contains("page:downloads") && home.contains("dl:threads:"))
        assertTrue(home.contains("chipsDraw(n.chips)") && home.contains("turbo(n.turbo,n.hero)"))
        assertTrue("the logo opens it", home.contains("${'$'}('logo').onclick=function(){ openPanel('today') }"))
        assertFalse("count must come from the payload, not be typed in", Regex("id=\"(hn|n-today|n-all|n-data|n-time)\">[0-9]").containsMatchIn(home))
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
    @Test fun meetingsAreSevenRealTilesInOneCentredRowThatScrollsSidewaysWhenItIsTooLong() {
        // one line on every size, centred; all seven fit on a tablet, and on a phone the row scrolls sideways (see ClassicScrollTest)
        assertTrue(home.contains(".tiles{display:flex;flex-wrap:nowrap;gap:12px;width:100%;") && home.contains(":root[data-form=phone] .tile{flex:0 0 calc((100% - 32px)/4.4)"))
        assertEquals("only the shortcut row scrolls sideways", 1, Regex("overflow-x:auto").findAll(home).count())
        assertEquals(7, Regex("""class="tile plate mt" href""").findAll(home).count())
        assertEquals("each meeting tile shows its real brand icon", 7, Regex("""<span class="bi br">\{\{mark:[a-z]+\}\}</span>""").findAll(home).count())
        assertFalse(home.contains("<div class=\"grid\">\n    <a class=\"tile\" href=\"https://meet"))
    }
    @Test fun cameraAndMicrophoneChipsAreGone() {
        for (id in listOf("cam", "mic")) assertFalse(id, home.contains("id=\"$id\""))
        assertFalse(home.contains("chip:camera") || home.contains("chip:mic") || home.contains("Camera asks first") || home.contains("Microphone"))
    }
    @Test fun thePageUsesNoRemoteAssets() {
        // wallpapers, icons and art are all in the file; the only http(s) addresses are the seven meeting links the user taps
        assertFalse(Regex("src=\"https?://|url\\(\\s*[\"']?https?:|@import").containsMatchIn(home))
        // the one font is the bundled Poppins, written into the page by the app
        assertEquals(1, Regex("@font-face").findAll(home).count()); assertTrue(home.contains("src:url(\"{{clockfont}}\")"))
        assertEquals(7, Regex("href=\"https?://").findAll(home).count())
        assertTrue(home.contains("prefers-reduced-motion"))
    }
    @Test fun gpcBadgeIsBackedByTheHeaderAndTheScriptProperty() {
        assertTrue(tab.contains("\"Sec-GPC\" to \"1\""))
        assertTrue(tab.contains("globalPrivacyControl"))
    }
    @Test fun smallControlsCarryA48DpTouchArea() {
        // a 30 dp tab, a 40 dp line segment or pill and a 42 dp selector segment each get the rest of their 48 dp from an ::before pad
        assertTrue(home.contains("#tabs button::before{content:\"\";position:absolute;left:0;right:0;top:-9px;bottom:-9px}"))
        assertTrue(home.contains("#line button::before{content:\"\";position:absolute;left:0;right:0;top:-4px;bottom:-4px}"))
        assertTrue(home.contains(".corner::before{content:\"\";position:absolute;left:0;right:0;top:-4px;bottom:-4px}"))
        assertTrue(home.contains(".seg button::before{content:\"\";position:absolute;left:0;right:0;top:-3px;bottom:-3px}") && home.contains(".seg{display:grid;grid-auto-flow:column;grid-auto-columns:1fr;height:48px"))
        assertTrue(home.contains(".sw{width:56px;height:48px") && home.contains(".mv{width:48px;height:48px") && home.contains("form.search button.eng{width:48px;height:48px") && home.contains(".panel header .x{width:48px;height:48px"))
    }
    @Test fun classicHasPhoneTabletPortraitLandscapeAndShortWindowLayers() {
        assertTrue(home.contains("var f=w<600?'phone':(h>480?(w>h?'land':'tabp'):(w<1000?'tabp':'land'))"))                                   // by the size the page really has
        assertTrue(home.contains(":root[data-form=tabp] #shelf{max-width:660px;grid-template-columns:repeat(2,minmax(0,1fr))}"))         // tablet portrait: cards two by two
        assertTrue(home.contains(":root[data-form=phone] #stage{") && home.contains("justify-content:flex-end;align-items:stretch}"))   // phone: anchored to the bottom, under the thumb
        assertTrue(home.contains("@media (max-height:700px){") && home.contains("@media (max-height:480px)"))                            // small phone; phone on its side
        assertTrue(home.contains("#rowwrap{width:100%;max-width:928px;min-width:0;"))                                                    // rows can never widen the page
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
        assertTrue(st.contains("R.string.start_page_note"))
        val words = StringResources.of("values").values.joinToString("\n") { it.values.joinToString("\n") }
        assertTrue(StringResources.en("start_page_note").startsWith("Classic: the Mack start page with Privacy stats, Turbo and meetings."))
        assertTrue(!words.contains("with shortcuts and meetings") && !words.contains("Bookmarks and shortcuts load icons"))
    }
    @Test fun theIdleWarmWebViewHandlesRendererLoss() {
        val src = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewEngine.kt").readText()
        val warm = src.substringAfter("WarmSlot<android.webkit.WebView>(").substringBefore("destroy =")
        assertTrue(warm.contains("webViewClient") && warm.contains("onRenderProcessGone") && warm.contains("return true"))
    }
}
