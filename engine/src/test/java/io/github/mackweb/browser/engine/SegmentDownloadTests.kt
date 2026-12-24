package io.github.mackweb.browser.engine

import java.net.ServerSocket
import java.net.Socket
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

class SegmentPlanTest {
    private val mb = 1024L * 1024

    @Test fun createCutsEqualRangesThatTileTheFile() {
        val p = SegmentPlan.create(20 * mb, 8)
        assertEquals(8, p.segmentCount); assertTrue(p.isConsistent()); assertFalse(p.isComplete)
    }
    @Test fun smallFilesGetFewerRangesThanThreads() {
        assertEquals(1, SegmentPlan.create(1 * mb, 8).segmentCount)
        assertEquals(2, SegmentPlan.create(5 * mb, 8).segmentCount)
    }
    @Test fun idleWorkerStealsHalfOfTheBiggestRemainingRange() {
        val p = SegmentPlan.create(20 * mb, 2)
        val a = p.acquire()!!; val b = p.acquire()!!
        assertEquals(2, p.segmentCount)
        p.reserve(a, (9 * mb).toInt()); p.wrote(a, (9 * mb).toInt())   // a has 1 MB left (> minChunk is false)
        val c = p.acquire()!!                                          // steals from b: 10 MB left
        assertEquals(3, p.segmentCount); assertTrue(p.isConsistent())
        assertEquals(b.end, c.start); assertEquals(5 * mb, c.end - c.start)
    }
    @Test fun noStealWhenRemainingIsWithinTheFloor() {
        val p = SegmentPlan.create(4 * mb, 2)           // 2 x 2 MB
        p.acquire(); p.acquire()
        assertNull(p.acquire())
    }
    @Test fun reserveNeverGrantsPastASplitEnd() {
        val p = SegmentPlan.create(20 * mb, 1)
        val a = p.acquire()!!
        val b = p.acquire()!!                            // steals the upper half
        val grant = p.reserve(a, (15 * mb).toInt())
        assertEquals(b.start - a.start, grant.toLong())
        assertEquals(0, p.reserve(a, 10))
    }
    @Test fun releaseRewindsToWhatWasWritten() {
        val p = SegmentPlan.create(8 * mb, 1); val a = p.acquire()!!
        p.reserve(a, 1000); p.wrote(a, 400); p.release(a)
        assertEquals(a.start + 400, a.reserved); assertFalse(a.owned)
        assertSame(a, p.acquire())
    }
    @Test fun parallelWorkersFillEveryByteExactlyOnce() {
        val total = 12 * mb; val p = SegmentPlan.create(total, 3)
        val bytes = java.util.concurrent.atomic.AtomicLongArray(1)
        val hits = ByteArray(total.toInt())
        val ts = (0 until 8).map { Thread {
            while (true) {
                val s = p.acquire() ?: return@Thread
                while (true) { val at = s.written; val g = p.reserve(s, 64 * 1024); if (g == 0) break; for (i in 0 until g) synchronized(hits) { hits[(at + i).toInt()]++ }; p.wrote(s, g); bytes.addAndGet(0, g.toLong()) }
                p.finish(s)
            }
        }.also { it.start() } }
        ts.forEach { it.join() }
        assertTrue(p.verifyComplete()); assertEquals(total, bytes.get(0)); assertTrue(hits.all { it.toInt() == 1 })
    }
    @Test fun stateRoundTripsAndRejectsDamage() {
        val p = SegmentPlan.create(10 * mb, 4); val a = p.acquire()!!; p.reserve(a, 77); p.wrote(a, 77)
        val enc = PlanState("https://h/f", p.total, "\"e1\"", p.view()).encode()
        val d = PlanState.decode(enc)!!
        assertEquals("https://h/f", d.url); assertEquals("\"e1\"", d.validator); assertEquals(4, d.segments.size)
        val r = SegmentPlan.restore(d.total, SegmentPlan.DEFAULT_MIN_CHUNK, d.segments)
        assertEquals(77L, r.downloaded); assertTrue(r.isConsistent())
        assertNull(PlanState.decode("garbage")); assertNull(PlanState.decode(enc.replace("mdx-seg-1", "x")))
        assertNull(PlanState.decode("mdx-seg-1\nu\n10\n\n1,2\n"))
    }
    @Test fun probeDecisions() {
        assertTrue(RangeProbe.fromHead(200, "bytes", 100, "e", null)!!.rangeOk)
        assertNull(RangeProbe.fromHead(405, null, -1, null, null)); assertNull(RangeProbe.fromHead(200, null, 100, null, null))
        assertFalse(RangeProbe.fromHead(200, "none", 100, null, null)!!.rangeOk)
        val r = RangeProbe.fromRangeZero(206, "bytes 0-0/12345", 1, "e", null); assertTrue(r.rangeOk); assertEquals(12345L, r.total)
        assertFalse(RangeProbe.fromRangeZero(200, null, 999, null, "lm").rangeOk)
    }
    @Test fun throttleBackoffWalksDownToOne() {
        assertEquals(listOf(8, 4, 2, 1, 1), listOf(16, 8, 4, 2, 1).map { ThreadPolicy.backoff(it) })
        val h = HostBackoff(); assertEquals(16, h.limit("a", 16)); h.slowDown("a", 8); assertEquals(4, h.limit("a", 16)); assertEquals(16, h.limit("b", 16))
    }

