package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

class PageFetchTest {
    /** Answers each request with what [answer] says for its path, and keeps every request's header lines. */
    private class Server(val answer: (String) -> String) : AutoCloseable {
        private val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val url get() = "http://127.0.0.1:${ss.localPort}"
        val seen = CopyOnWriteArrayList<List<String>>()
        init {
            Thread {
                while (true) {
                    val s = try { ss.accept() } catch (_: Exception) { break }
                    Thread {
                        runCatching {
                            s.use {
                                val r = it.getInputStream().bufferedReader()
                                val lines = generateSequence { r.readLine()?.takeIf { l -> l.isNotEmpty() } }.toList()
                                seen += lines
                                it.getOutputStream().write(answer(lines[0].split(' ')[1]).toByteArray())
                            }
                        }
                    }.start()
                }
            }.apply { isDaemon = true }.start()
        }
        fun header(request: Int, name: String) = seen[request].firstOrNull { it.startsWith("$name:", true) }?.substringAfter(':')?.trim()
        override fun close() = ss.close()
    }

    private fun ok(type: String, body: String, extra: String = "") = "HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${body.length}\r\n${extra}Connection: close\r\n\r\n$body"
    private fun moved(to: String) = "HTTP/1.1 302 Found\r\nLocation: $to\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
    private fun refused(f: () -> Unit): String = try { f(); fail("accepted"); "" } catch (e: IOException) { e.message.orEmpty() }

    @Test fun aRedirectToAnotherHostGetsNoCookiesAndOnlyThePagesOrigin() {
        Server { ok("image/png", "PNG") }.use { other ->
            Server { moved("${other.url}/b.png") }.use { first ->
                val out = ByteArrayOutputStream()
                val mime = PageFetch("UA", "http://page.example/private?token=1", { u -> if (u.startsWith(first.url)) "session=secret" else null }).image("${first.url}/a.png", out)
                assertEquals("image/png", mime); assertEquals("PNG", out.toString())
                assertEquals("session=secret", first.header(0, "Cookie"))
                assertNull(other.header(0, "Cookie"))
                assertEquals("http://page.example/", other.header(0, "Referer"))
                assertEquals("UA", other.header(0, "User-Agent"))
            }
        }
    }
    @Test fun whatIsNotAnImageIsRefused() {
        Server { ok("text/html", "<p>") }.use { s -> assertTrue(refused { PageFetch("UA", null, { null }).image("${s.url}/a.png", ByteArrayOutputStream()) }.contains("not an image")) }
    }
    @Test fun aLargeImageIsRefusedByItsLengthAndByItsBytes() {
        Server { path -> if (path == "/said") ok("image/png", "x".repeat(20)) else "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nConnection: close\r\n\r\n" + "x".repeat(20) }.use { s ->
            for (path in listOf("/said", "/unsaid")) assertEquals(ImageShare.TOO_LARGE, refused { PageFetch("UA", null, { null }).image(s.url + path, ByteArrayOutputStream(), cap = 10) })
        }
    }
    @Test fun errorsLoopsAndOtherSchemesEndAsFailures() {
        Server { path -> when (path) { "/loop" -> moved("/loop"); "/file" -> moved("file:///etc/hosts"); else -> "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" } }.use { s ->
            val f = PageFetch("UA", null, { null })
            for (path in listOf("/loop", "/file", "/missing")) refused { f.image(s.url + path, ByteArrayOutputStream()) }
            assertNull(f.head("${s.url}/missing"))
        }
        refused { PageFetch("UA", null, { null }).image("file:///etc/hosts", ByteArrayOutputStream()) }
    }
    @Test fun theNameComesFromWhereTheRedirectsEnd() {
        Server { path -> if (path == "/get") moved("/files/report%202026.pdf") else ok("application/pdf", "") }.use { s ->
            val info = PageFetch("UA", null, { null }).head("${s.url}/get")!!
            assertTrue(s.seen.all { it[0].startsWith("HEAD ") })
            assertEquals("report 2026.pdf", DownloadNames.resolve("${s.url}/get", LinkDownload.disposition("${s.url}/get", info), info.mime))
        }
    }
    @Test fun theServersOwnNameWins() {
        val said = "attachment; filename=\"a.zip\""
        assertEquals(said, LinkDownload.disposition("https://a.com/x", PageFetch.Info("https://b.com/y", said, null, -1)))
        assertNull(LinkDownload.disposition("https://a.com/x", PageFetch.Info("https://a.com/x", null, null, -1)))
        assertNull(LinkDownload.disposition("https://a.com/x", null))
    }

