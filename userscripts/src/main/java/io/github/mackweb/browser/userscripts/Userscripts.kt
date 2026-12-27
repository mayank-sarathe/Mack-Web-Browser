package io.github.mackweb.browser.userscripts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * A userscript. [matches] are match patterns ([MatchPattern]), [includes] are `@include` globs, and the `@exclude` lines in [source]
 * take pages away from both. [source] is at most 20 KB of JavaScript. It runs in private tabs only when [privateTabs] is on.
 */
data class Userscript(
    val id: Long, val name: String, val matches: List<String>, val source: String, val enabled: Boolean = true,
    val includes: List<String> = emptyList(), val privateTabs: Boolean = false,
) {
    private val meta by lazy { UserscriptMetadata.parse(source) }
    private val patterns by lazy { matches.mapNotNull { MatchPattern.parse(it) } }

    /** Patterns that are not valid match patterns, so never match: possible only for a script saved by an older version. */
    val invalidPatterns: List<String> get() = matches.filter { MatchPattern.parse(it) == null }

    /**
     * The script as the page is given it. The name goes into a string literal of the wrapper and may come from a downloaded header, so
     * only characters that cannot end that literal are kept: an apostrophe would otherwise stop the whole script from running.
     */
    fun injection(): String {
        val label = name.filter { it.isLetterOrDigit() || it in " ._-" }
        return "(function(){try{\n$source\n}catch(e){console.error('userscript \"$label\" failed',e)}})();"
    }

    fun runsOn(url: String, privateTab: Boolean): Boolean {
        if (!enabled || (privateTab && !privateTabs)) return false
        if (patterns.none { it.matches(url) } && includes.none { UrlGlob.matches(it, url, confineHost = true) }) return false
        if (meta.excludes.any { UrlGlob.matches(it, url, confineHost = false) }) return false
        // A line that is not a valid match pattern still excludes, read as a glob.
        return meta.excludeMatches.none { MatchPattern.parse(it)?.matches(url) ?: UrlGlob.matches(it, url, confineHost = false) }
    }
}

interface UserscriptRegistry {
    /** Enabled scripts that run on [url]; in a private tab, only those switched on for private tabs. */
    fun scriptsFor(url: String, privateTab: Boolean): List<Userscript>
}

class EmptyUserscriptRegistry : UserscriptRegistry {
    override fun scriptsFor(url: String, privateTab: Boolean): List<Userscript> = emptyList()
}

/**
 * Userscripts kept in app-private preferences. They run in the page after it has loaded (see the contract);
 * `.crx` extensions are not supported and the UI says so.
 */
class UserscriptStore(context: Context) : UserscriptRegistry {
    class Draft(val script: Userscript? = null, val error: String? = null)

    private val prefs = context.getSharedPreferences("userscripts", Context.MODE_PRIVATE)
    private val scripts = ArrayList<Userscript>().also { out ->
        try {
            val a = JSONArray(prefs.getString("list", "[]"))
            for (i in 0 until a.length()) a.getJSONObject(i).let { o ->
                fun list(key: String): List<String> = o.optJSONArray(key)?.let { m -> (0 until m.length()).map { m.getString(it) } }.orEmpty()
                out += Userscript(o.getLong("id"), o.getString("name"), list("m"), o.getString("src"), o.optBoolean("on", true), list("inc"), o.optBoolean("priv", false))
            }
        } catch (_: Exception) { out.clear() }
    }

    fun all(): List<Userscript> = scripts.toList()

    /** Returns an error message, or null when saved. */
    fun add(name: String, patterns: String, source: String): String? {
        if (scripts.size >= MAX_SCRIPTS) return "Too many scripts (max $MAX_SCRIPTS)."
        val draft = draft(System.currentTimeMillis(), name, patterns, source)
        draft.script?.let { scripts += it; save() }
        return draft.error
    }

    fun setEnabled(id: Long, enabled: Boolean) {
        val i = scripts.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return
        scripts[i] = scripts[i].copy(enabled = enabled); save()
    }

    fun setPrivateTabs(id: Long, allowed: Boolean) {
        val i = scripts.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return
        scripts[i] = scripts[i].copy(privateTabs = allowed); save()
    }

    fun remove(id: Long) { if (scripts.removeAll { it.id == id }) save() }

    override fun scriptsFor(url: String, privateTab: Boolean): List<Userscript> = scripts.filter { it.runsOn(url, privateTab) }

    private fun save() {
        val a = JSONArray()
        scripts.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("m", JSONArray(it.matches)).put("src", it.source).put("on", it.enabled).put("inc", JSONArray(it.includes)).put("priv", it.privateTabs)) }
        prefs.edit().putString("list", a.toString()).apply()
    }

    companion object {
        const val MAX_BYTES = 20 * 1024
        const val MAX_SCRIPTS = 50

        fun matches(pattern: String, url: String): Boolean = MatchPattern.parse(pattern)?.matches(url) == true

        /** A new script, or why it cannot be saved. Patterns typed by hand replace the header's `@match` and `@include` lines. */
        fun draft(id: Long, name: String, patterns: String, source: String): Draft {
            val meta = UserscriptMetadata.parse(source)
            val title = name.trim().ifEmpty { meta.name }.take(60)
            val typed = patterns.split(',', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }
            val matches = typed.ifEmpty { meta.matches }
            val includes = if (typed.isEmpty()) meta.includes else emptyList()
            val bad = matches.firstOrNull { MatchPattern.parse(it) == null }
            return when {
                title.isEmpty() -> Draft(error = "Give the script a name.")
                matches.isEmpty() && includes.isEmpty() -> Draft(error = "Add a URL pattern, for example https://example.com/*, or @match lines in the script.")
                bad != null -> Draft(error = "\"${bad.take(80)}\" is not a valid pattern. Use https://example.com/* or https://*.example.com/*; in the host, * may only be all of it or a leading *.")
                source.isBlank() -> Draft(error = "The script is empty.")
                source.toByteArray().size > MAX_BYTES -> Draft(error = "The script is larger than 20 KB.")
                else -> Draft(Userscript(id, title, matches, source, includes = includes))
            }
        }
    }
}
