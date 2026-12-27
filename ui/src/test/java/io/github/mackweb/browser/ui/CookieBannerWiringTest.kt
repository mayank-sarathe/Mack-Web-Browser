package io.github.mackweb.browser.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source-level checks (the same style as PrivacyTodayStripTest) that both switches and the class/id lookup are connected. */
class CookieBannerWiringTest {
    private fun src(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    @Test fun theShieldsCardAndSettingsHoldTheTwoSwitches() {
        assertTrue(src("Popovers.kt").contains("\"Hide cookie banners\""))
        assertTrue(src("SitePanels.kt").contains("shields.sites.setCookieBanners(h, v)"))
        assertTrue(src("SettingsPage.kt").contains("host.cookieBanners = it"))
        assertTrue(src("OverlayHost.kt").contains("shields.sites.cookieBanners = v"))
    }

    @Test fun pagesAreAskedForClassesAndIdsWithoutAJavaScriptInterface() {
        assertTrue(src("BrowserTabListener.kt").contains("cookiePolls.onProgress(tab, progress)"))
        val polls = src("CookieBannerPolls.kt")
        assertTrue(polls.contains("tab.evaluate(CookieBanners.COLLECT_JS)") && polls.contains("cookieClassIdScript"))
        assertFalse(polls.contains("addJavascriptInterface"))
    }
}
