package io.github.mackweb.browser.userscripts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** A library named by `@require`: where it came from, the SHA-256 (hex) of the bytes approved at install, and those bytes. */
data class Require(val url: String, val sha256: String, val code: String)

/**
 * A userscript. [matches] are match patterns ([MatchPattern]), [includes] are `@include` globs, and the `@exclude` lines in [source]
 * take pages away from both. It runs in private tabs only when [privateTabs] is on. [grants] and [connects] are the powers the user
 * approved on the review screen, not whatever the header says: a script saved before there was one has none.
 */
data class Userscript(
    val id: Long, val name: String, val matches: List<String>, val source: String, val enabled: Boolean = true,
    val includes: List<String> = emptyList(), val privateTabs: Boolean = false,
    val grants: List<String> = emptyList(), val connects: List<String> = emptyList(),
    val requires: List<Require> = emptyList(),
    /** Where it was installed from, for "Check for updates"; empty for a pasted script. */
    val sourceUrl: String = "",
) {
    val meta by lazy { UserscriptMetadata.parse(source) }
    private val patterns by lazy { matches.mapNotNull { MatchPattern.parse(it) } }

    /** Patterns that are not valid match patterns, so never match: possible only for a script saved by an older version. */
    val invalidPatterns: List<String> get() = matches.filter { MatchPattern.parse(it) == null }

    /**
     * The script as the page is given it when the engine cannot inject at document start: no `GM_*` powers. The name goes into a string
     * literal of the wrapper and may come from a downloaded header, so only characters that cannot end that literal are kept: an
     * apostrophe would otherwise stop the whole script from running.
     */
    fun injection(): String {
        val code = (requires.map { it.code } + source).joinToString("\n;\n")
        return "(function(){try{\n$code\n}catch(e){console.error('userscript \"${ScriptRules.label(name)}\" failed',e)}})();"
    }

    fun runsOn(url: String, privateTab: Boolean): Boolean {
        if (!enabled || (privateTab && !privateTabs)) return false
        val page = PageUrl.parse(url) ?: return false
        if (page.host in OWN_HOSTS) return false
        val fits = matches.filter { MatchPattern.parse(it)?.matches(url) == true }
        val globs = includes.filter { UrlGlob.matches(it, url, confineHost = true) }
        if (fits.isEmpty() && globs.isEmpty()) return false
        // A pattern for "any site" does not reach sign-in and payment pages: only one that names the site does.
        if (fits.all { ScriptRules.isBroadMatch(it) } && globs.all { ScriptRules.isBroadInclude(it) } && ScriptRules.isProtectedHost(page.host)) return false
        if (meta.excludes.any { UrlGlob.matches(it, url, confineHost = false) }) return false
        // A line that is not a valid match pattern still excludes, read as a glob.
        return meta.excludeMatches.none { MatchPattern.parse(it)?.matches(url) ?: UrlGlob.matches(it, url, confineHost = false) }
    }

    private companion object {
        /** The bundled start pages: they carry the browser's own page bridges. */
        val OWN_HOSTS = setOf("appassets.androidplatform.net", "browser.mackdex.invalid")
    }
}

interface UserscriptRegistry {
    /** Enabled scripts that run on [url]; in a private tab, only those switched on for private tabs. */
    fun scriptsFor(url: String, privateTab: Boolean): List<Userscript>
}

class EmptyUserscriptRegistry : UserscriptRegistry {
    override fun scriptsFor(url: String, privateTab: Boolean): List<Userscript> = emptyList()
}

/** What the running scripts need from storage. Called from the web engine's bridge thread as well as the main thread. */
interface ScriptData {
    fun all(): List<Userscript>
    /** The value [key] of script [id] as JSON text, or null. */
    fun value(id: Long, key: String): String?
    fun keys(id: Long): List<String>
    /** Null [json] deletes. Returns false when the script's storage is full. */
    fun setValue(id: Long, key: String, json: String?): Boolean
}

/**
 * Userscripts kept in app-private storage: the list in preferences, each source, library and value store in its own file.
 * `.crx` extensions are not supported and the UI says so.
 */
class UserscriptStore(context: Context) : UserscriptRegistry, ScriptData {
    class Draft(val script: Userscript? = null, val error: String? = null)

