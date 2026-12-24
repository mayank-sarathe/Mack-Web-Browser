package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class ShieldsHistoryTest {
    private class Mem : HistoryStorage { var text = ""; override fun read() = text; override fun write(text: String) { this.text = text } }
    private val utc: ZoneId = ZoneOffset.UTC
    private fun at(day: String) = LocalDate.parse(day).atStartOfDay(utc).toInstant().toEpochMilli() + 3_600_000
    private fun store(mem: Mem, domains: Int = 150, now: () -> Long) = ShieldsHistory(mem, now, utc, 30, domains)

    @Test fun keepsOnlyAHostname() {
        val h = store(Mem()) { at("2026-12-25") }
        assertEquals("ads.example.com", h.cleanHost("https://user:pw@Ads.Example.com:8443/path/x.js?id=1&e=a@b.com#frag"))
        assertEquals("tracker.net", h.cleanHost("tracker.net/pixel?x=1"))
        assertNull(h.cleanHost("not a host/with spaces")); assertNull(h.cleanHost("")); assertNull(h.cleanHost(null))
        h.record("https://ads.example.com/a?token=SECRET"); h.flush()
        val saved = (h.topHosts(1)).single()
        assertEquals("ads.example.com" to 1L, saved)
    }
    @Test fun persistedTextHoldsNoUrlOrQuery() {
        val mem = Mem(); val h = store(mem) { at("2026-12-25") }
        h.record("https://ads.example.com/a/b?token=SECRET&mail=me@x.com"); h.flush()
        assertFalse(mem.text.contains("SECRET")); assertFalse(mem.text.contains("http")); assertFalse(mem.text.contains("@")); assertFalse(mem.text.contains("?"))
    }
    @Test fun aggregatesTodaySevenDaysAndAllTime() {
        var now = at("2026-12-10"); val mem = Mem(); val h = store(mem) { now }
        repeat(5) { h.record("a.com") }                 // 10 Dec
        now = at("2026-12-19"); repeat(3) { h.record("b.com") }   // 19 Dec: 6 days before 25 Dec
        now = at("2026-12-25"); repeat(2) { h.record("a.com") }; h.record("c.com")
        assertEquals(3L, h.today()); assertEquals(6L, h.last7Days()) // 19 Dec (3) is still inside the 7 days, 10 Dec (5) is not; assertEquals(11L, h.allTime())
        assertEquals(listOf("a.com" to 2L, "c.com" to 1L), h.topHosts(1))
        assertEquals("a.com" to 7L, h.topHosts(30).first()); assertEquals(11L, h.hostTotal(30))
        h.flush(); val again = store(mem) { now }
        assertEquals(11L, again.allTime()); assertEquals(3L, again.today())
    }
    @Test fun oldDaysAreDroppedButAllTimeKeepsCounting() {
        var now = at("2026-11-01"); val h = store(Mem()) { now }
        repeat(4) { h.record("old.com") }
        now = at("2026-12-25"); h.record("new.com")
        assertEquals(5L, h.allTime()); assertEquals(1L, h.last7Days())
        assertEquals(listOf("new.com" to 1L), h.topHosts(30))
    }
    @Test fun domainMapIsCappedPerDay() {
        val h = store(Mem(), domains = 3) { at("2026-12-25") }
        listOf("a.com", "b.com", "c.com", "d.com", "e.com", "a.com").forEach { h.record(it) }
        val top = h.topHosts(1)
        assertEquals(ShieldsHistory.OTHER to 2L, top.last()); assertEquals(3L, top.dropLast(1).size.toLong()); assertEquals(6L, h.today())
    }
    @Test fun seedKeepsEarlierTotalsOnceWithoutFakeDomains() {
        val mem = Mem(); val h = store(mem) { at("2026-12-25") }
        h.seedOnce(102, 8091); h.seedOnce(999, 999)
        assertEquals(102L, h.today()); assertEquals(8091L, h.allTime()); assertEquals(102L, h.last7Days())
        assertTrue(h.topHosts(30).isEmpty()); assertFalse(h.hasPerDomainData()); assertNull(h.domainsSince())
        h.record("x.com"); assertEquals(103L, h.today()); assertEquals(8092L, h.allTime()); assertTrue(h.hasPerDomainData())
        h.flush()
        assertEquals(103L, store(mem) { at("2026-12-25") }.also { it.seedOnce(5, 5) }.today())
    }
    @Test fun clearRemovesEverything() {
        val mem = Mem(); val h = store(mem) { at("2026-12-25") }
        h.record("a.com"); h.clear()
        assertEquals(0L, h.today()); assertEquals(0L, h.allTime()); assertTrue(h.topHosts(30).isEmpty())
        assertFalse(mem.text.contains("a.com")); assertEquals(0L, store(mem) { at("2026-12-25") }.allTime())
        h.seedOnce(50, 50); assertEquals(0L, h.allTime()) // clearing is not undone by the one-time seed
    }
    @Test fun snapshotUsesOneFormula() {
        val h = store(Mem()) { at("2026-12-25") }; h.seedOnce(100, 8000)
        val s = PrivacyStatsSnapshot.of(h, showNumbers = true)
        assertEquals(100L * PrivacyEstimates.BYTES_PER_BLOCK, s.estimatedBytesSavedToday); assertEquals(8000L * PrivacyEstimates.MILLIS_PER_BLOCK, s.estimatedMsSavedAllTime)
        assertEquals(PrivacyEstimates.formatBytes(8000L * 18_000L), s.dataAllTime); assertTrue(s.gpcEnabled)
    }
}
