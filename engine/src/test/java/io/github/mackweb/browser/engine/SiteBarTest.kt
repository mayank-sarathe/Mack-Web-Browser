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
}
