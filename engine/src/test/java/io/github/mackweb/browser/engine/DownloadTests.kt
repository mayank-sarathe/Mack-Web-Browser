package io.github.mackweb.browser.engine

import java.io.File
import java.net.ServerSocket
import java.net.Socket
import org.junit.Assert.*
import org.junit.Test

class DataUrlTest {
    @Test fun decodesBase64() { val d = DataUrl.decode("data:text/csv;base64,YSxiCjEsMg==")!!; assertEquals("text/csv", d.mime); assertEquals("a,b\n1,2", String(d.bytes)) }
    @Test fun decodesPercentEncodedText() { val d = DataUrl.decode("data:text/plain;charset=utf-8,Hello%20W%C3%B6rld%21")!!; assertEquals("Hello Wörld!", String(d.bytes, Charsets.UTF_8)) }
    @Test fun defaultsToTextPlainAndKeepsLiteralPercent() { val d = DataUrl.decode("data:,100%")!!; assertEquals("text/plain", d.mime); assertEquals("100%", String(d.bytes)) }
    @Test fun rejectsBrokenUrls() { assertNull(DataUrl.decode("data:text/plain")); assertNull(DataUrl.decode("https://x/")); assertNull(DataUrl.decode("data:;base64,@@@")) }
}

class DownloadNamesTest {
    @Test fun dispositionWins() = assertEquals("report 1.pdf", DownloadNames.resolve("https://x/y/z.bin", "attachment; filename=\"report 1.pdf\"", "application/pdf"))
    @Test fun extendedDispositionIsDecoded() = assertEquals("résumé.pdf", DownloadNames.resolve("https://x/a", "attachment; filename*=UTF-8''r%C3%A9sum%C3%A9.pdf", null))
    @Test fun urlPathIsUsedAndDecoded() = assertEquals("my file.zip", DownloadNames.resolve("https://x/dl/my%20file.zip?token=1#f", null, "application/zip"))
    @Test fun mimeSuppliesTheExtensionForBlobAndData() { assertEquals("download.pdf", DownloadNames.resolve("blob:https://x/uuid", null, "application/pdf")); assertEquals("download.csv", DownloadNames.resolve("data:text/csv,a", null, "text/csv;charset=utf-8")) }
    @Test fun unsafeCharactersAreReplaced() = assertEquals("a_b_c.txt", DownloadNames.resolve("https://x/", "attachment; filename=\"a/b\\c.txt\"", null))
    @Test fun neverEmptyOrHidden() { assertEquals("download", DownloadNames.resolve("https://x/", null, null)); assertEquals("hidden", DownloadNames.resolve("https://x/", "attachment; filename=\"..hidden\"", null)) }
}

class RangePlanTest {
    @Test fun matchingContentRangeResumes() { val p = RangePlan.decide(100, 206, "bytes 100-999/1000", 900) as RangePlan.Resume; assertEquals(1000, p.total) }
    @Test fun misalignedRangeRestarts() = assertTrue(RangePlan.decide(100, 206, "bytes 0-999/1000", 1000) is RangePlan.Restart)
    @Test fun plain200AfterRangeRestartsFromZero() { val p = RangePlan.decide(100, 200, null, 1000) as RangePlan.Restart; assertEquals(1000, p.total) }
    @Test fun unsatisfiableAtTheEndMeansDone() = assertTrue(RangePlan.decide(1000, 416, "bytes */1000", -1) === RangePlan.AlreadyComplete)
    @Test fun unsatisfiableElsewhereRestarts() = assertTrue(RangePlan.decide(500, 416, "bytes */1000", -1) is RangePlan.Restart)
    @Test fun errorsFail() { assertTrue(RangePlan.decide(0, 403, null, 0) is RangePlan.Fail); assertTrue(RangePlan.decide(0, 404, null, 0) is RangePlan.Fail) }
}

class DownloadStateTest {
    @Test fun controlsFollowTheState() {
        assertTrue(DownloadState.RUNNING.canPause); assertFalse(DownloadState.PAUSED.canPause)
        assertTrue(DownloadState.PAUSED.canResume); assertTrue(DownloadState.FAILED.canResume); assertFalse(DownloadState.COMPLETED.canResume)
        assertTrue(DownloadState.PAUSED.canCancel); assertFalse(DownloadState.COMPLETED.canCancel)
        assertTrue(DownloadState.COMPLETED.isFinished); assertTrue(DownloadState.RUNNING.isActive)
    }
}

