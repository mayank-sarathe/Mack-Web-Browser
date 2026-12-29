package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source-level checks (the same style as PrivacyTodayStripTest) that both switches and the class/id lookup are connected. */
class CookieBannerWiringTest {
    private fun src(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    @Test fun theShieldsCardAndSettingsHoldTheTwoSwitches() {
        assertTrue(src("Popovers.kt").contains("R.string.hide_cookie_banners)"))
        assertEquals("Hide cookie banners", StringResources.en("hide_cookie_banners"))
        assertTrue(src("SitePanels.kt").contains("shields.sites.setCookieBanners(h, v, priv)"))
        assertTrue(src("SettingsPage.kt").contains("host.cookieBanners = it"))
        assertTrue(src("OverlayHost.kt").contains("shields.sites.cookieBanners = v"))
    }

    @Test fun switchesFlippedInAPrivateTabAreKeptApart() {
        val panels = src("SitePanels.kt")
        assertFalse("every per-site mode write says whether the tab is private", Regex("""setMode\(h, (m|ShieldsMode\.values\(\)\[it])\);""").containsMatchIn(panels))
        assertTrue(panels.contains("shields.sites.setMode(h, m, priv)") && panels.contains("shields.sites.setMode(h, ShieldsMode.values()[it], priv)"))
        val engine = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewEngine.kt").readText()
        assertTrue(engine.contains("if (request.isPrivate) filter.forPrivate() else filter"))
    }

    @Test fun pagesAreAskedForClassesAndIdsWithoutAJavaScriptInterface() {
        assertTrue(src("BrowserTabListener.kt").contains("cookiePolls.onProgress(tab, progress)"))
        val polls = src("CookieBannerPolls.kt")
        assertTrue(polls.contains("tab.evaluate(CookieBanners.COLLECT_JS)") && polls.contains("cookieClassIdScript"))
        assertTrue(polls.contains("shields.cookieClickScript(url, tab.isPrivate)"))
        assertFalse(polls.contains("addJavascriptInterface"))
    }
}
