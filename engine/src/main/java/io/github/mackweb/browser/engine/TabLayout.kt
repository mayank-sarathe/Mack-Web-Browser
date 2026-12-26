package io.github.mackweb.browser.engine

/**
 * Where the tabs are: the strip above the toolbar, or a panel beside the page. Saved by name. Start and end follow the reading direction,
 * so [SIDE_START] is the left edge in English and the right edge in a right-to-left language; [label] always names the side the eye sees.
 */
enum class TabBarPosition {
    TOP, SIDE_START, SIDE_END;

    val isSide: Boolean get() = this != TOP

    fun label(rtl: Boolean = false): String = when (this) {
        TOP -> "Top strip"
        SIDE_START -> if (rtl) "Right" else "Left"
        SIDE_END -> if (rtl) "Left" else "Right"
    }

    /** The menu wording: "Tabs on top", "Tabs on the left", "Tabs on the right". */
    fun sentence(rtl: Boolean = false): String = if (this == TOP) "Tabs on top" else "Tabs on the ${label(rtl).lowercase()}"

    companion object {
        /** The saved name, or [TOP] for anything missing or unknown. */
        fun parse(name: String?): TabBarPosition = entries.firstOrNull { it.name == name } ?: TOP

        /** A saved side (the one the toggle shortcut goes back to): never [TOP]. */
        fun parseSide(name: String?): TabBarPosition = parse(name).takeIf { it.isSide } ?: SIDE_START
    }
}

/** How the side panel behaves. Only read while [TabBarPosition.isSide]. */
enum class TabPanelMode(val label: String, val hint: String) {
    EXPANDED("Expanded", "Icons, titles and groups, always open."),
    COMPACT("Compact", "A narrow strip of icons. It opens over the page when you ask."),
    AUTO_HIDE("Auto-hide", "Nothing until you press the tab button in the toolbar.");

    companion object {
        fun parse(name: String?): TabPanelMode = entries.firstOrNull { it.name == name } ?: EXPANDED
    }
}

/**
 * The one place that decides what the window really gets from the user's tab layout choice. Pure: no Android, no saved state.
 * The page must keep [PAGE_MIN_DP] of width ([PAGE_MIN_SPLIT_DP] in split view), because below that many desktop sites fall back to
 * their phone layout. To keep it the panel first compacts to a rail, then hides; a window under [MIN_WINDOW_DP] and the phone layout
 * get no side panel at all. The user's saved choice is an input only: nothing here is ever written back, so a wider window returns it.
 */
object TabLayoutPolicy {
    const val RAIL_DP = 56
    const val MIN_WIDTH_DP = 200
    const val MAX_WIDTH_DP = 400
    /** The panel never takes more than this share of the window. */
    const val MAX_WINDOW_FRACTION = 0.4f
    const val DEFAULT_WIDTH_DP = 240
    /** Dragging the edge under this width snaps to Compact; dragging a rail past it returns to Expanded. */
    const val SNAP_DP = 140
    const val PAGE_MIN_DP = 600
    const val PAGE_MIN_SPLIT_DP = 800
    const val MIN_WINDOW_DP = 600
    /** A reduced panel comes back only when there is this much room to spare, so a slow window resize does not flicker. */
    const val HYSTERESIS_DP = 40
    const val LIBRARY_WIDTH_DP = 380
    /** A docked library (Bookmarks, History, Downloads) needs this window and leaves at least [LIBRARY_PAGE_MIN_DP] of page. */
    const val LIBRARY_DOCK_MIN_WINDOW_DP = 840
    const val LIBRARY_PAGE_MIN_DP = 460
    /** The step of one arrow key on the resize handle. */
    const val KEY_STEP_DP = 16