class PipChromeTest {
    @Test fun chromeHidesInPipAndComesBack() {
        val s = PipChrome(); assertTrue(s.chromeVisible)
        s.videoPlaying = true; assertTrue(s.shouldAutoEnter && s.canEnter)
        s.onPipChanged(true); assertFalse(s.chromeVisible); assertFalse(s.shouldAutoEnter); assertFalse(s.canEnter)
        s.onPipChanged(false); assertTrue(s.chromeVisible)
    }
    @Test fun fullscreenVideoHidesChromeAndAllowsPipEvenWhenPaused() {
        val s = PipChrome(); s.fullscreenVideo = true
        assertFalse(s.chromeVisible); assertTrue(s.canEnter); assertFalse(s.shouldAutoEnter)
        s.fullscreenVideo = false; assertTrue(s.chromeVisible); assertFalse(s.canEnter)
    }
}

/** A tiny HTTP server: [data] bytes, optional Range support, 40 KB/s-ish throttle, requires cookie "sess=ok". */
private class FileServer(val data: ByteArray, val ranges: Boolean, val throttleMs: Long = 0) {
    val ss = ServerSocket(0); val port get() = ss.localPort
    @Volatile var lastCookie: String? = null; @Volatile var lastRange: String? = null; var hits = 0
    init { Thread { while (true) { val s = try { ss.accept() } catch (_: Exception) { break }; Thread { serve(s) }.start() } }.apply { isDaemon = true }.start() }
    private fun serve(s: Socket) = s.use {
        val r = it.getInputStream().bufferedReader(); val headers = HashMap<String, String>()
        r.readLine() ?: return; hits++
        while (true) { val l = r.readLine(); if (l.isNullOrEmpty()) break; val i = l.indexOf(':'); headers[l.substring(0, i).lowercase()] = l.substring(i + 1).trim() }
        lastCookie = headers["cookie"]; lastRange = headers["range"]
        val out = it.getOutputStream()
        if (headers["cookie"] != "sess=ok") { out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n".toByteArray()); return }
        var start = 0
        val m = headers["range"]?.let { Regex("bytes=(\\d+)-").find(it) }
        if (ranges && m != null) {
            start = m.groupValues[1].toInt()
            out.write("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $start-${data.size - 1}/${data.size}\r\nContent-Length: ${data.size - start}\r\nETag: \"v1\"\r\n\r\n".toByteArray())
        } else out.write("HTTP/1.1 200 OK\r\nContent-Length: ${data.size}\r\nETag: \"v1\"\r\n\r\n".toByteArray())
        try { var i = start; while (i < data.size) { val n = minOf(8192, data.size - i); out.write(data, i, n); out.flush(); i += n; if (throttleMs > 0) Thread.sleep(throttleMs) } } catch (_: Exception) {}
    }
    fun close() = ss.close()
}

class HttpDownloadJobTest {
    private val payload = ByteArray(400_000) { (it * 31 + it / 7).toByte() }
    private fun job(srv: FileServer, f: File, cookie: String? = "sess=ok", progress: (Long, Long) -> Unit = { _, _ -> }) =
        HttpDownloadJob("http://127.0.0.1:${srv.port}/f.bin", f, "TestUA", { cookie }, progress)
    private fun tmp() = File.createTempFile("dlpart", ".part").also { it.delete(); it.deleteOnExit() }

    @Test fun downloadsWithTheProfileCookie() {
        val srv = FileServer(payload, true); val f = tmp()
        val r = job(srv, f).run(); srv.close()
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, r.outcome); assertArrayEquals(payload, f.readBytes()); assertEquals("sess=ok", srv.lastCookie)
    }

    @Test fun withoutTheCookieTheServerSays403() {
        val srv = FileServer(payload, true); val r = job(srv, tmp(), cookie = null).run(); srv.close()
        assertEquals(HttpDownloadJob.Outcome.FAILED, r.outcome); assertTrue(r.message.contains("403"))
    }

