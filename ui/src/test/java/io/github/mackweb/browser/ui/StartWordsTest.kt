package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Both Start Pages and the private tab's page are written in English and translated phrase by phrase ([StartWords]). These read the
 * pages, so a label added to one of them without a translation fails here.
 */
class StartWordsTest {
    private fun source(path: String) = File("src/main/$path").readText()
    private val home = source("res/raw/home.html")
    private val scripts = "assets/material-you/scripts/"

    /** `"English" to R.string.name` of StartWords.kt, the English unescaped. */
    private val words: Map<String, String> = Regex("""(?m)^\s*"((?:\\.|[^"\\])*)" to R\.string\.(\w+),$""")
        .findAll(source("java/io/github/mackweb/browser/ui/StartWords.kt")).associate { unescape(it.groupValues[1]) to it.groupValues[2] }

    /** Brands, key names and technical text the pages keep as they are. */
    private val kept = setOf("Mack", "MackDex", "Meet", "Teams", "Zoom", "Discord", "Zoho", "Webex", "Jitsi", "Mayank Sarathe", "Dynamic Mack", "macOS", "Windows 11", "Windows 10",
        "Win 11", "Win 10", "ChromeOS", "Meet, Teams, Zoom, Discord, Zoho, Webex, Jitsi", "example.com", "Escape", "Tab", "Enter", "ArrowLeft", "ArrowRight", "Mock ", "color-mix(in srgb, ")

    /** Tables whose words are translated where they are drawn, and the helpers that translate what they are given. */
    private val tables = listOf("PARTS", "SHARE", "NEEDS", "CORNERS", "NAMES", "DLV", "SWITCHES", "PANELS", "SHORT")
    private val helpers = setOf("sub", "seg", "segEl", "srow", "chev", "sg", "switchEl")

    private data class Literal(val value: String, val at: Int, val end: Int)

    private fun unescape(s: String) = Regex("""\\u([0-9a-fA-F]{4})|\\(.)""").replace(s) { m ->
        if (m.groupValues[1].isNotEmpty()) m.groupValues[1].toInt(16).toChar().toString() else if (m.groupValues[2] == "n") "\n" else m.groupValues[2]
    }

    /** The string literals of a script, and the script with them, its comments and its regular expressions blanked. */
    private fun read(src: String): Pair<List<Literal>, String> {
        val out = ArrayList<Literal>()
        val code = StringBuilder(src)
        fun blank(from: Int, to: Int) { for (k in from until minOf(to, src.length)) if (code[k] != '\n') code.setCharAt(k, ' ') }
        var i = 0
        var last = ' '
        while (i < src.length) {
            val c = src[i]
            when {
                src.startsWith("//", i) -> { val j = src.indexOf('\n', i).let { if (it < 0) src.length else it }; blank(i, j); i = j }
                src.startsWith("/*", i) -> { val j = src.indexOf("*/", i + 2) + 2; blank(i, j); i = j }
                c == '\'' || c == '"' || c == '`' -> {
                    var j = i + 1
                    while (src[j] != c) { if (src[j] == '\\') j++; j++ }
                    out += Literal(unescape(src.substring(i + 1, j)), i, j + 1); blank(i + 1, j); i = j + 1; last = '"'
                }
                c == '/' && (last in "(,=:[!&|?{};+-*%<>~^ " || Regex("(return|typeof|case)\\s*$").containsMatchIn(src.substring(maxOf(0, i - 8), i))) -> {
                    var j = i + 1
                    var inClass = false
                    while (j < src.length && (inClass || src[j] != '/') && src[j] != '\n') { if (src[j] == '\\') j++ else if (src[j] == '[') inClass = true else if (src[j] == ']') inClass = false; j++ }
                    blank(i, j + 1); i = j + 1; last = 'a'
                }
                else -> { if (!c.isWhitespace()) last = c; i++ }
            }
        }
        return out to code.toString()
    }

    /** True for a literal that reads as words for a person, not an id, a class, a selector or a drawing. */
    private fun looksLikeWords(v: String): Boolean {
        val t = v.replace(Regex("<[^<>]*>"), " ").trim()
        if (!Regex("[A-Za-z]{2}").containsMatchIn(t)) return false
        if (Regex("^[#.\\[<]").containsMatchIn(v) || v.startsWith("data:") || v.startsWith("http") || v.startsWith("\"><") || v.startsWith("button, [") || v.startsWith("panelScaleIn") || Regex("^[Mm]-?[\\d.]").containsMatchIn(t)) return false
        if (Regex("<(svg|path|rect|circle|stop)\\b").containsMatchIn(v)) return false
        if (Regex("^[a-z0-9_\\-:.#/ ]*$").matches(t)) return false
        return Regex("(^|[\\s>(])[A-Z][a-z]").containsMatchIn(t) || Regex("[A-Za-z]{2,}[,.]? [a-z]{2,}").containsMatchIn(t)
    }

