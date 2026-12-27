package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class TurboDownloadsTest {
    @Test fun badgeReflectsEachConnectionsSetting() {
        assertEquals("1\u00D7 \u00B7 single stream", TurboDownloads.view(1).pill)
        assertEquals("4\u00D7 \u00B7 4 connections", TurboDownloads.view(4).pill)
        assertEquals("Auto 8\u00D7 \u00B7 8 connections", TurboDownloads.view(0).pill)
        assertEquals("16\u00D7 \u00B7 16 connections", TurboDownloads.view(16).pill)
        assertEquals(listOf("1\u00D7", "4\u00D7", "Auto 8\u00D7", "16\u00D7"), TurboDownloads.CHOICES.map { it.second })
    }
    @Test fun noSpeedupIsClaimedForASingleStream() {
        val v = TurboDownloads.view(1)
        assertNull(v.speedup); assertFalse(v.subtitle.contains("faster")); assertTrue(v.subtitle.contains("Smart pause & resume"))
    }
    @Test fun eachSettingClaimsOnlyItsOwnMeasuredRatio() {
        // 100 MiB at 500 KB/s per connection: 210.2 s / 53.3 s / 27.4 s / 14.7 s for 1x / 4x / 8x / 16x
        assertEquals("Up to 3\u00D7 faster on capped mirrors", TurboDownloads.view(4).speedup)
        assertEquals("Up to 7\u00D7 faster on capped mirrors", TurboDownloads.view(0).speedup)
        assertEquals("Up to 14\u00D7 faster on capped mirrors", TurboDownloads.view(16).speedup)
        assertTrue(TurboDownloads.view(16).subtitle.startsWith("Multi-thread segmented engine \u00B7 Up to 14\u00D7 faster on capped mirrors \u00B7 Smart pause & resume"))
        assertEquals(14, (210.2 / 14.7).toInt()); assertEquals(7, (210.2 / 27.4).toInt()); assertEquals(3, (210.2 / 53.3).toInt())
        listOf(0, 1, 4, 16).forEach { assertFalse(TurboDownloads.view(it).subtitle.contains("Chrome")) }
    }
    @Test fun unknownStoredValuesFallBackToAuto() {
        assertEquals(0, TurboDownloads.view(7).threads); assertEquals("Auto 8\u00D7", TurboDownloads.view(-3).mode)
        assertEquals(8, TurboDownloads.view(0).connections)
    }
    @Test fun theMeasuredLineQuotesOnlyTheFiguresThatWereMeasured() {
        assertEquals("Measured: a 100 MiB file from a server capped at 500 KB/s per connection took 27.4 s with 8 connections, and 210.2 s with 1.", TurboDownloads.measuredLine(0))
        assertTrue(TurboDownloads.measuredLine(4).contains("53.3 s with 4 connections")); assertTrue(TurboDownloads.measuredLine(16).contains("14.7 s with 16 connections"))
        assertEquals("Measured: a 100 MiB file from a server capped at 500 KB/s per connection took 210.2 s with 1 connection.", TurboDownloads.measuredLine(1))
        assertEquals(TurboDownloads.measuredLine(0), TurboDownloads.measuredLine(7))   // an unknown stored value is Auto
        listOf(0, 1, 4, 16).forEach { assertFalse(TurboDownloads.measuredLine(it).contains("faster")) }
    }
}
