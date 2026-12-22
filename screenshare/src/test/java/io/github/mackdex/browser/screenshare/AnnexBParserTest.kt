package io.github.mackdex.browser.screenshare

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnexBParserTest {
    private val sc4 = byteArrayOf(0, 0, 0, 1)
    private val sc3 = byteArrayOf(0, 0, 1)
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private val sps = b(0x67, 0x64, 0x00, 0x28, 0xAC, 0xD9)
    private val pps = b(0x68, 0xEE, 0x3C, 0x80)
    private val idr = b(0x65, 0x88, 0x84, 0x21)        // first_mb_in_slice == 0 (bit 7 of byte 1 set)
    private val p1 = b(0x41, 0x9A, 0x24, 0x6C)
    private val p2 = b(0x41, 0x9A, 0x30, 0x11)
    private val sliceContinuation = b(0x41, 0x10, 0x55)  // first_mb_in_slice != 0

    private class Sink {
        val codecs = ArrayList<String>()
        val units = ArrayList<AnnexBParser.AccessUnit>()
        val parser = AnnexBParser({ codecs += it }, { units += it })
    }

    private fun stream(vararg parts: ByteArray): ByteArray = parts.fold(ByteArray(0)) { a, p -> a + p }

    @Test fun keyFrameCarriesSpsPpsAndCodecIsReported() {
        val s = Sink()
        val data = stream(sc4, sps, sc4, pps, sc4, idr, sc4, p1)
        s.parser.feed(data, 0, data.size)
        s.parser.flushIdle()
        assertEquals(listOf("avc1.640028"), s.codecs)
        assertEquals(2, s.units.size)
        assertTrue(s.units[0].isKey)
        assertArrayEquals(stream(sc4, sps, sc4, pps, sc4, idr), s.units[0].data)
        assertFalse(s.units[1].isKey)
        assertArrayEquals(stream(sc4, p1), s.units[1].data)
    }

    @Test fun byteAtATimeGivesTheSameResult() {
        val s = Sink()
        val data = stream(sc3, sps, sc4, pps, sc3, idr, sc3, p1, sc4, p2)
        for (x in data) s.parser.feed(byteArrayOf(x), 0, 1)
        s.parser.flushIdle()
        assertEquals(3, s.units.size)
        assertEquals(listOf(true, false, false), s.units.map { it.isKey })
    }

    @Test fun laterSlicesJoinTheirFrame() {
        val s = Sink()
        val data = stream(sc4, sps, sc4, pps, sc4, idr, sc4, p1, sc4, sliceContinuation, sc4, p2)
        s.parser.feed(data, 0, data.size)
        s.parser.flushIdle()
        assertEquals(3, s.units.size)
        assertArrayEquals(stream(sc4, p1, sc4, sliceContinuation), s.units[1].data)
    }

    @Test fun restartWithNewSpsReportsNewCodecAndNextKeyFrameUsesIt() {
        val s = Sink()
        val sps2 = b(0x67, 0x42, 0xC0, 0x1F, 0x99)
        val data = stream(sc4, sps, sc4, pps, sc4, idr, sc4, p1, sc4, sps2, sc4, pps, sc4, idr)
        s.parser.feed(data, 0, data.size)
        s.parser.flushIdle()
        assertEquals(listOf("avc1.640028", "avc1.42C01F"), s.codecs)
        assertArrayEquals(stream(sc4, sps2, sc4, pps, sc4, idr), s.units.last().data)
    }

    @Test fun sameSpsAfterRestartIsNotReportedTwice() {
        val s = Sink()
        val data = stream(sc4, sps, sc4, pps, sc4, idr, sc4, sps, sc4, pps, sc4, idr)
        s.parser.feed(data, 0, data.size)
        s.parser.flushIdle()
        assertEquals(1, s.codecs.size)
        assertEquals(2, s.units.size)
    }

    @Test fun nothingIsEmittedUntilTheFrameIsKnownToBeComplete() {
        val s = Sink()
        val data = stream(sc4, sps, sc4, pps, sc4, idr)
        s.parser.feed(data, 0, data.size)
        assertEquals(0, s.units.size)     // the IDR could still have more bytes coming
        s.parser.flushIdle()
        assertEquals(1, s.units.size)
    }
}
