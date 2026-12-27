package io.github.mackweb.browser.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source-level checks: who may raise the site sign-in question, and that nothing keeps what is typed. */
class HttpAuthWiringTest {
    private fun src(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private val tab = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt").readText()
    private val listener = src("BrowserTabListener.kt").substringAfter("override fun onHttpAuthRequest").substringBefore("override fun onPageMessage")
    private val prompt = src("HttpAuthPrompt.kt")

    @Test fun onlyTheFrontTabMayAskAndNeverALockedPrivateOne() {
        assertTrue(listener.contains("tab === current") && listener.contains("!heldByLock(tab)") && listener.contains("privateLock?.hides(tab)"))
        assertTrue("checked again when the answer is given", prompt.contains("if (mayStillAsk())"))
    }

    @Test fun lockingTakesTheQuestionAway() {
        val lock = src("BrowserView.kt").substringAfter("c.privateLock.closeOverlays = {").substringBefore("\n        }")
        assertTrue(lock.contains("overlays.httpAuth.dismissPrivate()"))
    }

    @Test fun theEngineAsksThePolicyFirstAndCountsFromEachMainFrameRequest() {
        val handler = tab.substringAfter("override fun onReceivedHttpAuthRequest").substringBefore("override fun onReceivedSslError")
        assertTrue(handler.indexOf("auth.challenge(") in 0 until handler.indexOf("listener.onHttpAuthRequest"))
        assertTrue(tab.substringAfter("override fun shouldInterceptRequest").substringBefore("filter.shouldBlock").contains("auth.started()"))
    }

    @Test fun nothingIsSaved() {
        assertFalse(prompt.contains("Preferences") || prompt.contains("PrefKeys") || prompt.contains("File("))
        assertFalse(tab.contains("setHttpAuthUsernamePassword"))
    }
}
