package io.github.mackweb.browser.ui

/** One history entry taken out, kept so that it can be put back. [epoch] tells whether history was cleared since. */
class RemovedVisit(val entry: BrowserStore.Entry, val index: Int, val epoch: Int)

/**
 * The browsing history of one profile. What shows or clears history goes through this, so that where it is kept can change
 * without touching them. Entries come newest first. Private and Guest tabs are never recorded by the callers.
 */
interface HistoryRepository {
    fun history(): List<BrowserStore.Entry>
    fun addHistory(title: String, url: String)
    /** Removes the one entry of [url] visited at [time]; null when there is none. */
    fun removeHistoryEntry(url: String, time: Long): RemovedVisit?
    /** False once history was cleared after the removal: what was cleared must not come back. */
    fun canRestore(removed: RemovedVisit): Boolean
    fun restoreHistoryEntry(removed: RemovedVisit): Boolean
    /** Drops the visits [gone] answers true for ("Forget this site"). */
    fun removeHistory(gone: (String) -> Boolean)
    /** Removes what was visited in the last [windowMs] (null = all time); returns how many entries went. */
    fun clearHistorySince(windowMs: Long?, now: Long = System.currentTimeMillis()): Int
    fun clearHistory()
}
