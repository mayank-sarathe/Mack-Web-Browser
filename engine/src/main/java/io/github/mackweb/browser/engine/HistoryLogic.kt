package io.github.mackweb.browser.engine

import java.util.Calendar
import java.util.TimeZone

/** Day buckets for the history panel, and the rules for clearing a time range and undoing one removal. */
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

    /**
     * Whether something that happened at [time] goes when the last [windowMs] are cleared; null is all time. An undated item
     * ([time] <= 0, saved by an older version) cannot be placed, so it goes only with all time. Dates in the future go too.
     */
    fun inRange(time: Long, now: Long, windowMs: Long?): Boolean = windowMs == null || (time > 0 && time >= now - windowMs)

    /** Entries to keep after clearing the last [windowMs] (null = all time). */
    fun <T> keepAfterClear(items: List<T>, timeOf: (T) -> Long, now: Long, windowMs: Long?): List<T> =
        items.filterNot { inRange(timeOf(it), now, windowMs) }

    /**
     * Where a removed entry goes back into a newest-first list with these [times]: the place it had ([index]) when that still
     * keeps the order, else before the first older entry.
     */
    fun restoreIndex(times: List<Long>, time: Long, index: Int): Int {
        val at = index.coerceIn(0, times.size)
        val fits = (at == 0 || times[at - 1] >= time) && (at == times.size || times[at] <= time)
        if (fits || time <= 0) return at
        return times.indexOfFirst { it < time }.takeIf { it >= 0 } ?: times.size
    }

    const val HOUR = 3_600_000L
}

/** Netscape bookmark file format, the one every browser imports and exports. */
object BookmarkIO {
    data class Mark(val title: String, val url: String)

    /** A bookmark and the folder names above it, outermost first (empty = top level). */
    data class Node(val title: String, val url: String, val folders: List<String> = emptyList())

    fun export(marks: List<Mark>, folder: String = "Mack Web Browser"): String = exportTree(marks.map { Node(it.title, it.url) }, folder = folder)

    private class Dir { val dirs = LinkedHashMap<String, Dir>(); val marks = ArrayList<Node>() }

    /**
     * Everything goes inside one wrapper marked as the toolbar folder, which [parseTree] treats as the top level again.
     * [emptyFolders] are folder paths to write even when they hold nothing.
     */
    fun exportTree(marks: List<Node>, emptyFolders: List<List<String>> = emptyList(), folder: String = "Mack Web Browser"): String = buildString {
        val root = Dir()
        fun dir(path: List<String>) = path.fold(root) { d, name -> d.dirs.getOrPut(name) { Dir() } }
        emptyFolders.forEach { dir(it) }
        marks.forEach { dir(it.folders).marks.add(it) }
        fun write(d: Dir, indent: String) {
            d.dirs.forEach { (name, sub) ->
                append(indent).append("<DT><H3>").append(esc(name)).append("</H3>\n").append(indent).append("<DL><p>\n")
                write(sub, "$indent    ")
                append(indent).append("</DL><p>\n")
            }
            d.marks.forEach { append(indent).append("<DT><A HREF=\"").append(esc(it.url)).append("\">").append(esc(it.title.ifBlank { it.url })).append("</A>\n") }
        }
        append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n")
        append("    <DT><H3 PERSONAL_TOOLBAR_FOLDER=\"true\">").append(esc(folder)).append("</H3>\n    <DL><p>\n")
        write(root, "        ")
        append("    </DL><p>\n</DL><p>\n")
    }

    private val token = Regex(
        "<H3(\\s[^>]*)?>(.*?)</H3>|<DL[\\s>]|</DL>|<A\\s+[^>]*?HREF\\s*=\\s*([\"'])(.*?)\\3[^>]*>(.*?)</A>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    /** Only http(s) links are imported; titles lose inner tags; duplicates are dropped. */
    fun parse(html: String): List<Mark> = parseTree(html).map { Mark(it.title, it.url) }

    /**
     * [parse] with the folders. A file's toolbar folder ("Bookmarks bar" in Chrome's export) is treated as the top level,
     * which is what Mack's own bar shows.
     */
    fun parseTree(html: String): List<Node> {
        val seen = HashSet<String>(); val out = ArrayList<Node>()
        val open = ArrayList<String?>() // one entry per open list: its folder name, or null when it adds no level
        var pending: String? = null
        token.findAll(html).forEach { m ->
            val tag = m.value
            when {
                tag.startsWith("<H3", true) -> pending = if (m.groupValues[1].contains("PERSONAL_TOOLBAR_FOLDER", true)) null else text(m.groupValues[2]).ifBlank { null }
                tag.startsWith("<DL", true) -> { open.add(pending); pending = null }
                tag.startsWith("</DL", true) -> { open.removeLastOrNull(); pending = null }
                else -> {
                    val url = unesc(m.groupValues[4].trim()); if (!(url.startsWith("http://") || url.startsWith("https://")) || !seen.add(url)) return@forEach
                    out += Node(text(m.groupValues[5]).ifBlank { url }, url, open.filterNotNull())
                }
            }
        }
        return out
    }

    private val innerTag = Regex("<[^>]*>")
    private fun text(s: String) = unesc(s.replace(innerTag, "").trim())
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun unesc(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
}
