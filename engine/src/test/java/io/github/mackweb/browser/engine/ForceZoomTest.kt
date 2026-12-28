package io.github.mackweb.browser.engine

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

private val BLOCKING = listOf(
    "width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no" to "width=device-width, initial-scale=1, maximum-scale=10, user-scalable=yes",
    "width=device-width,user-scalable=0" to "width=device-width, maximum-scale=10, user-scalable=yes",
    "width=device-width; initial-scale=1.0; maximum-scale=1.0;" to "width=device-width, initial-scale=1.0, maximum-scale=10, user-scalable=yes",
    "width = device-width, USER-SCALABLE = NO" to "width=device-width, maximum-scale=10, user-scalable=yes",
    "maximum-scale=4.9" to "maximum-scale=10, user-scalable=yes",
    "maximum-scale=yes, width=device-width" to "width=device-width, maximum-scale=10, user-scalable=yes",
    "user-scalable=false minimum-scale=1" to "minimum-scale=1, maximum-scale=10, user-scalable=yes",
    "user-scalable=0.5" to "maximum-scale=10, user-scalable=yes",
)

private val FREE = listOf(
    "", "width=device-width, initial-scale=1", "width=device-width, user-scalable=yes", "user-scalable=1", "user-scalable=-1",
    "maximum-scale=5", "maximum-scale=10.0, user-scalable=yes", "maximum-scale=-1", "maximum-scale=device-width", "maximum-scale=", "user-scalable",
)

class ForceZoomTest {
    @Test fun liftsTheLimitsOfAPageThatBlocksZoom() {
        for ((from, to) in BLOCKING) assertEquals(from, to, ForceZoom.rewrite(from))
    }

    @Test fun leavesOtherPagesExactlyAsTheyWere() {
        for (content in FREE) assertEquals(content, ForceZoom.rewrite(content))
    }

    @Test fun aSecondPassChangesNothing() {
        for ((_, to) in BLOCKING) assertEquals(to, ForceZoom.rewrite(to))
    }

    @Test fun theScriptStaysInTheTopPageAndBoundsItsChanges() {
        assertTrue(ForceZoom.SCRIPT.startsWith("(function(){try{"))
        assertTrue(ForceZoom.SCRIPT.contains("if(window!==window.top)return;"))
        assertTrue(ForceZoom.SCRIPT.contains("left=50"))
        assertTrue(ForceZoom.SCRIPT.contains("'touch-action','auto','important'"))
    }

    /** The script carries its own copy of the rule, and the map check mirrors [MapPages]: both are run here when Node is on the machine. */
    @Test fun theScriptAgreesWithTheRuleAndSkipsMaps() {
        assumeTrue("needs Node", runCatching { ProcessBuilder("node", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val maps = listOf("https://www.google.com/maps/@1,2,3z", "https://maps.google.co.in/x", "https://maps.app.goo.gl/abc", "https://goo.gl/maps/x",
            "https://www.openstreetmap.org/#map=5/1/2", "https://www.bing.com/maps", "https://maps.apple.com/", "https://www.waze.com/live-map", "https://wego.here.com/", "https://yandex.ru/maps/")
        val other = listOf("https://example.com/maps", "https://www.google.com/search?q=maps", "https://www.bing.com/search", "https://here.com/", "https://mapsite.example/")
        for (u in maps) assertTrue(u, MapPages.isMapUrl(u))
        for (u in other) assertTrue(u, !MapPages.isMapUrl(u))

        fun quote(s: String) = "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'"
        // A page of just enough DOM: one viewport tag and an html element. It answers with what the script made of the tag.
        val harness = """
            const run = (url, content) => {
              const u = new URL(url), style = () => { const v = {}; return { getPropertyValue: k => v[k] || '', getPropertyPriority: k => v[k] ? 'important' : '', setProperty: (k, x) => { v[k] = x } } };
              const meta = { nodeName: 'META', getAttribute: n => n === 'name' ? 'viewport' : content, setAttribute: (n, x) => { content = x } };
              const html = { nodeName: 'HTML', style: style() };
              const window = {}; window.top = window;
              const document = { documentElement: html, body: null, getElementsByTagName: () => [meta], addEventListener: () => {} };
              new Function('window', 'location', 'document', 'MutationObserver', SCRIPT)(window, u, document, class { observe() {} });
              return content + '|' + html.style.getPropertyValue('touch-action');
            };
        """.trimIndent()
        val own = listOf(HomePageTarget.ORIGIN + "/", "https://browser.mackdex.invalid/")
        val cases = (BLOCKING.map { it.first } + FREE).map { "https://example.com/" to it } + (maps + own + other).map { it to "user-scalable=no" }
        val expected = (BLOCKING.map { it.second + "|auto" } + FREE.map { "$it|auto" }) + (maps + own).map { "user-scalable=no|" } + other.map { "maximum-scale=10, user-scalable=yes|auto" }
        val program = File.createTempFile("forcezoom", ".js")
        try {
            program.writeText("const SCRIPT = " + quote(ForceZoom.SCRIPT).replace("\n", "\\n") + ";\n" + harness + "\n" +
                cases.joinToString("\n") { "console.log(run(${quote(it.first)}, ${quote(it.second)}));" })
            val node = ProcessBuilder("node", program.path).redirectErrorStream(true).start()
            val out = node.inputStream.bufferedReader().readText()
            assertTrue(node.waitFor(30, TimeUnit.SECONDS))
            assertEquals(expected, out.trimEnd('\n').split('\n'))
        } finally { program.delete() }
    }
}
