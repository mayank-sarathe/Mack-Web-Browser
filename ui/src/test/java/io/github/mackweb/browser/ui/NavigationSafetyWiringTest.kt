package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A page's navigation that the browser loads again stays the page's, and a redirected form keeps its certificate warning. */
class NavigationSafetyWiringTest {
    private val tab = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt").readText()

    @Test fun aChangeOfUserAgentDoesNotMakeACrossOriginNavigationTheAppsOwnLoad() {
        val override = tab.substringAfter("override fun shouldOverrideUrlLoading").substringBefore("override fun shouldInterceptRequest")
        assertFalse("never straight to loadUrl after a change of identity", override.contains("view.post { load(target) }"))
        assertTrue(override.contains("if (applyUserAgentFor(target)) { view.post { reissue(target, fromPage) }; return true }"))
        assertTrue("read before stopLoading ends the chain", override.indexOf("val fromPage = pageChain // taken") < override.lastIndexOf("view.stopLoading()"))
        val reissue = tab.substringAfter("private fun reissue(target: String, fromPage: Boolean)").substringBefore("private fun closeEmptyWindow")
        assertFalse("a different identity is no reason to fall back", reissue.substringBefore("load(target); return").contains("wantsDesktop"))
        assertTrue(reissue.indexOf("webView.stopLoading(); applyUserAgentFor(next)") in 0 until reissue.indexOf("location.assign"))
    }

    @Test fun aCertificateErrorWhereAFormWasRedirectedShowsTheWarning() {
        val intercept = tab.substringAfter("override fun shouldInterceptRequest(view: WebView").substringBefore("override fun onPageStarted")
        assertTrue(intercept.contains("sentForm.mainRequest(request.method.orEmpty())"))
        assertTrue(intercept.contains("else sentForm.otherRequest(target)"))
        val ssl = tab.substringAfter("override fun onReceivedSslError").substringBefore("override fun onReceivedError")
        assertTrue("still never proceeds by itself", ssl.indexOf("handler.cancel()") < ssl.indexOf("sentForm.isItsRedirect(error.url)"))
        assertTrue(ssl.contains("if (!ownAddress && !formStopped) return"))
        for (end in listOf("override fun onPageFinished", "override fun doUpdateVisitedHistory", "override fun onReceivedError(view: WebView"))
            assertTrue(end, tab.substringAfter(end).take(400).contains("sentForm.ended()"))
    }
}
