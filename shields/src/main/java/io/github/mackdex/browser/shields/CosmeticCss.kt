package io.github.mackdex.browser.shields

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
}
