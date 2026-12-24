package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlPolicyTest {
    @Test fun webSchemesAreNavigable() {
        assertTrue(UrlPolicy.isNavigable("https://example.com/a?b=c"))
        assertTrue(UrlPolicy.isNavigable("http://example.com"))
        assertTrue(UrlPolicy.isNavigable("about:blank"))
    }

    @Test fun otherSchemesAreRefused() {
        for (u in listOf("javascript:alert(1)", "file:///sdcard/x", "content://x/y", "intent://x#Intent;end", "data:text/html,hi", "market://details?id=a", "about:config"))
            assertFalse(u, UrlPolicy.isNavigable(u))
    }

    @Test fun hostsGetHttps() {
        assertEquals("https://example.com", UrlPolicy.resolveInput("example.com"))
        assertEquals("https://meet.google.com/abc-defg", UrlPolicy.resolveInput(" meet.google.com/abc-defg "))
        assertEquals("http://localhost:8080", UrlPolicy.resolveInput("localhost:8080"))
        assertEquals("http://127.0.0.1:3000", UrlPolicy.resolveInput("127.0.0.1:3000"))
        assertEquals("https://192.168.1.1", UrlPolicy.resolveInput("192.168.1.1"))
        assertEquals("https://x.org/a", UrlPolicy.resolveInput("http://x.org/a"))
        assertEquals("http://localhost:8080/x", UrlPolicy.resolveInput("http://localhost:8080/x"))
    }

    @Test fun dangerousAndPlainTextBecomeSearches() {
        assertEquals(UrlPolicy.SEARCH_TEMPLATE + "hello+world", UrlPolicy.resolveInput("hello world"))
        for (u in listOf("javascript:alert(document.cookie)", "file:///etc/passwd", "DATA:text/html,x", "intent://x#Intent;end"))
            assertTrue(u, UrlPolicy.resolveInput(u).startsWith(UrlPolicy.SEARCH_TEMPLATE))
        assertEquals(UrlPolicy.BLANK, UrlPolicy.resolveInput("   "))
    }

    @Test fun httpIsUpgradedExceptLoopback() {
        assertEquals("https://example.com/a?b=1", UrlPolicy.upgradeToHttps("http://example.com/a?b=1"))
        assertEquals("https://example.com", UrlPolicy.upgradeToHttps("HTTP://example.com"))
        assertEquals("http://localhost:3000/", UrlPolicy.upgradeToHttps("http://localhost:3000/"))
        assertEquals("http://127.0.0.1/", UrlPolicy.upgradeToHttps("http://127.0.0.1/"))
        assertEquals("http://app.localhost/", UrlPolicy.upgradeToHttps("http://app.localhost/"))
        assertEquals("https://a.b", UrlPolicy.upgradeToHttps("https://a.b"))
        assertEquals("https://192.168.0.1/", UrlPolicy.upgradeToHttps("http://192.168.0.1/"))
    }

    @Test fun secureDetection() {
        assertTrue(UrlPolicy.isSecure("https://a.b"))
        assertFalse(UrlPolicy.isSecure("http://a.b"))
    }
}
