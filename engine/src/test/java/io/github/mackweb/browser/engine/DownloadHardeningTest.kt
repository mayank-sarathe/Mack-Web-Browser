package io.github.mackweb.browser.engine

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket

/** Downloads against a hostile or unlucky world: changed files, full disks, insecure redirects, early Pause and Cancel. */
class DownloadHardeningTest {
    private val data = ByteArray(600_000) { (it * 17 + it / 11).toByte() }
    private val servers = ArrayList<ServerSocket>()
    private val tmp = File.createTempFile("dlhard", "").let { it.delete(); it.mkdirs(); it }
    @After fun stop() { servers.forEach { runCatching { it.close() } }; tmp.deleteRecursively() }

    private class Reply(val status: String, val headers: Map<String, String> = emptyMap(), val body: ByteArray = ByteArray(0))

    /** One request per connection; [answer] gets the method and the lower-cased request headers. */
    private fun serve(delayMs: Long = 0, answer: (String, Map<String, String>) -> Reply): String {
        val ss = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")); servers += ss
        fun handle(c: Socket) {
            val r = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val method = (r.readLine() ?: return).substringBefore(' ')
            val h = HashMap<String, String>()
            while (true) { val l = r.readLine(); if (l.isNullOrEmpty()) break; h[l.substringBefore(':').lowercase()] = l.substringAfter(':').trim() }
            val reply = answer(method, h)
            val out = c.getOutputStream()
            val head = StringBuilder("HTTP/1.1 ${reply.status}\r\n")
            reply.headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
            if ("Content-Length" !in reply.headers) head.append("Content-Length: ${reply.body.size}\r\n")
            out.write(head.append("Connection: close\r\n\r\n").toString().toByteArray())
            if (method != "HEAD") { var i = 0; while (i < reply.body.size) { val n = minOf(16 * 1024, reply.body.size - i); out.write(reply.body, i, n); out.flush(); i += n; if (delayMs > 0) Thread.sleep(delayMs) } }
        }
        Thread { while (!ss.isClosed) { val c = try { ss.accept() } catch (_: Exception) { return@Thread }; Thread { runCatching { handle(c) }; runCatching { c.close() } }.start() } }.also { it.isDaemon = true; it.start() }
        return "http://127.0.0.1:${ss.localPort}/f"
    }

