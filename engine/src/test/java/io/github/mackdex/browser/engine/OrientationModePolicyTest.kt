package io.github.mackdex.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrientationModePolicyTest {
    private val A = InterfaceChoice.AUTO

    @Test fun automaticFollowsOrientationOnly() {
        assertFalse(OrientationModePolicy.mobileChrome(A, 2560f / 2, 1600f / 2)) // tablet landscape: desktop
        assertTrue(OrientationModePolicy.mobileChrome(A, 540f, 1170f))            // portrait: mobile
        assertFalse(OrientationModePolicy.mobileChrome(A, 800f, 800f))            // square counts as landscape (width >= height)
        assertTrue(OrientationModePolicy.mobileChrome(A, 412f, 915f))
    }

    @Test fun manualChoicesBeatEverything() {
        for (lock in OrientationLock.entries) {
            assertTrue(OrientationModePolicy.mobileChrome(InterfaceChoice.TOUCH, 1280f, 800f, lock))
            assertFalse(OrientationModePolicy.mobileChrome(InterfaceChoice.DESKTOP, 412f, 915f, lock))
        }
    }

    @Test fun aSwitchLockBeatsGeometryWhileTheWindowCatchesUp() {
        assertFalse(OrientationModePolicy.mobileChrome(A, 412f, 915f, OrientationLock.LANDSCAPE))
        assertTrue(OrientationModePolicy.mobileChrome(A, 1280f, 800f, OrientationLock.PORTRAIT))
    }

    @Test fun portraitToLandscapeSwitchGivesDesktopChromeAndDesktopSite() {
        val p = OrientationModePolicy.toggle(mobileNow = true)
        assertEquals(OrientationLock.LANDSCAPE, p.lock); assertFalse(p.mobileChrome); assertTrue(p.desktopSite)
    }

    @Test fun landscapeToPortraitSwitchGivesMobileChromeAndMobileSite() {
        val p = OrientationModePolicy.toggle(mobileNow = false)
        assertEquals(OrientationLock.PORTRAIT, p.lock); assertTrue(p.mobileChrome); assertFalse(p.desktopSite)
        assertEquals(!p.mobileChrome, OrientationModePolicy.desktopSiteFor(p.mobileChrome))
    }

    @Test fun lockIsResetByLongPressAutoRotateChangeAndColdStart() {
        val s = OrientationLockState()
        assertFalse(s.reset()) // cold start: nothing to clear
        s.apply(OrientationModePolicy.toggle(true)); assertEquals(OrientationLock.LANDSCAPE, s.lock)
        assertTrue(s.reset()); assertEquals(OrientationLock.AUTO, s.lock)
        s.apply(OrientationModePolicy.toggle(false)); assertEquals(OrientationLock.PORTRAIT, s.lock)
        assertTrue(s.reset()); assertFalse(s.reset())
    }
}

class PrivacyStatsStoreTest {
    private class Mem : StatsStorage {
        val l = HashMap<String, Long>(); val b = HashMap<String, Boolean>()
        override fun getLong(key: String) = l[key] ?: 0L
        override fun putLong(key: String, value: Long) { l[key] = value }
        override fun getBoolean(key: String, default: Boolean) = b[key] ?: default
        override fun putBoolean(key: String, value: Boolean) { b[key] = value }
    }

    @Test fun everyBlockedRequestCountsAndSurvivesAFlush() {
        val mem = Mem(); val s = PrivacyStatsStore(mem)
        assertEquals(0L, s.blocked("a"))
        repeat(7) { s.recordBlocked("a") }
        assertEquals(7L, s.blocked("a")); s.flush(); assertEquals(7L, mem.getLong("blocked:a"))
        s.recordBlocked("a"); assertEquals(8L, PrivacyStatsStore(mem).also { }.blocked("a") + 1) // a new store only sees what was flushed
        assertEquals(8L, s.blocked("a"))
    }

    @Test fun profilesAreIsolated() {
        val s = PrivacyStatsStore(Mem())
        repeat(3) { s.recordBlocked("a") }; s.recordBlocked("b")
        assertEquals(3L, s.blocked("a")); assertEquals(1L, s.blocked("b")); assertEquals(0L, s.blocked("c"))
        s.setVisible("a", false); assertFalse(s.visible("a")); assertTrue(s.visible("b"))
    }

