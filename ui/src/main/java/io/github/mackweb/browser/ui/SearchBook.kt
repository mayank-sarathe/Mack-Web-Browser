package io.github.mackweb.browser.ui

import android.content.Context
import io.github.mackweb.browser.engine.SearchEngine
import io.github.mackweb.browser.engine.SearchEngines
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Default search engine, the user's custom engines and the (off by default) suggestions switch. Global to the app, not per profile. */
class SearchBook(context: Context) : MySearch {
    private val prefs = context.getSharedPreferences("search", Context.MODE_PRIVATE)
    private val custom = ArrayList<SearchEngine>()
    var onChange: (() -> Unit)? = null

    init {
        try { val a = JSONArray(prefs.getString("custom", "[]")); for (i in 0 until a.length()) a.getJSONObject(i).let { custom += SearchEngine(it.getString("id"), it.getString("n"), it.getString("k"), it.getString("t")) } }
        catch (_: Exception) { custom.clear() }
    }

    override fun all(): List<SearchEngine> = SearchEngines.BUILT_IN + custom
    override var defaultId: String
        get() = prefs.getString("default", SearchEngines.DEFAULT_ID).orEmpty()
        set(v) { prefs.edit().putString("default", v).apply(); onChange?.invoke() }
    val default: SearchEngine get() = all().firstOrNull { it.id == defaultId } ?: SearchEngines.BUILT_IN.first { it.id == SearchEngines.DEFAULT_ID }

    /** Opt-in: when on, what you type is sent to the default engine for suggestions. Off by default. */
    override var suggestions: Boolean
        get() = prefs.getBoolean("suggest", false)
        set(v) { prefs.edit().putBoolean("suggest", v).apply() }

    /** Returns an error message, or null when saved. [id] null = new engine. */
    fun save(id: String?, name: String, keyword: String, template: String): String? {
        val n = name.trim(); if (n.isEmpty()) return "Give the engine a name"
        val k = SearchEngines.normalizeKeyword(keyword) ?: return "Keyword: @ plus 1 to 12 letters or digits, like @yt"
        if (!SearchEngines.isValidTemplate(template)) return "Query URL must start with https:// and contain %s once"
        if (all().any { it.keyword == k && it.id != id }) return "$k is already used"
        val e = SearchEngine(id ?: "c" + System.currentTimeMillis().toString(36), n.take(24), k, template.trim(), color = 0xFF6B7280.toInt())
        val i = custom.indexOfFirst { it.id == id }
        if (i >= 0) custom[i] = e else custom += e
        persist(); return null
    }

    fun delete(id: String) { custom.removeAll { it.id == id }; if (defaultId == id) defaultId = SearchEngines.DEFAULT_ID; persist() }

    private fun persist() {
        val a = JSONArray(); custom.forEach { a.put(JSONObject().put("id", it.id).put("n", it.name).put("k", it.keyword).put("t", it.template)) }
        prefs.edit().putString("custom", a.toString()).apply(); onChange?.invoke()
    }

    /** Blocking network call: run off the main thread. Returns up to 6 suggestions, or empty. Only called when [suggestions] is on. */
    override fun fetchSuggestions(q: String): List<String> {
        val u = default.suggestUrl?.replace("%s", java.net.URLEncoder.encode(q, "UTF-8")) ?: return emptyList()
        return try {
            val c = io.github.mackweb.browser.engine.NetRoute.open(URL(u)); c.connectTimeout = 3000; c.readTimeout = 3000; c.setRequestProperty("User-Agent", "MackWebBrowser")
            val body = c.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(body).getJSONArray(1)
            (0 until minOf(6, arr.length())).map { arr.getString(it) }
        } catch (_: Exception) { emptyList() }
    }
}
