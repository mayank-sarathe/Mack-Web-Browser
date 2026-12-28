package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingIntentTest {
    private val ddg = SearchEngines.BUILT_IN.first { it.id == "ddg" }
    private fun share(t: String) = IncomingIntent.target("SHARE", t, ddg, SearchEngines.BUILT_IN)
    private fun selection(t: String) = IncomingIntent.target("SELECTION", t, ddg, SearchEngines.BUILT_IN)

    @Test fun readsEachAction() {
        fun read(a: String) = IncomingIntent.read(a, "shared", "selected", "query")?.let { it.source to it.text }
        assertEquals(IncomingIntent.Source.SHARE to "shared", read("android.intent.action.SEND"))
        assertEquals(IncomingIntent.Source.SELECTION to "selected", read("android.intent.action.PROCESS_TEXT"))
        assertEquals(IncomingIntent.Source.SEARCH to "query", read("android.intent.action.WEB_SEARCH"))
        assertNull(read("android.intent.action.VIEW"))
        assertNull(IncomingIntent.read("android.intent.action.SEND", " \n ", null, null))
        assertNull(IncomingIntent.read("android.intent.action.SEND", null, null, null))
    }

    @Test fun aSharedLinkIsOpenedEvenInsideASentence() {
        assertEquals("https://example.com/a?b=1", share("Look at this https://example.com/a?b=1."))
        assertEquals("http://example.com/x", share("Title\nhttp://example.com/x")) // the tab upgrades it, and can offer HTTP again
        assertEquals("https://en.wikipedia.org/wiki/Mack_(truck)", share("(see https://en.wikipedia.org/wiki/Mack_(truck))"))
        assertEquals("https://example.com", share("example.com"))
    }

    @Test fun otherTextIsSearched() {
        assertEquals(ddg.urlFor("blue whales"), share("blue whales"))
        assertEquals(ddg.urlFor("see https://example.com today"), selection("see https://example.com today"))
        assertEquals("https://example.com/", selection(" https://example.com/ "))
    }

    @Test fun onlyWebAddressesComeOut() {
        val hostile = listOf("mack://settings", "mackdex://history", "about:blank", "about:blank#blank", "javascript:alert(1)", "file:///etc/hosts",
            "intent://x#Intent;end", "content://a/b", "data:text/html,x", "@g ", "https://")
        for (t in hostile) for (out in listOf(share(t), selection(t))) {
            assertTrue("$t -> $out", out!!.startsWith("https://") && UrlPolicy.isNavigable(out))
        }
        assertEquals(ddg.urlFor("mack://settings"), share("mack://settings"))
    }

    @Test fun longTextIsCut() {
        assertTrue(selection("a ".repeat(100_000))!!.length < 8100)
    }

    @Test fun anUnknownSourceTakesTheTextWhole() {
        assertEquals(ddg.urlFor("a https://example.com"), IncomingIntent.target(null, "a https://example.com", ddg, SearchEngines.BUILT_IN))
    }

    @Test fun aPlainHttpAddressReachesTheTabAsWritten() {
        assertEquals("http://router.lan/admin", selection("http://router.lan/admin"))
        assertEquals("http://router.lan", share("http://router.lan"))
        assertEquals("https://example.com/", selection("https://example.com/"))
    }
}
