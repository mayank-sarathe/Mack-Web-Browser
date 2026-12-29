package io.github.mackweb.browser.ui

import io.github.mackweb.browser.userscripts.ScriptInstall
import io.github.mackweb.browser.userscripts.ScriptRules
import io.github.mackweb.browser.userscripts.Userscript
import io.github.mackweb.browser.userscripts.UserscriptStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Everything the userscripts module says in English has a string here ([scriptWord]), so it can be said in the user's language. */
class ScriptWordsTest {
    private val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }
    private val english = StringResources.of("values")

    /** [said] is listed, and the English of its string, with the changing part put back, is [said] itself. */
    private fun listed(said: String?) {
        val found = scriptWord(said!!)
        assertTrue("no string for: $said", found != null)
        val (id, part) = found!!
        val text = english.getValue(names.getValue(id)).getValue("")
        assertEquals(said, if (part == null) text else text.replace("%1\$s", part))
    }

    private fun script(header: String) = UserscriptStore.draft(1, "", "", "// ==UserScript==\n// @name n\n$header\n// ==/UserScript==\nx()").script!!

    @Test fun whyAScriptCannotBeSaved() {
        listed(UserscriptStore.draft(1, "", "", "x()").error)
        listed(UserscriptStore.draft(1, "n", "", "x()").error)
        listed(UserscriptStore.draft(1, "n", "https://*b.test/*", "x()").error)
        listed(UserscriptStore.draft(1, "n", "https://a.test.org/*", "").error)
        listed(UserscriptStore.draft(1, "n", "https://a.test.org/*", "x".repeat(UserscriptStore.MAX_BYTES + 1)).error)
        listed(UserscriptStore.draft(1, "n", "https://${"a".repeat(ScriptRules.MAX_PATTERN_LENGTH)}.test.org/*", "x()").error)
        listed(ScriptInstall().withRequires(script("// @match https://a.test.org/*\n// @require http://a.test.org/l.js")).error)
        listed(ScriptInstall().withRequires(script("// @match https://a.test.org/*" + "\n// @require https://a.test.org/l.js".repeat(ScriptInstall.MAX_REQUIRES + 1))).error)
        listed(ScriptInstall().fromLink("http://a.test.org/s.user.js", 1).error)
    }

    @Test fun whatTheReviewScreenSays() {
        val s = script(
            "// @match *://*/*\n// @exclude https://a.test.org/login\n// @grant GM_setValue\n// @grant GM_setClipboard\n// @grant GM_openInTab\n" +
                "// @grant GM_xmlhttpRequest\n// @grant GM_download\n// @connect api.example.org",
        )
        val shown = ScriptRules.review(s) + ScriptRules.review(s.copy(connects = emptyList())) +
            listOf("document-start", "document-end").flatMap { ScriptRules.review(script("// @match https://a.test.org/*\n// @run-at $it")) }
        shown.forEach { section ->
            listed(section.title)
            // a pattern and a permission's name are shown as written
            section.lines.filter { it !in s.matches && it !in s.meta.grants && it != "https://a.test.org/*" }.forEach(::listed)
        }
        val old = Userscript(1, "s", listOf("https://a.test.org/*"), "// ==UserScript==\n// @exclude https://a.test.org/login\n// ==/UserScript==\n1")
        val next = s.copy(source = "2", requires = listOf(io.github.mackweb.browser.userscripts.Require("https://c.example.org/l.js", "bb", "l")))
        val added = ScriptRules.addedPowers(old, next)
        assertTrue(added.size > 4)
        added.forEach(::listed)
    }

    /** A sentence added to the module without a string here fails this: the changing parts are read as a number. */
    @Test fun everySentenceOfTheModuleIsListed() {
        val folder = File("../userscripts/src/main/java/io/github/mackweb/browser/userscripts")
        // comments are matched too, so that a quotation inside one is not read as a sentence
        val literal = Regex("/\\*[\\s\\S]*?\\*/|//[^\\n]*|\"(?:\\\\.|\\$\\{(?:[^{}\"]|\"(?:\\\\.|[^\"\\\\])*\")*\\}|[^\"\\\\\\n])*\"")
        var count = 0
        for (name in listOf("Userscripts.kt", "ScriptInstall.kt", "ScriptNet.kt", "ScriptRules.kt")) {
            for (m in literal.findAll(File(folder, name).readText()).filter { it.value.startsWith('"') }) {
                val text = m.value.drop(1).dropLast(1)
                    .replace(Regex("\\$\\{(?:[^{}\"]|\"[^\"]*\")*\\}|\\$\\w+"), "7").replace("\\\"", "\"")
                if (!Regex("^\"?[A-Z7][^ ]* [a-z]").containsMatchIn(text) || text.startsWith("7")) continue
                count++
                assertTrue("$name: no string for: $text", scriptWord(text) != null)
            }
        }
        assertTrue("$count sentences found", count > 35)
    }
}
