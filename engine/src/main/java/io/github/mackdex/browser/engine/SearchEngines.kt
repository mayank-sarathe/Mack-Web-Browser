package io.github.mackdex.browser.engine

import java.net.URLEncoder

/** One search engine. [template] contains `%s` where the URL-encoded query goes; [keyword] is the omnibox shortcut such as `@g`. */
data class SearchEngine(val id: String, val name: String, val keyword: String, val template: String, val suggestUrl: String? = null, val builtIn: Boolean = false, val color: Int = 0xFF2F6BFF.toInt()) {
    fun urlFor(query: String): String = template.replace("%s", URLEncoder.encode(query, "UTF-8"))
}

/** Pure helpers: the built-in list, validation and the `@keyword query` parser. Unit-tested. */
object SearchEngines {
    val BUILT_IN = listOf(
        SearchEngine("brave", "Brave Search", "@b", "https://search.brave.com/search?q=%s", "https://search.brave.com/api/suggest?q=%s", true, 0xFFFB542B.toInt()),
        SearchEngine("ddg", "DuckDuckGo", "@d", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com/ac/?type=list&q=%s", true, 0xFFDE5833.toInt()),
        SearchEngine("google", "Google", "@g", "https://www.google.com/search?q=%s", "https://suggestqueries.google.com/complete/search?client=firefox&q=%s", true, 0xFF4285F4.toInt()),
        SearchEngine("bing", "Bing", "@bing", "https://www.bing.com/search?q=%s", "https://api.bing.com/osjson.aspx?query=%s", true, 0xFF0C8484.toInt()),
        SearchEngine("startpage", "Startpage", "@s", "https://www.startpage.com/do/search?q=%s", null, true, 0xFF5C6BC0.toInt()),
        SearchEngine("ecosia", "Ecosia", "@e", "https://www.ecosia.org/search?q=%s", "https://ac.ecosia.org/autocomplete?type=list&q=%s", true, 0xFF2E8B57.toInt()),
    )
    const val DEFAULT_ID = "ddg"

    /** Query URL must be http(s) and contain exactly one `%s`. */
    fun isValidTemplate(t: String): Boolean = Regex("^https?://\\S+$").matches(t.trim()) && t.split("%s").size == 2

    /** Keyword: `@` followed by 1-12 letters or digits. */
    fun normalizeKeyword(k: String): String? {
        val s = k.trim().lowercase().let { if (it.startsWith("@")) it else "@$it" }
        return if (Regex("^@[a-z0-9]{1,12}$").matches(s)) s else null
    }

    data class Bang(val engine: SearchEngine, val query: String)

    /** `@g cats` -> Google + "cats". The keyword must be followed by a space; a bare keyword with nothing after it is not a bang yet. */
    fun parseBang(input: String, engines: List<SearchEngine>): Bang? {
        val t = input.trimStart()
        if (!t.startsWith("@")) return null
        val sp = t.indexOf(' ')
        if (sp < 2) return null
        val kw = t.substring(0, sp).lowercase()
        val e = engines.firstOrNull { it.keyword == kw } ?: return null
        return Bang(e, t.substring(sp + 1).trim())
    }

    /** True when [input] is exactly a keyword plus a trailing space, which is when the omnibox turns it into a chip. */
    fun chipTrigger(input: String, engines: List<SearchEngine>): SearchEngine? {
        if (!input.startsWith("@") || !input.endsWith(" ")) return null
        val kw = input.trim().lowercase()
        return engines.firstOrNull { it.keyword == kw }
    }
}
