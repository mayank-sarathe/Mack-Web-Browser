package io.github.mackweb.browser.engine

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import kotlin.concurrent.thread

class ProxySettingsTest {
    @After fun direct() = NetRoute.use(false, null)

    private fun parse(address: String, bypass: String = "", type: ProxySettings.Type = ProxySettings.Type.HTTP) = ProxySettings.parse(type, address, bypass)

    @Test fun readsHostAndPort() {
        assertEquals("http://proxy.example.com:8080", parse(" Proxy.Example.com:8080 ").settings!!.rule)
        assertEquals("socks://127.0.0.1:9050", parse("socks://127.0.0.1:9050/", type = ProxySettings.Type.SOCKS).settings!!.rule)
        assertEquals("https://[2001:db8::1]:443", parse("[2001:db8::1]:443", type = ProxySettings.Type.HTTPS).settings!!.rule)
    }

    @Test fun refusesWhatItCannotUse() {
        for (bad in listOf("", "proxy", "proxy:", "proxy:0", "proxy:70000", ":8080", "a b:80", "proxy:80/path", "socks://h:1", "http://:80", "-a.com:80", "2001:db8::1:80"))
            assertNull(bad, parse(bad).settings)
        assertTrue(parse("me:secret@proxy:8080").error!!.contains("password"))
        assertNull(parse("proxy:80", "*").settings) // that would send everything round the proxy
        assertNull(parse("proxy:80", "http://a.example").settings)
    }

    @Test fun bypassIsExactUnlessItStartsWithAStar() {
        val p = parse("proxy:80", "router.lan, *.example.com\n10.0.0.1").settings!!
        for (h in listOf("router.lan", "ROUTER.LAN.", "a.example.com", "10.0.0.1", "localhost", "127.0.0.1", "[::1]", "169.254.1.2")) assertTrue(h, p.bypasses(h))
        for (h in listOf("example.com", "badexample.com", "a.router.lan", "10.0.0.10", "127.example.org")) assertFalse(h, p.bypasses(h))
    }

