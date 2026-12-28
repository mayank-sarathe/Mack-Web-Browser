package io.github.mackweb.browser.engine

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/** Keeps the Back history of the open normal tabs across restarts. Called on the main thread. */
interface TabStates {
    /** The key this tab's state is kept under. It is saved with the session and handed back to [adopt] at the next start. */
    fun keyFor(tab: EngineTab): String
    fun adopt(tab: EngineTab, key: String)
    /** Writes what the tab has now. Nothing is written for a private tab or in a Guest session. */
    fun save(tab: EngineTab)
    /** [save], but not again for the same tab within a short time: for "a page finished", which can fire many times. */
    fun saveSoon(tab: EngineTab)
    /** Hands a sleeping tab its saved state, just before it wakes. */
    fun load(tab: EngineTab)
    /** The tab was closed. */
    fun drop(tab: EngineTab)
    /** The session of the open profile was saved with these keys: every other file of that profile goes. */
    fun retain(keys: Set<String>)
    /** Everything saved for the profile with this preferences suffix goes. */
    fun wipe(suffix: String)
    /** The saved states that lead to an address [covers] answers true for go. */
    fun forgetSites(suffix: String, covers: (String) -> Boolean)
    /** Waits until the queued writes are done. */
    fun flush()
}

/**
 * Saved and open Back history follow what was deleted from the history of the profile with this [suffix]. [openTabs] are that profile's
 * open normal tabs, empty when another profile is in use. The engine's saved steps carry no times and cannot be taken out one by one:
 * a time range takes all of them, and a removed address takes the whole Back history of every tab that leads to it.
 */
fun TabStates.followRemoval(suffix: String, removal: HistoryRemoval, openTabs: List<EngineTab>) {
    val covers: ((String) -> Boolean)? = when (removal) {
        is HistoryRemoval.Visit -> { url -> url == removal.url }
        is HistoryRemoval.Addresses -> removal.covers
        is HistoryRemoval.Since, HistoryRemoval.All -> null
    }
    if (covers == null) { wipe(suffix); openTabs.forEach { it.forgetBackHistory() } }
    else { forgetSites(suffix, covers); openTabs.filter { it.backForwardUrls().any(covers) }.forEach { it.forgetBackHistory() } }
}

/** Nothing is kept. */
object NoTabStates : TabStates {
    override fun keyFor(tab: EngineTab) = ""
    override fun adopt(tab: EngineTab, key: String) {}
    override fun save(tab: EngineTab) {}
    override fun saveSoon(tab: EngineTab) {}
    override fun load(tab: EngineTab) {}
    override fun drop(tab: EngineTab) {}
    override fun retain(keys: Set<String>) {}
    override fun wipe(suffix: String) {}
    override fun forgetSites(suffix: String, covers: (String) -> Boolean) {}
    override fun flush() {}
}

/**
 * [files] gives the files of a profile's preferences suffix; [suffix] and [guest] say who is browsing now. Files are written on [io],
 * which must run its jobs one at a time and in order. Removing happens at once, on the calling thread.
 */
class TabStateKeeper(
    private val files: (suffix: String) -> TabStateFiles,
    private val suffix: () -> String,
    private val guest: () -> Boolean,
    private val io: Executor,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) : TabStates {
    private class Slot(val key: String, val suffix: String) { var savedAt: Long? = null }

    /** By tab object: engine tab ids start again at 1. Weak, so a tab torn down by a profile switch is not held. */
    private val slots = java.util.WeakHashMap<EngineTab, Slot>()

    private fun slot(tab: EngineTab) = slots.getOrPut(tab) { Slot(java.util.UUID.randomUUID().toString(), suffix()) }

    override fun keyFor(tab: EngineTab): String = slot(tab).key

    override fun adopt(tab: EngineTab, key: String) { if (key.isNotEmpty()) slots[tab] = Slot(key, suffix()) }

    override fun save(tab: EngineTab) {
        if (guest() || tab.isPrivate) return
        val snapshot = tab.snapshot() ?: return
        val slot = slot(tab)
        slot.savedAt = clock()
        val store = files(slot.suffix)
        val stamp = store.stamp()
        io.execute { runCatching { store.write(slot.key, snapshot, stamp) } }
    }

    override fun saveSoon(tab: EngineTab) {
        val last = slots[tab]?.savedAt
        if (last == null || clock() - last >= MIN_GAP_MS) save(tab)
    }

    override fun load(tab: EngineTab) {
        if (guest() || tab.isPrivate || !tab.isSleeping) return
        val slot = slots[tab] ?: return
        // Read behind the queued writes, so a state saved a moment ago (the activity was rebuilt) is the one read.
        await { files(slot.suffix).read(slot.key) }?.let(tab::restoreSnapshot)
    }

    override fun drop(tab: EngineTab) {
        val slot = slots.remove(tab) ?: return
        files(slot.suffix).delete(slot.key)
    }

    override fun retain(keys: Set<String>) {
        if (guest()) return
        val store = files(suffix())
        io.execute { runCatching { store.retain(keys) } }
    }

    override fun wipe(suffix: String) = files(suffix).wipe()

    override fun forgetSites(suffix: String, covers: (String) -> Boolean) = files(suffix).removeWhere(covers)

    override fun flush() { await { } }

    /** Runs [job] on [io] and waits for it, a short time at most: the main thread is waiting. */
    private fun <T> await(job: () -> T): T? {
        val done = CountDownLatch(1)
        var result: T? = null
        io.execute { try { result = job() } catch (_: Exception) {} finally { done.countDown() } }
        return if (done.await(WAIT_MS, TimeUnit.MILLISECONDS)) result else null
    }

    private companion object {
        const val MIN_GAP_MS = 2000L
        const val WAIT_MS = 2000L
    }
}
