package io.github.mackweb.browser.userscripts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** A userscript: [matches] are URL patterns where `*` matches anything; [source] is at most 20 KB of JavaScript. */
data class Userscript(val id: Long, val name: String, val matches: List<String>, val source: String, val enabled: Boolean = true)

interface UserscriptRegistry {
    /** Enabled scripts whose pattern matches [url]. */
    fun scriptsFor(url: String): List<Userscript>
}

class EmptyUserscriptRegistry : UserscriptRegistry {
    override fun scriptsFor(url: String): List<Userscript> = emptyList()
}

/**
 * Userscripts kept in app-private preferences. They run in the page after it has loaded (see the contract);
 * `.crx` extensions are not supported and the UI says so.
 */
class UserscriptStore(context: Context) : UserscriptRegistry {
    private val prefs = context.getSharedPreferences("userscripts", Context.MODE_PRIVATE)
    private val scripts = ArrayList<Userscript>().also { out ->
        try {
            val a = JSONArray(prefs.getString("list", "[]"))
            for (i in 0 until a.length()) a.getJSONObject(i).let { o ->
                out += Userscript(o.getLong("id"), o.getString("name"), o.getJSONArray("m").let { m -> (0 until m.length()).map { m.getString(it) } }, o.getString("src"), o.optBoolean("on", true))
            }
        } catch (_: Exception) { out.clear() }
    }

    fun all(): List<Userscript> = scripts.toList()

    /** Returns an error message, or null when saved. */
    fun add(name: String, patterns: String, source: String): String? {
        val pats = patterns.split(',', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }
        return when {
            name.isBlank() -> "Give the script a name."
            pats.isEmpty() -> "Add at least one URL pattern, for example https://example.com/*"
            pats.any { !(it.startsWith("http://") || it.startsWith("https://") || it.startsWith("*://")) } -> "Patterns must start with http://, https:// or *://"
            source.isBlank() -> "The script is empty."
            source.toByteArray().size > MAX_BYTES -> "The script is larger than 20 KB."
            scripts.size >= MAX_SCRIPTS -> "Too many scripts (max $MAX_SCRIPTS)."
            else -> { scripts += Userscript(System.currentTimeMillis(), name.trim().take(60), pats, source); save(); null }
        }
    }

    fun setEnabled(id: Long, enabled: Boolean) {
        val i = scripts.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return
        scripts[i] = scripts[i].copy(enabled = enabled); save()
    }

    fun remove(id: Long) { if (scripts.removeAll { it.id == id }) save() }

    override fun scriptsFor(url: String): List<Userscript> = scripts.filter { s -> s.enabled && s.matches.any { matches(it, url) } }

    private fun save() {
        val a = JSONArray()
        scripts.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("m", JSONArray(it.matches)).put("src", it.source).put("on", it.enabled)) }
        prefs.edit().putString("list", a.toString()).apply()
    }

    companion object {
        const val MAX_BYTES = 20 * 1024
        const val MAX_SCRIPTS = 50

        /** Glob match: `*` is the only wildcard, `*://` stands for http or https. */
        fun matches(pattern: String, url: String): Boolean {
            val p = if (pattern.startsWith("*://")) "https?://" + Regex.escape(pattern.substring(4)).replace("*", "\\E.*\\Q") else
                Regex.escape(pattern).replace("*", "\\E.*\\Q")
            return try { Regex("^$p$", RegexOption.IGNORE_CASE).matches(url) } catch (_: Exception) { false }
        }
    }
}
