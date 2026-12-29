package io.github.mackweb.browser.engine

/** One page a tab group keeps while it is not open as a tab. */
data class GroupPage(val url: String, val title: String = "")

/**
 * Saved tab groups. The one rule: a group's saved pages are those of its pages that are not open as tabs right now. They are added when the
 * group is closed and taken out, one by one, as they are opened again, so nothing is lost and nothing shows twice. Pure.
 */
object SavedGroups {
    const val LIMIT = TabLimit.MAX_TABS

    /** Whether a tab's page may be kept. A private tab's never is: it must not reach the disk. */
    fun keeps(url: String, private: Boolean): Boolean =
        !private && (InternalPage.isInternal(url) || (UrlPolicy.isNavigable(url) && url != UrlPolicy.BLANK))

    /** The pages after [closing] tabs of the group went: those first, in their order, then what it kept before and they did not have. */
    fun remember(saved: List<GroupPage>, closing: List<GroupPage>): List<GroupPage> {
        if (closing.isEmpty()) return saved
        val urls = closing.mapTo(HashSet()) { it.url }
        return (closing + saved.filter { it.url !in urls }).take(LIMIT)
    }

    /**
     * One tab of the group is closed on its own. A group is never left an empty shell: when that was its last open tab and it keeps
     * nothing, it keeps this page. Closing any other tab just takes the page out of the group.
     */
    fun closedOne(saved: List<GroupPage>, page: GroupPage, openAfter: Int): List<GroupPage> =
        if (openAfter == 0 && saved.isEmpty()) listOf(page) else saved

    /** A page of the group is open again (one closed tab brought back): it is no longer "kept". */
    fun reopened(saved: List<GroupPage>, url: String): List<GroupPage> {
        val i = saved.indexOfFirst { it.url == url }
        return if (i < 0) saved else saved.filterIndexed { at, _ -> at != i }
    }

    private fun count(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

    /** What a screen reader hears for a group's chip in the bookmarks bar or its row in the tab panel. */
    fun describe(name: String, open: Int, saved: Int): String = when {
        open > 0 && saved > 0 -> "Tab group $name, ${count(open, "tab")} open, ${count(saved, "saved page")}"
        open > 0 -> "Tab group $name, ${count(open, "tab")} open"
        saved > 0 -> "Saved tab group $name, closed, ${count(saved, "page")}"
        else -> "Saved tab group $name, empty"
    }
}

/** Where tabs and whole groups go when a group is collapsed or moved. Pure: tabs and groups are ids. */
object TabGroupMoves {
    /**
     * The tab to bring forward before the group of [current] is collapsed: the next one along that no collapsed group hides, else the one
     * before, private only as [current] is when there is such a tab. Null when every tab would be hidden: a new tab is opened then.
     * [ids] are the shown tabs in strip order; [collapsed] already counts the group being collapsed.
     */
    fun leaveFor(ids: List<Int>, groupOf: (Int) -> Int?, collapsed: (Int) -> Boolean, current: Int, isPrivate: (Int) -> Boolean = { false }): Int? {
        val at = ids.indexOf(current)
        if (at < 0) return null
        val after = ids.drop(at + 1); val before = ids.take(at).asReversed()
        val open = (after + before).filter { t -> groupOf(t)?.let(collapsed) != true }
        val private = isPrivate(current)
        return open.firstOrNull { isPrivate(it) == private } ?: open.firstOrNull()
    }

    /**
     * The tab order with group [group] one place towards the start ([step] -1) or the end (+1), past a whole neighbouring group or one tab.
     * Pinned tabs stay where they are. Null when nothing can move. [ids] is every open tab.
     */
    fun move(ids: List<Int>, pinned: Set<Int>, groupOf: (Int) -> Int?, group: Int, step: Int): List<Int>? {
        val pins = ids.filter { it in pinned }
        val blocks = ArrayList<MutableList<Int>>()
        var lastGroup: Int? = null
        for (t in TabGroupLogic.order(ids.filter { it !in pinned }, groupOf)) {
            val g = groupOf(t)
            if (g != null && g == lastGroup) blocks.last().add(t) else blocks.add(mutableListOf(t))
            lastGroup = g
        }
        val i = blocks.indexOfFirst { groupOf(it.first()) == group }
        val j = i + step
        if (i < 0 || j < 0 || j >= blocks.size) return null
        blocks[i] = blocks[j].also { blocks[j] = blocks[i] }
        return pins + blocks.flatten()
    }

    /**
     * The tab order after group [group] is dragged next to the tab [anchor]: before it, or [after] it. A group is never split: beside a
     * tab of another group means beside that whole group. Pinned tabs stay where they are. Null when nothing would change.
     */
    fun moveNextTo(ids: List<Int>, pinned: Set<Int>, groupOf: (Int) -> Int?, group: Int, anchor: Int, after: Boolean): List<Int>? {
        val pins = ids.filter { it in pinned }
        // The strip draws a group where its first member is, so one with a pinned tab cannot be seen to move.
        if (pins.any { groupOf(it) == group }) return null
        val shown = TabGroupLogic.order(ids.filter { it !in pinned }, groupOf)
        val moving = shown.filter { groupOf(it) == group }
        val others = shown.filter { groupOf(it) != group }
        if (moving.isEmpty() || anchor !in others) return null
        val beside = groupOf(anchor)
        val at = if (beside == null) others.indexOf(anchor) + (if (after) 1 else 0)
            else if (after) others.indexOfLast { groupOf(it) == beside } + 1 else others.indexOfFirst { groupOf(it) == beside }
        val next = others.toMutableList().apply { addAll(at, moving) }
        return if (next == shown) null else pins + next
    }
}