    @Test fun hideStateAndMeetingsPersistInStorage() {
        val mem = Mem(); PrivacyStatsStore(mem).apply { setVisible("p", false); setMeetingsShown(false) }
        val again = PrivacyStatsStore(mem)
        assertFalse(again.visible("p")); assertFalse(again.meetingsShown()); assertTrue(again.visible("q"))
    }

    @Test fun snapshotNumbersAreDerivedFromTheRealCount() {
        val s = PrivacyStatsStore(Mem())
        repeat(100) { s.recordBlocked("p") }
        val n = s.snapshot("p")
        assertEquals(100L, n.blocked); assertEquals("1.8 MB", n.dataSaved); assertEquals("12 s", n.timeSaved)
        assertEquals("0 KB", PrivacyStatsStore(Mem()).snapshot("x").dataSaved)
    }

    @Test fun unitsScaleFromKbToGbAndSecondsToHours() {
        assertEquals("18 KB", PrivacyEstimates.formatBytes(18_000)); assertEquals("2.5 MB", PrivacyEstimates.formatBytes(2_500_000))
        assertEquals("1.25 GB", PrivacyEstimates.formatBytes(1_250_000_000))
        assertEquals("30 s", PrivacyEstimates.formatMillis(30_000)); assertEquals("5 m", PrivacyEstimates.formatMillis(300_000))
        assertEquals("1.5 h", PrivacyEstimates.formatMillis(5_400_000))
    }
}

class MobileNavAndCoordinatedBarsTest {
    @Test fun fiveButtonsInThumbOrder() {
        assertEquals(listOf("Home", "Bookmarks", "Search", "Tabs", "Menu"), MobileNavItem.entries.map { it.label })
        assertEquals(setOf(MobileNavItem.BOOKMARKS, MobileNavItem.TABS), MobileNavItem.entries.filter { it.longPress != null }.toSet())
    }

    @Test fun oneBehaviourHidesAndRevealsBothBarsTogether() {
        val b = ScrollChromeBehavior() // MobileChrome feeds this single state to the top and the bottom bar
        assertEquals(true, b.onScroll(-60f, atTop = false, atBottom = false, pinned = false)); assertTrue(b.hidden)
        assertEquals(false, b.onScroll(30f, atTop = false, atBottom = false, pinned = false)); assertFalse(b.hidden)
    }

    @Test fun barsStayOnPinnedPagesAndWhileTyping() {
        val b = ScrollChromeBehavior()
        assertEquals(null, b.onScroll(-200f, atTop = false, atBottom = false, pinned = true)); assertFalse(b.hidden)
    }

    @Test fun splitIsTheDefaultPosition() { assertEquals(AddressBarPosition.SPLIT, AddressBarPosition.parse(null)) }
}

class AddressDisplayTest {
    @Test fun stripsSchemeWwwPathQueryAndPort() {
        assertEquals("example.com", AddressDisplay.compact("https://www.example.com/a/b?q=1#x"))
        assertEquals("example.com", AddressDisplay.compact("http://example.com:8080/"))
        assertEquals("localhost", AddressDisplay.compact("http://localhost:8099/ads.html"))
    }

    @Test fun keepsSubdomainsOtherThanWww() {
        assertEquals("maps.google.com", AddressDisplay.compact("https://maps.google.com/maps?q=x"))
        assertEquals("en.wikipedia.org", AddressDisplay.compact("HTTPS://EN.Wikipedia.org/wiki/A"))
        assertEquals("example.com", AddressDisplay.compact("https://user:pw@example.com/"))
    }

    @Test fun nonWebAndInternalAddressesStayAsTheyAre() {
        for (u in listOf("mackdex://settings", "about:blank", "file:///sdcard/a.html", "data:text/html,hi", "javascript:1", "", "search words", "https://[::1]/")) assertNull(u, AddressDisplay.compact(u))
        assertEquals("mackdex://about", AddressDisplay.text("mackdex://about", compactOn = true, focused = false))
    }

    @Test fun focusAndEditingAlwaysShowTheFullAddress() {
        val u = "https://www.example.com/path?q=1"
        assertEquals("example.com", AddressDisplay.text(u, compactOn = true, focused = false))
        assertEquals(u, AddressDisplay.text(u, compactOn = true, focused = true))   // tap to edit
        assertEquals("example.com", AddressDisplay.text(u, compactOn = true, focused = false)) // cancel restores the domain
        assertEquals(u, AddressDisplay.text(u, compactOn = false, focused = false)) // desktop omnibox is unchanged
    }
}