    @Test fun pauseKeepsPartialBytesAndResumeUsesRange() {
        val srv = FileServer(payload, true, throttleMs = 4); val f = tmp()
        lateinit var j: HttpDownloadJob
        j = job(srv, f) { done, _ -> if (done > 100_000) j.pause() }
        val first = j.run()
        assertEquals(HttpDownloadJob.Outcome.PAUSED, first.outcome)
        val held = f.length(); assertTrue("partial held, was $held", held in 100_000 until payload.size)
        val second = HttpDownloadJob("http://127.0.0.1:${srv.port}/f.bin", f, "TestUA", { "sess=ok" }, { _, _ -> }, validator = j.validator, total = j.total).run()
        srv.close()
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, second.outcome); assertFalse(second.restarted)
        assertEquals("bytes=$held-", srv.lastRange); assertArrayEquals(payload, f.readBytes())
    }

    @Test fun serverWithoutRangeSupportRestartsCleanly() {
        val srv = FileServer(payload, false, throttleMs = 2); val f = tmp()
        lateinit var j: HttpDownloadJob
        j = job(srv, f) { done, _ -> if (done > 60_000) j.pause() }
        assertEquals(HttpDownloadJob.Outcome.PAUSED, j.run().outcome)
        val r = job(srv, f).run(); srv.close()
        assertEquals(HttpDownloadJob.Outcome.COMPLETED, r.outcome); assertTrue(r.restarted); assertArrayEquals(payload, f.readBytes())
    }

    @Test fun cancelStopsTheJob() {
        val srv = FileServer(payload, true, throttleMs = 3); lateinit var j: HttpDownloadJob
        j = job(srv, tmp()) { done, _ -> if (done > 30_000) j.cancel() }
        assertEquals(HttpDownloadJob.Outcome.CANCELED, j.run().outcome); srv.close()
    }
}

class ByteFormatTest {
    @Test fun sizes() { assertEquals("512 B", ByteFormat.size(512)); assertEquals("1.02 kB", ByteFormat.size(1024)); assertEquals("1.57 MB", ByteFormat.size(1_572_864)); assertEquals("13.0 MB", ByteFormat.size(13_000_000)); assertEquals("100 MB", ByteFormat.size(100_000_000)); assertEquals("383.6 MB".replace("383.6","384"), ByteFormat.size(383_613_057)); assertEquals("1.50 GB", ByteFormat.size(1_500_000_000)); assertEquals("999 B", ByteFormat.size(999)) }
    @Test fun rates() { assertEquals("", ByteFormat.rate(0.0)); assertEquals("102 kB/s", ByteFormat.rate(102_400.0)); assertEquals("4.20 MB/s", ByteFormat.rate(4_200_000.0)) }

    @Test fun speedMeterTracksASteadyTransferWithinFivePercent() {
        val m = SpeedMeter(); var v = 0.0; var bytes = 0L
        for (i in 0..60) { val t = i * 150L; bytes = (4_000_000L * t / 1000); v = m.add(t, bytes) }
        assertEquals(4_000_000.0, v, 4_000_000.0 * 0.05)
    }
    @Test fun speedMeterFollowsASlowdownAndResets() {
        val m = SpeedMeter(); var bytes = 0L; var t = 0L
        repeat(40) { t += 150; bytes += 600_000; m.add(t, bytes) }       // 4 MB/s
        var v = 0.0; repeat(40) { t += 150; bytes += 150_000; v = m.add(t, bytes) }   // 1 MB/s for 6 s
        assertEquals(1_000_000.0, v, 100_000.0)
        assertEquals(0.0, m.add(t + 10, 0L), 0.0)   // counter went backwards (restart): no negative speed
    }

    @Test fun clearFinishedKeepsActiveAndPausedRowsAndClearAllTakesEverything() {
        val finished = listOf(DownloadState.COMPLETED, DownloadState.FAILED, DownloadState.CANCELED)
        val live = listOf(DownloadState.QUEUED, DownloadState.RUNNING, DownloadState.PAUSED)
        finished.forEach { assertTrue(DownloadClear.removes(it, false)) }
        live.forEach { assertFalse(DownloadClear.removes(it, false)); assertTrue(DownloadClear.removes(it, true)) }
    }
}