    private fun tableRanges(code: String): List<IntRange> = tables.mapNotNull { name ->
        val start = Regex("\\bvar $name = ").find(code) ?: return@mapNotNull null
        var i = start.range.last + 1
        var depth = 0
        while (true) {
            if (code[i] == '[' || code[i] == '{') depth++ else if (code[i] == ']' || code[i] == '}') { if (--depth == 0) break }
            i++
        }
        start.range.first..i
    }

    /** The functions whose brackets are open at [at]. */
    private fun callers(code: String, at: Int): Set<String> {
        val open = ArrayList<String>()
        for (i in 0 until at) when (code[i]) {
            '(' -> open += Regex("[A-Za-z_$][A-Za-z0-9_$]*$").find(code.substring(maxOf(0, i - 30), i))?.value.orEmpty()
            '[', '{' -> open += ""
            ')', ']', '}' -> if (open.isNotEmpty()) open.removeAt(open.size - 1)
        }
        return open.toSet()
    }

    private fun problems(name: String, js: String, translators: Set<String>): List<String> {
        val (literals, code) = read(js)
        val ranges = tableRanges(code)
        val out = ArrayList<String>()
        for (l in literals) {
            val direct = Regex("(?<![A-Za-z0-9_.$])(${translators.joinToString("|")})\\($").containsMatchIn(code.substring(maxOf(0, l.at - 12), l.at))
            // what el(tag, class, text) is given is shown, however it is written
            val shownByEl = Regex("[A-Za-z]{2}").containsMatchIn(l.value) && Regex("el\\('[a-z]+',\\s*'[^']*',\\s*$").containsMatchIn(js.substring(maxOf(0, l.at - 60), l.at))
            val inTable = ranges.any { l.at in it }
            val phraseInTable = inTable && Regex("[a-z]+( [a-z]+)+").matches(l.value) // a second line such as "on this device"
            // " downloading", put after a number; " button" is a part of a selector
            val afterNumber = Regex(" [a-z]{4,}").matches(l.value) && l.value != " button" && code.substring(0, l.at).trimEnd().endsWith("+")
            if (l.value in kept || (!direct && !shownByEl && !phraseInTable && !afterNumber && !looksLikeWords(l.value))) continue
            val where = "$name:${code.substring(0, l.at).count { it == '\n' } + 1} \"${l.value}\""
            if (l.value !in words) out += "$where has no entry in StartWords"
            else if (!direct && !inTable && callers(code, l.at).none { it in helpers || it in translators }) out += "$where is not passed through ${translators.first()}()"
        }
        return out
    }

    private fun inlineScripts(html: String) = Regex("(?s)<script>(.*?)</script>").findAll(html).map { it.groupValues[1] }.joinToString("\n")

    @Test fun everyPhraseOfThePagesScriptsIsTranslated() {
        val found = problems("home.html", inlineScripts(home), setOf("_t", "_f")) +
            problems("my-mackdex.js", source(scripts + "my-mackdex.js"), setOf("_t", "_f", "h_")) +
            problems("todo-list.js", source(scripts + "todo-list.js"), setOf("_t", "_f")) +
            problems("todo-due.js", source(scripts + "todo-due.js"), setOf("t", "f"))
        assertEquals(found.joinToString("\n"), 0, found.size)
    }

    private fun entities(s: String) = Regex("&#x([0-9A-Fa-f]+);").replace(s) { it.groupValues[1].toInt(16).toChar().toString() }.replace("&amp;", "&")

    /** Text and spoken names written in the markup itself: mack-words.js looks each one up whole. */
    private fun markupWords(html: String): List<String> {
        val markup = html.replace(Regex("(?s)<!--.*?-->|<style>.*?</style>|<script[^>]*>.*?</script>|<!doctype[^>]*>"), "<x>")
        val names = Regex("\\b(?:aria-label|placeholder|title|alt)=\"([^\"]*)\"").findAll(markup).map { it.groupValues[1] }
        val texts = Regex(">([^<>]+)(?=<)").findAll(markup).map { it.groupValues[1] }
        return (names + texts).map { entities(it).replace(Regex("\\{\\{[^}]*\\}\\}"), "").replace(Regex("\\s+"), " ").trim() }.filter { Regex("[A-Za-z]{2}").containsMatchIn(it) }.toList()
    }

