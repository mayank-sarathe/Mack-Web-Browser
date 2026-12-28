package io.github.mackweb.browser.ui

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Bookmark addresses become links on the Start Pages, and both pages carry a script policy. */
class StartPageHardeningTest {
    private class Backend : BookmarkBackend {
        val items = mutableListOf(BrowserStore.Entry("A", "https://a.test/", 1))
        override fun list() = items.toList()
        override fun has(url: String) = items.any { it.url == url }
        override fun add(title: String, url: String) { items += BrowserStore.Entry(title, url, 2) }
        override fun remove(url: String) { items.removeAll { it.url == url } }
        override fun rename(url: String, title: String) { items.replaceAll { if (it.url == url) it.copy(title = title) else it } }
        override fun changeUrl(url: String, newUrl: String, title: String): Boolean {
            items.replaceAll { if (it.url == url) it.copy(url = newUrl, title = title) else it }; return true
        }
    }

    @Test fun onlyWebAddressesCanBeSavedFromTheStartPage() {
        val b = Backend(); val api = ChromeBookmarksApi(b)
        for (bad in listOf("javascript:alert(1)", "JavaScript:alert(1)", " javascript:alert(1)", "java\tscript:alert(1)", "data:text/html,x", "file:///etc/hosts",
            "content://x/y", "intent://x#Intent;end", "about:blank", "mack://settings", "https:/x.test", "x.test")) {
            for ((op, args) in listOf("create" to JSONArray().put(JSONObject().put("title", "t").put("url", bad)),
                "update" to JSONArray().put("b:https://a.test/").put(JSONObject().put("title", "changed").put("url", bad)))) {
                try { api.call(op, args); fail("$op accepted $bad") } catch (_: ChromeBookmarksApi.Failure) {}
            }
            assertEquals("nothing changed for $bad", listOf("A" to "https://a.test/"), b.items.map { it.title to it.url })
        }
        api.call("create", JSONArray().put(JSONObject().put("url", "http://b.test/a b")))
        api.call("update", JSONArray().put("b:https://a.test/").put(JSONObject().put("url", "HTTPS://c.test/")))
        assertEquals("an edited bookmark keeps its place", listOf("HTTPS://c.test/", "http://b.test/a b"), b.items.map { it.url })
    }

    @Test fun thePagesLinkOnlyToWebAddresses() {
        val bm = File("src/main/assets/material-you/scripts/bookmarks.js").readText()
        assertTrue(bm.contains("if (isWebAddress(node.url)) link.href = node.url;"))
        assertTrue(bm.contains("if (!isWebAddress(url)) return;"))
        assertFalse(Regex("""(?m)^\s*link\.href = node\.url;""").containsMatchIn(bm))
        assertTrue(File("src/main/res/raw/home.html").readText().contains("""return e&&/^https?:\/\//i.test(e.u||'') })"""))
    }

    @Test fun nothingOnTheStartPagesIsSomethingTheirScriptPolicyRefuses() {
        val my = File("src/main/assets/material-you/index.html").readText()
        val classic = File("src/main/res/raw/home.html").readText()
        assertTrue(my.contains("""content="script-src 'self'; object-src 'none'; base-uri 'none'""""))
        assertTrue(classic.contains("""content="script-src 'unsafe-inline'; object-src 'none'; base-uri 'none'""""))
        assertFalse("every Material You script is a file of the page", Regex("""<script(?![^>]*\ssrc=")[^>]*>""").containsMatchIn(my))
        val handler = Regex("""<[^>]*\son[a-z]+\s*=""")
        val banned = Regex("""[^.\w]eval\(|new Function\b|<script[^>]*\ssrc="(https?:)?//""")
        val pages = File("src/main/assets/material-you").walkTopDown().filter { it.extension in setOf("js", "html") } + File("src/main/res/raw/home.html")
        for (f in pages) {
            val t = f.readText()
            assertFalse("${f.path} uses eval or a remote script", banned.containsMatchIn(t))
            if (f.extension == "html") assertFalse("${f.path} has an inline handler", handler.containsMatchIn(t))
        }
    }
}