    @Test fun sharedNamesAreNeverPaths() {
        for (hostile in listOf("https://a.com/..%2F..%2Fshared_prefs%2Fx.xml", "https://a.com/%2e%2e", "https://a.com/..", "https://a.com/%00.png",
            "https://a.com/.hidden", "https://a.com/" + "\u00e9".repeat(300), "data:image/png;base64,AAAA", "https://a.com/")) {
            val n = ImageShare.fileName(hostile, "image/png")
            assertTrue(n, n.endsWith(".png") && '/' !in n && '\\' !in n && !n.startsWith(".") && ".." !in n && n.toByteArray().size <= 200)
        }
        assertEquals("cat.jpg", ImageShare.fileName("https://a.com/p/cat.php?x=1#y", "image/jpeg"))
        assertEquals("evilgnp.png", ImageShare.fileName("https://a.com/evil%E2%80%AEgnp.exe", "image/png"))
    }
    @Test fun onlyImageTypesCount() {
        assertEquals("image/svg+xml", ImageShare.imageMime("IMAGE/SVG+XML; charset=utf-8"))
        for (bad in listOf(null, "", "text/html", "image/", "image/x y", "application/image")) assertNull(bad, ImageShare.imageMime(bad))
    }
    @Test fun dataImagesAreDecodedUpToTheCap() {
        assertEquals(3, ImageShare.fromData("data:image/png;base64,AAAA")!!.bytes.size)
        assertNull(ImageShare.fromData("data:image/png;base64,AAAA", cap = 2))
        assertNull(ImageShare.fromData("data:text/html,<p>"))
        assertNull(ImageShare.fromData("data:image/png;base64,!!!!"))
    }

    @Test fun aTabThatBlocksThirdPartyCookiesSendsNoneAcrossSitesOnAnyHop() {
        lateinit var first: Server
        Server { if (it == "/b") moved("${first.url}/c.png") else ok("image/png", "PNG") }.use { other ->
            val otherUrl = other.url.replace("127.0.0.1", "localhost") // another site, the same machine
            Server { if (it == "/a.png") moved("$otherUrl/b") else ok("image/png", "PNG") }.use { s ->
                first = s
                PageFetch("UA", "${s.url}/page", ImageShare.cookies("${s.url}/page", true) { "c=1" }).image("${s.url}/a.png", ByteArrayOutputStream())
                assertEquals("c=1", s.header(0, "Cookie"))
                assertNull("the other site's hop", other.header(0, "Cookie"))
                assertEquals("back on the page's site", "c=1", s.header(1, "Cookie"))
            }
        }
    }

    @Test fun sameSiteHostsKeepTheirCookiesAndATabThatAllowsThemIsUnchanged() {
        val jar: (String) -> String? = { "c=1" }
        val blocking = ImageShare.cookies("https://www.example.co.uk/page", true, jar)
        assertEquals("c=1", blocking("https://img.example.co.uk/a.png"))
        assertNull(blocking("https://other.co.uk/a.png"))
        assertNull(blocking("not an address"))
        assertNull(ImageShare.cookies("about:blank", true, jar)("https://example.com/a.png"))
        assertEquals("c=1", ImageShare.cookies("https://example.com/", false, jar)("https://tracker.test/a.png"))
    }
}
