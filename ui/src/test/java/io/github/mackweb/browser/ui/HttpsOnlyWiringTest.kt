package io.github.mackweb.browser.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Source-wiring checks for the HTTPS-only warning and the Sec-GPC path (the behaviour lives in Android classes that JVM tests cannot run). */
class HttpsOnlyWiringTest {
    private fun read(n: String) = File("src/main/java/io/github/mackweb/browser/ui/$n").readText()
    private val tab = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt").readText()

    @Test fun warningActionsNeedATapOnTheWarningItself() {
        for (call in listOf("allowAlways(target)", "leaveWarning(target)"))
            assertTrue(call, tab.contains("if (request.isForMainFrame && request.hasGesture() && !request.isRedirect) $call; return true }"))
        assertTrue(tab.contains("errorUrl != null && it == downgradeOffer"))
    }
    @Test fun alwaysAllowIsNeverOfferedToOrTakenFromAPrivateTab() {
        assertTrue(tab.contains("if (!isPrivate) UrlPolicy.webHostOf(http)"))
        assertTrue(tab.contains("if (isPrivate) return"))
        assertTrue(read("BrowserTabListener.kt").contains("if (!tab.isPrivate) policy.allowHttpAlways(host)"))
    }
    @Test fun theAlwaysListIsTheProfilesAndNotGivenToTabsTheLockHolds() {
        assertTrue(read("BrowserTabListener.kt").contains("!heldByLock(tab) && policy.allowsHttp(host)"))
        assertTrue(read("SiteStore.kt").contains("put(host, HTTP, Perm.ALLOW.name, false)"))
    }
    @Test fun typedHttpAddressesKeepTheirScheme() {
        assertTrue(read("Omnibox.kt").contains("HttpsOnly.keepTypedHttp(raw, url)"))
        assertTrue(read("BrowserTabListener.kt").contains("HttpsOnly.keepTypedHttp(typed,"))
    }
    @Test fun aBareTypedHostCanFallBackToHttp() {
        assertTrue(read("Omnibox.kt").contains("tab.loadTypedHost(url)"))
        assertTrue(read("BrowserTabListener.kt").contains("tab.loadTypedHost(url)"))
    }
    @Test fun noHttpOfferWhenHttpsWasNotWhatFailed() {
        assertTrue(tab.contains("isHttpsFailure(error.description?.toString()) && isOnline()"))
        assertTrue(tab.contains("downgradeOffer = if (!mayOffer) null"))
        assertTrue(tab.contains("mayOffer = false)"))
    }
    @Test fun secGpcIsNeverSentTwice() {
        assertTrue(tab.contains("if (profileAddsGpc) emptyMap() else mapOf(\"Sec-GPC\" to \"1\")"))
        assertEquals("every load takes the header from the one checked place", 1, Regex("\"Sec-GPC\" to").findAll(tab).count())
        assertEquals(2, Regex("gpcHeader\\(\\)[. ]").findAll(tab.substringAfter("override fun loadUrl(")).count())
    }
}
