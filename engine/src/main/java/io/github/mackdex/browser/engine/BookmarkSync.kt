package io.github.mackdex.browser.engine

/** One item (a bookmark or a New Tab shortcut) as it travels between devices. [time] is when it was added or last renamed (0 = from before sync existed). */
data class SyncBookmark(val title: String, val url: String, val time: Long)

/** A deleted item. Without these a deletion on one device would be undone by the next sync from another. */
data class SyncTomb(val url: String, val time: Long)

/** A set of items plus the deletions that go with it. */
data class SyncSet(val items: List<SyncBookmark>, val tombs: List<SyncTomb>) {
    companion object { val EMPTY = SyncSet(emptyList(), emptyList()) }
}

/** Everything that syncs: bookmarks, and the New Tab shortcut tiles ([shortcuts]). */
data class SyncState(val bookmarks: List<SyncBookmark>, val tombs: List<SyncTomb>, val shortcuts: SyncSet = SyncSet.EMPTY) {
    /** Same content, ignoring order, so two devices that list the same tiles differently do not keep re-uploading. */
    fun sameContent(o: SyncState) = bookmarks.toSet() == o.bookmarks.toSet() && tombs.toSet() == o.tombs.toSet() &&
        shortcuts.items.toSet() == o.shortcuts.items.toSet() && shortcuts.tombs.toSet() == o.shortcuts.tombs.toSet()

    companion object { val EMPTY = SyncState(emptyList(), emptyList()) }
}

/**
 * Merges the bookmarks and shortcuts of two devices. Per address the newest event wins: an add or rename beats an older delete, a delete
 * beats an older add. On an exact tie the item is kept, because losing data is worse than keeping a stray one. Bookmarks come out newest
 * first; shortcuts keep this device's order with new ones from the other device added at the end. Pure logic, no I/O.
 */
object BookmarkSync {
    const val MAX_BOOKMARKS = 300
    const val MAX_SHORTCUTS = 24
    const val MAX_TOMBS = 500

    fun merge(local: SyncState, remote: SyncState, maxBookmarks: Int = MAX_BOOKMARKS, maxTombs: Int = MAX_TOMBS): SyncState {
        val b = mergeSet(SyncSet(local.bookmarks, local.tombs), SyncSet(remote.bookmarks, remote.tombs), maxBookmarks, maxTombs, newestFirst = true)
        val s = mergeSet(local.shortcuts, remote.shortcuts, MAX_SHORTCUTS, maxTombs, newestFirst = false)
        return SyncState(b.items, b.tombs, s)
    }

    private fun mergeSet(local: SyncSet, remote: SyncSet, max: Int, maxTombs: Int, newestFirst: Boolean): SyncSet {
        val marks = LinkedHashMap<String, SyncBookmark>()
        for (b in local.items + remote.items) {
            val cur = marks[b.url]
            if (cur == null || b.time > cur.time) marks[b.url] = b
        }
        val tombs = LinkedHashMap<String, SyncTomb>()
        for (t in local.tombs + remote.tombs) {
            val cur = tombs[t.url]
            if (cur == null || t.time > cur.time) tombs[t.url] = t
        }
        val live = marks.values.filter { b -> tombs[b.url]?.let { it.time > b.time } != true }
        val liveTombs = tombs.values.filter { t -> marks[t.url]?.let { it.time >= t.time } != true }
        return SyncSet((if (newestFirst) live.sortedByDescending { it.time } else live).take(max), liveTombs.sortedByDescending { it.time }.take(maxTombs))
    }
}
