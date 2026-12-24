package io.github.mackweb.browser.engine

/** Pure tab-ordering and tab-flag helpers (pin, mute) so the rules can be tested without a WebView. */
object TabOrder {
    /** Pinned tabs first, each block keeping its own order. */
    fun pinnedFirst(ids: List<Int>, pinned: Set<Int>): List<Int> = ids.filter { it in pinned } + ids.filter { it !in pinned }

    /** Where a tab that was just pinned goes: the end of the pinned block. */
    fun insertionIndexForPin(ids: List<Int>, pinned: Set<Int>): Int = ids.count { it in pinned }

    /** Where a tab to duplicate [id] opens: right after it (after the pinned block when it is not pinned itself and [id] is not found). */
    fun duplicateIndex(ids: List<Int>, id: Int): Int = (ids.indexOf(id).takeIf { it >= 0 } ?: ids.lastIndex) + 1

    /** Ids to close for "close other tabs": everything but [keep] and pinned tabs. */
    fun others(ids: List<Int>, keep: Int, pinned: Set<Int>): List<Int> = ids.filter { it != keep && it !in pinned }

    /** Ids to close for "close tabs to the right": those after [id], except pinned ones. */
    fun toTheRight(ids: List<Int>, id: Int, pinned: Set<Int>): List<Int> {
        val i = ids.indexOf(id); if (i < 0) return emptyList()
        return ids.drop(i + 1).filter { it !in pinned }
    }
}

/** Saves per-tab booleans (pinned, muted) next to the saved tab URLs, in the same order. */
object TabFlagsCodec {
    fun encode(flags: List<Boolean>): String = flags.joinToString("") { if (it) "1" else "0" }
    fun decode(s: String?, count: Int): List<Boolean> = List(count) { s?.getOrNull(it) == '1' }
}
