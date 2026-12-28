package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.TabGroupScope
import io.github.mackweb.browser.engine.TabOrder

/** The two built-in workspaces tabs can be filed under (separate from coloured tab groups). */
object Workspaces {
    val NAMES = listOf("Work", "Meetings", "Personal")
    val COLORS = mapOf("Work" to "#FF2F6BFF", "Meetings" to "#FF1E9E6A", "Personal" to "#FFE08A00")
}

/**
 * Which tabs exist, which one is in front, which one is in the second split pane, and how they are grouped.
 * State only: nothing here touches a View, a WebView or Android, so it can be reasoned about (and tested) alone.
 */
interface TabsModel {
    val tabs: List<EngineTab>
    val size: Int get() = tabs.size
    var current: EngineTab?
    var split: EngineTab?
    var currentOnRight: Boolean
    val groups: TabGroups
    /** Tab id to workspace name. */
    val workspaces: MutableMap<Int, String>
    var activeWorkspace: String?
    /** The group being shown, null for all tabs. Choosing a group ends a workspace choice and the other way round. */
    var activeGroup: Int?
    /** Tabs given a URL that has not reported it yet. */
    val loadingRequested: MutableSet<Int>

    /** Ids of pinned tabs. Pinned tabs always sit at the start of [tabs]. */
    val pinned: MutableSet<Int>

    fun add(tab: EngineTab)
    /** Adds [tab] at [index] (clamped; never before the pinned block unless the tab is pinned). */
    fun addAt(tab: EngineTab, index: Int)
    fun pin(tab: EngineTab)
    fun unpin(tab: EngineTab)
    fun isPinned(tab: EngineTab) = tab.id in pinned
    /** Moves [tab] by [step] places (see [TabOrder.move]: it never crosses the edge of the pinned block). True when the order changed. */
    fun move(tab: EngineTab, step: Int): Boolean
    /**
     * Puts the tabs in the order of [ids] (after a drag). Refused unless [ids] is every open tab exactly once with the pinned ones still
     * first: a wrong list must never lose a tab. True when the order changed.
     */
    fun reorder(ids: List<Int>): Boolean
    /** Removes [tab] and everything attached to it; returns its former index, or -1 if it was not open. */
    fun remove(tab: EngineTab): Int
    /** [keepGroups]: every tab goes, the groups stay, empty. */
    fun clear(keepGroups: Boolean = false)
    fun byId(id: Int): EngineTab?
    /** Tabs of the group or workspace being shown (all tabs when none is chosen). */
    fun visible(): List<EngineTab>
    /** The shown tab [step] places after the current one, wrapping around; null with fewer than two of them. */
    fun neighbour(step: Int): EngineTab?
}

class DefaultTabsModel(override val groups: TabGroups = TabGroups()) : TabsModel {
    private val list = mutableListOf<EngineTab>()
    override val tabs: List<EngineTab> get() = list
    override var current: EngineTab? = null
    override var split: EngineTab? = null
    override var currentOnRight = false
    override val workspaces = HashMap<Int, String>()
    override var activeWorkspace: String? = null
        set(v) { field = v; if (v != null) activeGroup = null }
    override var activeGroup: Int? = null
        get() = field?.takeIf { groups.get(it) != null } // a group that is gone shows nothing: all tabs then
        set(v) { field = v; if (v != null) activeWorkspace = null }
    override val loadingRequested = mutableSetOf<Int>()

    override val pinned = mutableSetOf<Int>()

    init { groups.isPrivate = { id -> byId(id)?.isPrivate == true } }

    /** A tab opened while a workspace or a group is shown joins it. */
    private fun join(tab: EngineTab) { activeWorkspace?.let { workspaces[tab.id] = it }; activeGroup?.let { groups.assign(tab.id, it) } }

    override fun add(tab: EngineTab) { list += tab; join(tab) }

    override fun addAt(tab: EngineTab, index: Int) {
        val floor = if (tab.id in pinned) 0 else list.count { it.id in pinned }
        list.add(index.coerceIn(floor, list.size), tab); join(tab)
    }

    override fun pin(tab: EngineTab) {
        if (tab !in list || tab.id in pinned) return
        list.remove(tab)
        list.add(TabOrder.insertionIndexForPin(list.map { it.id }, pinned), tab)
        pinned += tab.id
    }

    override fun move(tab: EngineTab, step: Int): Boolean {
        val ids = list.map { it.id }
        val next = TabOrder.move(ids, pinned, tab.id, step)
        if (next === ids) return false
        val byId = list.associateBy { it.id }
        list.clear(); next.forEach { list += byId.getValue(it) }
        return true
    }

    override fun reorder(ids: List<Int>): Boolean {
        val now = list.map { it.id }
        if (ids == now || ids.size != now.size || ids.toSet() != now.toSet()) return false
        val pinnedCount = now.count { it in pinned }
        if (ids.take(pinnedCount).any { it !in pinned }) return false
        val byId = list.associateBy { it.id }
        list.clear(); ids.forEach { list += byId.getValue(it) }
        return true
    }

    override fun unpin(tab: EngineTab) {
        if (tab.id !in pinned) return
        pinned -= tab.id; list.remove(tab)
        list.add(list.count { it.id in pinned }, tab)
    }

    override fun remove(tab: EngineTab): Int {
        val i = list.indexOf(tab)
        if (i < 0) return -1
        list.removeAt(i); pinned -= tab.id; loadingRequested -= tab.id; workspaces.remove(tab.id); groups.forget(tab.id)
        if (split === tab) split = null
        return i
    }

    override fun clear(keepGroups: Boolean) {
        list.clear(); pinned.clear(); current = null; split = null; activeWorkspace = null; activeGroup = null; workspaces.clear(); loadingRequested.clear()
        if (keepGroups) groups.forgetMembers() else groups.clear()
    }
    override fun byId(id: Int) = list.firstOrNull { it.id == id }
    override fun visible(): List<EngineTab> {
        activeGroup?.let { g -> return list.filter { groups.groupOf(it.id) == g } }
        return activeWorkspace.let { w -> if (w == null) list else list.filter { workspaces[it.id] == w } }
    }
    override fun neighbour(step: Int): EngineTab? = TabGroupScope.neighbour(visible().map { it.id }, current?.id, step)?.let(::byId)
}
