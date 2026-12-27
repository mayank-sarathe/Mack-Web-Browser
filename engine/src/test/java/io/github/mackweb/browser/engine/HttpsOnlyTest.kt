package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class HttpsOnlyTest {
    private val none: (String) -> Boolean = { false }

    @Test fun continueOnceIsOneHostInOneTab() {
        val tab = HttpsOnlyTab(); val other = HttpsOnlyTab()
        tab.allowOnce("http://router.example/login")
        assertEquals("http://ROUTER.example/a", tab.upgrade("http://ROUTER.example/a", none))
        assertEquals("https://other.example/", tab.upgrade("http://other.example/", none))
        assertEquals("another tab (or profile, or private tab) is not affected", "https://router.example/a", other.upgrade("http://router.example/a", none))
    }

    @Test fun anHttpsAddressIsNotAnHttpChoice() {
        val tab = HttpsOnlyTab()
        tab.allowOnce("https://secure.example/")
        assertEquals("https://secure.example/x", tab.upgrade("http://secure.example/x", none))
    }

    @Test fun theProfilesAlwaysListKeepsHttp() {
        val always: (String) -> Boolean = { it == "old.example" }
        assertEquals("http://Old.example/x", HttpsOnlyTab().upgrade("http://Old.example/x", always))
        assertEquals("https://new.example/x", HttpsOnlyTab().upgrade("http://new.example/x", always))
    }

    @Test fun loopbackStaysHttp() = assertEquals("http://localhost:3000/", HttpsOnlyTab().upgrade("http://localhost:3000/", none))

    @Test fun aSiteThatKeepsSendingHttpsBackToHttpIsStopped() {
        val tab = HttpsOnlyTab()
        assertFalse(tab.isRedirectLoop("http://loop.example/", 0))
        assertFalse(tab.isRedirectLoop("http://loop.example/a", 100))
        assertTrue(tab.isRedirectLoop("http://loop.example/", 200))
        assertFalse("the count starts again afterwards", tab.isRedirectLoop("http://loop.example/", 300))
    }

    @Test fun slowOrDifferentRedirectsAreNotALoop() {
        val tab = HttpsOnlyTab()
        for (i in 0..5) assertFalse(tab.isRedirectLoop("http://slow.example/", i * (HttpsOnlyTab.LOOP_WINDOW_MS + 1)))
        for (i in 0..5) assertFalse(tab.isRedirectLoop("http://h$i.example/", i.toLong()))
    }

    @Test fun offlineAndUnknownNamesAreNotBlamedOnHttps() {
        assertFalse(HttpsOnly.isHttpsFailure("net::ERR_INTERNET_DISCONNECTED"))
        assertFalse(HttpsOnly.isHttpsFailure("net::ERR_NAME_NOT_RESOLVED"))
        assertTrue(HttpsOnly.isHttpsFailure("net::ERR_CONNECTION_REFUSED"))
        assertTrue(HttpsOnly.isHttpsFailure(null))
    }

    @Test fun aTypedHttpAddressReachesTheTabAsTyped() {
        fun typed(t: String) = HttpsOnly.keepTypedHttp(t, UrlPolicy.resolveInput(t))
        assertEquals("http://router.example/a", typed(" http://router.example/a "))
        assertEquals("https://example.com", typed("example.com"))
        assertEquals("https://example.com/", typed("https://example.com/"))
        assertTrue(typed("how do i use http://").startsWith(UrlPolicy.SEARCH_TEMPLATE))
    }

    @Test fun aBareTypedHostIsToldApartFromATypedScheme() {
        fun bare(t: String) = HttpsOnly.isBareHost(t, UrlPolicy.resolveInput(t))
        assertTrue(bare(" router.example "))
        assertTrue(bare("192.168.1.1/admin"))
        assertFalse(bare("https://router.example"))
        assertFalse(bare("http://router.example"))
        assertFalse(bare("localhost:3000"))
        assertFalse(bare("two words"))
    }

    @Test fun theEnginesSpellingOfAnAddressStillMatches() {
        assertTrue(HttpsOnly.sameAddress("https://Router.example", "https://router.example/"))
        assertTrue(HttpsOnly.sameAddress("https://router.example:443/a#top", "https://router.example/a"))
        assertTrue(HttpsOnly.sameAddress("https://router.example?q=1", "https://router.example/?q=1"))
        assertFalse(HttpsOnly.sameAddress("https://router.example/A", "https://router.example/a"))
        assertFalse(HttpsOnly.sameAddress("https://router.example:8443/", "https://router.example/"))
        assertFalse(HttpsOnly.sameAddress("", ""))
    }
}