    /** Why the result differs from the saved choice. [message] is what Settings and the one-time hint say, in plain English. */
    enum class Reason(val message: String?) {
        NONE(null),
        PHONE_LAYOUT("Applies in landscape. In portrait, tabs open as cards or a list."),
        WINDOW_TOO_NARROW("Side tabs need a wider window. Using the top strip for now."),
        COMPACTED_FOR_PAGE("Tabs compacted to keep the page wide."),
        HIDDEN_FOR_PAGE("Tabs hidden to keep the page wide. The tab button in the toolbar shows them."),
        COMPACTED_FOR_LIBRARY("Tabs compacted while the sidebar is docked."),
    }

    /** One reading of the window plus the saved choice. */
    data class Request(
        val desktop: Boolean,
        val windowWidthDp: Int,
        val position: TabBarPosition,
        val mode: TabPanelMode = TabPanelMode.EXPANDED,
        val userWidthDp: Int = DEFAULT_WIDTH_DP,
        /** A library panel that wants to dock beside the page (it floats over the page when there is no room). */
        val libraryOpen: Boolean = false,
        val split: Boolean = false,
        /**
         * What the page needs for two panes in this window, when that is more than [PAGE_MIN_SPLIT_DP]: each pane must keep three quarters of
         * the window's height, so a tall window needs a wider page. The panel gives way (rail, then hidden) rather than making split view impossible.
         */
        val splitPageMinDp: Int = PAGE_MIN_SPLIT_DP,
    )

    data class Decision(
        /** [TabBarPosition.TOP] also stands for "no side panel" in the phone layout; [strip] says whether a strip is drawn. */
        val position: TabBarPosition,
        val mode: TabPanelMode,
        /** Width the panel takes from the page: the user's width, [RAIL_DP], or 0 when hidden or on top. */
        val panelWidthDp: Int,
        /** Width of the panel when it opens over the page from the rail or from hidden. */
        val openWidthDp: Int,
        val pageWidthDp: Int,
        val libraryDocks: Boolean,
        val reason: Reason,
        val strip: Boolean,
    ) {
        val panel: Boolean get() = position.isSide
        val overridden: Boolean get() = reason != Reason.NONE
        /** The panel is not fully open by itself, so it can open over the page (handle, toolbar button, shortcut, pointer). */
        val canFloat: Boolean get() = panel && mode != TabPanelMode.EXPANDED
        /** Which edge the library opens on: always the one opposite the tabs. */
        val libraryAtStart: Boolean get() = position == TabBarPosition.SIDE_END
    }

    /** The user's width inside its limits: [MIN_WIDTH_DP]..[MAX_WIDTH_DP] and never more than 40 % of the window. */
    fun clampWidth(userWidthDp: Int, windowWidthDp: Int): Int =
        maxOf(MIN_WIDTH_DP, minOf(userWidthDp, MAX_WIDTH_DP, Math.round(windowWidthDp * MAX_WINDOW_FRACTION)))

