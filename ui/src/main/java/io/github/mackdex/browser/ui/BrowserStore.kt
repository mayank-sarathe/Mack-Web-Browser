package io.github.mackdex.browser.ui

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Bookmarks (max 300), history (max 200) and download records (max 50), kept as JSON in app-private preferences. */
class BrowserStore(context: Context, suffix: String = "") {
    data class Entry(val title: String, val url: String, val time: Long = 0L)
    data class Download(val id: Long, val name: String, val url: String)

    private val prefs = context.getSharedPreferences("browser_data$suffix", Context.MODE_PRIVATE)
    private val bookmarks = load("bookmarks") { Entry(it.getString("t"), it.getString("u")) }
    private val history = load("history") { Entry(it.getString("t"), it.getString("u"), it.optLong("w", 0L)) }
    private val downloads = load("downloads") { Download(it.getLong("i"), it.getString("n"), it.getString("u")) }

    fun bookmarks(): List<Entry> = bookmarks.toList()
    fun history(): List<Entry> = history.toList()
    fun downloads(): List<Download> = downloads.toList()

    fun isBookmarked(url: String) = bookmarks.any { it.url == url }

    /** Returns true if the page is now bookmarked. */
    fun toggleBookmark(title: String, url: String): Boolean {
        if (bookmarks.removeAll { it.url == url }) { save("bookmarks", bookmarks) { JSONObject().put("t", it.title).put("u", it.url) }; return false }
        bookmarks.add(0, Entry(title.ifBlank { url }, url))
        while (bookmarks.size > MAX_BOOKMARKS) bookmarks.removeAt(bookmarks.lastIndex)
        save("bookmarks", bookmarks) { JSONObject().put("t", it.title).put("u", it.url) }
        return true
    }

    fun removeBookmark(url: String) {
        bookmarks.removeAll { it.url == url }
        save("bookmarks", bookmarks) { JSONObject().put("t", it.title).put("u", it.url) }
    }

    fun addHistory(title: String, url: String) {
        if (history.firstOrNull()?.url == url) return
        history.add(0, Entry(title.ifBlank { url }, url, System.currentTimeMillis()))
        while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
        saveHistory()
    }

    /** Drops everything this store holds (guest sessions). */
    fun wipe() { bookmarks.clear(); history.clear(); downloads.clear(); prefs.edit().clear().apply() }

    fun clearHistory() { history.clear(); saveHistory() }

    /** Removes the entries visited in the last hour; older and undated ones stay. */
    fun clearLastHour(now: Long = System.currentTimeMillis()): Int {
        val keep = io.github.mackdex.browser.engine.HistoryLogic.keepAfterClearHour(history, { it.time }, now)
        val n = history.size - keep.size; history.clear(); history.addAll(keep); saveHistory(); return n
    }

    private fun saveHistory() = save("history", history) { JSONObject().put("t", it.title).put("u", it.url).put("w", it.time) }

    /** Adds bookmarks that are not already there; returns how many were new. */
    fun importBookmarks(items: List<Entry>): Int {
        var n = 0
        items.forEach { e -> if (bookmarks.none { it.url == e.url } && bookmarks.size < MAX_BOOKMARKS) { bookmarks.add(Entry(e.title.ifBlank { e.url }, e.url)); n++ } }
        save("bookmarks", bookmarks) { JSONObject().put("t", it.title).put("u", it.url) }; return n
    }

    fun addDownload(id: Long, name: String, url: String) {
        downloads.add(0, Download(id, name, url))
        while (downloads.size > MAX_DOWNLOADS) downloads.removeAt(downloads.lastIndex)
        save("downloads", downloads) { JSONObject().put("i", it.id).put("n", it.name).put("u", it.url) }
    }

    fun removeDownload(id: Long) {
        downloads.removeAll { it.id == id }
        save("downloads", downloads) { JSONObject().put("i", it.id).put("n", it.name).put("u", it.url) }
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
