package io.github.mackweb.browser.ui

import android.graphics.Color
import io.github.mackweb.browser.engine.TabGroupLogic
import org.json.JSONArray
import org.json.JSONObject

/** Coloured, nameable, collapsible tab groups. Membership is by runtime tab id; definitions persist per profile. */
class TabGroups {
    class Group(val id: Int, var name: String, var color: Int, var collapsed: Boolean = false)

    private val groups = LinkedHashMap<Int, Group>()
    private val member = HashMap<Int, Int>()
    private var nextId = 1

    fun all(): List<Group> = groups.values.toList()
    fun get(id: Int?): Group? = id?.let { groups[it] }
    fun groupOf(tabId: Int): Int? = member[tabId]
    fun color(g: Group) = Color.parseColor(TabGroupLogic.PALETTE[g.color.coerceIn(0, TabGroupLogic.PALETTE.lastIndex)].let { "#FF" + it.removePrefix("#") })
    fun count(id: Int) = member.values.count { it == id }

    fun create(tabId: Int, name: String = ""): Group {
        val g = Group(nextId++, name.ifBlank { "Group ${groups.size + 1}" }, TabGroupLogic.nextColor(groups.values.map { it.color }))
        groups[g.id] = g; assign(tabId, g.id); return g
    }

    fun assign(tabId: Int, groupId: Int) { if (groupId in groups) { member[tabId] = groupId } }
    fun ungroup(tabId: Int) { member.remove(tabId); prune() }
    fun forget(tabId: Int) = ungroup(tabId)
    fun rename(id: Int, name: String) { groups[id]?.name = name.trim().ifBlank { groups[id]?.name ?: "Group" } }
    fun recolor(id: Int, idx: Int) { groups[id]?.color = idx.coerceIn(0, TabGroupLogic.PALETTE.lastIndex) }
    fun toggle(id: Int) { groups[id]?.let { it.collapsed = !it.collapsed } }
    fun expand(id: Int) { groups[id]?.collapsed = false }
    fun disband(id: Int) { member.entries.removeAll { it.value == id }; groups.remove(id) }
    fun clear() { groups.clear(); member.clear() }
    fun membersOf(id: Int): List<Int> = member.filterValues { it == id }.keys.toList()

    private fun prune() { val live = member.values.toSet(); groups.keys.retainAll(live) }

    /** [only]: the group ids to write; null writes every group. */
    fun toJson(only: Set<Int>? = null): String = JSONArray().also { a -> groups.values.filter { only == null || it.id in only }.forEach { a.put(JSONObject().put("i", it.id).put("n", it.name).put("c", it.color).put("x", it.collapsed)) } }.toString()

    fun load(json: String?) {
        clear()
        try { val a = JSONArray(json ?: "[]"); for (i in 0 until a.length()) a.getJSONObject(i).let { o -> groups[o.getInt("i")] = Group(o.getInt("i"), o.getString("n"), o.getInt("c"), o.optBoolean("x")); nextId = maxOf(nextId, o.getInt("i") + 1) } } catch (_: Exception) { groups.clear() }
    }
}