    /**
     * [previous] is the last decision for the same saved choice (null after the user changed anything, and at start). It only adds
     * [HYSTERESIS_DP] to the room a reduced panel needs before it grows back; it never lets the page fall under its minimum.
     */
    fun resolve(r: Request, previous: Decision? = null): Decision {
        val w = r.windowWidthDp
        val open = clampWidth(r.userWidthDp, w)
        if (!r.desktop) return Decision(TabBarPosition.TOP, r.mode, 0, open, w, false, if (r.position.isSide) Reason.PHONE_LAYOUT else Reason.NONE, strip = false)
        val pageMin = if (r.split) maxOf(PAGE_MIN_SPLIT_DP, r.splitPageMinDp) else PAGE_MIN_DP
        var libDock = r.libraryOpen && w >= LIBRARY_DOCK_MIN_WINDOW_DP
        val wasRefused = previous?.reason == Reason.WINDOW_TOO_NARROW
        if (r.position == TabBarPosition.TOP || w < MIN_WINDOW_DP + (if (wasRefused) HYSTERESIS_DP else 0)) {
            if (libDock && w - LIBRARY_WIDTH_DP < LIBRARY_PAGE_MIN_DP) libDock = false
            return Decision(TabBarPosition.TOP, r.mode, 0, open, w - (if (libDock) LIBRARY_WIDTH_DP else 0), libDock, if (r.position.isSide) Reason.WINDOW_TOO_NARROW else Reason.NONE, strip = true)
        }
        fun want(m: TabPanelMode) = when (m) { TabPanelMode.EXPANDED -> open; TabPanelMode.COMPACT -> RAIL_DP; TabPanelMode.AUTO_HIDE -> 0 }
        // A mode the browser itself stepped away from needs a little spare room before it returns.
        val reduced = previous?.takeIf { it.panel && it.overridden }?.mode
        fun need(m: TabPanelMode) = pageMin + (if (reduced != null && reduced.ordinal > m.ordinal) HYSTERESIS_DP else 0)
        var mode = r.mode
        var reason = Reason.NONE
        if (libDock && w - LIBRARY_WIDTH_DP - want(mode) < need(mode)) {
            if (mode == TabPanelMode.EXPANDED && w - LIBRARY_WIDTH_DP - RAIL_DP >= need(TabPanelMode.COMPACT)) { mode = TabPanelMode.COMPACT; reason = Reason.COMPACTED_FOR_LIBRARY }
            else libDock = false // no room to dock beside the tabs: the library opens over the page and the tabs keep the user's mode
        }
        if (!libDock && w - want(mode) < need(mode)) {
            if (mode == TabPanelMode.EXPANDED && w - RAIL_DP >= need(TabPanelMode.COMPACT)) { mode = TabPanelMode.COMPACT; reason = Reason.COMPACTED_FOR_PAGE }
            else if (mode != TabPanelMode.AUTO_HIDE) { mode = TabPanelMode.AUTO_HIDE; reason = Reason.HIDDEN_FOR_PAGE }
        }
        val taken = want(mode)
        return Decision(r.position, mode, taken, open, w - taken - (if (libDock) LIBRARY_WIDTH_DP else 0), libDock, reason, strip = false)
    }

    /** What a drag of the panel's inner edge to [draggedDp] means. A width under [SNAP_DP] is Compact (the saved width is kept for later). */
    data class Resize(val mode: TabPanelMode, val widthDp: Int)

    fun resize(draggedDp: Int, windowWidthDp: Int, savedWidthDp: Int): Resize =
        if (draggedDp < SNAP_DP) Resize(TabPanelMode.COMPACT, savedWidthDp) else Resize(TabPanelMode.EXPANDED, clampWidth(draggedDp, windowWidthDp))

    /** The mode after the Expanded / Compact shortcut or handle; Auto-hide is left alone (the same control shows and hides it instead). */
    fun toggled(mode: TabPanelMode): TabPanelMode = when (mode) { TabPanelMode.EXPANDED -> TabPanelMode.COMPACT; TabPanelMode.COMPACT -> TabPanelMode.EXPANDED; TabPanelMode.AUTO_HIDE -> TabPanelMode.AUTO_HIDE }

    /** The position after the "top or side" shortcut: a side goes to the top, the top goes to the side used last. */
    fun toggledPosition(position: TabBarPosition, lastSide: TabBarPosition): TabBarPosition =
        if (position.isSide) TabBarPosition.TOP else TabBarPosition.parseSide(lastSide.name)
}

/** Carries the old "Vertical tabs" switch and its collapsed flag over to the tab layout, once. */
object TabLayoutMigration {
    data class Saved(val position: TabBarPosition, val mode: TabPanelMode, val widthDp: Int)

    /**
     * [storedLayout] is the new key's raw value: when it is there the new key wins and nothing is migrated (null). Otherwise the old
     * booleans decide; [hadLegacy] false (a fresh install) also gives null, so defaults are not written for nothing.
     * The old automatic width was 18 % of the window (230 dp on a 1280 dp tablet), so 240 dp shows no jump.
     */
    fun fromLegacy(storedLayout: String?, hadLegacy: Boolean, verticalTabs: Boolean, collapsed: Boolean): Saved? {
        if (storedLayout != null || !hadLegacy) return null
        return Saved(if (verticalTabs) TabBarPosition.SIDE_START else TabBarPosition.TOP, if (verticalTabs && collapsed) TabPanelMode.COMPACT else TabPanelMode.EXPANDED, TabLayoutPolicy.DEFAULT_WIDTH_DP)
    }
}

