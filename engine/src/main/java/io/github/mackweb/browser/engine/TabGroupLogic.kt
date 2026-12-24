package io.github.mackweb.browser.engine

/** Ordering and visibility for coloured, collapsible tab groups. Pure: the UI supplies ids and lookups. */
object TabGroupLogic {
    /** One strip entry: a group header (tabId null), or a tab (groupId null when ungrouped). */
    data class Item(val groupId: Int?, val tabId: Int?, val count: Int = 0) { val isHeader get() = tabId == null }

    /**
     * Tabs of one group are pulled next to each other, at the place of the group's first tab, behind a header.
     * A collapsed group shows only its header, except [keepVisible] (the tab being used) which always stays.
     */
    fun arrange(tabIds: List<Int>, groupOf: (Int) -> Int?, collapsed: (Int) -> Boolean, keepVisible: Int? = null): List<Item> {
        val members = LinkedHashMap<Int, MutableList<Int>>()
        tabIds.forEach { t -> groupOf(t)?.let { members.getOrPut(it) { ArrayList() }.add(t) } }
        val out = ArrayList<Item>(); val done = HashSet<Int>()
        for (t in tabIds) {
            val g = groupOf(t)
            if (g == null) { out += Item(null, t); continue }
            if (!done.add(g)) continue
            val m = members.getValue(g)
            out += Item(g, null, m.size)
            if (!collapsed(g)) m.forEach { out += Item(g, it) } else if (keepVisible != null && keepVisible in m) out += Item(g, keepVisible)
        }
        return out
    }

    /** Tab ids in the order the strip shows them, collapsed members included: this is the real tab order after grouping. */
    fun order(tabIds: List<Int>, groupOf: (Int) -> Int?): List<Int> = arrange(tabIds, groupOf, { false }).mapNotNull { it.tabId }

    /** Palette used for new groups, in order; the n-th new group takes the next free one. */
    val PALETTE = listOf("#2F6BFF", "#E5484D", "#F2A900", "#1E9E6A", "#8B5CF6", "#0E9AA7", "#C2417A", "#667085")

    fun nextColor(used: Collection<Int>): Int = PALETTE.indices.firstOrNull { it !in used } ?: (used.size % PALETTE.size)
}
