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

    /**
     * [ids] with [id] moved by [step] places (-1 = up or left, +1 = down or right). A tab never crosses the edge of the pinned block:
     * pinning and unpinning are the only ways in and out of it. Returns [ids] itself when nothing can move.
     */
    fun move(ids: List<Int>, pinned: Set<Int>, id: Int, step: Int): List<Int> {
        val from = ids.indexOf(id); if (from < 0 || step == 0) return ids
        val pinnedCount = ids.count { it in pinned }
        val range = if (id in pinned) 0 until pinnedCount else pinnedCount until ids.size
        val to = (from + step).coerceIn(range.first, range.last)
        if (to == from) return ids
        return ids.toMutableList().apply { removeAt(from); add(to, id) }
    }
}

/** Saves per-tab booleans (pinned, muted) next to the saved tab URLs, in the same order. */
object TabFlagsCodec {
    fun encode(flags: List<Boolean>): String = flags.joinToString("") { if (it) "1" else "0" }
    fun decode(s: String?, count: Int): List<Boolean> = List(count) { s?.getOrNull(it) == '1' }
}

/** Saves the tab titles next to the saved tab URLs, one line each in the same order: a tab that waits asleep after a start shows its own. */
object TabTitlesCodec {
    fun encode(titles: List<String>): String = titles.joinToString("\n") { it.replace('\n', ' ').replace('\r', ' ') }
    fun decode(s: String?, count: Int): List<String> { val lines = s.orEmpty().split('\n'); return List(count) { lines.getOrNull(it).orEmpty() } }
}