    @Test fun hostLimitExpiresSoLaterDownloadsGetTheirConnectionsBack() {
        var now = 0L
        val h = HostBackoff({ now }, 60_000)
        h.slowDown("a", 16); h.slowDown("a", 8)
        assertEquals(4, h.limit("a", 16))
        now = 59_999; assertEquals(4, h.limit("a", 16))
        now = 60_000; assertEquals(16, h.limit("a", 16))
        // a fresh throttle after expiry starts from the connection count in use then, not from the stale limit
        assertEquals(8, h.slowDown("a", 16)); assertEquals(8, h.limit("a", 16))
    }
    @Test fun refreshAcceptsOnlyTheSameFile() {
        assertTrue(ThreadPolicy.sameFile(100, "\"a\"", 100, "\"a\"")); assertTrue(ThreadPolicy.sameFile(100, null, 100, "\"z\""))
        assertFalse(ThreadPolicy.sameFile(100, "\"a\"", 100, "\"b\"")); assertFalse(ThreadPolicy.sameFile(100, null, 101, null))
        assertTrue(ThreadPolicy.isExpired(410)); assertFalse(ThreadPolicy.isExpired(500))
    }
}

class SegmentDownloaderTest {
    private val data = ByteArray(3 * 1024 * 1024 + 12345) { ((it * 31) xor (it ushr 8)).toByte() }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val servers = ArrayList<ServerSocket>()
    private val tmp = File.createTempFile("segdl", "").let { it.delete(); it.mkdirs(); it }
    @After fun stop() { servers.forEach { runCatching { it.close() } }; tmp.deleteRecursively() }

    private class Cfg(var ranges: Boolean = true, var etag: String = "\"v1\"", var head: Boolean = true, var delayMs: Long = 0, var throttleFirst: Int = 0, var expired: Boolean = false, var stallFirst: Int = 0)
    private val rangeHits = AtomicInteger(0)
    private val requestedBytes = java.util.concurrent.atomic.AtomicLong(0)
    private val stalled = AtomicInteger(0)

    /** A tiny HTTP/1.1 server on a plain socket (the Android unit-test classpath has no com.sun.net.httpserver). One request per connection. */
    private fun serve(cfg: Cfg): String {
        val ss = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")); servers += ss
        Thread { while (!ss.isClosed) { val c = try { ss.accept() } catch (_: Exception) { return@Thread }; Thread { runCatching { handle(c, cfg) }; runCatching { c.close() } }.start() } }.also { it.isDaemon = true; it.start() }
        return "http://127.0.0.1:${ss.localPort}/f"
    }
    private fun handle(c: Socket, cfg: Cfg) {
        val rd = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val line = rd.readLine() ?: return; val method = line.substringBefore(' ')
        val h = HashMap<String, String>()
        while (true) { val l = rd.readLine() ?: break; if (l.isEmpty()) break; h[l.substringBefore(':').lowercase()] = l.substringAfter(':').trim() }
        val out = c.getOutputStream()
        fun head(code: Int, msg: String, extra: Map<String, String>, len: Long) {
            val sb = StringBuilder("HTTP/1.1 $code $msg\r\n"); extra.forEach { (k, v) -> sb.append("$k: $v\r\n") }
            if (len >= 0) sb.append("Content-Length: $len\r\n"); sb.append("Connection: close\r\n\r\n"); out.write(sb.toString().toByteArray()); out.flush()
        }
        fun base(): MutableMap<String, String> = linkedMapOf("ETag" to cfg.etag).also { if (cfg.ranges) it["Accept-Ranges"] = "bytes" }
        fun pump(from: Int, to: Int) { var i = from; while (i < to) { val n = minOf(32 * 1024, to - i); out.write(data, i, n); out.flush(); i += n; if (cfg.delayMs > 0) Thread.sleep(cfg.delayMs) } }
        fun all() { head(200, "OK", base(), data.size.toLong()); pump(0, data.size) }
        if (cfg.expired) { head(403, "Forbidden", emptyMap(), 0); return }
        if (method == "HEAD") { if (!cfg.head) head(405, "No", emptyMap(), 0) else head(200, "OK", base(), data.size.toLong()); return }
        val range = h["range"]
        if (range != null && cfg.ranges) {
            if (cfg.throttleFirst > 0 && !range.startsWith("bytes=0-0") && rangeHits.incrementAndGet() <= cfg.throttleFirst) { head(429, "Slow", mapOf("Retry-After" to "1"), 0); return }
            if (cfg.stallFirst > 0 && !range.startsWith("bytes=0-0") && stalled.incrementAndGet() <= cfg.stallFirst) { Thread.sleep(30_000); return } // accepts, then goes silent
            val ifr = h["if-range"]; if (ifr != null && ifr != cfg.etag) { all(); return }
            val m = Regex("bytes=(\\d+)-(\\d*)").find(range)!!; val a = m.groupValues[1].toInt(); val b = m.groupValues[2].ifEmpty { null }?.toInt() ?: (data.size - 1)
            requestedBytes.addAndGet((b - a + 1).toLong()); head(206, "Partial", base().also { it["Content-Range"] = "bytes $a-$b/${data.size}" }, (b - a + 1).toLong()); pump(a, b + 1)
        } else all()
    }

