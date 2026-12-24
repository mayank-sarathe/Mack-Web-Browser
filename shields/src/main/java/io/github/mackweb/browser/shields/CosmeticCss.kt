package io.github.mackweb.browser.shields

/**
 * Turns the cosmetic selectors of a page into a stylesheet. One rule per selector, never one comma list: a CSS parser throws away a whole rule when
 * any single selector in it is invalid, and filter lists contain operators a browser cannot parse (`:has-text()`, `:xpath()`, `:matches-css()`).
 * Joined into one rule, a single such selector silently disabled every hiding rule on the page (seen live on YouTube, where the sponsored
 * cards stayed because the stylesheet held 0 usable rules).
 */
object CosmeticCss {
    private val procedural = Regex(""":(has-text|-abp-contains|-abp-has|contains|matches-css(-before|-after)?|matches-media|matches-path|matches-attr|matches-property|min-text-length|upward|xpath|nth-ancestor|watch-attr|remove|style|others|if|if-not|not-selector|-abp-properties)\(""", RegexOption.IGNORE_CASE)

    fun usable(selector: String): Boolean {
        val s = selector.trim()
        if (s.isEmpty() || s.length > 400) return false
        if (s.any { it == '{' || it == '}' || it == '\\' || it == '`' || it == '<' || it == '\n' || it == '\r' }) return false
        return !procedural.containsMatchIn(s)
    }

    /** Stylesheet text: `sel{display:none!important}` per line. Selectors a browser could not parse are dropped here, the rest cannot affect each other. */
    fun build(selectors: List<String>, max: Int = 3000): String =
        selectors.asSequence().filter(::usable).distinct().take(max).joinToString("\n") { "${it.trim()}{display:none!important}" }

    private fun jsonStr(v: String): String = buildString {
        append('"'); v.forEach { c -> when { c == '"' -> append("\\\""); c == '\\' -> append("\\\\"); c == '<' -> append("\\u003c"); c.code < 32 || c == '\u2028' || c == '\u2029' -> append("\\u%04x".format(c.code)); else -> append(c) } }; append('"')
    }

    private val hasText = Regex("""^(.+?):has-text\((.+)\)$""")

    /** `base:has-text(needle)` rules (needle plain or `/regex/flags`), the one procedural form that matters most (sponsored-card labels). Anything fancier is dropped. */
    data class TextRule(val base: String, val needle: String)

    fun textRules(selectors: List<String>, max: Int = 40): List<TextRule> = selectors.asSequence().mapNotNull { sel ->
        val m = hasText.find(sel.trim()) ?: return@mapNotNull null
        val base = m.groupValues[1].trim(); val needle = m.groupValues[2].trim()
        if (base.isEmpty() || needle.isEmpty() || !usable(base) || needle.length > 120 || needle.contains(":has-text(")) null else TextRule(base, needle)
    }.distinct().take(max).toList()

    /**
     * Small page script for [textRules]: hides elements matching `base` whose text matches. Runs once the page is parsed and again (at most every 500 ms)
     * after DOM changes; looks at no more than 300 candidates per rule per pass, so it cannot slow scrolling or style recalculation on big pages.
     */
    fun textScript(rules: List<TextRule>): String? {
        if (rules.isEmpty()) return null
        val arr = rules.joinToString(",", "[", "]") { "[" + jsonStr(it.base) + "," + jsonStr(it.needle) + "]" }
        return "(function(){if(window.__mdxText)return;window.__mdxText=1;var R=$arr;var T=[];R.forEach(function(r){var n=r[1],m=/^\\/(.*)\\/([a-z]*)\$/.exec(n);try{T.push([r[0],m?new RegExp(m[1],m[2]):n])}catch(e){}});" +
            "function t(x,q){return typeof q==='string'?x.indexOf(q)>=0:q.test(x)}function p(){T.forEach(function(r){var l;try{l=document.querySelectorAll(r[0])}catch(e){return}for(var i=0;i<l.length&&i<300;i++){var e=l[i];if(e.__mdx)continue;if(t(e.textContent||'',r[1])){e.__mdx=1;e.style.setProperty('display','none','important')}}})}" +
            "var w=0;function s(){if(w)return;w=setTimeout(function(){w=0;p()},500)}function g(){p();new MutationObserver(s).observe(document.documentElement,{childList:true,subtree:true})}" +
            "if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',g);else g()})()"
    }
}
