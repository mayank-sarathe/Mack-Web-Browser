package io.github.mackweb.browser.engine

/** How the phone's tab switcher shows the tabs: thumbnails in two columns, or the side panel's list. Saved by name. */
enum class PhoneTabView(val label: String) {
    CARDS("Cards"), LIST("List");

    companion object {
        /** The saved name, or [CARDS] for anything missing or unknown. */
        fun parse(name: String?): PhoneTabView = entries.firstOrNull { it.name == name } ?: CARDS
    }
}

/**
 * The rules of dragging a tab to a new place, in the top strip, the side panel and the phone's list. Pure: the view says what is shown
 * ([TabPanelList.Entry], top to bottom or start to end) and where the pointer is; this says what that means and what the tab order is
 * afterwards. The order it returns is the order the session is saved in.
 *
 * The rules:
 * - A pinned tab moves only among the pinned tabs, and no other tab can be put between them. Pinning and unpinning are the only ways in and out.
 * - Dropping on a tab of a group, or on the lower half of a group's header, puts the tab in that group. A collapsed group takes it at its end.
 * - Dropping on a tab outside every group, on the upper half of a header (just before that group) or below everything takes it out of its group.
 * - Nothing else changes: the tab in use stays in use, a split-view pair stays a pair, private tabs move like any other.
 */
object TabReorder {
    enum class Kind { BEFORE_TAB, AFTER_TAB, BEFORE_GROUP, GROUP_START, GROUP_END, AFTER_GROUP }

    /**
     * What a drop at one place means. [tabId] is the tab it goes next to ([Kind.BEFORE_TAB], [Kind.AFTER_TAB]); [anchorGroup] the group it goes
     * next to or into. [groupId] is the group the dragged tab is in afterwards (null: none). [markerIndex] and [markerAfter] say where the
     * insertion line is drawn: before or after that entry.
     */
    data class Placement(val kind: Kind, val tabId: Int?, val anchorGroup: Int?, val groupId: Int?, val markerIndex: Int, val markerAfter: Boolean) {
        /** The line is drawn indented, under the group's rows, because the tab joins that group. */
        val joinsGroup: Boolean get() = groupId != null
    }

    /** The order of every open tab after the drop, and the dragged tab's group. */
    data class Plan(val ids: List<Int>, val groupId: Int?)

    private fun tabOf(e: TabPanelList.Entry): Int? = when (e) { is TabPanelList.Entry.Pinned -> e.tabId; is TabPanelList.Entry.Tab -> e.tabId; is TabPanelList.Entry.Group -> null }

    /**
     * The pointer is over entry [over] of [entries], in its later half when [after]. An [over] at or past the end means below (or after)
     * everything. Returns null when the drop would do nothing a user could see from the gesture alone (the tab dropped on itself, or the
     * dragged tab is no longer shown).
     */
    fun place(entries: List<TabPanelList.Entry>, dragId: Int, over: Int, after: Boolean, groupOf: (Int) -> Int?): Placement? {
        val self = entries.indexOfFirst { tabOf(it) == dragId }
        if (self < 0) return null
        if (entries[self] is TabPanelList.Entry.Pinned) {
            val e = entries.getOrNull(over)
            if (e is TabPanelList.Entry.Pinned) return if (e.tabId == dragId) null else Placement(if (after) Kind.AFTER_TAB else Kind.BEFORE_TAB, e.tabId, null, groupOf(dragId), over, after)
            // Anywhere outside the pinned tabs: it stays pinned, at the end of them.
            val last = entries.indexOfLast { it is TabPanelList.Entry.Pinned }
            return if (last == self) null else Placement(Kind.AFTER_TAB, tabOf(entries[last]), null, groupOf(dragId), last, true)
        }
        val firstFree = entries.indexOfFirst { it !is TabPanelList.Entry.Pinned }
        var o = over; var a = after
        if (o < firstFree) { o = firstFree; a = false } // over the pinned tabs: as close to them as an unpinned tab can get
        if (o >= entries.size) {
            val lastIndex = entries.lastIndex
            return when (val last = entries[lastIndex]) {
                is TabPanelList.Entry.Group -> Placement(Kind.AFTER_GROUP, null, last.groupId, null, lastIndex, true)
                is TabPanelList.Entry.Tab ->
                    if (last.groupId != null) Placement(Kind.AFTER_GROUP, null, last.groupId, null, lastIndex, true)
                    else if (last.tabId == dragId) null
                    else Placement(Kind.AFTER_TAB, last.tabId, null, null, lastIndex, true)
                is TabPanelList.Entry.Pinned -> null
            }
        }
        return when (val e = entries[o]) {
            is TabPanelList.Entry.Tab -> if (e.tabId == dragId) null else Placement(if (a) Kind.AFTER_TAB else Kind.BEFORE_TAB, e.tabId, e.groupId, e.groupId, o, a)
            is TabPanelList.Entry.Group ->
                if (!a) Placement(Kind.BEFORE_GROUP, null, e.groupId, null, o, false)
                else Placement(if (e.collapsed) Kind.GROUP_END else Kind.GROUP_START, null, e.groupId, e.groupId, o, true)
            is TabPanelList.Entry.Pinned -> null
        }
    }

