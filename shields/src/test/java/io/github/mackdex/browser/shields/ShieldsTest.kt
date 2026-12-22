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