    /** A proxy that records the first line of each request and answers "ok". */
    private fun fakeProxy(seen: MutableList<String>) = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).also { server ->
        thread(isDaemon = true) {
            while (!server.isClosed) try {
                server.accept().use { s ->
                    val r = s.getInputStream().bufferedReader()
                    seen += r.readLine()
                    while (r.readLine().orEmpty().isNotEmpty()) Unit
                    s.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray()); flush() }
                }
            } catch (_: IOException) {}
        }
    }

    @Test fun macksOwnRequestsGoThroughTheProxy() {
        val seen = java.util.Collections.synchronizedList(ArrayList<String>())
        fakeProxy(seen).use { server ->
            NetRoute.use(true, parse("127.0.0.1:${server.localPort}").settings)
            assertEquals("ok", NetRoute.open(URL("http://unknown.invalid/a")).inputStream.bufferedReader().readText())
            assertEquals("GET http://unknown.invalid/a HTTP/1.1", seen.single())
        }
    }

    @Test fun aProxyThatIsDownFailsInsteadOfConnectingDirectly() {
        val port = ServerSocket(0).use { it.localPort }
        NetRoute.use(true, parse("127.0.0.1:$port").settings)
        assertThrows(IOException::class.java) { NetRoute.open(URL("http://unknown.invalid/")).responseCode }
    }

    @Test fun unreadableSettingsAndHttpsProxiesLetNothingOfMacksOwnOut() {
        NetRoute.use(true, null)
        assertThrows(IOException::class.java) { NetRoute.open(URL("http://example.com/")) }
        assertTrue(NetRoute.proxied("example.com"))
        NetRoute.use(true, parse("proxy:443", "router.lan", ProxySettings.Type.HTTPS).settings)
        assertThrows(IOException::class.java) { NetRoute.open(URL("https://example.com/")) }
        NetRoute.open(URL("https://router.lan/")) // bypassed: opened as usual
        assertFalse(NetRoute.proxied("router.lan"))
    }

    // ---- the WebView's override ----

    private class Platform(override val supported: Boolean = true) : ProxyGate.Platform {
        val calls = ArrayList<String>()
        private val waiting = ArrayDeque<() -> Unit>()
        private fun note(call: String, done: () -> Unit) { calls += call; waiting += done }
        override fun set(proxy: ProxySettings, done: () -> Unit) = note(proxy.rule, done)
        override fun direct(done: () -> Unit) = note("direct", done)
        override fun clear(done: () -> Unit) = note("clear", done)
        fun answer() { while (waiting.isNotEmpty()) waiting.removeFirst()() }
    }

    private val mine = ProxySettings(ProxySettings.Type.HTTP, "proxy", 8080)

    @Test fun requestsWaitUntilTheProxyIsInPlace() {
        val platform = Platform(); val gate = ProxyGate(platform)
        gate.apply(true, mine)
        assertFalse(gate.ready)
        assertFalse(gate.mayConnect(20))
        var passed = false
        val t = thread { passed = gate.mayConnect(5000) }
        platform.answer(); t.join()
        assertTrue(passed); assertTrue(gate.ready)
    }

    @Test fun flushingPutsTheUsersProxyBackAndNeverGoesDirect() {
        val platform = Platform(); val gate = ProxyGate(platform)
        gate.apply(true, mine); platform.answer(); platform.calls.clear()
        var then = false
        gate.flush { then = true }
        assertFalse(gate.mayConnect(20))
        platform.answer()
        assertEquals(listOf("http://127.0.0.1:9", mine.rule), platform.calls)
        assertTrue(then); assertTrue(gate.mayConnect(20))
    }

    @Test fun flushingWithoutAProxyIsUnchanged() {
        val platform = Platform(); val gate = ProxyGate(platform)
        var then = false
        gate.flush { then = true }; platform.answer()
        assertEquals(listOf("direct", "clear"), platform.calls)
        assertTrue(then)
    }

    @Test fun aProxySwitchedOnDuringAFlushIsNotCleared() {
        val platform = Platform(); val gate = ProxyGate(platform)
        gate.flush {}
        gate.apply(true, mine)
        platform.answer()
        assertFalse("clear" in platform.calls)
        assertEquals(mine.rule, platform.calls.last())
    }

    @Test fun itFailsClosedWhereTheProxyCannotBeApplied() {
        val unsupported = Platform(supported = false)
        val gate = ProxyGate(unsupported)
        gate.apply(true, mine)
        assertFalse(gate.mayConnect(20)); assertFalse(gate.ready)
        var then = false
        gate.flush { then = true }
        assertTrue(then); assertTrue(unsupported.calls.isEmpty())
        val unreadable = ProxyGate(Platform())
        unreadable.apply(true, null)
        assertFalse(unreadable.mayConnect(20))
        unreadable.apply(false, null)
        assertTrue(unreadable.mayConnect(20))
    }

    @Test fun turningItOffClearsTheOverride() {
        val platform = Platform(); val gate = ProxyGate(platform)
        gate.apply(false, null)
        assertTrue(platform.calls.isEmpty()) // no proxy ever: the WebView is left alone
        gate.apply(true, mine); gate.apply(false, null); platform.answer()
        assertEquals(listOf(mine.rule, "clear"), platform.calls)
        assertTrue(gate.ready)
    }

    @Test fun `Orbot is SOCKS5 on this device with nothing reached directly`() {
        assertEquals("socks://127.0.0.1:9050", Orbot.PROXY.rule)
        // What is saved reads back as the same setting.
        assertEquals(Orbot.PROXY, ProxySettings.parse(Orbot.PROXY.type, Orbot.PROXY.address, "").settings)
        assertFalse(Orbot.PROXY.bypasses("example.com"))
    }

    @Test fun `a SOCKS proxy is given the host name, not an address looked up here`() {
        ServerSocket(0).use { server ->
            var asked = ""
            val proxy = thread {
                server.accept().use { s ->
                    val from = DataInputStream(s.getInputStream()); val to = s.getOutputStream()
                    from.readByte(); from.readFully(ByteArray(from.readUnsignedByte())); to.write(byteArrayOf(5, 0))
                    from.readFully(ByteArray(3))
                    if (from.readUnsignedByte() == 3) asked = String(ByteArray(from.readUnsignedByte()).also { from.readFully(it) })
                    from.readFully(ByteArray(2)); to.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
                    val request = s.getInputStream().bufferedReader()
                    while (!request.readLine().isNullOrEmpty()) Unit
                    to.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray()); to.flush()
                }
            }
            NetRoute.use(true, Orbot.PROXY.copy(port = server.localPort))
            assertEquals("ok", NetRoute.open(URL("http://unknown.invalid/a")).inputStream.bufferedReader().readText())
            proxy.join(5000)
            assertEquals("unknown.invalid", asked)
        }
    }

    @Test fun `a failure at the proxy is told apart from a failure of the site`() {
        assertTrue(ProxySettings.isProxyError("net::ERR_PROXY_CONNECTION_FAILED"))
        assertTrue(ProxySettings.isProxyError("net::ERR_TUNNEL_CONNECTION_FAILED"))
        assertTrue(ProxySettings.isProxyError("net::ERR_SOCKS_CONNECTION_FAILED"))
        // The SOCKS proxy works and the site does not: not the proxy's fault, and plain HTTP would fare no better.
        assertFalse(ProxySettings.isProxyError("net::ERR_SOCKS_CONNECTION_HOST_UNREACHABLE"))
        assertFalse(HttpsOnly.isHttpsFailure("net::ERR_SOCKS_CONNECTION_HOST_UNREACHABLE"))
        assertFalse(ProxySettings.isProxyError("net::ERR_SSL_PROTOCOL_ERROR"))
        assertFalse(ProxySettings.isProxyError("net::ERR_NAME_NOT_RESOLVED"))
        assertFalse(ProxySettings.isProxyError(null))
    }
}
