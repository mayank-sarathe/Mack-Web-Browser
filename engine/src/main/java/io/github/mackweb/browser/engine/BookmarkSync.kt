package io.github.mackweb.browser.engine

/**
 * One item (a bookmark or a New Tab shortcut) as it travels between devices. [time] is when it was added or last renamed (0 = from before
 * sync existed). [folder] is the bookmark folder it is in and [moved] when it was put there; [moved] is 0 in the flat file older versions
 * write, so what they send never takes a bookmark out of its folder.
 */
data class SyncBookmark(val title: String, val url: String, val time: Long, val folder: String = "", val moved: Long = 0L)

/** A deleted item. Without these a deletion on one device would be undone by the next sync from another. */
data class SyncTomb(val url: String, val time: Long)

/** A set of items plus the deletions that go with it. */
data class SyncSet(val items: List<SyncBookmark>, val tombs: List<SyncTomb>) {
    companion object { val EMPTY = SyncSet(emptyList(), emptyList()) }
}

/** Everything that syncs: bookmarks and their folders, and the New Tab shortcut tiles ([shortcuts]). A folder tomb's `url` is the folder id. */
data class SyncState(
    val bookmarks: List<SyncBookmark>, val tombs: List<SyncTomb>, val shortcuts: SyncSet = SyncSet.EMPTY,
    val folders: List<BookmarkFolder> = emptyList(), val folderTombs: List<SyncTomb> = emptyList(),
) {
    /** Same content, ignoring order, so two devices that list the same tiles differently do not keep re-uploading. */
    fun sameContent(o: SyncState) = bookmarks.toSet() == o.bookmarks.toSet() && tombs.toSet() == o.tombs.toSet() &&
        shortcuts.items.toSet() == o.shortcuts.items.toSet() && shortcuts.tombs.toSet() == o.shortcuts.tombs.toSet() &&
        folders.toSet() == o.folders.toSet() && folderTombs.toSet() == o.folderTombs.toSet()

    companion object { val EMPTY = SyncState(emptyList(), emptyList()) }
}

/**
 * Merges the bookmarks, folders and shortcuts of two devices. Per address the newest event wins: an add or rename beats an older delete, a
 * delete beats an older add; which folder a bookmark is in is decided on its own, by the newest move. Folders of the same name made
 * apart on two devices become one. On an exact tie the item is kept, because losing data is worse than keeping a stray one. Bookmarks come out newest
 * first; shortcuts keep this device's order with new ones from the other device added at the end. Pure logic, no I/O.
 */
object BookmarkSync {
    const val MAX_BOOKMARKS = 2000
    const val MAX_SHORTCUTS = 24
    const val MAX_TOMBS = 2000
    /** What version 2.0.10 keeps: the flat file it shares with this version is written no bigger than it can hold. */
    const val V1_MAX_BOOKMARKS = 300
    const val V1_MAX_TOMBS = 500

    fun merge(local: SyncState, remote: SyncState, maxBookmarks: Int = MAX_BOOKMARKS, maxTombs: Int = MAX_TOMBS): SyncState {
        val folderTombs = newestTombs(local.folderTombs + remote.folderTombs)
        val twins = twinFolders(local.folders, remote.folders, folderTombs)
        return mergeJoined(joined(local, twins), joined(remote, twins), folderTombs, maxBookmarks, maxTombs)
    }

    private val oldestFirst = compareBy<BookmarkFolder>({ it.time }, { it.id })

    /**
     * Which folder ids stand for one folder, as losing id to winning id. A folder only this side has and one only the other side has,
     * with the same name in the same place, were made apart and are one: the older wins (then the smaller id). They are paired one to
     * one, so two same-named folders made on one device stay two. Parents are matched before their children. A folder a newer delete
     * already took is left out, so a folder made again under an old name keeps its contents.
     */
    private fun twinFolders(local: List<BookmarkFolder>, remote: List<BookmarkFolder>, tombs: Map<String, SyncTomb>): Map<String, String> {
        fun onlyIn(side: List<BookmarkFolder>, other: List<BookmarkFolder>): List<BookmarkFolder> {
            val shared = other.mapTo(HashSet()) { it.id }
            return side.sortedWith(oldestFirst.reversed()).distinctBy { it.id }
                .filter { f -> f.id.isNotBlank() && f.id !in shared && tombs[f.id]?.let { it.time > f.time } != true }
                .sortedWith(oldestFirst)
        }
        val mine = onlyIn(local, remote)
        val theirs = onlyIn(remote, local)
        val alias = HashMap<String, String>()
        val paired = HashSet<String>()
        fun places(side: List<BookmarkFolder>) = side.filter { it.id !in paired }.groupBy { (alias[it.parent] ?: it.parent) to BookmarkFolders.cleanName(it.name) }
        do {
            val before = alias.size
            val other = places(theirs)
            for ((place, here) in places(mine)) {
                here.zip(other[place].orEmpty()).forEach { (a, b) ->
                    val (win, lose) = if (oldestFirst.compare(a, b) <= 0) a to b else b to a
                    alias[lose.id] = win.id
                    paired += a.id; paired += b.id
                }
            }
        } while (alias.size > before)
        return alias
    }