    private val prefs = context.getSharedPreferences("userscripts", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "userscripts").apply { mkdirs() }
    private val values = HashMap<Long, JSONObject>()
    @Volatile private var scripts: List<Userscript> = load()
    /** The set of scripts changed: the engine installs them again for pages loaded from now on. */
    var onChanged: (() -> Unit)? = null

    private fun sourceFile(id: Long) = File(dir, "$id.user.js")
    private fun requireFile(id: Long, n: Int) = File(dir, "$id.require$n.js")
    private fun valueFile(id: Long) = File(dir, "$id.values.json")

    private fun load(): List<Userscript> {
        val out = ArrayList<Userscript>()
        val a = try { JSONArray(prefs.getString("list", "[]")) } catch (_: Exception) { return out }
        var moved = false
        var damaged = false
        for (i in 0 until a.length()) try {
            val o = a.getJSONObject(i)
            fun list(key: String): List<String> = o.optJSONArray(key)?.let { m -> (0 until m.length()).map { m.getString(it) } }.orEmpty()
            val id = o.getLong("id")
            // Scripts saved by an older version carry their source in the list itself; it moves to a file.
            val old = o.has("src")
            val source = if (old) o.getString("src") else sourceFile(id).readText()
            if (old) { sourceFile(id).writeText(source); moved = true }
            val pins = o.optJSONArray("req")
            val libs = (0 until (pins?.length() ?: 0)).map { n ->
                val r = pins!!.getJSONObject(n); val code = requireFile(id, n).readText()
                // A library that is not the approved bytes any more is not run, and neither is its script.
                require(ScriptRules.sha256(code.toByteArray()) == r.getString("h"))
                Require(r.getString("u"), r.getString("h"), code)
            }
            out += Userscript(id, o.getString("name"), list("m"), source, o.optBoolean("on", true), list("inc"), o.optBoolean("priv", false), list("g"), list("c"), libs, o.optString("url"))
        } catch (_: Exception) { damaged = true } // one damaged entry must not lose the others
        // The list is rewritten without the sources only when every one of them reached its file.
        if (moved && !damaged) write(out)
        return out
    }

    override fun all(): List<Userscript> = scripts

    /** Returns an error message, or null when saved. */
    fun add(name: String, patterns: String, source: String): String? {
        val draft = draft(System.currentTimeMillis(), name, patterns, source)
        return draft.script?.let { install(it) } ?: draft.error
    }

    /** Saves [script], replacing the one with the same id. Returns an error message, or null when saved. */
    @Synchronized fun install(script: Userscript): String? {
        val others = scripts.filter { it.id != script.id }
        if (others.size >= MAX_SCRIPTS) return "Too many scripts (max $MAX_SCRIPTS)."
        if (others.sumOf { size(it) } + size(script) > MAX_TOTAL_BYTES) return "All scripts together would be larger than ${MAX_TOTAL_BYTES / (1024 * 1024)} MB."
        try {
            sourceFile(script.id).writeText(script.source)
            script.requires.forEachIndexed { n, r -> requireFile(script.id, n).writeText(r.code) }
        } catch (_: IOException) { return "The script could not be saved." }
        val at = scripts.indexOfFirst { it.id == script.id }
        replace(if (at < 0) scripts + script else scripts.map { if (it.id == script.id) script else it })
        return null
    }

    private fun size(s: Userscript) = s.source.length.toLong() + s.requires.sumOf { it.code.length.toLong() }

    fun setEnabled(id: Long, enabled: Boolean) = change(id) { it.copy(enabled = enabled) }

    fun setPrivateTabs(id: Long, allowed: Boolean) = change(id) { it.copy(privateTabs = allowed) }

    @Synchronized private fun change(id: Long, f: (Userscript) -> Userscript) {
        if (scripts.any { it.id == id }) replace(scripts.map { if (it.id == id) f(it) else it })
    }

    @Synchronized fun remove(id: Long) {
        if (scripts.none { it.id == id }) return
        replace(scripts.filter { it.id != id })
        values.remove(id)
        dir.listFiles()?.filter { it.name.startsWith("$id.") }?.forEach { it.delete() }
    }

