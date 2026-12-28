package io.github.mackweb.browser.userscripts

import io.github.mackweb.browser.engine.PageScripts
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/** A canned answer per address; records what was sent. */
private class Fake(val answers: Map<String, Pair<Int, String>>, val sent: MutableList<Fake.Conn> = ArrayList()) {
    class Conn(url: URL, val answer: Pair<Int, String>) : HttpURLConnection(url) {
        val headers = HashMap<String, String>()
        val body = ByteArrayOutputStream()
        override fun setRequestProperty(key: String, value: String) { headers[key] = value }
        override fun getResponseCode() = answer.first
        override fun getResponseMessage() = "OK"
        override fun getHeaderField(name: String) = if (name == "Location") answer.second else null
        override fun getHeaderFields(): Map<String?, List<String>> = mapOf("Set-Cookie" to listOf("s=1"), "Content-Type" to listOf("text/plain"))
        override fun getInputStream() = ByteArrayInputStream(answer.second.toByteArray())
        override fun getOutputStream() = body
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
    }

    fun fetcher(address: String = "93.184.216.34") = ScriptNet.Fetcher({ arrayOf(InetAddress.getByName(address)) }) { u ->
        Conn(u, answers[u.toString()] ?: (404 to "")).also { sent += it }
    }
}

private class Memory(var scripts: List<Userscript>) : ScriptData {
    val values = HashMap<Pair<Long, String>, String>()
    override fun all() = scripts
    override fun value(id: Long, key: String) = values[id to key]
    override fun keys(id: Long) = values.keys.filter { it.first == id }.map { it.second }
    override fun setValue(id: Long, key: String, json: String?): Boolean { if (json == null) values.remove(id to key) else values[id to key] = json; return true }
}

class ScriptNetTest {
    @Test fun onlyPublicHttpsNames() {
        assertEquals("api.example.org", ScriptNet.hostOf("https://API.example.org/x?y#z"))
        for (u in listOf("http://example.org/", "https://user@example.org/", "https://example.org:8443/", "https://127.0.0.1/", "https://[::1]/", "https://2130706433/",
            "https://router/", "https://nas.local/", "https://box.home.arpa/", "https://localhost/", "file:///etc/passwd", "https://example.org.localhost/"))
            assertEquals(u, null, ScriptNet.hostOf(u))
        assertTrue(ScriptNet.connectAllowed("https://a.example.org/x", listOf("example.org")))
        assertFalse(ScriptNet.connectAllowed("https://badexample.org/x", listOf("example.org")))
        assertFalse(ScriptNet.connectAllowed("https://example.org.evil.com/", listOf("example.org")))
    }

    @Test fun localAddressesAreRefused() {
        for (a in listOf("127.0.0.1", "10.0.0.1", "172.16.0.1", "192.168.1.1", "169.254.1.1", "100.64.0.1", "0.0.0.0", "224.0.0.1", "::1", "fe80::1", "fd00::1", "64:ff9b::192.168.1.1", "2002:c0a8:101::1", "::ffff:10.0.0.1"))
            assertFalse(a, ScriptNet.publicAddress(InetAddress.getByName(a)))
        for (a in listOf("93.184.216.34", "2606:2800:220:1::1", "64:ff9b::93.184.216.34")) assertTrue(a, ScriptNet.publicAddress(InetAddress.getByName(a)))
        val fake = Fake(mapOf("https://example.org/" to (200 to "x")))
        val refused = runCatching { fake.fetcher("192.168.0.2").fetch(ScriptNet.Request("https://example.org/"), 100) { true } }
        assertTrue(refused.exceptionOrNull() is ScriptNet.Refused)
        assertTrue(fake.sent.isEmpty())
    }

    @Test fun redirectsAreCheckedAndCookiesNeverMove() {
        val fake = Fake(mapOf("https://example.org/a" to (302 to "https://other.org/b"), "https://other.org/b" to (200 to "done")))
        val ask = ScriptNet.Request("https://example.org/a", headers = mapOf("Cookie" to "x=1", "Authorization" to "k", "Host" to "h"))
        val notApproved = runCatching { fake.fetcher().fetch(ask, 100) { ScriptNet.connectAllowed(it, listOf("example.org")) } }
        assertTrue(notApproved.exceptionOrNull() is ScriptNet.Refused)
        assertEquals(1, fake.sent.size)
        assertEquals("k", fake.sent[0].headers["Authorization"])
        assertFalse(fake.sent[0].headers.containsKey("Cookie") || fake.sent[0].headers.containsKey("Host"))
        fake.sent.clear()
        val r = fake.fetcher().fetch(ask, 100) { true }
        assertEquals("done", String(r.bytes))
        assertFalse("headers stay with the first server", fake.sent[1].headers.containsKey("Authorization"))
        assertFalse(r.headers.contains("set-cookie", ignoreCase = true))
        assertTrue(runCatching { fake.fetcher().fetch(ask, 3) { true } }.exceptionOrNull() is ScriptNet.Refused)
    }

