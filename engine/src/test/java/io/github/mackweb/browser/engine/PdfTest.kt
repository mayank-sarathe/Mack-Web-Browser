package io.github.mackweb.browser.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket

class PdfTest {
    private fun opens(url: String = "https://a.example/x.pdf", cd: String? = null, mime: String? = "application/pdf", length: Long = -1, enabled: Boolean = true) =
        PdfRouting.opensInMack(enabled, url, cd, mime, length)

    @Test fun onlyInlineWebPdfsOpenInMack() {
        assertTrue(opens())
        assertTrue(opens(url = "http://a.example/get?id=3", cd = "inline; filename=\"r.pdf\""))
        assertTrue(opens(mime = "application/octet-stream"))
        assertTrue(opens(mime = null, url = "https://a.example/x.PDF?sig=1"))
        assertFalse(opens(mime = "application/octet-stream", url = "https://a.example/x.zip"))
        assertFalse(opens(mime = "text/html"))
        assertFalse(opens(cd = "Attachment; filename=x.pdf"))
        assertFalse(opens(url = "blob:https://a.example/1"))
        assertFalse(opens(url = "data:application/pdf;base64,AAAA"))
        assertFalse(opens(length = PdfRouting.MAX_BYTES + 1))
        assertFalse(opens(enabled = false))
    }

    @Test fun thePdfMarkIsLookedForAtTheStartOnly() {
        assertTrue(PdfRouting.isPdf("%PDF-1.7\n".toByteArray()))
        assertTrue(PdfRouting.isPdf("\n\n%PDF-1.4".toByteArray()))
        assertFalse(PdfRouting.isPdf("<html>".toByteArray()))
        assertFalse(PdfRouting.isPdf("%PD".toByteArray()))
        assertFalse(PdfRouting.isPdf((" ".repeat(2000) + "%PDF-1.7").toByteArray()))
        assertFalse(PdfRouting.isPdf("%PDF-1.7".toByteArray(), 3))
    }

    @Test fun pagePicturesStayWithinTheLimits() {
        assertEquals(1000 to 1415, PdfRouting.renderSize(595, 842, 1000))
        val (w, h) = PdfRouting.renderSize(595, 842, 8000)
        assertTrue(w.toLong() * h <= PdfRouting.MAX_PIXELS)
        val (thinW, tallH) = PdfRouting.renderSize(10, 10_000, 2000)
        assertTrue(thinW >= 1 && tallH <= 8192)
        assertEquals(1 to 1, PdfRouting.renderSize(0, 0, 0))
    }

    @Test fun pagesAreStackedAndTheVisibleOnesFound() {
        val l = PdfLayout(listOf(100 to 200, 100 to 100, 200 to 100), 100f, 10f)
        assertEquals(listOf(0f, 210f, 320f), l.tops.toList())
        assertEquals(370f, l.height, 0f)
        assertEquals(0..0, l.visible(0f, 100f))
        assertEquals(0..1, l.visible(150f, 250f))
        assertEquals(1..2, l.visible(205f, 900f))
        assertEquals(2, l.pageAt(9999f))
        assertTrue(PdfLayout(emptyList(), 100f, 10f).visible(0f, 100f).isEmpty())
    }

    /** A small local server: each path has one canned answer and the Cookie header it was asked with is kept. */
    private class Server : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val base = "http://127.0.0.1:${socket.localPort}"
        val cookies = ArrayList<String?>()
        private val answers = HashMap<String, Pair<String, ByteArray>>()

        fun answer(path: String, status: String, body: ByteArray, header: String = "") {
            answers[path] = "HTTP/1.1 $status\r\n${header}Content-Length: ${body.size}\r\nConnection: close\r\n\r\n" to body
        }

        init {
            Thread {
                while (true) {
                    val client = try { socket.accept() } catch (_: Exception) { break }
                    try {
                        client.use { c ->
                            val input = c.getInputStream().bufferedReader()
                            val path = input.readLine().split(' ')[1]
                            var cookie: String? = null
                            while (true) { val line = input.readLine(); if (line.isNullOrEmpty()) break; if (line.startsWith("Cookie:", true)) cookie = line.substringAfter(':').trim() }
                            synchronized(cookies) { cookies += cookie }
                            val (head, body) = answers.getValue(path)
                            c.getOutputStream().apply { write(head.toByteArray()); write(body); flush() }
                        }
                    } catch (_: Exception) {} // the fetch closes early when it refuses a file
                }
            }.apply { isDaemon = true }.start()
        }

        override fun close() = socket.close()
    }

    @Test fun aPdfIsFetchedThroughARedirectWithEachAddressGettingItsOwnCookies() = Server().use { server ->
        val pdf = ("%PDF-1.7\n" + "x".repeat(90_000)).toByteArray()
        server.answer("/go", "302 Found", ByteArray(0), "Location: /file\r\n")
        server.answer("/file", "200 OK", pdf)
        val out = ByteArrayOutputStream()
        assertTrue(PdfFetch("${server.base}/go", "ua", { "at=${it.substringAfterLast('/')}" }, null).run(out))
        assertArrayEquals(pdf, out.toByteArray())
        assertEquals(listOf<String?>("at=go", "at=file"), server.cookies)
    }

    @Test fun anythingElseIsRefused() = Server().use { server ->
        server.answer("/page", "200 OK", "<html>sign in</html>".toByteArray())
        server.answer("/gone", "404 Not Found", "%PDF-".toByteArray())
        server.answer("/big", "200 OK", ("%PDF-" + "x".repeat(5000)).toByteArray())
        server.answer("/loop", "302 Found", ByteArray(0), "Location: /loop\r\n")
        fun fetch(path: String) = ByteArrayOutputStream().let { out -> PdfFetch(server.base + path, null, { null }, null, 1000).run(out) to out.size() }
        assertEquals(false to 0, fetch("/page"))
        assertEquals(false to 0, fetch("/gone"))
        assertEquals(false to 0, fetch("/big"))
        assertEquals(false to 0, fetch("/loop"))
        assertFalse(PdfFetch("ftp://a.example/x.pdf", null, { null }, null).run(ByteArrayOutputStream()))
        assertFalse(PdfFetch("${server.base}/big", null, { null }, null).apply { canceled = true }.run(ByteArrayOutputStream()))
    }
}
