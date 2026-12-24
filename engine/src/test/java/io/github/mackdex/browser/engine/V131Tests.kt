package io.github.mackdex.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadStageTest {
    @Test fun runningWithNoBytesIsProbing() {
        assertEquals(DownloadStage.PROBING, DownloadStages.of(DownloadState.RUNNING, 0, -1, 0.0, false))
        assertEquals(DownloadStage.DOWNLOADING, DownloadStages.of(DownloadState.RUNNING, 10, 100, 0.0, false))
        assertEquals(DownloadStage.DOWNLOADING, DownloadStages.of(DownloadState.RUNNING, 0, 100, 5_000.0, false))
    }
    @Test fun savingWinsWhileTheFileIsBeingPublished() {
        assertEquals(DownloadStage.SAVING, DownloadStages.of(DownloadState.RUNNING, 100, 100, 0.0, true))
        assertEquals(DownloadStage.SAVING, DownloadStages.of(DownloadState.QUEUED, 5, 5, 0.0, true))
        assertEquals(DownloadStage.QUEUED, DownloadStages.of(DownloadState.QUEUED, 0, -1, 0.0, false))
    }
    @Test fun finishedStatesMapOneToOne() {
        assertEquals(DownloadStage.PAUSED, DownloadStages.of(DownloadState.PAUSED, 1, 2, 0.0, false))
        assertEquals(DownloadStage.COMPLETED, DownloadStages.of(DownloadState.COMPLETED, 2, 2, 0.0, false))
        assertEquals(DownloadStage.FAILED, DownloadStages.of(DownloadState.FAILED, 1, 2, 0.0, false))
        assertEquals(DownloadStage.CANCELED, DownloadStages.of(DownloadState.CANCELED, 0, 2, 0.0, false))
    }
}

class DownloadIconStateTest {
    private fun icon(vararg s: DownloadStage, done: Boolean = false, failed: Boolean = false) = DownloadStages.iconState(s.toList(), done, failed)
    @Test fun idleWhenNothingHappens() { assertEquals(DownloadIconState.IDLE, icon()); assertEquals(DownloadIconState.IDLE, icon(DownloadStage.COMPLETED)) }
    @Test fun oneStatePerStage() {
        assertEquals(DownloadIconState.PROBING, icon(DownloadStage.PROBING))
        assertEquals(DownloadIconState.PROBING, icon(DownloadStage.QUEUED))
        assertEquals(DownloadIconState.DOWNLOADING, icon(DownloadStage.DOWNLOADING))
        assertEquals(DownloadIconState.SAVING, icon(DownloadStage.SAVING))
        assertEquals(DownloadIconState.PAUSED, icon(DownloadStage.PAUSED))
        assertEquals(DownloadIconState.COMPLETED, icon(DownloadStage.COMPLETED, done = true))
        assertEquals(DownloadIconState.FAILED, icon(DownloadStage.FAILED, failed = true))
    }
    @Test fun liveWorkBeatsPausedAndUnseenResults() {
        assertEquals(DownloadIconState.DOWNLOADING, icon(DownloadStage.PAUSED, DownloadStage.DOWNLOADING, DownloadStage.SAVING, done = true))
        assertEquals(DownloadIconState.SAVING, icon(DownloadStage.PAUSED, DownloadStage.SAVING, failed = true))
        assertEquals(DownloadIconState.PAUSED, icon(DownloadStage.PAUSED, done = true, failed = true))
        assertEquals(DownloadIconState.FAILED, icon(done = true, failed = true))
    }
    @Test fun countBadgeStartsAtTwoRunning() {
        assertEquals(1, DownloadStages.concurrent(listOf(DownloadStage.DOWNLOADING, DownloadStage.PAUSED, DownloadStage.COMPLETED)))
        assertEquals(3, DownloadStages.concurrent(listOf(DownloadStage.DOWNLOADING, DownloadStage.PROBING, DownloadStage.SAVING)))
    }
}