    @Test fun everyTextWrittenInTheMarkupIsTranslated() {
        val private = source("java/io/github/mackweb/browser/ui/PrivateHome.kt").substringAfter("\"\"\"<!doctype").substringBefore("\"\"\"")
        val index = File("src/main/assets/material-you/index.html").readLines()
        val emptyBookmarks = index.indexOfFirst { "id=\"mdxBmEmpty\"" in it }
        val mackBlocks = index.filterIndexed { i, line -> "mdx" in line || i in emptyBookmarks..emptyBookmarks + 6 }.joinToString("\n")
        val tile = Regex("Open (.+) in Mack: screen sharing with no app") // said again by the script, with the name in its place
        val missing = (markupWords(home) + markupWords(private) + markupWords(mackBlocks)).distinct().filter { it !in words && it !in kept && !tile.matches(it) }
        assertEquals(missing.joinToString("\n"), 0, missing.size)
        assertTrue("Open %1\$s in Mack: screen sharing with no app" in words)
    }

    @Test fun theEnglishOfEachEntryIsItsResource() {
        assertTrue(words.size > 450)
        val english = StringResources.of("values")
        val wrong = words.filter { (phrase, id) -> english[id]?.get("") != phrase }
        assertEquals(wrong.keys.joinToString("\n"), 0, wrong.size)
    }

    /** What the Kotlin side sends for the pages to say has an entry too. */
    @Test fun theChipsAndMeetingLinesAreTranslated() {
        io.github.mackweb.browser.engine.MeetingServices.ALL.map { it.sub }.filter { !it.contains('.') }.forEach { assertTrue(it, it in words) }
        io.github.mackweb.browser.engine.HelperState.entries.forEach { assertTrue(io.github.mackweb.browser.engine.MackDexChip.label(it), io.github.mackweb.browser.engine.MackDexChip.label(it) in words) }
        assertTrue("GPC on" in words)
    }

    /** A label made from an internal key ("minimal" capitalised) is a word no reader of the source can see, so the tests above miss it. */
    @Test fun noLabelIsMadeByCapitalisingAKey() {
        assertTrue(!home.contains("createTextNode(k.charAt(0).toUpperCase()"))
        for (name in listOf("Minimal", "Balanced", "Everything")) { assertTrue(home.contains("_t('$name')")); assertTrue(name in words) }
    }

    /** The Material Mack page's own language files name most labels by id; these are the ones only mack-words.js can translate. */
    @Test fun theLabelsTheLanguageFilesDoNotNameAreTranslated() {
        val index = File("src/main/assets/material-you/index.html").readText()
        val panel = index.substringAfter("id=\"bookmarksContainer\"").substringBefore("End of Bookmarks")
        val spoken = Regex("\\b(?:aria-label|title|alt)=\"([^\"]+)\"").findAll(panel).map { it.groupValues[1] }
        val unnamed = Regex("<span>([^<>]*[A-Za-z]{2}[^<>]*)</span>").findAll(panel).map { it.groupValues[1].trim() }
        val missing = (spoken + unnamed).distinct().filter { it !in words && it !in kept }.toList()
        assertEquals(missing.joinToString("\n"), 0, missing.size)

        val bookmarks = source(scripts + "bookmarks.js")
        assertTrue("a spoken name written in English", !Regex("setAttribute\\(\"aria-label\", \"").containsMatchIn(bookmarks))
        Regex("window\\._t\\(\"([^\"]+)\"\\)").findAll(bookmarks).map { it.groupValues[1] }.toList()
            .also { assertEquals(3, it.size) }.forEach { assertTrue(it, it in words) }
        // the parts of the page whose markup words are put into the app's language
        val layer = source(scripts + "my-mackdex.js")
        for (id in listOf("bookmarkSidebar", "editBookmarkModal", "searchbar", "menuBar")) assertTrue(id, Regex("\\[[^\\]]*\"$id\"[^\\]]*]\\.forEach\\(function \\(id\\) \\{ window\\._apply").containsMatchIn(layer))
    }

    @Test fun wordsGoIntoAPageAsDataOnly() {
        val cut = StartWords.inBlock("{\"a\":\"</script><script>alert(1)</script>\"}")
        assertTrue(cut, "<" !in cut)
        assertTrue(home.contains("<script type=\"application/json\" id=\"mw\">{{words}}</script>"))
        val script = source(scripts + "mack-words.js")
        listOf("innerHTML", "insertAdjacentHTML", "document.write", "eval(", "new Function").forEach { assertTrue(it, it !in script) }
        // a page is only ever given words; what it may ask the browser for is unchanged
        assertTrue("postMessage" !in script && "mackdexHome" !in script)
    }
}