    private fun ranged(etag: String): (String, Map<String, String>) -> Reply = { _, h ->
        val m = h["range"]?.let { Regex("bytes=(\\d+)-(\\d*)").find(it) }
        val common = mapOf("ETag" to etag, "Accept-Ranges" to "bytes")
        if (m == null) Reply("200 OK", common, data) else {
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].ifEmpty { null }?.toInt() ?: (data.size - 1)
            if (a >= data.size) Reply("416 No", mapOf("Content-Range" to "bytes */${data.size}"))
            else Reply("206 Partial", common + ("Content-Range" to "bytes $a-$b/${data.size}"), data.copyOfRange(a, b + 1))
        }
    }

    @Test fun anHttpsAddressIsNeverFollowedToPlainHttp() {
        try { HttpHops.next("https://a.example/f", "http://a.example/f"); fail("followed the downgrade") } catch (_: IOException) {}
        assertEquals("https://b.example/f", HttpHops.next("http://a.example/f", "https://b.example/f"))
        assertEquals("http://b.example/f", HttpHops.next("http://a.example/f", "http://b.example/f"))
        assertEquals("https://a.example/g", HttpHops.next("https://a.example/f", "/g"))
    }

    @Test fun theRefererIsThePagesOriginOnly() {
        val page = "https://user:pw@site.example/reset?token=abc#x"
        assertEquals("https://site.example/", HttpHops.referer(page, "https://cdn.example/f"))
        assertEquals("https://site.example:8443/", HttpHops.referer("https://site.example:8443/a", "https://cdn.example/f"))
        assertEquals("http://site.example/", HttpHops.referer("http://site.example:80/a", "https://cdn.example/f"))
        assertNull("nothing from https to http", HttpHops.referer(page, "http://cdn.example/f"))
        assertNull(HttpHops.referer("about:blank", "https://cdn.example/f"))
        assertNull(HttpHops.referer("data:text/html,hi", "https://cdn.example/f"))
        assertNull(HttpHops.referer(null, "https://cdn.example/f"))
    }

    @Test fun aPauseOrCancelBeforeRunStillCounts() {
        fun single() = HttpDownloadJob("http://127.0.0.1:9/f", File(tmp, "a.part"), "ua", { null }, { _, _ -> })
        fun segmented() = SegmentDownloader("http://127.0.0.1:9/f", File(tmp, "b.part"), File(tmp, "b.seg"), "ua", null, { null }, { _, _ -> }, 4)
        for (job in listOf<DownloadJob>(single(), segmented())) { job.pause(); assertEquals(HttpDownloadJob.Outcome.PAUSED, job.run().outcome) }
        for (job in listOf<DownloadJob>(single(), segmented())) { job.cancel(); job.pause(); assertEquals("Cancel wins", HttpDownloadJob.Outcome.CANCELED, job.run().outcome) }
    }

    @Test fun aChangedFileBehindAWeakEtagIsNotStitched() {
        val part = File(tmp, "w.part").apply { writeBytes(ByteArray(1000) { 7 }) }   // the start of the old version
        val job = HttpDownloadJob(serve(answer = ranged("W/\"v2\"")), part, "ua", { null }, { _, _ -> }, validator = "W/\"v1\"", total = data.size.toLong())
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, job.run().outcome)
        assertArrayEquals(data, part.readBytes())
    }

    @Test fun aFullSizeFileOfZerosIsNotTakenForAFinishedDownload() {
        val part = File(tmp, "z.part").apply { writeBytes(ByteArray(data.size)) }
        val job = HttpDownloadJob(serve(answer = ranged("\"v1\"")), part, "ua", { null }, { _, _ -> }, validator = "\"v1\"", total = data.size.toLong())
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, job.run().outcome)
        assertArrayEquals(data, part.readBytes())
    }

    @Test fun nothingIsDownloadedAgainWhenThe416NamesTheSameVersion() {
        val part = File(tmp, "s.part").apply { writeBytes(data) }
        val url = serve { _, _ -> Reply("416 No", mapOf("Content-Range" to "bytes */${data.size}", "ETag" to "\"v1\"")) }
        val job = HttpDownloadJob(url, part, "ua", { null }, { _, _ -> }, validator = "\"v1\"", total = data.size.toLong())
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, job.run().outcome)
        assertArrayEquals(data, part.readBytes())
    }

    @Test fun aRuntimeExceptionInASegmentWorkerFailsTheDownloadInsteadOfTheApp() {
        val d = SegmentDownloader(serve(answer = ranged("\"v1\"")), File(tmp, "r.part"), File(tmp, "r.seg"), "ua", null,
            { require(!Thread.currentThread().name.startsWith("mdx-seg-")) { "bad cookie" }; null }, { _, _ -> }, 4, minChunk = 64 * 1024)
        assertEquals(HttpDownloadJob.Outcome.FAILED, d.run().outcome)
    }

    @Test fun aCancelledJobDoesNotWriteItsPlanBack() {
        val plan = File(tmp, "c.seg")
        lateinit var d: SegmentDownloader
        d = SegmentDownloader(serve(delayMs = 40, answer = ranged("\"v1\"")), File(tmp, "c.part"), plan, "ua", null, { null }, { done, _ -> if (done > 0) { d.cancel(); plan.delete() } }, 1, saveEveryMs = 0)
        assertEquals(HttpDownloadJob.Outcome.CANCELED, d.run().outcome)
        assertFalse(plan.exists())
    }

    @Test fun theDownloadIsAskedAboutWhenItIsNotInFrontOrComesAgainAtOnce() {
        assertTrue(DownloadConsent.mustAsk(askWhere = true, inFront = true, lastAutomatic = null, now = 0))
        assertFalse(DownloadConsent.mustAsk(askWhere = false, inFront = true, lastAutomatic = null, now = 0))
        assertTrue(DownloadConsent.mustAsk(askWhere = false, inFront = false, lastAutomatic = null, now = 0))
        assertTrue(DownloadConsent.mustAsk(askWhere = false, inFront = true, lastAutomatic = 1_000, now = 2_000))
        assertFalse(DownloadConsent.mustAsk(askWhere = false, inFront = true, lastAutomatic = 1_000, now = 1_000 + DownloadConsent.REPEAT_MS))
    }

    @Test fun onlyFilesOfForgottenDownloadsAreLeftovers() {
        val files = listOf("1.part", "1.seg", "2.part", "2.seg", "2.seg.tmp", "2.done", "notes.txt", "x.part")
        assertEquals(listOf("2.part", "2.seg", "2.seg.tmp", "2.done"), DownloadLeftovers.orphans(files, setOf(1L)))
    }

    @Test fun aRowWaitingForTheNetworkSaysSo() {
        assertEquals("Waiting for network \u00B7 58% left", DownloadFlyoutText.line(DownloadStage.PAUSED, 42, 100, 0.0, 0, "Waiting for network"))
        assertEquals("Paused \u00B7 58% left", DownloadFlyoutText.line(DownloadStage.PAUSED, 42, 100, 0.0, 0, "HTTP 500"))
    }

    @Test fun aDownloadNobodyTouchedForIsAsked() {
        org.junit.Assert.assertTrue(DownloadConsent.mustAsk(false, true, null, 0L, used = false))
        org.junit.Assert.assertFalse(DownloadConsent.mustAsk(false, true, null, 0L, used = true))
        val gate = ExternalLinks.AskGate()
        org.junit.Assert.assertFalse(gate.touchedRecently(1_000L))
        gate.touched(1_000L)
        org.junit.Assert.assertTrue(gate.touchedRecently(1_000L + ExternalLinks.AskGate.RECENT_TOUCH_MS))
        org.junit.Assert.assertFalse(gate.touchedRecently(1_001L + ExternalLinks.AskGate.RECENT_TOUCH_MS))
    }
}
