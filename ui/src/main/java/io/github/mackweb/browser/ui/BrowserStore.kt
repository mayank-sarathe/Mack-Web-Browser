package io.github.mackweb.browser.ui

import android.content.Context
import io.github.mackweb.browser.engine.SyncBookmark
import io.github.mackweb.browser.engine.SyncState
import io.github.mackweb.browser.engine.SyncTomb
import org.json.JSONArray
import org.json.JSONObject

/** Bookmarks (max 300), history (max 200) and download records (max 50), kept as JSON in app-private preferences. */
class BrowserStore(context: Context, suffix: String = "") {
    data class Entry(val title: String, val url: String, val time: Long = 0L)
    /** [kind] is http, blob or data. [state] is a [io.github.mackweb.browser.engine.DownloadState] name. [uri] is the MediaStore entry once saved. */
    data class Download(
        val id: Long, val name: String, val url: String, val kind: String = "http", val mime: String? = null, val state: String = "COMPLETED",
        val done: Long = 0, val total: Long = -1, val uri: String? = null, val etag: String? = null, val profile: String = "default",
        val ua: String? = null, val error: String? = null, val priv: Boolean = false,
    )

    private val prefs = context.getSharedPreferences("browser_data$suffix", Context.MODE_PRIVATE)
    private val bookmarks = load("bookmarks") { Entry(it.getString("t"), it.getString("u"), it.optLong("w", 0L)) }
    /** Deleted bookmarks, so a sync does not bring them back. */
    private val tombs = load("bookmark_tombs") { SyncTomb(it.getString("u"), it.optLong("w", 0L)) }
    private val history = load("history") { Entry(it.getString("t"), it.getString("u"), it.optLong("w", 0L)) }
    private val downloads = load("downloads2") { Download(
        it.getLong("i"), it.getString("n"), it.getString("u"), it.optString("k", "http"), it.optString("m").ifBlank { null }, it.optString("s", "COMPLETED"),
        it.optLong("d"), it.optLong("t", -1), it.optString("r").ifBlank { null }, it.optString("e").ifBlank { null }, it.optString("p", "default"),
        it.optString("a").ifBlank { null }, it.optString("x").ifBlank { null }) }

    fun bookmarks(): List<Entry> = bookmarks.toList()
    fun history(): List<Entry> = history.toList()
    fun downloads(): List<Download> = downloads.toList()

    fun isBookmarked(url: String) = bookmarks.any { it.url == url }

    /** The user changed bookmarks on this device (not a sync writing them): automatic sync listens here. */
    var onLocalChange: () -> Unit = {}

    /** Returns true if the page is now bookmarked. */
    fun toggleBookmark(title: String, url: String): Boolean {
        if (bookmarks.removeAll { it.url == url }) { entomb(url); saveBookmarks(); onLocalChange(); return false }
        tombs.removeAll { it.url == url }; saveTombs()
        bookmarks.add(0, Entry(title.ifBlank { url }, url, System.currentTimeMillis()))
        while (bookmarks.size > MAX_BOOKMARKS) bookmarks.removeAt(bookmarks.lastIndex)
        saveBookmarks(); onLocalChange()
        return true
    }

    fun removeBookmark(url: String) {
        if (bookmarks.removeAll { it.url == url }) entomb(url)
        saveBookmarks(); onLocalChange()
    }

    /** Renames a bookmark (the address stays). */
    fun renameBookmark(url: String, title: String) {
        val i = bookmarks.indexOfFirst { it.url == url }; if (i < 0) return
        bookmarks[i] = bookmarks[i].copy(title = title.ifBlank { url }, time = System.currentTimeMillis())
        saveBookmarks(); onLocalChange()
    }

    fun addHistory(title: String, url: String) {
        if (history.firstOrNull()?.url == url) return
        history.add(0, Entry(title.ifBlank { url }, url, System.currentTimeMillis()))
        while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
        saveHistory()
    }

    /** Drops everything this store holds (guest sessions). */
    fun wipe() { bookmarks.clear(); tombs.clear(); history.clear(); downloads.clear(); prefs.edit().clear().apply() }

