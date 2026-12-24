package io.github.mackweb.browser.userscripts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternTest {
    @Test fun globs() {
        assertTrue(UserscriptStore.matches("https://example.com/*", "https://example.com/a/b?x=1"))
        assertTrue(UserscriptStore.matches("*://example.com/*", "http://example.com/"))
        assertTrue(UserscriptStore.matches("*://example.com/*", "https://example.com/x"))
        assertFalse(UserscriptStore.matches("https://example.com/*", "https://evil.com/https://example.com/"))
        assertFalse(UserscriptStore.matches("https://example.com/a", "https://example.com/ab"))
        assertTrue(UserscriptStore.matches("https://*.example.com/*", "https://www.example.com/x"))
    }
}
