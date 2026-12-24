package io.github.mackweb.browser.engine

import java.util.Calendar
import java.util.TimeZone

/** Day buckets for the history panel, and the rule behind "Clear last hour". */
object HistoryLogic {
    enum class Bucket(val label: String) { TODAY("Today"), YESTERDAY("Yesterday"), LAST_7("Last 7 days"), EARLIER("Earlier") }

    private fun dayStart(ms: Long, tz: TimeZone): Long =
        Calendar.getInstance(tz).apply { timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

    /** An entry with no timestamp (saved by an older version) is "Earlier". Dates in the future count as today. */
    fun bucket(time: Long, now: Long, tz: TimeZone = TimeZone.getDefault()): Bucket {
        if (time <= 0) return Bucket.EARLIER
        val today = dayStart(now, tz)
        if (time >= today) return Bucket.TODAY
        val yesterday = dayStart(today - 1, tz)
        if (time >= yesterday) return Bucket.YESTERDAY
        val week = Calendar.getInstance(tz).apply { timeInMillis = today; add(Calendar.DAY_OF_YEAR, -7) }.timeInMillis
        return if (time >= week) Bucket.LAST_7 else Bucket.EARLIER
    }

    /** Groups in display order, empty buckets left out; the order inside a bucket is kept. */
    fun <T> group(items: List<T>, timeOf: (T) -> Long, now: Long, tz: TimeZone = TimeZone.getDefault()): List<Pair<Bucket, List<T>>> {
        val by = items.groupBy { bucket(timeOf(it), now, tz) }
        return Bucket.entries.mapNotNull { b -> by[b]?.let { b to it } }
    }

    /** Entries to keep after "Clear last hour": everything older than one hour; undated entries are never touched. */
    fun <T> keepAfterClearHour(items: List<T>, timeOf: (T) -> Long, now: Long): List<T> =
        items.filter { val t = timeOf(it); t <= 0 || t < now - HOUR }

    const val HOUR = 3_600_000L
}

/** Netscape bookmark file format, the one every browser imports and exports. */
object BookmarkIO {
    data class Mark(val title: String, val url: String)

    fun export(marks: List<Mark>, folder: String = "Mack Web Browser"): String = buildString {
        append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n")
        append("    <DT><H3>").append(esc(folder)).append("</H3>\n    <DL><p>\n")
        marks.forEach { append("        <DT><A HREF=\"").append(esc(it.url)).append("\">").append(esc(it.title.ifBlank { it.url })).append("</A>\n") }
        append("    </DL><p>\n</DL><p>\n")
    }

    private val link = Regex("<A\\s+[^>]*?HREF\\s*=\\s*([\"'])(.*?)\\1[^>]*>(.*?)</A>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** Only http(s) links are imported; titles lose inner tags; duplicates are dropped. */
    fun parse(html: String): List<Mark> {
        val seen = HashSet<String>(); val out = ArrayList<Mark>()
        link.findAll(html).forEach { m ->
            val url = unesc(m.groupValues[2].trim()); if (!(url.startsWith("http://") || url.startsWith("https://")) || !seen.add(url)) return@forEach
            val title = unesc(m.groupValues[3].replace(Regex("<[^>]*>"), "").trim())
            out += Mark(title.ifBlank { url }, url)
        }
        return out
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun unesc(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
}
