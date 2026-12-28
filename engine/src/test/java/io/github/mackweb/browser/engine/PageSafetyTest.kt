package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class PageSafetyTest {
    @Test fun aPendingProfileStaysPendingUntilItIsGone() {
        val left = ProfileSweep.run(setOf("p_a", "p_b", "p_gone", "p_throws", Profiles.DEFAULT), listOf("p_a", "p_b", "p_throws", Profiles.DEFAULT)) {
            if (it == "p_throws") throw IllegalStateException("loaded")
            it == "p_a"
        }
        assertEquals(setOf("p_b", "p_throws"), left)
    }

    @Test fun aWarningLinkNeedsTheTokenOfThePageShown() {
        val token = WarningLinks.newToken()
        assertEquals("http%3A%2F%2Fa.example", WarningLinks.payload(WarningLinks.href("mdxhttp", token, "http%3A%2F%2Fa.example"), "mdxhttp", token))
        assertEquals("", WarningLinks.payload(WarningLinks.href("mdxback", token), "mdxback", token))
        assertNull(WarningLinks.payload("mdxhttp:http%3A%2F%2Fa.example", "mdxhttp", token))
        assertNull(WarningLinks.payload("mdxhttp:${WarningLinks.newToken()}:x", "mdxhttp", token))
        assertNull(WarningLinks.payload("mdxhttp::x", "mdxhttp", null))
        assertNotEquals(token, WarningLinks.newToken())
    }

    @Test fun onlyTheStartPageReadsTheAppsFiles() {
        val index = HomePageTarget.MATERIAL_YOU_URL
        val script = StartPageAssets.PREFIX + "scripts/script.js"
        assertTrue(StartPageAssets.mayServe(index, true, "GET", null, null))
        assertTrue(StartPageAssets.mayServe(index, true, "GET", null, "https://site.example/"))
        assertTrue(StartPageAssets.mayServe(script, false, "GET", index, index))
        assertTrue(StartPageAssets.mayServe(script, false, "GET", null, index))
        assertFalse("another site's page", StartPageAssets.mayServe(script, false, "GET", "https://site.example/", "https://site.example/"))
        assertFalse("no Referer", StartPageAssets.mayServe(script, false, "GET", null, "https://site.example/"))
        assertFalse("a link from the web", StartPageAssets.mayServe(index, true, "GET", "https://site.example/", "https://site.example/"))
        assertFalse(StartPageAssets.mayServe(index, true, "POST", null, null))
        assertFalse(StartPageAssets.mayServe(HomePageTarget.ORIGIN + "/assets/projects.json", false, "GET", index, index))
        assertFalse(StartPageAssets.mayServe(StartPageAssets.PREFIX + "%2e%2e/projects.json", false, "GET", index, index))
        assertTrue(StartPageAssets.isAssetHost("https://APPASSETS.androidplatform.net./assets/x"))
        assertFalse(StartPageAssets.isAssetHost("https://site.example/?u=appassets.androidplatform.net"))
    }

    @Test fun scriptsAreHeldToTheHostTheyWereChosenFor() {
        assertEquals("if(location.hostname==='a.example'){\nx()\n}", PageGuard.forPage("https://A.example:8443/p", "x()"))
        assertEquals("x()", PageGuard.forPage("about:blank", "x()"))
        assertEquals("x()", PageGuard.forPage(null, "x()"))
    }

    @Test fun aRewrittenCrossOriginNavigationIsAskedForByThePage() {
        assertTrue(PageGuard.reissueInPage("https://a.example/", "https://bank.example/x"))
        assertTrue(PageGuard.reissueInPage("http://a.example/", "https://a.example/x"))
        assertFalse(PageGuard.reissueInPage("https://a.example/1", "https://A.example/2"))
        assertFalse(PageGuard.reissueInPage("about:blank", "https://bank.example/"))
        assertFalse(PageGuard.reissueInPage(HomePageTarget.MATERIAL_YOU_URL, "https://bank.example/"))
    }

    @Test fun dialogsOfferAStopAfterTwoAndStayStoppedOnTheSameSite() {
        val d = DialogLimit()
        d.onPage("a.example")
        assertEquals(DialogLimit.Action.SYSTEM, d.next())
        assertEquals(DialogLimit.Action.SYSTEM, d.next())
        d.onPage("a.example") // a reload does not start again
        assertEquals(DialogLimit.Action.OFFER_STOP, d.next())
        d.stop(); d.onPage("a.example")
        assertEquals(DialogLimit.Action.SUPPRESS, d.next())
        d.onPage("b.example")
        assertEquals(DialogLimit.Action.SYSTEM, d.next())
    }

    @Test fun theCaptureStaysOffFramesAndStartPages() {
        val js = DevCapture.guarded("go()")
        assertTrue(js.contains("window.top!==window") && js.contains(StartPageAssets.HOST) && js.contains("browser.mackdex.invalid") && js.contains("\ngo()\n"))
    }

    @Test fun aServiceWorkerRequestIsJudgedByItsRefererOrOrigin() {
        assertEquals("https://a.example/sw.js", ServiceWorkerRules.source(mapOf("referer" to "https://a.example/sw.js", "Origin" to "https://a.example")))
        assertEquals("https://a.example", ServiceWorkerRules.source(mapOf("Origin" to "https://a.example")))
        assertNull(ServiceWorkerRules.source(mapOf("Origin" to "null")))
        assertNull(ServiceWorkerRules.source(emptyMap()))
        assertNull(ServiceWorkerRules.source(mapOf("Accept" to "text/html,*/*", "Referer" to "https://a.example/")))
    }

    @Test fun theSameDocumentInEitherScheme() {
        assertTrue(HttpsOnly.sameDocument("https://a.example/", "http://a.example"))
        assertTrue(HttpsOnly.sameDocument("https://a.example/p#x", "https://A.example/p"))
        assertFalse(HttpsOnly.sameDocument("https://cdn.example/x.png", "https://a.example/"))
        assertFalse(HttpsOnly.sameDocument("https://a.example/", null))
    }

    @Test fun aRedirectMayAskOnlyAfterARecentTouchAndOnlyTwice() {
        val gate = ExternalLinks.AskGate()
        assertFalse("never touched", gate.mayAsk(mainFrame = true, gesture = false, redirect = true, now = 1_000))
        gate.touched(10_000)
        assertFalse("too long ago", gate.mayAsk(true, false, true, 10_000 + ExternalLinks.AskGate.REDIRECT_TOUCH_MS + 1))
        assertTrue(gate.mayAsk(true, false, true, 11_000))
        assertTrue(gate.mayAsk(true, false, true, 12_000))
        assertFalse(gate.mayAsk(true, false, true, 13_000))
        assertTrue("a tapped link always may", gate.mayAsk(true, true, false, 14_000))
        gate.touched(15_000)
        assertTrue(gate.mayAsk(true, false, true, 16_000))
        assertFalse(gate.mayAsk(false, true, false, 16_000))
        assertFalse(gate.mayAsk(true, false, false, 16_000))
    }

    @Test fun nonLatinDomainsAreOpenedNotSearched() {
        for (host in listOf("пример.рф", "उदाहरण.भारत", "例え.テスト", "example.xn--p1ai", "bücher.example"))
            assertEquals("https://$host", UrlPolicy.resolveInput(host))
        for (text in listOf("что это", "3.14", "a.b")) assertTrue(text, UrlPolicy.resolveInput(text).startsWith(UrlPolicy.SEARCH_TEMPLATE))
    }
}
