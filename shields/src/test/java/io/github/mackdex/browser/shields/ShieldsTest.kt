package io.github.mackdex.browser.shields

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShieldsTest {
    @Test fun stripsOnlyTracking() {
        assertEquals("https://a.com/p?id=7", TrackingParams.strip("https://a.com/p?utm_source=x&id=7&fbclid=abc"))
        assertEquals("https://a.com/p", TrackingParams.strip("https://a.com/p?utm_medium=m&gclid=1"))
        assertEquals("https://a.com/p?id=7#top", TrackingParams.strip("https://a.com/p?id=7&mc_eid=9#top"))
        assertEquals("https://a.com/p?q=utm_source", TrackingParams.strip("https://a.com/p?q=utm_source"))
        assertEquals("https://a.com/p", TrackingParams.strip("https://a.com/p"))
    }

    @Test fun hostMatching() {
        val e = HostListEngine(listOf("doubleclick.net", "facebook.com/tr", "mc.yandex.ru"), listOf("googletagmanager.com"))
        assertTrue(e.matches("https://stats.g.doubleclick.net/x", "stats.g.doubleclick.net", "a.com", true, false))
        assertTrue(e.matches("https://www.facebook.com/tr?id=1", "www.facebook.com", "a.com", true, false))
        assertFalse(e.matches("https://www.facebook.com/login", "www.facebook.com", "a.com", true, false))
        assertTrue(e.matches("https://mc.yandex.ru/watch", "mc.yandex.ru", "a.com", true, false))
        assertFalse(e.matches("https://www.googletagmanager.com/gtm.js", "www.googletagmanager.com", "a.com", true, false))
        assertTrue(e.matches("https://www.googletagmanager.com/gtm.js", "www.googletagmanager.com", "a.com", true, true))
    }

    @Test fun registrableDomain() {
        assertEquals("example.co.uk", ShieldsRequestFilter.registrable("cdn.example.co.uk"))
        assertEquals("example.com", ShieldsRequestFilter.registrable("a.b.example.com"))
        assertTrue(ShieldsRequestFilter.isMeetingHost("x.zoom.us"))
    }
}

class CosmeticCssTest {
    @org.junit.Test fun oneRulePerSelectorSoOneBadOperatorCannotKillTheRest() {
        val css = CosmeticCss.build(listOf("ytd-ad-slot-renderer", "#contents > ytd-rich-item-renderer:has(> ytd-ad-slot-renderer)", ".x:has-text(Sponsored)", "div:xpath(//a)"))
        val rules = css.lines()
        org.junit.Assert.assertEquals(listOf("ytd-ad-slot-renderer{display:none!important}", "#contents > ytd-rich-item-renderer:has(> ytd-ad-slot-renderer){display:none!important}"), rules)
        org.junit.Assert.assertFalse("no comma list that one bad selector could invalidate", css.contains("},") || css.lines().any { it.substringBefore('{').contains("ytd-ad-slot-renderer,") })
    }
    @org.junit.Test fun selectorsThatCouldBreakOutOfTheRuleAreDropped() {
        org.junit.Assert.assertTrue(CosmeticCss.build(listOf("a{color:red}b", "c\\d", "e<f", "")).isEmpty())
    }
    @org.junit.Test fun duplicatesAreKeptOnceAndTheCapHolds() {
        org.junit.Assert.assertEquals(1, CosmeticCss.build(listOf(".a", ".a")).lines().size)
        org.junit.Assert.assertEquals(5, CosmeticCss.build((1..50).map { ".c$it" }, max = 5).lines().size)
    }
}