class DownloadPercentTest {
    @Test fun doneAndLeftAddUpToAHundred() {
        assertEquals(42, DownloadStages.percentDone(42, 100)); assertEquals(58, DownloadStages.percentLeft(42, 100))
        assertEquals(0, DownloadStages.percentDone(0, 100)); assertEquals(100, DownloadStages.percentLeft(0, 100))
        assertEquals(100, DownloadStages.percentDone(150, 100)); assertEquals(0, DownloadStages.percentLeft(150, 100))
    }
    @Test fun unknownLengthHasNoPercent() {
        assertNull(DownloadStages.percentDone(500, -1)); assertNull(DownloadStages.percentLeft(500, 0))
    }
    @Test fun rowTextMatchesTheSpecExample() {
        val t = DownloadFlyoutText.line(DownloadStage.DOWNLOADING, 42_000_000, 100_000_000, 3_800_000.0, 8, null)
        assertEquals("42% done \u00B7 58% left \u00B7 3.8 MB/s \u00B7 15 s left \u00B7 8\u00D7", t)
    }
    @Test fun rowTextWithoutLengthShowsBytesSoFarAndNoPercent() {
        val t = DownloadFlyoutText.line(DownloadStage.DOWNLOADING, 12_400_000, -1, 2_000_000.0, 1, null)
        assertEquals("12.4 MB so far \u00B7 2.0 MB/s", t)
        assertFalse(t.contains("%"))
    }
    @Test fun otherStagesHaveTheirOwnLines() {
        assertEquals("Checking file info\u2026", DownloadFlyoutText.line(DownloadStage.PROBING, 0, -1, 0.0, 0, null))
        assertEquals("Saving to folder\u2026 \u00B7 100%", DownloadFlyoutText.line(DownloadStage.SAVING, 5, 5, 0.0, 0, null))
        assertEquals("Paused \u00B7 58% left", DownloadFlyoutText.line(DownloadStage.PAUSED, 42, 100, 0.0, 0, null))
        assertEquals("Failed \u00B7 The link expired or is not allowed (HTTP 403)", DownloadFlyoutText.line(DownloadStage.FAILED, 1, 100, 0.0, 0, "HTTP 403"))
        assertEquals("104.86 MB", DownloadFlyoutText.line(DownloadStage.COMPLETED, 104_857_600, 104_857_600, 0.0, 0, null))
    }
    @Test fun timeLeftReads() {
        assertEquals("12 s left", DownloadFlyoutText.timeLeft(12)); assertEquals("3 min left", DownloadFlyoutText.timeLeft(190)); assertEquals("1 h 5 min left", DownloadFlyoutText.timeLeft(3900))
    }
    @Test fun fileKindsPickTheRowIcon() {
        assertEquals("archive", DownloadFlyoutText.kindOf("a.zip", null)); assertEquals("apk", DownloadFlyoutText.kindOf("x.apk", null))
        assertEquals("video", DownloadFlyoutText.kindOf("v.bin", "video/mp4")); assertEquals("doc", DownloadFlyoutText.kindOf("r.PDF", null)); assertEquals("file", DownloadFlyoutText.kindOf("blob", null))
    }
}

class DownloadAggregateTest {
    private fun d(done: Long, total: Long) = Triple(DownloadStage.DOWNLOADING, done, total)
    @Test fun twoDownloadsAreWeightedByBytes() {
        assertEquals(0.3f, DownloadStages.aggregateFraction(listOf(d(10, 100), d(50, 100)))!!, 0.0001f)
        assertEquals(300f / 1300f, DownloadStages.aggregateFraction(listOf(d(0, 100), d(300, 1200)))!!, 0.0001f)
    }
    @Test fun anUnknownSizeMakesTheRingSpin() { assertEquals(-1f, DownloadStages.aggregateFraction(listOf(d(10, 100), d(5, -1)))) }
    @Test fun nothingDownloadingHasNoFraction() {
        assertNull(DownloadStages.aggregateFraction(emptyList()))
        assertNull(DownloadStages.aggregateFraction(listOf(Triple(DownloadStage.PAUSED, 5L, 10L), Triple(DownloadStage.COMPLETED, 9L, 9L))))
    }
    @Test fun neverAboveOne() { assertEquals(1f, DownloadStages.aggregateFraction(listOf(d(500, 100)))!!, 0.0001f) }
}

class FlyoutDismissTest {
    @Test fun autoOpenedFlyoutClosesAfterAFewSeconds() {
        val p = FlyoutDismissPolicy(); p.opened(byUser = false)
        assertFalse(p.shouldAutoClose(4_000)); assertTrue(p.shouldAutoClose(4_500))
    }
    @Test fun touchingItPinsIt() {
        val p = FlyoutDismissPolicy(); p.opened(byUser = false); p.interacted()
        assertFalse(p.shouldAutoClose(60_000))
    }
    @Test fun aFlyoutTheUserOpenedStaysOpen() {
        val p = FlyoutDismissPolicy(); p.opened(byUser = true)
        assertFalse(p.shouldAutoClose(60_000))
    }
    @Test fun reopeningResetsThePin() {
        val p = FlyoutDismissPolicy(); p.opened(false); p.interacted(); p.opened(false)
        assertTrue(p.shouldAutoClose(5_000)); assertNotNull(p)
    }
}