    private fun dl(url: String, threads: Int = 8, backoff: HostBackoff = HostBackoff(), id: String = "a", minChunk: Long = 128 * 1024, stallMs: Long = 5_000, rampMs: Long = 1_200, chunk: Long = 4L * 1024 * 1024) =
        SegmentDownloader(url, File(tmp, "$id.part"), File(tmp, "$id.seg"), "ua", null, { null }, { _, _ -> }, threads, backoff, minChunk = minChunk, saveEveryMs = 100, stallMs = stallMs, rampMs = rampMs, requestChunk = chunk)
    private fun out(id: String = "a") = File(tmp, "$id.part").readBytes()

    @Test fun rangeServerDownloadsAcrossThreadsBitForBit() {
        val d = dl(serve(Cfg())); val r = d.run()
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, r.outcome); assertFalse(d.usedSingleStream)
        assertEquals(sha(data), sha(out())); assertFalse(File(tmp, "a.seg").exists())
    }
    @Test fun headRefusedFallsBackToRangeZeroProbe() {
        val d = dl(serve(Cfg(head = false))); assertEquals(HttpDownloadJob.Outcome.COMPLETED, d.run().outcome)
        assertFalse(d.usedSingleStream); assertEquals(sha(data), sha(out()))
    }
    @Test fun serverWithoutRangesFallsBackToOneStream() {
        val d = dl(serve(Cfg(ranges = false))); val r = d.run()
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, r.outcome); assertTrue(d.usedSingleStream); assertEquals(sha(data), sha(out()))
    }
    @Test fun changedFileMidResumeRestartsFromZero() {
        val cfg = Cfg(delayMs = 40); val url = serve(cfg)
        val d1 = dl(url); val t = Thread { d1.run() }; t.start(); Thread.sleep(250); d1.pause(); t.join()
        assertTrue(File(tmp, "a.seg").exists())
        cfg.etag = "\"v2\"" // the file changed on the server
        val d2 = dl(url); val r = d2.run()
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, r.outcome); assertTrue(d2.restartedFromZero); assertEquals(sha(data), sha(out()))
    }
    @Test fun tooManyRequestsStepDownThenFinish() {
        val h = HostBackoff(); val d = dl(serve(Cfg(throttleFirst = 6)), threads = 8, backoff = h)
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, d.run().outcome)
        assertTrue("threads were lowered", h.limit("127.0.0.1", 8) < 8); assertEquals(sha(data), sha(out()))
    }
    @Test fun pauseThenResumeContinuesFromSavedOffsets() {
        val url = serve(Cfg(delayMs = 40)); val d1 = dl(url)
        val t = Thread { d1.run() }; t.start(); Thread.sleep(250); d1.pause(); t.join()
        val st = PlanState.load(File(tmp, "a.seg"))!!
        val kept = st.segments.sumOf { it.written - it.start }
        assertTrue("partial progress saved", kept > 0 && kept < data.size)
        val d2 = dl(url); val r = d2.run()
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, r.outcome); assertFalse(d2.restartedFromZero); assertEquals(sha(data), sha(out()))
    }
    @Test fun expiredLinkFailsWithTheHttpCodeAndKeepsNothingBroken() {
        val d = dl(serve(Cfg(expired = true))); val r = d.run()
        assertEquals(HttpDownloadJob.Outcome.FAILED, r.outcome); assertTrue(r.message.contains("403"))
    }
    @Test fun refreshedLinkResumesTheSamePlan() {
        val url1 = serve(Cfg(delayMs = 40)); val d1 = dl(url1)
        val t = Thread { d1.run() }; t.start(); Thread.sleep(250); d1.pause(); t.join()
        val st = PlanState.load(File(tmp, "a.seg"))!!
        // a different link (new host/port) for the same file: swap the url in the saved state, keep every offset
        val url2 = serve(Cfg())
        assertTrue(ThreadPolicy.sameFile(st.total, st.validator, data.size.toLong(), "\"v1\""))
        PlanState.save(File(tmp, "a.seg"), PlanState(url2, st.total, st.validator, st.segments))
        val d2 = dl(url2); assertEquals(HttpDownloadJob.Outcome.COMPLETED, d2.run().outcome); assertEquals(sha(data), sha(out()))
    }
    @Test fun silentConnectionsAreDroppedAndRetriedInsteadOfWaitingForTheReadTimeout() {
        // the first 3 ranged requests are accepted and then never answered; without the watchdog each would hold its range for the whole read timeout
        val t0 = System.currentTimeMillis()
        val d = dl(serve(Cfg(stallFirst = 3)), threads = 4, stallMs = 400); val r = d.run()
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, r.outcome); assertEquals(sha(data), sha(out()))
        assertTrue("finished well inside the 12 s read timeout, took ${System.currentTimeMillis() - t0} ms", System.currentTimeMillis() - t0 < 8_000)
    }
    @Test fun boundedRequestsMeanSplitsDoNotMakeTheServerSendBytesThatAreThrownAway() {
        requestedBytes.set(0)
        val d = dl(serve(Cfg(delayMs = 3)), threads = 8, rampMs = 100, minChunk = 128 * 1024, chunk = 256 * 1024)
        val r = d.run()
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, r.outcome); assertEquals(sha(data), sha(out()))
        val asked = requestedBytes.get()
        assertTrue("asked the server for $asked bytes for a ${data.size} byte file", asked <= data.size * 1.05)
    }
    @Test fun connectionsRampUpWhenEachOneIsSlowAndNeverPassTheCap() {
        val d = dl(serve(Cfg(delayMs = 25)), threads = 4, rampMs = 200)
        var peak = 0; val t = Thread { while (!Thread.currentThread().isInterrupted) { peak = maxOf(peak, d.activeThreads); try { Thread.sleep(20) } catch (_: InterruptedException) { return@Thread } } }; t.start()
        val r = d.run(); t.interrupt(); t.join()
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, r.outcome); assertEquals(sha(data), sha(out()))
        assertTrue("climbed past one connection, peak $peak", peak >= 2); assertTrue("never above the cap, peak $peak", peak <= 4)
    }
    @Test fun oneThreadStillWorks() {
        val d = dl(serve(Cfg()), threads = 1); assertEquals(HttpDownloadJob.Outcome.COMPLETED, d.run().outcome); assertEquals(sha(data), sha(out()))
    }
}

class DownloadNotifierTest {
    @Test fun lineShowsThreadsSpeedPercentAndEta() {
        val s = DownloadNotifier.Summary(1, 0, 5_000_000L, 20_000_000L, 2_000_000.0, 8, 1)
        val l = DownloadNotifier.line(s)
        assertTrue(l, l.startsWith("8\u00D7 \u00B7 2.00 MB/s \u00B7 25% \u00B7 7s left"))
    }
    @Test fun etaFormats() {
        assertEquals("", DownloadNotifier.eta(100, 0.0)); assertEquals("1m 30s left", DownloadNotifier.eta(900, 10.0)); assertEquals("1h 0m left", DownloadNotifier.eta(36000, 10.0))
    }
    @Test fun titleAndQueue() {
        assertEquals("Downloading 3 files", DownloadNotifier.title(DownloadNotifier.Summary(3, 0, 0, 0, 0.0, 0, 3)))
        assertEquals("Starting\u2026", DownloadNotifier.line(DownloadNotifier.Summary(1, 0, 0, -1, 0.0, 0, 0)))
        assertTrue(DownloadNotifier.line(DownloadNotifier.Summary(1, 2, 1, 10, 0.0, 4, 1)).endsWith("2 waiting"))
    }
}
