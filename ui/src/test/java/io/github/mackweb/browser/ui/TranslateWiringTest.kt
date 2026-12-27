package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Translate pages: not in private tabs, ML Kit only after consent, and its bar follows the page. */
class TranslateWiringTest {
    private val dir = File("src/main/java/io/github/mackweb/browser/ui")
    private fun src(name: String) = File(dir, name).readText()

    @Test fun neverInAPrivateTab() {
        val bar = src("TranslateBar.kt")
        assertTrue(bar.contains("private fun usable(tab: EngineTab) = !tab.isPrivate"))
        assertTrue(bar.contains("jobs[job.tab.id] === job && !job.tab.isPrivate"))
        assertTrue(bar.substringAfter("fun rows()").take(120).contains("usable(it)"))
    }

    @Test fun mlKitIsOnlyStartedByItsOwnFileAfterConsent() {
        val users = dir.listFiles()!!.filter { it.readText().contains("com.google.mlkit") }.map { it.name }
        assertEquals(listOf("MlKitTranslator.kt"), users)
        assertTrue(src("TranslateBar.kt").contains("private val translator by lazy { MlKitTranslator(context) }"))
        assertTrue(src("TranslateBar.kt").contains("!consented -> ask(\"Translate with Google\""))
        assertTrue(src("TranslateBar.kt").contains("if (!consented) models.addView"))
        val manifest = File("../app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.substringAfter("com.google.mlkit.common.internal.MlKitInitProvider").substringBefore("/>").contains("tools:node=\"remove\""))
    }

    @Test fun modelsWaitForWifiUnlessAllowed() {
        assertTrue(src("TranslateBar.kt").contains("getBoolean(PrefKeys.TRANSLATE_WIFI_ONLY, true)"))
        assertTrue(src("MlKitTranslator.kt").contains("if (wifiOnly) requireWifi()"))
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