/** The side panel's search field: every word of the query must be in the title or the address, whatever the case. */
object TabListFilter {
    fun matches(title: String, url: String, query: String): Boolean {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val hay = (title + " " + url).lowercase()
        return words.all { it in hay }
    }
}

/** What the side panel lists, top to bottom. Pure, so the order and the filter can be tested without a view. */
object TabPanelList {
    sealed class Entry {
        /** Shown as a tile in the pinned grid. */
        data class Pinned(val tabId: Int) : Entry()
        data class Group(val groupId: Int, val count: Int, val collapsed: Boolean) : Entry()
        data class Tab(val tabId: Int, val groupId: Int?) : Entry()
    }

    /**
     * [tabIds] in strip order. Pinned tabs come first as tiles and never appear in a group section. With a [query] only matching tabs are
     * listed and a match inside a collapsed group is shown (its header stays, so the user sees where it lives); a group with no match is left out.
     */
    fun build(tabIds: List<Int>, pinned: Set<Int>, groupOf: (Int) -> Int?, collapsed: (Int) -> Boolean, currentId: Int?, query: String = "", matches: (Int) -> Boolean = { true }): List<Entry> {
        val filtering = query.isNotBlank()
        val shown = if (filtering) tabIds.filter(matches) else tabIds
        val out = ArrayList<Entry>()
        shown.filter { it in pinned }.forEach { out += Entry.Pinned(it) }
        val rest = shown.filter { it !in pinned }
        for (it in TabGroupLogic.arrange(rest, groupOf, { g -> !filtering && collapsed(g) }, currentId)) {
            val g = it.groupId
            out += if (it.tabId == null) Entry.Group(g!!, it.count, !filtering && collapsed(g)) else Entry.Tab(it.tabId, g)
        }
        return out
    }

    /** The tab ids in the order they are listed (pinned tiles, then rows): what the arrow keys and "Enter opens the first match" walk. */
    fun tabIds(entries: List<Entry>): List<Int> = entries.mapNotNull { when (it) { is Entry.Pinned -> it.tabId; is Entry.Tab -> it.tabId; is Entry.Group -> null } }

    /** The search field shows by itself once there are more than this many tabs; below it only when asked for. */
    const val SEARCH_FROM_TABS = 8

    fun showsSearch(tabCount: Int, asked: Boolean, query: String): Boolean = asked || query.isNotEmpty() || tabCount > SEARCH_FROM_TABS

    /** "7 of 12 tabs": the count, and the limit so it is seen before it is hit. The browser's own pages may open past the limit; then only the count is honest. */
    fun countLabel(count: Int, limit: Int): String = if (count > limit) "$count tabs" else "$count of $limit tab" + (if (limit == 1) "" else "s")
}

/** Arrow-key movement through the panel's stops (tiles, group headers, rows). It stops at the ends and skips nothing. */
object TabListNav {
    enum class Key { UP, DOWN, HOME, END }

    /** The next focused index, or [index] itself at an end. -1 (nothing focused yet) starts at the first stop going down and the last going up. */
    fun next(size: Int, index: Int, key: Key): Int {
        if (size <= 0) return -1
        return when (key) {
            Key.HOME -> 0
            Key.END -> size - 1
            Key.DOWN -> if (index < 0) 0 else minOf(index + 1, size - 1)
            Key.UP -> if (index < 0) size - 1 else maxOf(index - 1, 0)
        }
    }

    /** Left and Right on a group header: Left collapses and Right expands; mirrored in a right-to-left layout. Null when nothing changes. */
    fun collapseFor(left: Boolean, rtl: Boolean, collapsed: Boolean): Boolean? {
        val wantCollapsed = left != rtl
        return if (wantCollapsed == collapsed) null else wantCollapsed
    }
}
