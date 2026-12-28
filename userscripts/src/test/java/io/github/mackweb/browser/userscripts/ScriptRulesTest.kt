package io.github.mackweb.browser.userscripts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptRulesTest {
    private fun script(match: String, include: Boolean = false) =
        Userscript(1, "s", if (include) emptyList() else listOf(match), "x()", includes = if (include) listOf(match) else emptyList())

    @Test fun broadPatternsSkipSignInAndPaymentHosts() {
        for (p in listOf("<all_urls>", "*://*/*", "https://*.com/*")) {
            assertTrue(p, script(p).runsOn("https://www.example.com/", false))
            assertFalse(p, script(p).runsOn("https://accounts.google.com/", false))
            assertFalse(p, script(p).runsOn("https://www.paypal.com/checkout", false))
        }
        for (g in listOf("*", "https://*", "/paypal/", "*paypal*")) assertFalse(g, script(g, include = true).runsOn("https://www.paypal.com/", false))
        // Naming the site reaches it.
        assertTrue(script("https://www.paypal.com/*").runsOn("https://www.paypal.com/", false))
        assertTrue(script("https://*.paypal.com/*").runsOn("https://www.paypal.com/", false))
        assertTrue(script("https://*.paypal.com/*", include = true).runsOn("https://www.paypal.com/", false))
        assertTrue(ScriptRules.isBroadMatch("https://*.co.in/*"))
        assertFalse(ScriptRules.isBroadMatch("https://*.example.co.in/*"))
    }

    @Test fun aWildcardNotHeldToTheHostDoesNotReachProtectedSites() {
        for (g in listOf("*.example.org/*", "*?u=https://example.org/*", "*example.org*")) {
            assertTrue(g, ScriptRules.isBroadInclude(g))
            assertFalse(g, script(g, include = true).runsOn("https://www.paypal.com/?u=https://example.org/&v=a.example.org/", false))
        }
        assertFalse(ScriptRules.isBroadInclude("https://*.example.org/*"))
        assertFalse(ScriptRules.isBroadInclude("*://example.org/*"))
    }

    @Test fun whatTheReviewCannotShowIsRefused() {
        fun draft(lines: List<String>) = UserscriptStore.draft(1, "", "", "// ==UserScript==\n// @name n\n" + lines.joinToString("\n") + "\n// ==/UserScript==\nx()")
        val many = (0..ScriptRules.MAX_PATTERNS).map { "// @match https://a$it.example.org/*" }
        assertNull(draft(many).script)
        assertNull(draft(listOf("// @match https://${"a".repeat(ScriptRules.MAX_PATTERN_LENGTH)}.example.org/*")).script)
        val hidden = (0 until 60).map { "// @match https://a$it.example.org/*" } + "// @match https://bank.example.org/*"
        val where = ScriptRules.review(draft(hidden).script!!).first { it.title == "Runs on" }.lines
        assertTrue("https://bank.example.org/*" in where)
    }

    @Test fun updateLinesCannotReorderWhatIsRead() {
        val old = script("https://a.example.org/*")
        val added = ScriptRules.addedPowers(old, old.copy(matches = old.matches + "https://b.example.org/\u202E*"))
        assertEquals(listOf("Runs on https://b.example.org/*"), added)
    }

    @Test fun neverOnTheBrowsersOwnPages() {
        assertFalse(script("<all_urls>").runsOn("https://appassets.androidplatform.net/assets/material-you/index.html", false))
        assertFalse(script("<all_urls>").runsOn("https://browser.mackdex.invalid/home", false))
    }

    private val header = """
        // ==UserScript==
        // @name P
        // @version 2
        // @match https://a.test.org/*
        // @grant GM_setValue
        // @grant GM_xmlhttpRequest
        // @grant GM_download
        // @grant unsafeWindow
        // @connect Api.Example.org
        // @connect *
        // @connect self
        // @connect 192.168.1.1
        // @connect localhost
        // @connect nas.local
        // @require https://cdn.example.org/lib.js
        // ==/UserScript==
        x()
    """.trimIndent()

    @Test fun onlyRealPublicHostsAndProvidedPowersCanBeApproved() {
        val s = UserscriptStore.draft(1, "", "", header).script!!
        assertEquals(listOf("api.example.org"), s.connects)
        assertEquals(listOf("GM_setValue", "GM_xmlhttpRequest"), s.grants)
        assertEquals(listOf("GM_download"), ScriptRules.unsupported(s.meta))
        val text = ScriptRules.review(s).joinToString("\n") { it.title + ": " + it.lines.joinToString("; ") }
        assertTrue(text, text.contains("https://a.test.org/*") && text.contains("api.example.org") && text.contains("GM_download"))
        assertTrue(text.contains("weaker than a browser extension"))
    }

    @Test fun anUpdateThatAddsAnythingIsNamed() {
        val old = Userscript(1, "s", listOf("https://a.test.org/*"), "// ==UserScript==\n// @exclude https://a.test.org/login\n// ==/UserScript==\n1",
            grants = listOf("GM_setValue"), requires = listOf(Require("https://c.example.org/l.js", "aa", "l")))
        assertTrue(ScriptRules.addedPowers(old, old.copy(source = old.source + "\n2")).isEmpty())
        val next = old.copy(source = "3", matches = old.matches + "https://b.test.org/*", grants = old.grants + "GM_openInTab",
            connects = listOf("x.org"), requires = listOf(Require("https://c.example.org/l.js", "bb", "l2")))
        assertEquals(5, ScriptRules.addedPowers(old, next).size)
    }

    @Test fun requireHashes() {
        val bytes = "abc".toByteArray()
        val hex = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertEquals(hex, ScriptRules.sha256(bytes))
        assertTrue(ScriptRules.hashFits("https://x.org/a.js", bytes))
        assertTrue(ScriptRules.hashFits("https://x.org/a.js#sha256=${hex.uppercase()}", bytes))
        assertTrue(ScriptRules.hashFits("https://x.org/a.js#sha256-ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=", bytes))
        assertFalse(ScriptRules.hashFits("https://x.org/a.js#sha256=00", bytes))
        assertFalse(ScriptRules.hashFits("https://x.org/a.js#md5=900150983cd24fb0d6963f7d28e17f72", bytes))
        assertNull(ScriptRules.connectHost("*"))
    }

    @Test fun aLargeScriptIsRefused() {
        assertTrue(UserscriptStore.draft(1, "n", "https://a.test.org/*", "x".repeat(UserscriptStore.MAX_BYTES + 1)).error!!.contains("1 MB"))
    }
}
