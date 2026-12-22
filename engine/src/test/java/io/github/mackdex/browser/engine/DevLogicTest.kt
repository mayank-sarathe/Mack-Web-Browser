package io.github.mackdex.browser.engine

import io.github.mackdex.browser.engine.DevLogic.Cat
import io.github.mackdex.browser.engine.DevLogic.Chip
import io.github.mackdex.browser.engine.DevLogic.Row
import org.junit.Assert.*
import org.junit.Test

class DevLogicTest {
    @Test fun kinds() {
        assertEquals(Chip.XHR, DevLogic.kindOf("fetch", "https://a/b")); assertEquals(Chip.JS, DevLogic.kindOf("script", "https://a/x.js?v=1"))
        assertEquals(Chip.CSS, DevLogic.kindOf("link", "https://a/s.css")); assertEquals(Chip.FONT, DevLogic.kindOf("css", "https://a/f.woff2"))
        assertEquals(Chip.IMG, DevLogic.kindOf("img", "https://a/p")); assertEquals(Chip.MEDIA, DevLogic.kindOf("video", "https://a/v"))
    }
    @Test fun chipAndTextFilter() {
        val rows = listOf(Row(Chip.JS, "https://a/app.js"), Row(Chip.XHR, "https://a/api/users"), Row(Chip.IMG, "https://ads.x/p.gif", blocked = true))
        assertEquals(1, rows.count { DevLogic.matches(Chip.JS, it) }); assertEquals(3, rows.count { DevLogic.matches(Chip.ALL, it) })
        assertEquals(1, rows.count { DevLogic.matches(Chip.BLOCKED, it) }); assertEquals(1, rows.count { DevLogic.matches(Chip.ALL, it, "API") })
    }
    @Test fun curlEscapesQuotes() {
        val c = DevLogic.curl("post", "https://a/x?q=1", mapOf("Content-Type" to "application/json", "X-A" to "it's"), "{\"a\":\"o'k\"}")
        assertTrue(c.startsWith("curl 'https://a/x?q=1' -X POST")); assertTrue(c.contains("-H 'X-A: it'\\''s'")); assertTrue(c.contains("--data-raw '{\"a\":\"o'\\''k\"}'"))
        assertFalse(DevLogic.curl("GET", "https://a", emptyMap(), null).contains("-X"))
    }
    @Test fun ignoreList() {
        assertTrue(DevLogic.ignored(listOf("analytics\\.js", "^$"), "https://x/analytics.js")); assertFalse(DevLogic.ignored(listOf("foo"), "bar"))
        assertTrue(DevLogic.ignored(listOf("(["), "a ([ b"))   // invalid regex falls back to plain text
    }
    @Test fun perfectPageScores100() {
        val f = mapOf("fcp" to 900.0, "lcp" to 1500.0, "ttfb" to 200.0, "cls" to 0.0, "lt" to 0.0, "renderBlocking" to 0.0, "dom" to 300.0, "bytes" to 500000.0, "requests" to 20.0,
            "noAlt" to 0.0, "noLabel" to 0.0, "skips" to 0.0, "lowContrast" to 0.0, "sampled" to 40.0, "small" to 0.0, "targets" to 10.0, "linksNoText" to 0.0, "lang" to 1.0, "zoomBlocked" to 0.0,
            "https" to 1.0, "mixed" to 0.0, "doctype" to 1.0, "charset" to 1.0, "viewport" to 1.0, "title" to 20.0, "desc" to 1.0, "canonical" to 1.0, "robots" to 1.0, "h1" to 1.0)
        DevLogic.score(DevLogic.audits(f)).forEach { (c, s) -> assertEquals(c.name, 100, s) }
    }
    @Test fun failuresLowerTheScoreByWeight() {
        val s = DevLogic.score(DevLogic.audits(mapOf("lcp" to 6000.0, "fcp" to 1000.0)))[Cat.PERF]!!     // lcp fails (25), fcp passes (10)
        assertEquals(29, s)
        assertNull(DevLogic.score(DevLogic.audits(emptyMap()))[Cat.SEO])
        val warn = DevLogic.score(DevLogic.audits(mapOf("fcp" to 2000.0)))[Cat.PERF]!!; assertEquals(50, warn)
    }
    @Test fun throttleProfiles() { assertEquals(5, DevLogic.THROTTLES.size); assertTrue(DevLogic.THROTTLES.last().offline); assertEquals(0, DevLogic.THROTTLES.first().latencyMs) }
}