    /**
     * [state] with every losing folder id replaced by the winner. What is rewritten counts as one millisecond newer, so a device that
     * still holds the losing folder cannot pull it back there.
     */
    private fun joined(state: SyncState, twins: Map<String, String>): SyncState {
        if (twins.isEmpty()) return state
        return state.copy(
            bookmarks = state.bookmarks.map { b -> twins[b.folder]?.let { b.copy(folder = it, moved = b.moved + 1) } ?: b },
            folders = state.folders.filter { it.id !in twins }.map { f -> twins[f.parent]?.let { f.copy(parent = it, time = f.time + 1) } ?: f },
        )
    }

    private fun mergeJoined(local: SyncState, remote: SyncState, folderTombs: Map<String, SyncTomb>, maxBookmarks: Int, maxTombs: Int): SyncState {
        val b = mergeSet(SyncSet(local.bookmarks, local.tombs), SyncSet(remote.bookmarks, remote.tombs), maxBookmarks, maxTombs, newestFirst = true)
        val s = mergeSet(local.shortcuts, remote.shortcuts, MAX_SHORTCUTS, maxTombs, newestFirst = false)
        val newest = LinkedHashMap<String, BookmarkFolder>()
        for (f in local.folders + remote.folders) {
            val cur = newest[f.id]
            if (cur == null || compareValuesBy(f, cur, { it.time }, { it.name }, { it.parent }) > 0) newest[f.id] = f
        }
        val folders = BookmarkFolders.normalize(newest.values.filter { f -> folderTombs[f.id]?.let { it.time > f.time } != true })
        val ids = folders.mapTo(HashSet()) { it.id }
        val marks = b.items.map { if (it.folder.isEmpty() || it.folder in ids) it else it.copy(folder = "") }
        val liveFolderTombs = folderTombs.values.filter { t -> newest[t.url]?.let { it.time >= t.time } != true }.sortedByDescending { it.time }.take(maxTombs)
        return SyncState(marks, b.tombs, s, folders, liveFolderTombs)
    }

    /** The state as the flat file holds it: no folders, and no more than an older version keeps. */
    fun flat(state: SyncState) = SyncState(
        // The address breaks ties (an import gives hundreds one time), so two devices pick the same ones and do not keep rewriting the file.
        state.bookmarks.sortedWith(compareByDescending<SyncBookmark> { it.time }.thenBy { it.url }).take(V1_MAX_BOOKMARKS).map { SyncBookmark(it.title, it.url, it.time) },
        state.tombs.sortedByDescending { it.time }.take(V1_MAX_TOMBS), state.shortcuts,
    )

    /** What one sync produces: the merged state, and what has to be written to each of the two files (null = already up to date). */
    data class FilePlan(val merged: SyncState, val v1: SyncState?, val v2: SyncState?)

    /** [v1] is the flat file every version reads and writes, [v2] the one that also holds folders. Both are read; each is written only if it changed. */
    fun plan(local: SyncState, v1: SyncState, v2: SyncState): FilePlan {
        val merged = merge(local, merge(v2, v1))
        val flat = flat(merged)
        return FilePlan(merged, flat.takeUnless { it.sameContent(v1) }, merged.takeUnless { it.sameContent(v2) })
    }

    private fun newestTombs(all: List<SyncTomb>): Map<String, SyncTomb> {
        val tombs = LinkedHashMap<String, SyncTomb>()
        for (t in all) {
            val cur = tombs[t.url]
            if (cur == null || t.time > cur.time) tombs[t.url] = t
        }
        return tombs
    }

    private fun mergeSet(local: SyncSet, remote: SyncSet, max: Int, maxTombs: Int, newestFirst: Boolean): SyncSet {
        val marks = LinkedHashMap<String, SyncBookmark>()
        val places = HashMap<String, SyncBookmark>()
        for (b in local.items + remote.items) {
            val cur = marks[b.url]
            if (cur == null || b.time > cur.time) marks[b.url] = b
            val at = places[b.url]
            if (at == null || b.moved > at.moved || (b.moved == at.moved && b.folder > at.folder)) places[b.url] = b
        }
        val tombs = newestTombs(local.tombs + remote.tombs)
        val live = marks.values.filter { b -> tombs[b.url]?.let { it.time > b.time } != true }
            .map { b -> places.getValue(b.url).let { b.copy(folder = it.folder, moved = it.moved) } }
        val liveTombs = tombs.values.filter { t -> marks[t.url]?.let { it.time >= t.time } != true }
        return SyncSet((if (newestFirst) live.sortedByDescending { it.time } else live).take(max), liveTombs.sortedByDescending { it.time }.take(maxTombs))
    }
}
