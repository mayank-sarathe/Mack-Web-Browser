package io.github.mackweb.browser.ui

import android.graphics.Color
import io.github.mackweb.browser.engine.GroupPage
import io.github.mackweb.browser.engine.SavedGroups
import io.github.mackweb.browser.engine.TabGroupLogic
import io.github.mackweb.browser.engine.TabGroupScope
import org.json.JSONArray
import org.json.JSONObject

/**
 * Coloured, nameable, collapsible tab groups. Membership is by runtime tab id; definitions persist per profile.
 * A group stays, also when empty, until it is deleted. The one exception: a group that only ever held private tabs goes
 * with its last tab and is never written, so its name cannot outlive the private session.
 * A group also keeps the pages it has that are not open as tabs ([SavedGroups]): closing a group saves them, opening it brings them back.
 */
class TabGroups {
    class Group(val id: Int, var name: String, var color: Int, var collapsed: Boolean = false, var privateOnly: Boolean = false) {
        /** Its pages that are not open. Never a private tab's. */
        var saved: List<GroupPage> = emptyList()
    }

    private val groups = LinkedHashMap<Int, Group>()
    private val member = HashMap<Int, Int>()
    private var nextId = 1

    /** Set by the tabs model: whether the tab with this id is private. */
    var isPrivate: (Int) -> Boolean = { false }

    fun all(): List<Group> = groups.values.toList()
    fun get(id: Int?): Group? = id?.let { groups[it] }
    fun groupOf(tabId: Int): Int? = member[tabId]
    fun color(g: Group) = Color.parseColor(TabGroupLogic.PALETTE[g.color.coerceIn(0, TabGroupLogic.PALETTE.lastIndex)].let { "#FF" + it.removePrefix("#") })
    fun count(id: Int) = member.values.count { it == id }

    /** A new group, holding [tabId] or empty. */
    fun create(tabId: Int? = null, name: String = ""): Group {
        val g = Group(nextId++, name.trim().ifBlank { TabGroupScope.defaultName(groups.values.map { it.name }) }, TabGroupLogic.nextColor(groups.values.map { it.color }),
            privateOnly = tabId != null && isPrivate(tabId))
        groups[g.id] = g; if (tabId != null) assign(tabId, g.id); return g
    }

    fun assign(tabId: Int, groupId: Int) {
        val g = groups[groupId] ?: return
        val old = member.put(tabId, groupId)
        if (!isPrivate(tabId)) g.privateOnly = false
        if (old != null && old != groupId) prune()
    }
    fun ungroup(tabId: Int) { member.remove(tabId); prune() }
    fun forget(tabId: Int) = ungroup(tabId)
    fun rename(id: Int, name: String) { groups[id]?.name = name.trim().ifBlank { groups[id]?.name ?: "Group" } }
    fun recolor(id: Int, idx: Int) { groups[id]?.color = idx.coerceIn(0, TabGroupLogic.PALETTE.lastIndex) }
    fun toggle(id: Int) { groups[id]?.let { it.collapsed = !it.collapsed } }
    fun expand(id: Int) { groups[id]?.collapsed = false }
    fun disband(id: Int) { member.entries.removeAll { it.value == id }; groups.remove(id) }
    fun clear() { groups.clear(); member.clear() }
    /** Every tab is being closed but the groups are kept, empty. */
    fun forgetMembers() { member.clear(); prune() }
    fun membersOf(id: Int): List<Int> = member.filterValues { it == id }.keys.toList()

    /** Saved pages that are [gone] are forgotten (a site was forgotten). */
    fun forgetSaved(gone: (String) -> Boolean) = groups.values.forEach { g -> g.saved = g.saved.filterNot { gone(it.url) } }

    /** The groups the saved session may name. */
    fun savedIds(): Set<Int> = groups.values.filter { !it.privateOnly }.map { it.id }.toSet()

    private fun prune() { val live = member.values.toSet(); groups.values.removeAll { it.privateOnly && it.id !in live } }

    /** [only]: the group ids to write; null writes every group. */
    fun toJson(only: Set<Int>? = null): String = JSONArray().also { a -> groups.values.filter { only == null || it.id in only }.forEach { a.put(JSONObject().put("i", it.id).put("n", it.name).put("c", it.color).put("x", it.collapsed).apply {
        if (it.saved.isNotEmpty()) put("t", JSONArray().also { t -> it.saved.forEach { p -> t.put(JSONObject().put("u", p.url).put("t", p.title)) } })
    }) } }.toString()

    /** A group written before there were saved pages has none; a damaged entry is skipped, never the group. */
    private fun pages(a: JSONArray?): List<GroupPage> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        a?.optJSONObject(i)?.let { p -> GroupPage(p.optString("u"), p.optString("t")) }?.takeIf { SavedGroups.keeps(it.url, false) }
    }

    fun load(json: String?) {
        clear()
        try { val a = JSONArray(json ?: "[]"); for (i in 0 until a.length()) a.getJSONObject(i).let { o -> groups[o.getInt("i")] = Group(o.getInt("i"), o.getString("n"), o.getInt("c"), o.optBoolean("x")).apply { saved = pages(o.optJSONArray("t")) }; nextId = maxOf(nextId, o.getInt("i") + 1) } } catch (_: Exception) { groups.clear() }
    }
}
