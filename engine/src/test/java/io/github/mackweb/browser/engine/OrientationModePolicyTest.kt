package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrientationModePolicyTest {

    @Test fun automaticFollowsOrientationOnly() {
        assertFalse(OrientationModePolicy.mobileChrome(2560f / 2, 1600f / 2)) // tablet landscape: desktop
        assertTrue(OrientationModePolicy.mobileChrome(540f, 1170f))            // portrait: mobile
        assertFalse(OrientationModePolicy.mobileChrome(800f, 800f))            // square counts as landscape (width >= height)
        assertTrue(OrientationModePolicy.mobileChrome(412f, 915f))
    }

    @Test fun aSwitchLockBeatsGeometryWhileTheWindowCatchesUp() {
        assertFalse(OrientationModePolicy.mobileChrome(412f, 915f, OrientationLock.LANDSCAPE))
        assertTrue(OrientationModePolicy.mobileChrome(1280f, 800f, OrientationLock.PORTRAIT))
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

class ConnectionSecurityTest {
    @Test fun classifiesEveryKindOfAddress() {
        assertEquals(ConnectionSecurity.SECURE, ConnectionSecurity.classify("https://example.com/", false))
        assertEquals(ConnectionSecurity.CERT_ERROR, ConnectionSecurity.classify("https://expired.example.com/", true))
        assertEquals(ConnectionSecurity.NEUTRAL, ConnectionSecurity.classify("http://localhost:8099/", false))
        assertEquals(ConnectionSecurity.NOT_SECURE, ConnectionSecurity.classify("http://neverssl.com/", false))
        assertEquals(ConnectionSecurity.INTERNAL, ConnectionSecurity.classify("mackdex://history", false))
        assertEquals(ConnectionSecurity.INTERNAL, ConnectionSecurity.classify("mackdex://settings#profiles", false))
        for (u in listOf("about:srcdoc", "blob:https://a.com/x", "data:text/html,hi", "file:///sdcard/a.html")) assertEquals(u, ConnectionSecurity.NEUTRAL, ConnectionSecurity.classify(u, false))
    }
    @Test fun startPageShowsNoSecurityIconSoThereIsNoDuplicate() {
        // about:blank is neutral; the address bar itself draws the search icon on the Start Page, so there is no second icon
        assertEquals(ConnectionSecurity.NEUTRAL, ConnectionSecurity.classify(UrlPolicy.BLANK, false))
        assertEquals(ConnectionSecurity.NONE, ConnectionSecurity.classify("", false))
    }
}

class EngineIconKeyTest {
    @Test fun everyBuiltInEngineHasItsOwnLogoKey() {
        val built = SearchEngines.BUILT_IN
        assertEquals(6, built.size)
        assertEquals(6, built.map { EngineIconKey.of(it) }.toSet().size)
        assertTrue(built.all { EngineIconKey.of(it) is EngineIconKey.BuiltIn })
    }
    @Test fun customEngineFallsBackToAMonogram() {
        val custom = SearchEngine("c1", "Kagi", "@k", "https://kagi.com/search?q=%s")
        assertEquals(EngineIconKey.Monogram("K"), EngineIconKey.of(custom))
        assertEquals(EngineIconKey.Monogram("?"), EngineIconKey.of(custom.copy(name = " ")))
    }
}

class NavBarPolicyTest {
    @Test fun hiddenWhileTheKeyboardOrTheTabGridIsUp() {
        assertTrue(NavBarPolicy.visible(false, false))
        assertFalse(NavBarPolicy.visible(true, false)); assertFalse(NavBarPolicy.visible(false, true)); assertFalse(NavBarPolicy.visible(true, true))
    }
    @Test fun bookmarkedRibbonIsCrisperThanTheUnbookmarkedOne() {
        assertTrue(NavBarPolicy.ribbonAlpha(true) > NavBarPolicy.ribbonAlpha(false)); assertEquals(1f, NavBarPolicy.ribbonAlpha(true))
    }
    @Test fun greyOrWeakAccentsFallBackToReadableBlue() {
        assertEquals(0xFF2F5FD0.toInt(), NavBarPolicy.ribbonColor(0xFF4A5568.toInt(), dark = false))
        assertEquals(0xFF9DB7F9.toInt(), NavBarPolicy.ribbonColor(0xFF4A5568.toInt(), dark = true))
        assertEquals(0xFF9DB7F9.toInt(), NavBarPolicy.ribbonColor(0xFFFFE066.toInt(), dark = true))
    }
    @Test fun strongBlueAccentIsKeptAndContrastsWithTheBar() {
        val blue = 0xFF1F5EFF.toInt()
        assertEquals(blue, NavBarPolicy.ribbonColor(blue, dark = false))
        assertTrue(NavBarPolicy.contrast(NavBarPolicy.ribbonColor(0xFF4A5568.toInt(), false), 0xFFF6F7F9.toInt()) >= 4.5)
        assertTrue(NavBarPolicy.contrast(NavBarPolicy.ribbonColor(0xFF4A5568.toInt(), true), 0xFF202226.toInt()) >= 4.5)
    }
}

class DockClearanceTest {
    @Test fun automaticFollowsHowTheBrowserWasLaunched() {
        assertEquals(DockClearance.DOCK_DP, DockClearance.AUTO.dp(fromMackDex = true, touchChrome = true))
        assertEquals(0, DockClearance.AUTO.dp(fromMackDex = false, touchChrome = true))
    }
    @Test fun offAndOnOverrideAndDesktopChromeNeverShifts() {
        assertEquals(0, DockClearance.OFF.dp(true, true)); assertEquals(DockClearance.DOCK_DP, DockClearance.ON.dp(false, true))
        assertEquals(0, DockClearance.ON.dp(true, false)); assertEquals(DockClearance.AUTO, DockClearance.parse("bogus"))
    }
}

class SslPolicyTest {
    @Test fun certificateErrorsGetNamedReasons() {
        assertEquals("ERR_CERT_AUTHORITY_INVALID", SslPolicy.certIssue(3).first)
        assertEquals("ERR_CERT_COMMON_NAME_INVALID", SslPolicy.certIssue(2).first)
        assertEquals("ERR_CERT_DATE_INVALID", SslPolicy.certIssue(1).first); assertTrue(SslPolicy.certIssue(1).second.contains("expired"))
        val i = SslPolicy.certIssue("https://Expired.BadSSL.com/x", 1)
        assertEquals(SslKind.CERT, i.kind); assertEquals("expired.badssl.com", i.host); assertFalse(i.bypassed)
    }
    @Test fun `a site with no HTTPS is not called outdated`() {
        assertTrue("did not answer with a secure" in SslPolicy.protocolIssue("https://a.test/", "net::ERR_SSL_PROTOCOL_ERROR").reason)
        assertTrue("outdated" in SslPolicy.protocolIssue("https://a.test/", "net::ERR_SSL_VERSION_OR_CIPHER_MISMATCH").reason)
    }

    @Test fun cipherAndProtocolFailuresAreNotCertificateErrors() {
        assertTrue(SslPolicy.isProtocolError(-11, null))
        assertTrue(SslPolicy.isProtocolError(-2, "net::ERR_SSL_VERSION_OR_CIPHER_MISMATCH"))
        assertTrue(SslPolicy.isProtocolError(-1, "net::ERR_SSL_PROTOCOL_ERROR"))
        assertFalse(SslPolicy.isProtocolError(-2, "net::ERR_NAME_NOT_RESOLVED"))
        val p = SslPolicy.protocolIssue("https://apksforfree.com/a?b=1", "net::ERR_SSL_VERSION_OR_CIPHER_MISMATCH")
        assertEquals(SslKind.PROTOCOL, p.kind); assertEquals("ERR_SSL_VERSION_OR_CIPHER_MISMATCH", p.code); assertTrue(p.reason.contains("cannot be bypassed"))
        assertEquals("http://apksforfree.com/a?b=1", p.httpUrl)
    }
    @Test fun httpFallbackOnlyForHttps() {
        assertEquals("http://a.com/x", SslPolicy.httpFallback("https://a.com/x"))
        assertNull(SslPolicy.httpFallback("http://a.com/x")); assertNull(SslPolicy.httpFallback("mackdex://about"))
    }
    @Test fun exceptionsAreExactHostAndSessionOnly() {
        val s = SslExceptionStore()
        assertFalse(s.isAllowed("self-signed.badssl.com"))
        s.allow("Self-Signed.BadSSL.com")
        assertTrue(s.isAllowed("self-signed.badssl.com"))
        assertFalse(s.isAllowed("badssl.com")); assertFalse(s.isAllowed("sub.self-signed.badssl.com")); assertFalse(s.isAllowed("expired.badssl.com"))
        s.revoke("self-signed.badssl.com"); assertFalse(s.isAllowed("self-signed.badssl.com"))
        s.allow("a.com"); s.allow("b.com"); s.clear(); assertEquals(0, s.size)
        s.allow(""); assertEquals(0, s.size)
    }
    @Test fun lockIconStateFollowsTheIssue() {
        val cert = SslPolicy.certIssue("https://x.com/", 3)
        assertEquals(ConnectionSecurity.CERT_ERROR, ConnectionSecurity.classify("https://x.com/", true, cert))
        assertEquals(ConnectionSecurity.CERT_BYPASSED, ConnectionSecurity.classify("https://x.com/", false, cert.copy(bypassed = true)))
        assertEquals(ConnectionSecurity.SECURE, ConnectionSecurity.classify("https://x.com/", false, null))
        assertEquals(ConnectionSecurity.INTERNAL, ConnectionSecurity.classify("mackdex://about", false, cert))
    }
}

class LaunchModeContractTest {
    @Test fun withMackDexDefaultsToDesktopInBothOrientations() {
        assertFalse(OrientationModePolicy.mobileChrome(540f, 1170f, fromMackDex = true))
        assertFalse(OrientationModePolicy.mobileChrome(1280f, 800f, fromMackDex = true))
    }
    @Test fun standaloneFollowsOrientation() {
        assertTrue(OrientationModePolicy.mobileChrome(412f, 915f))
        assertFalse(OrientationModePolicy.mobileChrome(915f, 412f))
    }
    @Test fun phoneIconFromMackDexDesktopGoesMobileAndLongPressRestoresDesktop() {
        val state = OrientationLockState()
        state.apply(OrientationModePolicy.toggle(mobileNow = false))
        assertEquals(OrientationLock.PORTRAIT, state.lock)
        assertTrue(OrientationModePolicy.mobileChrome(540f, 1170f, state.lock, fromMackDex = true))
        assertTrue(state.reset())
        assertFalse(OrientationModePolicy.mobileChrome(540f, 1170f, state.lock, fromMackDex = true))
    }
    @Test fun theSwitchLockBeatsTheLaunchOrigin() {
        for (m in listOf(true, false)) {
            assertTrue(OrientationModePolicy.mobileChrome(1280f, 800f, OrientationLock.PORTRAIT, fromMackDex = m))
            assertFalse(OrientationModePolicy.mobileChrome(412f, 915f, OrientationLock.LANDSCAPE, fromMackDex = m))
        }
    }
    @Test fun standaloneToggleAndResetReturnToGeometry() {
        val state = OrientationLockState()
        state.apply(OrientationModePolicy.toggle(mobileNow = true))
        assertFalse(OrientationModePolicy.mobileChrome(412f, 915f, state.lock))
        state.reset()
        assertTrue(OrientationModePolicy.mobileChrome(412f, 915f, state.lock))
    }
}

class BottomNavStateTest {
    private fun st(split: Boolean = true, touch: Boolean = true, ime: Boolean = false, grid: Boolean = false, fs: Boolean = false, pinned: Boolean = false) =
        NavBarPolicy.state(split, touch, ime, grid, fs, pinned)
    @Test fun shownInSplitTouchWhenNothingOwnsTheScreen() { assertEquals(NavBarPolicy.State(true, false), st()) }
    @Test fun startPagesAndInternalPagesClearAStaleScrollHide() { assertEquals(NavBarPolicy.State(true, true), st(pinned = true)) }
    @Test fun keyboardTabGridAndFullscreenHideItWithoutAReset() {
        assertEquals(NavBarPolicy.State(false, false), st(ime = true, pinned = true))
        assertEquals(NavBarPolicy.State(false, false), st(grid = true)); assertEquals(NavBarPolicy.State(false, false), st(fs = true))
    }
    @Test fun nonSplitAndDesktopLayoutsNeverShowIt() {
        assertEquals(false, st(split = false).visible); assertEquals(false, st(touch = false).visible)
    }
}

class DockLiftAutomaticTest {
    private val day = DockClearance.RECENT_WINDOW_MS
    @Test fun standardPhoneWithoutMackDexStaysFlat() {
        assertEquals(0, DockClearance.AUTO.dp(false, true, mackdexInstalled = false, msSinceMackDexLaunch = 1000))
        assertEquals(0, DockClearance.AUTO.dp(false, true))
    }
    @Test fun installedMackDexLaunchedRecentlyLiftsEvenWithoutTheExtra() {
        assertEquals(DockClearance.DOCK_DP, DockClearance.AUTO.dp(false, true, true, 5_000))
        assertEquals(DockClearance.DOCK_DP, DockClearance.AUTO.dp(false, true, true, day))
    }
    @Test fun staleOrNeverLaunchedMackDexDoesNotLift() {
        assertEquals(0, DockClearance.AUTO.dp(false, true, true, day + 1)); assertEquals(0, DockClearance.AUTO.dp(false, true, true, Long.MAX_VALUE))
    }
    @Test fun explicitOverridesStillWin() {
        assertEquals(0, DockClearance.OFF.dp(true, true, true, 10)); assertEquals(DockClearance.DOCK_DP, DockClearance.ON.dp(false, true, false, Long.MAX_VALUE))
    }
}

class BottomNavLookTest {
    @Test fun matteSurfacesAndOneInkPerTheme() {
        assertEquals(0xFF121316.toInt(), NavBarPolicy.surface(true)); assertEquals(0xFFECEEF2.toInt(), NavBarPolicy.ink(true)); assertEquals(0xFF2C2E33.toInt(), NavBarPolicy.hairline(true))
        assertEquals(0xFFF6F7F9.toInt(), NavBarPolicy.surface(false)); assertEquals(0xFF1F2124.toInt(), NavBarPolicy.ink(false))
        assertTrue(NavBarPolicy.contrast(NavBarPolicy.ink(true), NavBarPolicy.surface(true)) > 7.0); assertTrue(NavBarPolicy.contrast(NavBarPolicy.ink(false), NavBarPolicy.surface(false)) > 7.0)
    }
    @Test fun bookmarkIsHollowUntilThePageIsBookmarked() { assertFalse(NavBarPolicy.bookmarkFilled(false)); assertTrue(NavBarPolicy.bookmarkFilled(true)) }
    @Test fun phoneAndTabletPortraitWidthsGetTheBarDesktopDoesNot() {
        for (w in listOf(360f, 412f, 600f, 768f, 900f, 1023f)) assertTrue("$w", NavBarPolicy.belongsToWidth(w))
        assertFalse(NavBarPolicy.belongsToWidth(1280f))
        // and in Split touch layout it is shown at every one of those widths when nothing else owns the screen
        assertTrue(NavBarPolicy.state(true, true, false, false, false, false).visible)
    }
}

class BottomNavInsetSymmetryTest {
    @Test fun aSideRailAlreadyPaddedByTheParentAddsNothingAgain() {
        for (left in listOf(0, 96, 144)) assertEquals(0, NavBarPolicy.horizontalPad(left, parentPads = true))
        assertEquals(0, NavBarPolicy.horizontalPad(120, parentPads = true))
    }
    @Test fun anUnconsumedInsetIsAppliedOnceAndNeverNegative() {
        assertEquals(96, NavBarPolicy.horizontalPad(96, parentPads = false))
        assertEquals(0, NavBarPolicy.horizontalPad(-4, parentPads = false))
    }
    @Test fun leftAndRightPaddingAreEqualWhenOnlyOneSideHasARail() {
        val l = NavBarPolicy.horizontalPad(96, true); val r = NavBarPolicy.horizontalPad(0, true)
        assertEquals(l, r)
    }
}

class SslRevokeGuardTest {
    private val issue = SslPolicy.certIssue("https://expired.badssl.com/", 4)
    @Test fun aRevokedHostKeepsItsWarningForTenMinutesThenForgetsIt() {
        val s = SslExceptionStore(); s.allow("expired.badssl.com")
        assertNull(s.revokedIssue("expired.badssl.com"))
        s.revoke("expired.badssl.com", issue, now = 1_000)
        assertFalse(s.isAllowed("expired.badssl.com"))
        assertEquals(issue, s.revokedIssue("EXPIRED.badssl.com", now = 1_000 + 60_000))
        assertNull(s.revokedIssue("other.badssl.com", now = 2_000))
        assertNull(s.revokedIssue("expired.badssl.com", now = 1_000 + SslExceptionStore.REVOKED_TTL_MS + 1))
    }
    @Test fun proceedingAgainClearsTheGuardAndTheDateMessageDoesNotBlameTheDevice() {
        val s = SslExceptionStore(); s.revoke("a.example", issue, now = 0); s.allow("a.example")
        assertNull(s.revokedIssue("a.example", now = 1))
        assertFalse(issue.reason, issue.reason.startsWith("The device date makes"))
    }
}
