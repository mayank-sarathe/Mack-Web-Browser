package io.github.mackweb.browser.engine

/**
 * The rules of switching between tab groups: which tabs are shown while a group is chosen, which tab comes to the front,
 * and where next/previous go. `shown` is the chosen group, null for "All tabs". One rule stands over the others: the tab
 * in front is always among the shown ones. Pure: tabs and groups are ids.
 */
object TabGroupScope {
    /** The tabs listed while [shown] is chosen, in their own order. */
    fun visible(ids: List<Int>, groupOf: (Int) -> Int?, shown: Int?): List<Int> = if (shown == null) ids else ids.filter { groupOf(it) == shown }

    /**
     * The choice once a tab of group [frontGroup] is in front. "All tabs" stays. A chosen group follows the tab to its group,
     * and gives way to "All tabs" for a tab that is in none.
     */
    fun follow(shown: Int?, frontGroup: Int?): Int? = if (shown == null) null else frontGroup

    /**
     * The tab to bring forward when the choice changes to the tabs [members]: the one in front if it is among them, else the
     * one used last, private ones only when there is nothing else. Null when [members] is empty (a new tab is opened).
     */
    fun pick(members: List<Int>, front: Int?, recent: List<Int>, isPrivate: (Int) -> Boolean = { false }): Int? {
        if (front != null && front in members) return front
        val open = members.filterNot(isPrivate)
        return recent.firstOrNull { it in open } ?: open.firstOrNull() ?: recent.firstOrNull { it in members } ?: members.firstOrNull()
    }

    /** The tab [step] places from [current] among the shown [ids], wrapping around; null when there is nowhere else to go. */
    fun neighbour(ids: List<Int>, current: Int?, step: Int): Int? {
        if (ids.isEmpty()) return null
        val i = ids.indexOf(current)
        if (i < 0) return if (step < 0) ids.last() else ids.first()
        return if (ids.size < 2) null else ids[Math.floorMod(i + step, ids.size)]
    }

    /** The shown tab that takes over from [closed]: the one that slides into its place, or the last. Null when it was the only one. */
    fun afterClose(shownBefore: List<Int>, closed: Int): Int? {
        val i = shownBefore.indexOf(closed)
        val rest = shownBefore.filter { it != closed }
        return if (rest.isEmpty()) null else rest[i.coerceIn(0, rest.lastIndex)]
    }

    /** "Group 1", "Group 2", ...: the first such name that is free. */
    fun defaultName(used: Collection<String>): String = generateSequence(1) { it + 1 }.map { "Group $it" }.first { it !in used }
}
