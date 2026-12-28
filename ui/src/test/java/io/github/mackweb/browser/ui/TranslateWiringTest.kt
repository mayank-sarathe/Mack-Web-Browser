package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Translate pages: not in private tabs, the engine page is locked down, and its bar follows the page. */
class TranslateWiringTest {
    private val dir = File("src/main/java/io/github/mackweb/browser/ui")
    private fun src(name: String) = File(dir, name).readText()

    @Test fun neverInAPrivateTab() {
        val bar = src("TranslateBar.kt")
        assertTrue(bar.contains("private fun usable(tab: EngineTab) = !tab.isPrivate"))
        assertTrue(bar.contains("jobs[job.tab.id] === job && !job.tab.isPrivate"))
        assertTrue(bar.substringAfter("fun rows()").take(120).contains("usable(it)"))
    }

    @Test fun theOfferReadsOnlyTheDeclaredLanguageAndDownloadsNothingByItself() {
        val bar = src("TranslateBar.kt")
        val loaded = bar.substringAfter("fun onPageLoaded(").substringBefore("private fun offerFor(")
        assertTrue(loaded.contains("if (!offering || !usable(tab)"))
        assertTrue(loaded.contains("tab.evaluate(PageTranslate.DECLARED)"))
        assertFalse(loaded.contains("collect("))
        assertFalse(loaded.contains("start("))
        assertFalse(loaded.contains("download"))
        // Accepting goes through the same question before any download as the menu does.
        assertTrue(bar.substringAfter("private fun acceptOffer()").substringBefore("private fun showNever()").contains("start(offer.tab, offer.source)"))
        assertTrue(bar.contains("neverOffer.isVisible = offer != null && !profiles.isGuest"))
        assertTrue(bar.contains("getBoolean(OFFER_KEY, true)"))
        assertTrue(src("BrowserTabListener.kt").contains("if (progress == 100) translate?.onPageLoaded(tab)"))
    }

    @Test fun theEnginePageHasNoNetworkAndNoBridge() {
        val host = src("BergamotTranslator.kt")
        assertFalse(host.contains("addJavascriptInterface"))
        assertTrue(host.contains("loader.shouldInterceptRequest(request.url) ?: refused()"))
        val page = File("src/main/assets/translate/translator.html").readText()
        assertTrue(page.contains("default-src 'none'"))
        assertTrue(page.contains("connect-src 'self'"))
    }

    @Test fun theEngineIsTheOneInNotice() {
        fun sha(name: String) = MessageDigest.getInstance("SHA-256").digest(File("src/main/assets/translate/$name").readBytes())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val notice = File("../NOTICE").readText()
        for (name in listOf("bergamot-translator.wasm", "bergamot-translator.js")) assertTrue(name, notice.contains(sha(name)))
        assertEquals("f38ef807636a7c994afedaab7ff8ffe0d590d21897f05139f747b80fd7bbe926", sha("bergamot-translator.wasm"))
    }

    @Test fun modelsAreAskedForAndWaitForWifiUnlessAllowed() {
        val bar = src("TranslateBar.kt")
        assertTrue(bar.contains("getBoolean(PrefKeys.TRANSLATE_WIFI_ONLY, true)"))
        assertTrue(bar.contains("if (missing.isEmpty()) translate(job, plan) else askDownload(job, plan, missing)"))
        assertTrue(src("TranslationModelStore.kt").contains("if (wifiOnly && !onWifi()) return Outcome.NOT_ON_WIFI"))
        assertTrue(src("TranslationModelStore.kt").contains("instanceFollowRedirects = false"))
    }

    @Test fun theBarFollowsThePageAndItsDialogsCloseWithTheLock() {
        val view = src("BrowserView.kt")
        assertTrue(view.substringAfter("fun onStop()").take(300).contains("c.translate.dismiss()"))
        assertTrue(view.substringAfter("c.privateLock.closeOverlays = {").substringBefore("c.orientation.start()").contains("c.translate.dismiss()"))
        assertTrue(view.substringAfter("override fun closing(tab: EngineTab)").take(300).contains("c.translate.forget(tab)"))
        val listener = src("BrowserTabListener.kt")
        assertTrue(listener.contains("translate?.onPageStarted(tab)"))
        assertTrue(listener.contains("translate?.onUrlChanged(tab, url)"))
    }
}