class AboutBlankTest {
    @Test fun typingAboutBlankIsNeverASearch() {
        for (t in listOf("about:blank", "  ABOUT:BLANK ", "About:Blank")) {
            val u = UrlPolicy.resolveInput(t)
            assertEquals(UrlPolicy.BLANK_PAGE, u); assertFalse(u.startsWith("http"))
            assertEquals(UrlPolicy.BLANK_PAGE, UrlPolicy.resolveInput(t, null, emptyList()))
        }
    }
    @Test fun anEmptyBoxStillMeansTheStartPage() { assertEquals(UrlPolicy.BLANK, UrlPolicy.resolveInput("")) }
    @Test fun theBlankPageIsNavigableAndIsNotTheStartPage() {
        assertTrue(UrlPolicy.isNavigable(UrlPolicy.BLANK_PAGE)); assertTrue(UrlPolicy.isNavigable(UrlPolicy.BLANK))
        assertFalse(UrlPolicy.BLANK_PAGE == UrlPolicy.BLANK)
        assertFalse(UrlPolicy.isNavigable("about:srcdoc"))
    }
    @Test fun theBarShowsAboutBlankWithTheNeutralInfoIcon() {
        assertEquals("about:blank", AddressDisplay.text(UrlPolicy.BLANK_PAGE, true, false))
        assertEquals(ConnectionSecurity.NEUTRAL, ConnectionSecurity.classify(UrlPolicy.BLANK_PAGE, false))
        assertEquals(SecurityGlyph.INFO, ConnectionSecurity.NEUTRAL.glyph)
    }
    @Test fun otherAboutPagesStillGoToSearch() { assertTrue(UrlPolicy.resolveInput("about:config").startsWith("https://")) }
}

class DockLiftWindowTest {
    private val day = DockClearance.RECENT_WINDOW_MS
    @Test fun automaticLiftsOnlyWhileTheMackDexLaunchIsRecent() {
        assertEquals(46, DockClearance.AUTO.dp(false, true, true, day - 1))
        assertEquals(46, DockClearance.AUTO.dp(false, true, true, day))
        assertEquals(0, DockClearance.AUTO.dp(false, true, true, day + 1))     // after 24 h: no stale lift
    }
    @Test fun aStandaloneLaunchWithoutMackDexNeverLifts() {
        assertEquals(0, DockClearance.AUTO.dp(false, true, false, 1_000))
        assertEquals(0, DockClearance.AUTO.dp(false, true, true, Long.MAX_VALUE))   // never launched from MackDex
        assertEquals(0, DockClearance.AUTO.dp(false, true, true, -5))               // a clock that went backwards
    }
    @Test fun offAlwaysWinsAndAboveDockAlwaysLifts() {
        assertEquals(0, DockClearance.OFF.dp(true, true, true, 0)); assertEquals(0, DockClearance.OFF.dp(false, true, true, 10))
        assertEquals(46, DockClearance.ON.dp(false, true, false, Long.MAX_VALUE))
    }
    @Test fun theDesktopLayoutNeverLifts() { assertEquals(0, DockClearance.AUTO.dp(true, false, true, 0)); assertEquals(0, DockClearance.ON.dp(true, false, true, 0)) }
}

class FriendlyErrorTest {
    @Test fun networkExceptionsBecomeShortReasons() {
        assertEquals("Connection lost", DownloadFlyoutText.friendlyError("unexpected end of stream on com.android.okhttp.Address@d7f2307b"))
        assertEquals("No internet connection", DownloadFlyoutText.friendlyError("Unable to resolve host \"x.example\": No address associated with hostname"))
        assertEquals("Connection timed out", DownloadFlyoutText.friendlyError("java.net.SocketTimeoutException: timeout"))
        assertEquals("Could not connect to the server", DownloadFlyoutText.friendlyError("Failed to connect to localhost/127.0.0.1:8099"))
        assertEquals("Not enough storage space", DownloadFlyoutText.friendlyError("write failed: ENOSPC (No space left on device)"))
    }
    @Test fun httpCodesAreExplained() {
        assertEquals("The link expired or is not allowed (HTTP 403)", DownloadFlyoutText.friendlyError("HTTP 403"))
        assertEquals("File not found (HTTP 404)", DownloadFlyoutText.friendlyError("HTTP 404 Not Found"))
        assertEquals("The server is busy (HTTP 503)", DownloadFlyoutText.friendlyError("HTTP 503"))
    }
    @Test fun nothingToSayIsNull() { assertNull(DownloadFlyoutText.friendlyError(null)); assertNull(DownloadFlyoutText.friendlyError("  ")) }
    @Test fun unknownTextLosesClassNamesAndAddresses() {
        val t = DownloadFlyoutText.friendlyError("Something odd happened at com.android.okhttp.Address@d7f2307b")!!
        assertFalse(t.contains("@")); assertFalse(t.contains("com.android")); assertTrue(t.startsWith("Something odd"))
    }
    @Test fun failedRowUsesTheFriendlyReason() {
        assertEquals("Failed \u00B7 Connection lost", DownloadFlyoutText.line(DownloadStage.FAILED, 1, 100, 0.0, 0, "unexpected end of stream"))
        assertEquals("Failed", DownloadFlyoutText.line(DownloadStage.FAILED, 1, 100, 0.0, 0, null))
    }
}