    override fun scriptsFor(url: String, privateTab: Boolean): List<Userscript> = scripts.filter { it.runsOn(url, privateTab) }

    private fun valuesOf(id: Long) = values.getOrPut(id) { try { JSONObject(valueFile(id).readText()) } catch (_: Exception) { JSONObject() } }

    @Synchronized override fun value(id: Long, key: String): String? = valuesOf(id).let { if (it.has(key)) it.getString(key) else null }

    @Synchronized override fun keys(id: Long): List<String> = valuesOf(id).keys().asSequence().toList()

    @Synchronized override fun setValue(id: Long, key: String, json: String?): Boolean {
        if (scripts.none { it.id == id }) return false
        val v = valuesOf(id)
        val before = if (v.has(key)) v.getString(key) else null
        if (json == null) v.remove(key) else v.put(key, json)
        val text = v.toString()
        if (json != null && text.length > MAX_VALUE_BYTES) { if (before == null) v.remove(key) else v.put(key, before); return false }
        return try { valueFile(id).writeText(text); true } catch (_: IOException) { false }
    }

    private fun replace(list: List<Userscript>) {
        scripts = list
        write(list)
        onChanged?.invoke()
    }

    private fun write(list: List<Userscript>) {
        val a = JSONArray()
        list.forEach { s ->
            val pins = JSONArray().also { p -> s.requires.forEach { p.put(JSONObject().put("u", it.url).put("h", it.sha256)) } }
            a.put(JSONObject().put("id", s.id).put("name", s.name).put("m", JSONArray(s.matches)).put("on", s.enabled).put("inc", JSONArray(s.includes)).put("priv", s.privateTabs)
                .put("g", JSONArray(s.grants)).put("c", JSONArray(s.connects)).put("req", pins).put("url", s.sourceUrl))
        }
        prefs.edit().putString("list", a.toString()).apply()
    }

    companion object {
        const val MAX_BYTES = 1024 * 1024
        const val MAX_SCRIPTS = 50
        const val MAX_TOTAL_BYTES = 8 * 1024 * 1024
        const val MAX_VALUE_BYTES = 256 * 1024

        fun matches(pattern: String, url: String): Boolean = MatchPattern.parse(pattern)?.matches(url) == true

        /**
         * A new script, or why it cannot be saved. Patterns typed by hand replace the header's `@match` and `@include` lines. The
         * powers in it are those the header asks for: nothing may be installed before the user has seen them ([ScriptRules.review]).
         * The `@require` libraries are not in it yet.
         */
        fun draft(id: Long, name: String, patterns: String, source: String): Draft {
            val meta = UserscriptMetadata.parse(source)
            val title = name.trim().ifEmpty { meta.name }.take(60)
            val typed = patterns.split(',', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }
            val matches = typed.ifEmpty { meta.matches }
            val includes = if (typed.isEmpty()) meta.includes else emptyList()
            val patterns = matches + includes + meta.excludes + meta.excludeMatches
            val bad = matches.firstOrNull { MatchPattern.parse(it) == null }
            return when {
                title.isEmpty() -> Draft(error = "Give the script a name.")
                matches.isEmpty() && includes.isEmpty() -> Draft(error = "Add a URL pattern, for example https://example.com/*, or @match lines in the script.")
                // Nothing may be left off the review screen, so what it cannot show in full is refused.
                patterns.size > ScriptRules.MAX_PATTERNS || patterns.any { it.length > ScriptRules.MAX_PATTERN_LENGTH } -> Draft(error = "The script has too many URL patterns, or one that is too long to review.")
                bad != null -> Draft(error = "\"${bad.take(80)}\" is not a valid pattern. Use https://example.com/* or https://*.example.com/*; in the host, * may only be all of it or a leading *.")
                source.isBlank() -> Draft(error = "The script is empty.")
                source.toByteArray().size > MAX_BYTES -> Draft(error = "The script is larger than 1 MB.")
                else -> Draft(Userscript(id, title, matches, source, includes = includes,
                    grants = meta.grants.filter { it in ScriptRules.GRANTS }.distinct(),
                    connects = if (meta.grants.contains(ScriptRules.XHR)) meta.connects.mapNotNull { ScriptRules.connectHost(it) }.distinct() else emptyList()))
            }
        }
    }
}
