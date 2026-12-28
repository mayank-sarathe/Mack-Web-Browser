package io.github.mackweb.browser.engine

import org.junit.Assert.assertTrue
import org.junit.Test

class AutoconsentScriptTest {
    private val js = AutoconsentScript.wrap("/*bundle*/", "{\"v\":1}")

    @Test fun itRefusesAndNeverGuesses() {
        assertTrue(AutoconsentScript.CONFIG.contains("\"autoAction\":\"optOut\""))
        assertTrue(AutoconsentScript.CONFIG.contains("\"enableHeuristicDetection\":false"))
        assertTrue(AutoconsentScript.CONFIG.contains("\"heuristicMode\":\"off\""))
    }

    @Test fun itRunsOncePerTopPageOnTheWebOnly() {
        assertTrue(js.startsWith("(function(){if(window.top!==window||window.__mdxAc||"))
        assertTrue(js.contains("https?:"))
    }

    @Test fun theBundleAndRulesGoInWhole() {
        assertTrue(js.contains("compact:{\"v\":1}}"))
        assertTrue(js.endsWith("/*bundle*/\n})()"))
    }
}