    /**
     * [allIds] is every open tab in its saved order (also the ones a workspace filter hides). Returns the new order and group, or null when
     * the drop changes neither. Tabs of one group are next to each other in the result, exactly as they are drawn, so what is saved is what is seen.
     */
    fun plan(allIds: List<Int>, pinned: Set<Int>, groupOf: (Int) -> Int?, dragId: Int, p: Placement): Plan? {
        if (dragId !in allIds) return null
        val pins = allIds.filter { it in pinned }
        val rest = allIds.filter { it !in pinned }
        if (dragId in pinned) {
            val others = pins - dragId
            val at = p.tabId?.let { others.indexOf(it) }?.takeIf { it >= 0 } ?: return null
            val next = others.toMutableList().apply { add(if (p.kind == Kind.AFTER_TAB) at + 1 else at, dragId) }
            return if (next == pins) null else Plan(next + rest, groupOf(dragId))
        }
        val without: (Int) -> Int? = { if (it == dragId) null else groupOf(it) }
        val shown = TabGroupLogic.order(rest - dragId, without)
        fun first(g: Int?) = shown.indexOfFirst { without(it) == g }
        fun last(g: Int?) = shown.indexOfLast { without(it) == g }
        // The dragged tab is its group's only tab and is dropped just outside that group: it leaves the group where it stands.
        val alone = p.anchorGroup != null && p.anchorGroup == groupOf(dragId) && first(p.anchorGroup) < 0
        val at = when (p.kind) {
            Kind.BEFORE_TAB -> shown.indexOf(p.tabId)
            Kind.AFTER_TAB -> shown.indexOf(p.tabId).let { if (it < 0) -1 else it + 1 }
            Kind.BEFORE_GROUP, Kind.AFTER_GROUP -> if (alone) TabGroupLogic.order(rest, groupOf).indexOf(dragId) else if (p.kind == Kind.BEFORE_GROUP) first(p.anchorGroup) else last(p.anchorGroup).let { if (it < 0) -1 else it + 1 }
            Kind.GROUP_START -> first(p.anchorGroup)
            Kind.GROUP_END -> last(p.anchorGroup).let { if (it < 0) -1 else it + 1 }
        }
        // The anchor is gone, or the tab was dropped into the group it alone makes up: nothing to do.
        if (at < 0) return null
        val next = pins + shown.toMutableList().apply { add(at, dragId) }
        val before = pins + TabGroupLogic.order(rest, groupOf)
        return if (next == before && p.groupId == groupOf(dragId)) null else Plan(next, p.groupId)
    }

    /** [place] and [plan] in one step: what the drop does, or null for nothing. */
    fun drop(entries: List<TabPanelList.Entry>, allIds: List<Int>, pinned: Set<Int>, groupOf: (Int) -> Int?, dragId: Int, over: Int, after: Boolean): Plan? =
        place(entries, dragId, over, after, groupOf)?.let { plan(allIds, pinned, groupOf, dragId, it) }

    /** The entries a dragged tab can be dropped on: pinned tabs for a pinned tab, everything else for the others. */
    fun eligible(entries: List<TabPanelList.Entry>, dragId: Int): List<Int> {
        val pinnedDrag = entries.any { it is TabPanelList.Entry.Pinned && it.tabId == dragId }
        return entries.indices.filter { (entries[it] is TabPanelList.Entry.Pinned) == pinnedDrag }
    }

    // ---- where the pointer is ----

    /** One entry's place on screen, in the container's own pixels. For a row or a chip only the main axis matters. */
    data class Box(val index: Int, val left: Int, val top: Int, val right: Int, val bottom: Int)

    data class Hit(val over: Int, val after: Boolean)

    /**
     * Rows in a column ([vertical]) or chips in a row. [pos] runs along that axis; in a right-to-left strip the caller mirrors both the boxes
     * and the position first. Before the first box means before it, in a gap means before the next one, past the last means [pastEnd].
     */
    fun hitLinear(boxes: List<Box>, pos: Int, vertical: Boolean, pastEnd: Int): Hit? {
        if (boxes.isEmpty()) return null
        for (b in boxes) {
            val start = if (vertical) b.top else b.left; val end = if (vertical) b.bottom else b.right
            if (pos < end) return Hit(b.index, pos >= (start + end) / 2)
        }
        return Hit(pastEnd, true)
    }

    /**
     * Tiles in a grid: the nearest tile, and the half of it the pointer is on. Tiles side by side split left and right (mirrored when
     * [rtl]); tiles in a single column (the rail) split top and bottom.
     */
    fun hitGrid(boxes: List<Box>, x: Int, y: Int, rtl: Boolean): Hit? {
        val b = boxes.minByOrNull { val cx = (it.left + it.right) / 2 - x; val cy = (it.top + it.bottom) / 2 - y; cx.toLong() * cx + cy.toLong() * cy } ?: return null
        if (oneColumn(boxes)) return Hit(b.index, y >= (b.top + b.bottom) / 2)
        val pastCentre = x >= (b.left + b.right) / 2
        return Hit(b.index, pastCentre != rtl)
    }

    /** More than one tile and all of them under each other. */
    fun oneColumn(boxes: List<Box>): Boolean = boxes.size > 1 && boxes.all { it.left == boxes[0].left }

    /**
     * How far the list scrolls in one frame while a tab is held near an end of what is visible: nothing in the middle, faster the closer
     * the pointer is to the edge (or beyond it), never more than [maxStep]. Negative scrolls towards the start.
     */
    fun edgeScroll(pos: Int, start: Int, end: Int, zone: Int, maxStep: Int): Int {
        if (zone <= 0 || end - start < zone * 2) return 0
        val intoStart = start + zone - pos; val intoEnd = pos - (end - zone)
        return when {
            intoStart > 0 -> -(maxStep * minOf(intoStart, zone) / zone).coerceAtLeast(1)
            intoEnd > 0 -> (maxStep * minOf(intoEnd, zone) / zone).coerceAtLeast(1)
            else -> 0
        }
    }
}
