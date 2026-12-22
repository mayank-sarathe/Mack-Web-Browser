package io.github.mackdex.browser.engine

import java.util.Calendar
import java.util.TimeZone
import org.junit.Test
import org.junit.Assert.assertEquals

class HistoryLogicTest {
    private val tz = TimeZone.getTimeZone("UTC")
    private fun at(y: Int, m: Int, d: Int, h: Int = 12) = Calendar.getInstance(tz).apply { clear(); set(y, m - 1, d, h, 0, 0) }.timeInMillis
    private val now = at(2026, 12, 22, 15)

    @Test fun buckets() {
        assertEquals(HistoryLogic.Bucket.TODAY, HistoryLogic.bucket(at(2026, 12, 22, 0), now, tz))
        assertEquals(HistoryLogic.Bucket.YESTERDAY, HistoryLogic.bucket(at(2026, 12, 21, 23), now, tz))
        assertEquals(HistoryLogic.Bucket.LAST_7, HistoryLogic.bucket(at(2026, 12, 16, 8), now, tz))
        assertEquals(HistoryLogic.Bucket.EARLIER, HistoryLogic.bucket(at(2026, 12, 14, 8), now, tz))
        assertEquals(HistoryLogic.Bucket.EARLIER, HistoryLogic.bucket(0, now, tz))
    }

    @Test fun midnightBoundary() {
        val late = at(2026, 12, 22, 0) + 60_000
        assertEquals(HistoryLogic.Bucket.TODAY, HistoryLogic.bucket(at(2026, 12, 22, 0), late, tz))
        assertEquals(HistoryLogic.Bucket.YESTERDAY, HistoryLogic.bucket(at(2026, 12, 22, 0) - 1, late, tz))
    }

    @Test fun groupsKeepOrderAndSkipEmpty() {
        val items = listOf(at(2026, 12, 22, 14), at(2026, 12, 22, 9), at(2026, 12, 1), 0L)
        val g = HistoryLogic.group(items, { it }, now, tz)
        assertEquals(listOf(HistoryLogic.Bucket.TODAY, HistoryLogic.Bucket.EARLIER), g.map { it.first })
        assertEquals(items.take(2), g[0].second)
        assertEquals(2, g[1].second.size)
    }

    @Test fun clearLastHour() {
        val items = listOf(now - 10 * 60_000, now - 59 * 60_000, now - 61 * 60_000, now - 5 * 3_600_000, 0L)
        assertEquals(listOf(now - 61 * 60_000, now - 5 * 3_600_000, 0L), HistoryLogic.keepAfterClearHour(items, { it }, now))
    }

    @Test fun bookmarkRoundTrip() {
        val marks = listOf(BookmarkIO.Mark("A & B <x>", "https://a.com/?q=1&r=2"), BookmarkIO.Mark("Two", "http://two.org/"))
        val back = BookmarkIO.parse(BookmarkIO.export(marks))
        assertEquals(marks, back)
    }

    @Test fun bookmarkParseForeignFile() {
        val html = """<DL><p><DT><H3>Bar</H3><DL><p><DT><A HREF="https://x.com/" ADD_DATE="1" ICON="data:image/png;base64,AAA">  <b>X</b> site </A>
            <DT><A HREF="javascript:alert(1)">bad</A><DT><A HREF="https://x.com/">dup</A><DT><a href='https://y.com/p'>Y</a></DL><p></DL><p>"""
        val r = BookmarkIO.parse(html)
        assertEquals(listOf(BookmarkIO.Mark("X site", "https://x.com/"), BookmarkIO.Mark("Y", "https://y.com/p")), r)
    }
}
