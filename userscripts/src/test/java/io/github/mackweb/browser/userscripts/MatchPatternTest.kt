package io.github.mackweb.browser.userscripts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchPatternTest {
    private fun m(pattern: String, url: String) = UserscriptStore.matches(pattern, url)
    private fun script(matches: List<String> = emptyList(), includes: List<String> = emptyList(), header: String = "") =
        Userscript(1, "s", matches, "// ==UserScript==\n$header\n// ==/UserScript==\nx()", includes = includes)

    @Test fun hostWildcardStaysInTheHost() {
        val p = "https://*.example.com/*"
        assertTrue(m(p, "https://example.com/"))
        assertTrue(m(p, "https://a.b.example.com/x?y=1"))
        assertFalse(m(p, "https://evil.com/x.example.com/"))
        assertFalse(m(p, "https://evil.com/?u=.example.com/"))
        assertFalse(m(p, "https://evil.com#.example.com/"))
        assertFalse(m(p, "https://badexample.com/"))
        assertFalse(m(p, "https://example.com.evil.com/"))
        assertFalse(m(p, "https://a.example.com@evil.com/"))
    }

    @Test fun schemePortPathAndQuery() {
        assertFalse(m("https://example.com/*", "http://example.com/"))
        assertFalse(m("*://example.com/*", "file://example.com/"))
        assertTrue(m("https://example.com/*", "https://EXAMPLE.com:8443/a"))
        assertTrue(m("http://localhost:8080/*", "http://localhost:8080/a"))
        assertFalse(m("http://localhost:8080/*", "http://localhost:9090/a"))
        assertTrue(m("https://example.com:443/*", "https://example.com/a"))
        assertTrue(m("https://example.com/a?b=*", "https://example.com/a?b=2#top"))
        assertFalse(m("https://example.com/a", "https://example.com/a?b=2"))
        assertFalse(m("https://example.com/Path", "https://example.com/path"))
        assertTrue(m("<all_urls>", "http://any.test/x"))
        assertTrue(m("*://*/*", "https://any.test/"))
        assertTrue(m("https://bücher.example/*", "https://xn--bcher-kva.example/"))
    }

    @Test fun invalidPatternsAreRejected() {
        for (p in listOf("https://*example.com/*", "https://example.*/*", "https://a.*.com/*", "https://example.com", "example.com/*", "ftp://example.com/*", "https://exa mple/*", "https:///x"))
            assertNull(p, MatchPattern.parse(p))
        assertNotNull(MatchPattern.parse("https://[::1]:3000/*"))
    }

    @Test fun includeGlobs() {
        val s = script(includes = listOf("https://*.example.com/*"))
        assertTrue(s.runsOn("https://www.example.com/x", false))
        assertFalse(s.runsOn("https://evil.com/x.example.com/", false))
        assertTrue(script(includes = listOf("http*://example.com/*")).runsOn("https://example.com/", false))
        assertTrue(script(includes = listOf("https://example.com*")).runsOn("https://example.com/a/b", false))
        assertFalse(script(includes = listOf("https://*.example.com*")).runsOn("https://evil.com/x.example.com", false))
        assertTrue(script(includes = listOf("*")).runsOn("https://any.test/", false))
        assertTrue(script(includes = listOf("/^https://ex.*\\.org//")).runsOn("https://example.org/", false))
        assertFalse(script(includes = listOf("/(/")).runsOn("https://example.org/", false))
    }

    @Test fun excludesWin() {
        val s = script(listOf("*://*/*"), header = "// @exclude *login*\n// @exclude-match https://bank.test/*\n// @exclude-match https://*shop*/*")
        assertTrue(s.runsOn("https://ok.test/", false))
        assertFalse(s.runsOn("https://ok.test/login", false))
        assertFalse(s.runsOn("https://bank.test/a", false))
        assertFalse(s.runsOn("https://myshop.test/a", false))
    }

    @Test fun privateTabsAreOffUnlessSwitchedOn() {
        val s = script(listOf("https://example.com/*"))
        assertFalse(s.privateTabs)
        assertTrue(s.runsOn("https://example.com/", false))
        assertFalse(s.runsOn("https://example.com/", true))
        assertTrue(s.copy(privateTabs = true).runsOn("https://example.com/", true))
        assertFalse(s.copy(privateTabs = true, enabled = false).runsOn("https://example.com/", true))
    }

    @Test fun header() {
        val meta = UserscriptMetadata.parse("\uFEFF// ==UserScript==\r\n// @name   Dark page\r\n// @name:fr Page\r\n// @match https://a.test/*\r\n// @match https://b.test/*\r\n// @include http://c.test/*\r\n// @run-at document-start\r\n// @grant none\r\n// ==/UserScript==\r\n// @match https://no.test/*")
        assertEquals("Dark page", meta.name)
        assertEquals(listOf("https://a.test/*", "https://b.test/*"), meta.matches)
        assertEquals(listOf("http://c.test/*"), meta.includes)
        assertEquals("document-start", meta.runAt)
        assertEquals(UserscriptMetadata(), UserscriptMetadata.parse("// ==UserScript==\n// @match https://a.test/*"))
    }

    @Test fun drafts() {
        val src = "// ==UserScript==\n// @name N\n// @match https://a.test/*\n// @include https://c.test/*\n// ==/UserScript==\nx()"
        val fromHeader = UserscriptStore.draft(1, "", "", src).script!!
        assertEquals("N", fromHeader.name)
        assertEquals(listOf("https://a.test/*"), fromHeader.matches)
        assertEquals(listOf("https://c.test/*"), fromHeader.includes)
        assertFalse(fromHeader.privateTabs)
        val typed = UserscriptStore.draft(1, "T", "https://b.test/*", src).script!!
        assertEquals(listOf("https://b.test/*"), typed.matches)
        assertTrue(typed.includes.isEmpty())
        assertNotNull(UserscriptStore.draft(1, "T", "https://*b.test/*", "x()").error)
        assertNotNull(UserscriptStore.draft(1, "T", "", "x()").error)
        assertEquals(listOf("https://*b.test/*"), Userscript(1, "old", listOf("https://*b.test/*"), "x()").invalidPatterns)
    }

    @Test fun aNameCannotBreakTheWrapperRoundTheScript() {
        val script = Userscript(1, "Bob's \\ \"helper\"\u2028x", listOf("https://example.com/*"), "run() // end")
        val js = script.injection()
        assertTrue(js.startsWith("(function(){try{\nrun() // end\n}catch(e)"))
        assertTrue(js.endsWith("console.error('userscript \"Bobs  helperx\" failed',e)}})();"))
    }
}
