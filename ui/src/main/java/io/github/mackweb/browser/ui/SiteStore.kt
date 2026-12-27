package io.github.mackweb.browser.ui

import android.content.Context
import org.json.JSONObject

enum class Perm(val label: String) { ASK("Ask"), ALLOW("Allow"), BLOCK("Block") }

/** Per-site choices made in the site panel. Host -> setting. Private tabs keep theirs in memory only. */
class SiteStore(private val context: Context) {
    private var prefs = context.getSharedPreferences("site_settings", Context.MODE_PRIVATE)
    private val persisted = HashMap<String, MutableMap<String, String>>()
    private val memory = HashMap<String, MutableMap<String, String>>() // private tabs

    init { load("") }

    /** Per-profile: "" for the default profile, "_<id>" for the others. */
    fun load(suffix: String) {
        prefs = context.getSharedPreferences("site_settings$suffix", Context.MODE_PRIVATE)
        persisted.clear(); memory.clear()
        try {
            val j = JSONObject(prefs.getString("sites", "{}"))
            j.keys().forEach { h -> val o = j.getJSONObject(h); persisted[h] = o.keys().asSequence().associateWithTo(HashMap()) { o.getString(it) } }
        } catch (_: Exception) { persisted.clear() }
    }

    private fun raw(host: String, key: String, private: Boolean): String? =
        (if (private) memory[host]?.get(key) else null) ?: persisted[host]?.get(key)

    fun perm(host: String, key: String, default: Perm, private: Boolean = false): Perm =
        raw(host.lowercase(), key, private)?.let { v -> Perm.values().firstOrNull { it.name == v } } ?: default

    /** null = follow the global Desktop site switch. */
    fun desktop(host: String, private: Boolean = false): Boolean? = raw(host.lowercase(), KEY_DESKTOP, private)?.let { it == "ON" }

    /** "Always allow HTTP on this site", saved per profile. */
    fun httpAllowed(host: String): Boolean = raw(host.lowercase(), HTTP, false) == Perm.ALLOW.name
    fun allowHttp(host: String) = put(host, HTTP, Perm.ALLOW.name, false)

    fun setPerm(host: String, key: String, value: Perm, private: Boolean) = put(host, key, value.name, private)
    fun setDesktop(host: String, value: Boolean?, private: Boolean) = put(host, KEY_DESKTOP, value?.let { if (it) "ON" else "OFF" }, private)

    /** Hosts that have saved choices, and what they are (permission key to value). */
    fun hosts(): List<String> = persisted.filter { it.value.isNotEmpty() }.keys.sorted()
    fun choices(host: String): Map<String, String> = persisted[host.lowercase()].orEmpty()
    fun clearHost(host: String) {
        persisted.remove(host.lowercase()); memory.remove(host.lowercase())
        val j = JSONObject(); persisted.forEach { (k, v) -> if (v.isNotEmpty()) j.put(k, JSONObject(v as Map<*, *>)) }
        prefs.edit().putString("sites", j.toString()).apply()
    }

    /** Drops every saved and in-memory choice of the hosts [gone] answers true for. */
    fun forget(gone: (String) -> Boolean) { (persisted.keys + memory.keys).filter(gone).toList().forEach { clearHost(it) } }

    fun clearAll() { persisted.clear(); memory.clear(); prefs.edit().remove("sites").apply() }

    private fun put(host: String, key: String, value: String?, private: Boolean) {
        val h = host.lowercase()
        val target = if (private) memory else persisted
        val m = target.getOrPut(h) { HashMap() }
        if (value == null) m.remove(key) else m[key] = value
        if (!private) {
            val j = JSONObject(); persisted.forEach { (k, v) -> if (v.isNotEmpty()) j.put(k, JSONObject(v as Map<*, *>)) }
            prefs.edit().putString("sites", j.toString()).apply()
        }
    }

    companion object {
        const val CAMERA = "camera"; const val MIC = "mic"; const val LOCATION = "location"; const val POPUPS = "popups"; const val HTTP = "http"; const val TRANSLATE = "translate"
        private const val KEY_DESKTOP = "desktop"
    }
}
