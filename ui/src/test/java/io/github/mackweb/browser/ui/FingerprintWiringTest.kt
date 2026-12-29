package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source-level checks (the same style as CookieBannerWiringTest) that both switches and the script are connected. */
class FingerprintWiringTest {
    private fun src(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private fun other(path: String) = File("../$path").readText()

    @Test fun theShieldsCardAndSettingsHoldTheTwoSwitches() {
        assertTrue(src("Popovers.kt").contains("R.string.fingerprint_protection)"))
        assertEquals("Fingerprinting protection", StringResources.en("fingerprint_protection"))
        assertTrue(src("SitePanels.kt").contains("shields.sites.setFingerprint(h, v, priv)"))
        assertTrue(src("SitePanels.kt").contains("Fingerprint.exempt(h)"))
        assertTrue(src("SettingsPage.kt").contains("host.fingerprintProtection = it"))
        assertTrue(src("OverlayHost.kt").contains("shields.sites.fingerprint = v"))
    }

    @Test fun aPrivateTabsSwitchIsNeverWritten() {
        val sites = other("shields/src/main/java/io/github/mackweb/browser/shields/SiteShields.kt")
        assertTrue(sites.contains("if (isPrivate) fpPrivateSites[h] = on"))
        assertTrue(sites.contains("if (isPrivate) putAll(fpPrivateSites)")) // and never reaches a normal tab's script
        assertFalse(sites.lines().any { "putString" in it && "Private" in it })
        assertTrue(sites.contains("private fun saveFingerprintSites() {\n        val j = JSONObject(); fpSites.forEach"))
    }

    @Test fun tabsRunTheScriptAtDocumentStart() {
        val tab = other("engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt")
        assertTrue(tab.contains("filter.fingerprintScript(isPrivate)"))
        assertTrue(other("engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewEngine.kt").contains("filter.onPrivateSessionEnded()"))
    }
}