    private val opened = ArrayList<String>()
    private val copied = ArrayList<String>()
    private val actions = object : PageScripts.Actions {
        override fun openTab(url: String, active: Boolean) { opened += url }
        override fun copy(scriptName: String, text: String) { copied += text }
    }
    private val all = ScriptRules.GRANTS
    private val data = Memory(listOf(Userscript(1, "s", listOf("https://page.test/*"), "x()", grants = all, connects = listOf("example.org"))))
    private val fake = Fake(mapOf("https://example.org/a" to (200 to "hello")))
    private val host = ScriptHost(data, fake.fetcher(), { it.run() })
    private fun token(js: String) = Regex("TOKEN=\"([0-9a-f]{48})\"").find(js)!!.groupValues[1]

    @Test fun callsNeedTheTokenAndTheGrant() {
        val tab = host.forTab(false, actions)
        val t = token(tab.sources("b").single())
        assertEquals("", tab.call("nonsense", "set", "k", "1"))
        assertEquals("1", tab.call(t, "runs", "https://page.test/", ""))
        assertEquals("", tab.call(t, "runs", "https://other.test/", ""))
        tab.call(t, "set", "k", "\"v\""); assertEquals("\"v\"", tab.call(t, "get", "k", ""))
        assertEquals("[\"k\"]", tab.call(t, "keys", "", ""))
        tab.call(t, "open", "javascript:alert(1)", "1"); tab.call(t, "open", "file:///x", "1")
        repeat(10) { tab.call(t, "open", "https://example.org/$it", "1") }
        assertEquals(3, opened.size)
        val id = tab.call(t, "xhr", """{"url":"https://example.org/a"}""", "")
        assertEquals("hello", JSONObject(tab.call(t, "poll", id, "")).getString("responseText"))
        val no = tab.call(t, "xhr", """{"url":"https://evil.org/a"}""", "")
        assertEquals("error", JSONObject(tab.call(t, "poll", no, "")).getString("kind"))
        assertEquals(1, fake.sent.size)
        // Switched off, or changed: the running page loses its powers at once.
        data.scripts = data.scripts.map { it.copy(enabled = false) }
        assertEquals("", tab.call(t, "get", "k", ""))
        data.scripts = data.scripts.map { it.copy(enabled = true, grants = emptyList()) }
        assertEquals("", tab.call(t, "get", "k", ""))
    }

    @Test fun aPrivateTabStoresNothingAndCannotCopy() {
        data.values[1L to "k"] = "\"normal\""
        assertTrue(host.forTab(true, actions).sources("b").isEmpty())
        data.scripts = data.scripts.map { it.copy(privateTabs = true) }
        val tab = host.forTab(true, actions)
        val t = token(tab.sources("b").single())
        assertEquals("", tab.call(t, "get", "k", ""))
        tab.call(t, "set", "secret", "\"private\"")
        assertEquals("\"private\"", tab.call(t, "get", "secret", ""))
        assertEquals("[\"secret\"]", tab.call(t, "keys", "", ""))
        assertEquals(setOf(1L to "k"), data.values.keys)
        tab.call(t, "clip", "text", "")
        assertTrue(copied.isEmpty())
        tab.close()
        assertEquals("", tab.call(t, "get", "secret", ""))
    }

    @Test fun installingPinsLibrariesAndAnUpdateNamesWhatItAdds() {
        fun source(extra: String) = "// ==UserScript==\n// @name N\n// @match https://page.test.org/*\n$extra// @require https://example.org/lib.js\n// ==/UserScript==\nx()"
        val answers = HashMap(mapOf("https://example.org/n.user.js" to (200 to source("")), "https://example.org/lib.js" to (200 to "lib()")))
        val install = ScriptInstall(Fake(answers).fetcher())
        val script = install.fromLink("https://example.org/n.user.js", 5).script!!
        assertEquals(ScriptRules.sha256("lib()".toByteArray()), script.requires.single().sha256)
        assertEquals(null, install.update(script))
        answers["https://example.org/lib.js"] = 200 to "lib2()"
        assertEquals(1, install.update(script)!!.added.size)
        answers["https://example.org/n.user.js"] = 200 to source("// @grant GM_openInTab\n")
        assertEquals(2, install.update(script)!!.added.size)
        assertEquals(7L, ScriptInstall.sameAs(listOf(script.copy(id = 7)), script.copy(id = 9)).id)
        assertEquals(9L, ScriptInstall.sameAs(listOf(script.copy(id = 7)), script.copy(id = 9, sourceUrl = "https://evil.org/n.user.js")).id)
        val priv = script.copy(id = 7, privateTabs = true)
        assertTrue(ScriptInstall.sameAs(listOf(priv), script.copy(id = 9)).privateTabs)
        // Another file on the same server replaces it, but does not get into private tabs by that.
        assertFalse(ScriptInstall.sameAs(listOf(priv), script.copy(id = 9, sourceUrl = script.sourceUrl + "x.user.js")).privateTabs)
        assertTrue(install.fromLink("https://example.org/missing.user.js", 5).error!!.contains("404"))
    }
}
