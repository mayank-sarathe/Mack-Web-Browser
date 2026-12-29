package io.github.mackweb.browser.ui

import android.content.Context
import android.content.SharedPreferences
import io.github.mackweb.browser.engine.BookmarkFolder
import io.github.mackweb.browser.engine.BookmarkFolders
import io.github.mackweb.browser.engine.BookmarkIO
import io.github.mackweb.browser.engine.BookmarkSync
import io.github.mackweb.browser.engine.HistoryLimits
import io.github.mackweb.browser.engine.HistoryLogic
import io.github.mackweb.browser.engine.HistoryRemoval
import io.github.mackweb.browser.engine.SyncBookmark
import io.github.mackweb.browser.engine.SyncState
import io.github.mackweb.browser.engine.SyncTomb
import io.github.mackweb.browser.engine.Visit
import io.github.mackweb.browser.engine.VisitStorage
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bookmarks (max 2000) and their folders and download records (max 50), kept as JSON in app-private preferences, and the
 * profile's history: up to 20,000 visits in its own database ([Histories]).
 */
class BrowserStore(
    private val prefs: SharedPreferences,
    /** The profile's part of the file name (empty for the first profile). */ val suffix: String = "",
    /** Where history is kept, asked for at its first use; null keeps it in [prefs]. */
    historyStorage: (() -> VisitStorage)? = null,
) : HistoryRepository {
    constructor(context: Context, suffix: String = "") : this(context.getSharedPreferences("browser_data$suffix", Context.MODE_PRIVATE), suffix, lazyHistory(context, suffix)) {
        val app = context.applicationContext
        onBookmarkDropped = { title -> android.widget.Toast.makeText(app, app.inAppLanguage().getString(R.string.bookmarks_full_removed, MAX_BOOKMARKS.toString(), title.take(40)), android.widget.Toast.LENGTH_LONG).show() }
    }

    /** A new bookmark pushed this one off a full list: the user is told, never left to find it gone. */
    var onBookmarkDropped: (title: String) -> Unit = {}

    /** [folder] is the bookmark folder (empty = top level) and [moved] when it was put there; history entries use neither. */
    data class Entry(val title: String, val url: String, val time: Long = 0L, val folder: String = "", val moved: Long = 0L)
    /** [kind] is http, blob or data. [state] is a [io.github.mackweb.browser.engine.DownloadState] name. [uri] is the MediaStore entry once saved. */
    data class Download(
        val id: Long, val name: String, val url: String, val kind: String = "http", val mime: String? = null, val state: String = "COMPLETED",
        val done: Long = 0, val total: Long = -1, val uri: String? = null, val etag: String? = null, val profile: String = "default",
        val ua: String? = null, val error: String? = null, val priv: Boolean = false,
    )

    private val bookmarks = load("bookmarks") { Entry(it.getString("t"), it.getString("u"), it.optLong("w", 0L), it.optString("f"), it.optLong("m", 0L)) }
    private val folders = load("bookmark_folders") { BookmarkFolder(it.getString("i"), it.getString("n"), it.optString("p"), it.optLong("w", 0L)) }
    private val folderTombs = load("folder_tombs") { SyncTomb(it.getString("u"), it.optLong("w", 0L)) }
    /** Deleted bookmarks, so a sync does not bring them back. */
    private val tombs = load("bookmark_tombs") { SyncTomb(it.getString("u"), it.optLong("w", 0L)) }
    /** Not opened until history is asked for: many stores are made for bookmarks or downloads alone. */
    private val visits: VisitStorage by lazy { historyStorage?.invoke() ?: prefsHistory(prefs) }
    /**
     * Download records are read again whenever the saved text changed: more than one store of a profile can be alive (a download that
     * outlives a profile switch writes through its own), and a list held in memory would write the other one's rows away.
     */
    private var downloadText: String? = null
    private var downloadCache: MutableList<Download> = ArrayList()
    private val downloads: MutableList<Download> get() {
        val text = prefs.getString("downloads2", "[]")
        if (text != downloadText) {
            downloadText = text
            downloadCache = load("downloads2") { Download(
                it.getLong("i"), it.getString("n"), it.getString("u"), it.optString("k", "http"), it.optString("m").ifBlank { null }, it.optString("s", "COMPLETED"),
                it.optLong("d"), it.optLong("t", -1), it.optString("r").ifBlank { null }, it.optString("e").ifBlank { null }, it.optString("p", "default"),
                it.optString("a").ifBlank { null }, it.optString("x").ifBlank { null }) }
        }
        return downloadCache
    }

    fun bookmarks(): List<Entry> = bookmarks.toList()
    fun folders(): List<BookmarkFolder> = folders.toList()
    /** The bookmarks shown in [folder] (empty = top level), newest first; one whose folder is gone shows at the top. */
    fun bookmarksIn(folder: String): List<Entry> {
        val ids = folders.mapTo(HashSet()) { it.id }
        return bookmarks.filter { (if (it.folder in ids) it.folder else "") == folder }
    }
    /** The newest [HistoryLimits.SHOWN] visits; [searchHistory] reaches all of them. */
    override fun history(): List<Entry> = visits.search("", HistoryLimits.SHOWN).map(::entry)
    override fun searchHistory(query: String, limit: Int, offset: Int): List<Entry> = visits.search(query, limit, offset).map(::entry)
    override fun historyCount(query: String): Int = visits.count(query)
    override fun historyCountSince(windowMs: Long, now: Long): Int = visits.countSince(now - windowMs)
    private fun entry(v: Visit) = Entry(v.title, v.url, v.time)
    fun downloads(): List<Download> = downloads.toList()

    /** The addresses whose site icons stay when visits are cleared: the bookmarks, and what history still holds. */
    fun iconUrls(): List<String> = bookmarks.map { it.url } + visits.urls()

    fun isBookmarked(url: String) = bookmarks.any { it.url == url }

    /** The user changed bookmarks on this device (not a sync writing them): automatic sync listens here. */
    var onLocalChange: () -> Unit = {}

    /** Returns true if the page is now bookmarked. */
    fun toggleBookmark(title: String, url: String, folder: String = ""): Boolean {
        if (bookmarks.removeAll { it.url == url }) { entomb(url); saveBookmarks(); onLocalChange(); return false }
        tombs.removeAll { it.url == url }; saveTombs()
        val now = System.currentTimeMillis()
        bookmarks.add(0, Entry(title.ifBlank { url }, url, now, BookmarkFolders.resolve(folders, folder), now))
        while (bookmarks.size > MAX_BOOKMARKS) onBookmarkDropped(bookmarks.removeAt(bookmarks.lastIndex).title)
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

    fun moveBookmark(url: String, folder: String) {
        val i = bookmarks.indexOfFirst { it.url == url }; if (i < 0) return
        bookmarks[i] = bookmarks[i].copy(folder = BookmarkFolders.resolve(folders, folder), moved = System.currentTimeMillis())
        saveBookmarks(); onLocalChange()
    }

    /**
     * Gives a bookmark another address: it stays in its folder and at its place in the list, and the old address is remembered as
     * deleted so a sync does not bring it back. False when there is no such bookmark or the new address is already bookmarked.
     */
    fun changeBookmark(url: String, newUrl: String, title: String): Boolean {
        val i = bookmarks.indexOfFirst { it.url == url }; if (i < 0) return false
        if (newUrl != url && bookmarks.any { it.url == newUrl }) return false
        val now = System.currentTimeMillis()
        bookmarks[i] = bookmarks[i].copy(title = title.ifBlank { newUrl }, url = newUrl, time = now, moved = now)
        if (newUrl != url) { tombs.removeAll { it.url == newUrl }; entomb(url) }
        saveBookmarks(); onLocalChange()
        return true
    }

    /** Makes a folder inside [parent]; null when there are too many folders already or [parent] is too deep. */
    fun addFolder(name: String, parent: String = ""): BookmarkFolder? {
        if (!BookmarkFolders.canCreate(folders, parent)) return null
        val f = BookmarkFolder(newFolderId(), BookmarkFolders.cleanName(name), parent, System.currentTimeMillis())
        folders.add(f); saveFolders(); onLocalChange()
        return f
    }

    fun renameFolder(id: String, name: String) {
        val i = folders.indexOfFirst { it.id == id }; if (i < 0) return
        folders[i] = folders[i].copy(name = BookmarkFolders.cleanName(name), time = System.currentTimeMillis())
        saveFolders(); onLocalChange()
    }

    /** False when the folder cannot go there (into itself, or too deep). */
    fun moveFolder(id: String, parent: String): Boolean {
        if (!BookmarkFolders.canMove(folders, id, parent)) return false
        val i = folders.indexOfFirst { it.id == id }
        folders[i] = folders[i].copy(parent = parent, time = System.currentTimeMillis())
        saveFolders(); onLocalChange()
        return true
    }

    /** Deletes a folder with everything in it; the deletions are remembered so a sync does not undo them. */
    fun deleteFolder(id: String) {
        if (folders.none { it.id == id }) return
        val gone = BookmarkFolders.subtree(folders, id)
        val now = System.currentTimeMillis()
        val urls = bookmarks.filter { it.folder in gone }.mapTo(HashSet()) { it.url }
        bookmarks.removeAll { it.url in urls }
        tombs.removeAll { it.url in urls }; tombs.addAll(0, urls.map { SyncTomb(it, now) })
        while (tombs.size > BookmarkSync.MAX_TOMBS) tombs.removeAt(tombs.lastIndex)
        folders.removeAll { it.id in gone }
        folderTombs.addAll(0, gone.map { SyncTomb(it, now) })
        while (folderTombs.size > BookmarkSync.MAX_TOMBS) folderTombs.removeAt(folderTombs.lastIndex)
        saveBookmarks(); saveTombs(); saveFolders(); saveFolderTombs(); onLocalChange()
    }

    private fun newFolderId() = java.util.UUID.randomUUID().toString().replace("-", "").take(16)

    override fun addHistory(title: String, url: String) = visits.add(title.ifBlank { url }, url, System.currentTimeMillis())

    /** Drops everything this store holds (guest sessions). */
    fun wipe() {
        bookmarks.clear(); folders.clear(); folderTombs.clear(); tombs.clear(); downloads.clear(); prefs.edit().clear().apply()
        visits.destroy() // after the preferences: an old list still in them is not moved into the database only to be deleted
        historyRangeCleared(suffix, null, System.currentTimeMillis())
        historyRemoved(suffix, HistoryRemoval.All)
    }

    override fun removeHistoryEntry(url: String, time: Long): RemovedVisit? {
        val (gone, newer) = visits.remove(url, time) ?: return null
        historyCleared()
        historyRemoved(suffix, HistoryRemoval.Visit(gone.url, gone.time))
        return RemovedVisit(entry(gone), newer, visits.epoch, gone.id)
    }

    override fun canRestore(removed: RemovedVisit) = removed.epoch == visits.epoch && !visits.contains(removed.id)

    override fun restoreHistoryEntry(removed: RemovedVisit): Boolean =
        canRestore(removed) && removed.entry.let { visits.restore(Visit(it.title, it.url, it.time, removed.id)) }

    /** An old list that could not be read is kept until the user removes history: it may name what is being removed. */
    private fun dropUnreadableHistory() { if (prefs.contains(HISTORY_UNREADABLE_KEY)) prefs.edit().remove(HISTORY_UNREADABLE_KEY).apply() }

    override fun clearHistory() {
        visits.clear(); dropUnreadableHistory()
        historyCleared(); historyRangeCleared(suffix, null, System.currentTimeMillis())
        historyRemoved(suffix, HistoryRemoval.All)
    }

    override fun removeHistory(gone: (String) -> Boolean) {
        visits.removeUrls(gone); dropUnreadableHistory()
        historyRemoved(suffix, HistoryRemoval.Addresses(gone)) // told even with no visit here: a waiting upload may still list a tab
    }

    override fun clearHistorySince(windowMs: Long?, now: Long): Int {
        if (windowMs == null) return visits.count().also { clearHistory() }
        val n = visits.removeSince(now - windowMs); dropUnreadableHistory()
        if (n > 0) historyCleared()
        historyRemoved(suffix, HistoryRemoval.Since(windowMs, now))
        historyRangeCleared(suffix, windowMs, now) // tabs closed in that time go even when no visit was that recent
        return n
    }

    /** Removes the entries visited in the last hour; older and undated ones stay. */
    fun clearLastHour(now: Long = System.currentTimeMillis()): Int = clearHistorySince(HistoryLogic.HOUR, now)

    /** Adds the bookmarks of an imported file that are not already there, into their folders; returns how many were added.
     *  [noRoom] is told how many more were new but did not fit under [MAX_BOOKMARKS]. */
    fun importBookmarks(items: List<BookmarkIO.Node>, noRoom: (Int) -> Unit = {}): Int {
        val have = bookmarks.mapTo(HashSet()) { it.url }
        val fresh = items.filter { have.add(it.url) }
        val new = fresh.take((MAX_BOOKMARKS - bookmarks.size).coerceAtLeast(0))
        noRoom(fresh.size - new.size)
        if (new.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val plan = BookmarkFolders.planImport(folders, new.map { it.folders }, ::newFolderId, now)
        folders.clear(); folders.addAll(plan.folders)
        new.forEachIndexed { i, n -> bookmarks.add(Entry(n.title.ifBlank { n.url }, n.url, now, plan.ids[i], now)) }
        val urls = new.mapTo(HashSet()) { it.url }
        tombs.removeAll { it.url in urls }
        saveBookmarks(); saveTombs(); saveFolders(); onLocalChange()
        return new.size
    }

    /** The bookmarks as an HTML file every browser reads, folders included. */
    fun exportHtml(): String {
        val names = BookmarkFolders.flatten(folders).associate { (f, _) -> f.id to BookmarkFolders.path(folders, f.id).map { it.name } }
        return BookmarkIO.exportTree(bookmarks.map { BookmarkIO.Node(it.title, it.url, names[it.folder].orEmpty()) }, names.values.toList())
    }

    private fun saveDownloads() = save("downloads2", downloads) {
        JSONObject().put("i", it.id).put("n", it.name).put("u", it.url).put("k", it.kind).put("m", it.mime ?: "").put("s", it.state).put("d", it.done)
            .put("t", it.total).put("r", it.uri ?: "").put("e", it.etag ?: "").put("p", it.profile).put("a", it.ua ?: "").put("x", it.error ?: "")
    }

    /** Adds a download record, or replaces the one with the same id. Only finished rows are dropped to keep the list short. */
    fun putDownload(d: Download) {
        val i = downloads.indexOfFirst { it.id == d.id }
        if (i >= 0) downloads[i] = d else downloads.add(0, d)
        // A running, queued or paused row is never pushed out: its file would be lost track of.
        var at = downloads.lastIndex
        while (downloads.size > MAX_DOWNLOADS && at >= 0) {
            if (downloads[at].id != d.id && downloads[at].state in FINISHED) downloads.removeAt(at)
            at--
        }
        saveDownloads()
    }

    fun removeDownload(id: Long) { downloads.removeAll { it.id == id }; saveDownloads() }

    private fun saveBookmarks() = save("bookmarks", bookmarks) {
        JSONObject().put("t", it.title).put("u", it.url).put("w", it.time).also { o -> if (it.folder.isNotEmpty()) o.put("f", it.folder); if (it.moved > 0) o.put("m", it.moved) }
    }
    private fun saveFolders() = save("bookmark_folders", folders) { JSONObject().put("i", it.id).put("n", it.name).put("p", it.parent).put("w", it.time) }
    private fun saveFolderTombs() = save("folder_tombs", folderTombs) { JSONObject().put("u", it.url).put("w", it.time) }
    private fun saveTombs() = save("bookmark_tombs", tombs) { JSONObject().put("u", it.url).put("w", it.time) }
    private fun entomb(url: String) {
        tombs.removeAll { it.url == url }; tombs.add(0, SyncTomb(url, System.currentTimeMillis()))
        while (tombs.size > BookmarkSync.MAX_TOMBS) tombs.removeAt(tombs.lastIndex)
        saveTombs()
    }

    /** What this device has to say about bookmarks, for [io.github.mackweb.browser.engine.BookmarkSync.merge]. */
    fun syncState() = SyncState(
        bookmarks.map { SyncBookmark(it.title, it.url, it.time, it.folder, it.moved) }, tombs.toList(),
        folders = folders.toList(), folderTombs = folderTombs.toList(),
    )

    /** Replaces the bookmarks with a merged state. */
    fun applySync(state: SyncState) {
        bookmarks.clear(); bookmarks.addAll(state.bookmarks.map { Entry(it.title, it.url, it.time, it.folder, it.moved) })
        tombs.clear(); tombs.addAll(state.tombs)
        folders.clear(); folders.addAll(state.folders)
        folderTombs.clear(); folderTombs.addAll(state.folderTombs)
        saveBookmarks(); saveTombs(); saveFolders(); saveFolderTombs()
    }

    /** One bad stored entry is skipped, never the whole list: the next save would have written the loss down. */
    private fun <T> load(key: String, parse: (JSONObject) -> T): MutableList<T> {
        val out = ArrayList<T>()
        val arr = try { JSONArray(prefs.getString(key, "[]")) } catch (_: Exception) { return out }
        for (i in 0 until arr.length()) try { out += parse(arr.getJSONObject(i)) } catch (_: Exception) {}
        return out
    }

    private fun <T> save(key: String, items: List<T>, write: (T) -> JSONObject) {
        val arr = JSONArray()
        items.forEach { arr.put(write(it)) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    companion object {
        /** Runs after visits were cleared from any store: what else remembers visited sites goes too. Set by the composition root. */
        var historyCleared: () -> Unit = {}
        /** Runs for every deletion from the history of the profile with this [suffix], saying what went. */
        var historyRemoved: (suffix: String, removal: HistoryRemoval) -> Unit = { _, _ -> }
        /** Runs when the history of the profile with this [suffix] was cleared for the last [windowMs] (null = all time): recently closed tabs go with it. */
        var historyRangeCleared: (suffix: String, windowMs: Long?, now: Long) -> Unit = { _, _, _ -> }

        private const val MAX_BOOKMARKS = BookmarkSync.MAX_BOOKMARKS
        private const val MAX_DOWNLOADS = 50
        private val FINISHED = listOf("COMPLETED", "FAILED", "CANCELED")

        private fun lazyHistory(context: Context, suffix: String): () -> VisitStorage {
            val app = context.applicationContext
            return { Histories.forProfile(app, suffix, app.getSharedPreferences("browser_data$suffix", Context.MODE_PRIVATE)) }
        }
    }
}