    fun clearHistory() { history.clear(); saveHistory() }

    /** Drops the visits [gone] answers true for ("Forget this site"). */
    fun removeHistory(gone: (String) -> Boolean) { if (history.removeAll { gone(it.url) }) saveHistory() }

    /** Removes the entries visited in the last hour; older and undated ones stay. */
    fun clearLastHour(now: Long = System.currentTimeMillis()): Int {
        val keep = io.github.mackweb.browser.engine.HistoryLogic.keepAfterClearHour(history, { it.time }, now)
        val n = history.size - keep.size; history.clear(); history.addAll(keep); saveHistory(); return n
    }

    private fun saveHistory() = save("history", history) { JSONObject().put("t", it.title).put("u", it.url).put("w", it.time) }

    /** Adds bookmarks that are not already there; returns how many were new. */
    fun importBookmarks(items: List<Entry>): Int {
        var n = 0
        items.forEach { e -> if (bookmarks.none { it.url == e.url } && bookmarks.size < MAX_BOOKMARKS) { bookmarks.add(Entry(e.title.ifBlank { e.url }, e.url, System.currentTimeMillis())); tombs.removeAll { it.url == e.url }; n++ } }
        saveBookmarks(); saveTombs(); if (n > 0) onLocalChange(); return n
    }

    private fun saveDownloads() = save("downloads2", downloads) {
        JSONObject().put("i", it.id).put("n", it.name).put("u", it.url).put("k", it.kind).put("m", it.mime ?: "").put("s", it.state).put("d", it.done)
            .put("t", it.total).put("r", it.uri ?: "").put("e", it.etag ?: "").put("p", it.profile).put("a", it.ua ?: "").put("x", it.error ?: "")
    }

    /** Adds a download record, or replaces the one with the same id. */
    fun putDownload(d: Download) {
        val i = downloads.indexOfFirst { it.id == d.id }
        if (i >= 0) downloads[i] = d else downloads.add(0, d)
        while (downloads.size > MAX_DOWNLOADS) downloads.removeAt(downloads.lastIndex)
        saveDownloads()
    }

    fun removeDownload(id: Long) { downloads.removeAll { it.id == id }; saveDownloads() }

    private fun saveBookmarks() = save("bookmarks", bookmarks) { JSONObject().put("t", it.title).put("u", it.url).put("w", it.time) }
    private fun saveTombs() = save("bookmark_tombs", tombs) { JSONObject().put("u", it.url).put("w", it.time) }
    private fun entomb(url: String) {
        tombs.removeAll { it.url == url }; tombs.add(0, SyncTomb(url, System.currentTimeMillis()))
        while (tombs.size > io.github.mackweb.browser.engine.BookmarkSync.MAX_TOMBS) tombs.removeAt(tombs.lastIndex)
        saveTombs()
    }

    /** What this device has to say about bookmarks, for [io.github.mackweb.browser.engine.BookmarkSync.merge]. */
    fun syncState() = SyncState(bookmarks.map { SyncBookmark(it.title, it.url, it.time) }, tombs.toList())

    /** Replaces the bookmarks with a merged state. */
    fun applySync(state: SyncState) {
        bookmarks.clear(); bookmarks.addAll(state.bookmarks.map { Entry(it.title, it.url, it.time) })
        tombs.clear(); tombs.addAll(state.tombs)
        saveBookmarks(); saveTombs()
    }

    private fun <T> load(key: String, parse: (JSONObject) -> T): MutableList<T> {
        val out = ArrayList<T>()
        try {
            val arr = JSONArray(prefs.getString(key, "[]"))
            for (i in 0 until arr.length()) out += parse(arr.getJSONObject(i))
        } catch (_: Exception) { out.clear() }
        return out
    }

    private fun <T> save(key: String, items: List<T>, write: (T) -> JSONObject) {
        val arr = JSONArray()
        items.forEach { arr.put(write(it)) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private companion object {
        const val MAX_BOOKMARKS = 300
        const val MAX_HISTORY = 500
        const val MAX_DOWNLOADS = 50
    }
}
