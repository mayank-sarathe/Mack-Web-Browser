package io.github.mackweb.browser.engine

/**
 * What is needed to bring a closed tab back: address, title, where it was filed, how far it was scrolled, whether it was pinned.
 * [closedAt] is when it was closed, for clearing a time range (0 = not known: it goes only with all time).
 */
data class ClosedTab(val url: String, val title: String = "", val groupId: Int? = null, val workspace: String? = null, val scrollY: Int = 0, val pinned: Boolean = false, val closedAt: Long = 0L)

/** The most recently closed tabs of one profile, newest first, capped at [limit]. Private tabs are never pushed. Pure. */
class ClosedTabStack(private val limit: Int = LIMIT) {
    private val items = ArrayDeque<ClosedTab>()
    val size get() = items.size
    fun isEmpty() = items.isEmpty()

    /** Ignored when the page cannot be reopened (blank, internal). */
    fun push(t: ClosedTab) {
        if (!UrlPolicy.isNavigable(t.url) || t.url == UrlPolicy.BLANK) return
        items.addFirst(t)
        while (items.size > limit) items.removeLast()
    }

    fun pop(): ClosedTab? = items.removeFirstOrNull()
    fun peek(): ClosedTab? = items.firstOrNull()
    /** Takes [t] out wherever it is (it was reopened from the list). False when it is no longer there. */
    fun remove(t: ClosedTab): Boolean = items.remove(t)
    operator fun contains(t: ClosedTab) = t in items
    /** Drops the tabs closed in the last [windowMs]; null is all of them. */
    fun removeSince(windowMs: Long?, now: Long) { items.removeAll { HistoryLogic.inRange(it.closedAt, now, windowMs) } }
    fun clear() = items.clear()
    fun removeIf(gone: (ClosedTab) -> Boolean) { items.removeAll(gone) }
    fun snapshot(): List<ClosedTab> = items.toList()

    companion object { const val LIMIT = 20 }
}

/** One [ClosedTabStack] per profile: a tab closed in one profile never comes back in another. */
class ClosedTabs(private val limit: Int = ClosedTabStack.LIMIT) {
    private val byProfile = HashMap<String, ClosedTabStack>()
    fun of(profileId: String): ClosedTabStack = byProfile.getOrPut(profileId) { ClosedTabStack(limit) }
    fun forget(profileId: String) { byProfile.remove(profileId) }
}
