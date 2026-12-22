package io.github.mackdex.browser.engine

/** One bookmark as it travels between devices. [time] is when it was added or last renamed (0 = from before sync existed). */
data class SyncBookmark(val title: String, val url: String, val time: Long)

/** A deleted bookmark. Without these a deletion on one device would be undone by the next sync from another. */
data class SyncTomb(val url: String, val time: Long)

data class SyncState(val bookmarks: List<SyncBookmark>, val tombs: List<SyncTomb>) {
    companion object { val EMPTY = SyncState(emptyList(), emptyList()) }
}

/**
 * Merges the bookmarks of two devices. Per address the newest event wins: an add or rename beats an older delete, a delete beats an
 * older add. On an exact tie the bookmark is kept, because losing data is worse than keeping a stray bookmark. Pure logic, no I/O.
 */
object BookmarkSync {
    const val MAX_BOOKMARKS = 300
    const val MAX_TOMBS = 500

    fun merge(local: SyncState, remote: SyncState, maxBookmarks: Int = MAX_BOOKMARKS, maxTombs: Int = MAX_TOMBS): SyncState {
        val marks = LinkedHashMap<String, SyncBookmark>()
        for (b in local.bookmarks + remote.bookmarks) {
            val cur = marks[b.url]
            if (cur == null || b.time > cur.time) marks[b.url] = b
        }
        val tombs = LinkedHashMap<String, SyncTomb>()
        for (t in local.tombs + remote.tombs) {
            val cur = tombs[t.url]
            if (cur == null || t.time > cur.time) tombs[t.url] = t
        }
        val liveMarks = marks.values.filter { b -> tombs[b.url]?.let { it.time > b.time } != true }
        val liveTombs = tombs.values.filter { t -> marks[t.url]?.let { it.time >= t.time } != true }
        return SyncState(
            liveMarks.sortedByDescending { it.time }.take(maxBookmarks),
            liveTombs.sortedByDescending { it.time }.take(maxTombs),
        )
    }
}
