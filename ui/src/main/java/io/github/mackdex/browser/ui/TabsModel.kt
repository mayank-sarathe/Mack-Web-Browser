package io.github.mackdex.browser.ui

import io.github.mackdex.browser.engine.EngineTab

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
    /** Tabs given a URL that has not reported it yet. */
    val loadingRequested: MutableSet<Int>

    fun add(tab: EngineTab)
    /** Removes [tab] and everything attached to it; returns its former index, or -1 if it was not open. */
    fun remove(tab: EngineTab): Int
    fun clear()
    fun byId(id: Int): EngineTab?
    /** Tabs of the active workspace (all tabs when none is chosen). */
    fun visible(): List<EngineTab>
    /** The tab [step] places after the current one, wrapping around; null with fewer than two tabs. */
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
    override val loadingRequested = mutableSetOf<Int>()

    override fun add(tab: EngineTab) { list += tab; activeWorkspace?.let { workspaces[tab.id] = it } }

    override fun remove(tab: EngineTab): Int {
        val i = list.indexOf(tab)
        if (i < 0) return -1
        list.removeAt(i); loadingRequested -= tab.id; workspaces.remove(tab.id); groups.forget(tab.id)
        if (split === tab) split = null
        return i
    }

    override fun clear() { list.clear(); current = null; split = null; activeWorkspace = null; workspaces.clear(); loadingRequested.clear(); groups.clear() }
    override fun byId(id: Int) = list.firstOrNull { it.id == id }
    override fun visible(): List<EngineTab> = activeWorkspace.let { w -> if (w == null) list else list.filter { workspaces[it.id] == w } }
    override fun neighbour(step: Int): EngineTab? = if (list.size < 2) null else list[(list.indexOf(current) + step + list.size) % list.size]
}
