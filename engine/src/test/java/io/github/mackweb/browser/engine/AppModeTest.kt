package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppModeTest {
    @Test fun videoAndMeetingSitesGetAppMode() {
        for (u in listOf("https://m.youtube.com/watch?v=a", "https://www.youtube.com/shorts/x", "https://www.dailymotion.com/video/x",
            "https://meet.google.com/abc-defg-hij", "https://teams.microsoft.com/v2/", "https://teams.live.com/meet/1", "https://gov.teams.microsoft.us/",
            "https://vimeo.com/1", "https://www.twitch.tv/x", "https://www.netflix.com/watch/1", "https://www.primevideo.com/", "https://www.hotstar.com/in",
            "https://app.zoom.us/wc/1", "https://web.webex.com/", "https://meet.jit.si/room"))
            assertTrue(u, AppModePolicy.isAppSite(u))
    }

    @Test fun signInLookalikesAndPlainHttpKeepTheUsualBars() {
        for (u in listOf("https://accounts.google.com/signin", "https://login.microsoftonline.com/x", "https://youtube.com.evil.example/",
            "https://notyoutube.com/", "https://notzoom.us/", "https://other.jit.si/", "https://evil.example/?u=https://youtube.com/", "http://m.youtube.com/", "about:blank", "mack://settings", ""))
            assertFalse(u, AppModePolicy.isAppSite(u))
    }

    @Test fun autoHidesOnlyWhileSomethingPlaysAndAfterTheRevealRunsOut() {
        assertTrue(AppModePolicy.wantsAway(AppBars.AUTO, active = true, now = 10, revealUntil = 0))
        assertFalse(AppModePolicy.wantsAway(AppBars.AUTO, active = false, now = 10, revealUntil = 0))
        assertFalse(AppModePolicy.wantsAway(AppBars.AUTO, active = true, now = 10, revealUntil = 11))
    }

    @Test fun hiddenIsAwayWithoutPlaybackAndVisibleNeverIs() {
        assertTrue(AppModePolicy.wantsAway(AppBars.HIDDEN, active = false, now = 10, revealUntil = 0))
        assertFalse(AppModePolicy.wantsAway(AppBars.HIDDEN, active = false, now = 10, revealUntil = 20))
        assertFalse(AppModePolicy.wantsAway(AppBars.VISIBLE, active = true, now = 10, revealUntil = 0))
    }

    @Test fun musicAndStudioKeepTheirBars() {
        for (u in listOf("https://music.youtube.com/watch?v=a", "https://studio.youtube.com/")) assertFalse(u, AppModePolicy.isAppSite(u))
    }

    @Test fun aSwipeInShortsIsNotAWishForTheBars() {
        assertFalse(AppModePolicy.dragReveals("https://m.youtube.com/shorts/abc"))
        assertTrue(AppModePolicy.dragReveals("https://m.youtube.com/watch?v=abc&list=/shorts"))
    }

    @Test fun autoIsTheDefault() {
        assertEquals(AppBars.HIDDEN, AppBars.parse(null))
        assertEquals(AppBars.HIDDEN, AppBars.parse("nonsense"))
        assertEquals(AppBars.HIDDEN, AppBars.parse("HIDDEN"))
    }

    @Test fun pullingDownOnAPlayerOrCallDoesNotReload() {
        for (u in listOf("https://m.youtube.com/watch?v=x", "https://m.youtube.com/shorts/x", "https://www.dailymotion.com/video/x7", "https://meet.google.com/abc-defg-hij"))
            assertFalse(u, PullToRefreshPolicy.allows(u, true))
        for (u in listOf("https://m.youtube.com/", "https://m.youtube.com/feed/subscriptions", "https://www.dailymotion.com/in", "https://example.com/watch"))
            assertTrue(u, PullToRefreshPolicy.allows(u, true))
    }
}
