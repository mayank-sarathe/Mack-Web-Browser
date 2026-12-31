package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteBarTest {
    @Test fun theBrowserDrawsTheBarOnlyUnderYouTubeShorts() {
        assertTrue(SiteBarPolicy.hasOwnBar("https://m.youtube.com/shorts/abc?x=1"))
        for (url in listOf("https://m.youtube.com/", "https://m.youtube.com/watch?v=a", "https://music.youtube.com/shorts/a",
            "https://youtube.com.example.org/shorts/a", "http://m.youtube.com/shorts/a", "https://www.dailymotion.com/shorts", "not a url"))
            assertFalse(url, SiteBarPolicy.hasOwnBar(url))
    }

    @Test fun itsItemsStayOnTheSameSite() {
        assertEquals("https://m.youtube.com/feed/subscriptions", SiteBarPolicy.address("https://m.youtube.com/shorts/a", SiteBarPolicy.Item.SUBSCRIPTIONS))
    }

    @Test fun thePageItemGoesToTheChosenEndAndSaysOnlyTheSignal() {
        val left = SiteBarPolicy.tabScript("mack-bars:1a-2b", true)
        assertTrue(left.contains("if(true)row.insertBefore") && left.contains("console.log('mack-bars:1a-2b')"))
        assertTrue(SiteBarPolicy.tabScript("x", false).contains("if(false)row.insertBefore"))
        assertFalse(runCatching { SiteBarPolicy.tabScript("');alert(1)//", false) }.isSuccess)
    }

    @Test fun meetingsGetTheButtonByATapAsTheyDoNotScroll() {
        assertTrue(SiteBarPolicy.showsButtonOnTap("https://meet.google.com/abc-defg-hij"))
        assertFalse(SiteBarPolicy.showsButtonOnTap("https://m.youtube.com/watch?v=a"))
    }

    @Test fun theSitesOwnBarIsReadFromYouTubeAloneAndOnlyShapesAreTaken() {
        assertTrue(SiteBarPolicy.isYouTube("https://m.youtube.com/"))
        assertFalse(SiteBarPolicy.isYouTube("https://m.youtube.com.example.org/"))
        assertFalse(SiteBarPolicy.isYouTube("https://www.dailymotion.com/"))
        assertTrue(SiteBarPolicy.isPath("m11.485 2.143-8 4.8a1 1 0 001.03 1.714Z"))
        for (bad in listOf("", "M", "url(#a)", "M0 0<script>", "M" + "0".repeat(5000))) assertFalse(bad.take(20), SiteBarPolicy.isPath(bad))
        assertTrue(SiteBarPolicy.LOOK_SCRIPT.contains("ytm-pivot-bar-item-renderer"))
    }

    @Test fun arcFlagsThatRunIntoTheNextNumberAreSetApart() {
        assertEquals("m 2 1.2 a 1 1 0 0 0 1.03 1.714 L 3 9.5 Z", SiteBarPolicy.spaced("m2 1.2a1 1 0 001.03 1.714L3 9.5Z"))
        assertEquals("a 5 5 0 0 0 -.255 8.46 5 5 0 0 1 5 .5", SiteBarPolicy.spaced("a5 5 0 00-.255 8.46 5 5 0 015 .5"))
        assertEquals("M .7 .5 l 1.5 -2", SiteBarPolicy.spaced("M.7.5l1.5-2"))
    }
}
