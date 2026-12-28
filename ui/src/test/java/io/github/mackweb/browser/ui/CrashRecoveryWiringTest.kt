package io.github.mackweb.browser.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source-level checks (the same style as PrivacyTodayStripTest): the renderer-gone path must never reopen a crashing URL by itself. */
class CrashRecoveryWiringTest {
    private val listener = File("src/main/java/io/github/mackweb/browser/ui/BrowserTabListener.kt").readText()
    private val tab = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt").readText()
    private val crashBranch = listener.substringAfter("error == LoadError.CRASHED").substringBefore("override fun onCreateTab")

    @Test fun aCrashedTabIsReplacedByTheRecoveryPageNotReopenedInALoop() {
        assertTrue(crashBranch.contains("showCrashed(url)"))
        assertFalse("no automatic reopen of the failing URL", crashBranch.contains("tabs.openTab(url") || crashBranch.contains("loadUrl(") || crashBranch.contains("reload"))
        assertTrue("the replacement tab is inserted where the crashed one was", crashBranch.contains("insertAt"))
    }

    @Test fun theRendererGonePathStillKeepsTheAppAlive() {
        val gone = tab.substringAfter("override fun onRenderProcessGone").substringBefore("private fun updateUrl")
        assertTrue(gone.contains("LoadError.CRASHED") && gone.contains("return true"))
        val engine = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewEngine.kt").readText()
        assertTrue(engine.substringAfter("WarmSlot<android.webkit.WebView>(").substringBefore("destroy =").contains("onRenderProcessGone"))
    }

    @Test fun memoryTakenBackByAndroidIsNotShownAsACrashAndTheSpareViewGoes() {
        val gone = tab.substringAfter("override fun onRenderProcessGone").substringBefore("private fun updateUrl")
        assertTrue("the spare goes before anything can open a tab", gone.indexOf("onRendererGone()") in 0 until gone.indexOf("LoadError.CRASHED"))
        assertTrue(gone.contains("!detail.didCrash() && !crashPage && listener.onRendererReclaimed("))
    }

    @Test fun aReclaimedTabKeepsBackAndLosesItsPlaybackNotification() {
        val view = File("src/main/java/io/github/mackweb/browser/ui/BrowserView.kt").readText()
        val stop = view.substringAfter("fun onStop()").substringBefore("fun onOwnScreenResult")
        assertTrue(stop.contains("model.current?.keepStateForReclaim()") && stop.contains("model.split?.keepStateForReclaim()"))
        val release = tab.substringAfter("private fun releaseDeadView").substringBefore("override fun restoreAsleep")
        assertTrue(release.contains("keptState?.takeIf { it.first == currentUrl }"))
        assertTrue(listener.substringAfter("override fun onRendererReclaimed").substringBefore("fun wakeReclaimed").contains("playback?.drop(tab)"))
    }

    @Test fun theMeetShimIsRegisteredForTheMeetOriginUnderTheSameFeatureGuardAsTheOtherScripts() {
        val line = tab.lines().first { it.contains("MeetSpeechShim.JS") }
        assertTrue(line.contains("MeetSpeechShim.ORIGIN_RULES") && !line.contains("setOf(\"*\")"))
        val at = tab.indexOf(line)
        assertTrue(tab.substring(maxOf(0, at - 220), at).contains("WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)"))
    }

    @Test fun theExternalOpenIsLimitedToTheCrashedUrlAndLeavesThisBrowserOutOfTheChooser() {
        val ext = tab.substringAfter("private fun openExternal").substringBefore("override fun goBack")
        assertTrue(ext.contains("wanted != crashedUrl") && ext.contains("offersExternal(wanted)") && ext.contains("EXTRA_EXCLUDE_COMPONENTS"))
    }
}
