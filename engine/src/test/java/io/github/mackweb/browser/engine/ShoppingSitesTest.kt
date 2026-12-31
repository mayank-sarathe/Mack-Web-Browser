package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShoppingSitesTest {
    @Test fun shopsAreKnownByTheirHost() {
        assertEquals("amazon", ShoppingSites.shopOf("https://www.amazon.in/dp/B0ABC"))
        assertEquals("amazon", ShoppingSites.shopOf("https://amzn.to/3xyz"))
        assertEquals("flipkart", ShoppingSites.shopOf("https://dl.flipkart.com/s/abc"))
        assertNull(ShoppingSites.shopOf("https://aws.amazon.com/console"))
        assertNull(ShoppingSites.shopOf("https://www.amazon.com/ap/oa?client_id=1"))
        assertNull(ShoppingSites.shopOf("https://amazon.in.evil.example/dp/1"))
        assertNull(ShoppingSites.shopOf("https://notflipkart.com/"))
    }

    @Test fun meetingAndVideoSitesStayInMack() {
        for (u in listOf("https://meet.google.com/abc", "https://teams.microsoft.com/x", "https://m.youtube.com/watch?v=1", "https://www.dailymotion.com/video/x"))
            assertNull(ShoppingSites.shopOf(u))
    }

    @Test fun onlyEnteringAShopLeavesMack() {
        assertTrue(ShoppingSites.enters("https://www.google.com/search?q=hdd", "https://www.amazon.in/dp/1"))
        assertTrue(ShoppingSites.enters(null, "https://www.flipkart.com/p/1"))
        assertFalse(ShoppingSites.enters("https://www.amazon.in/", "https://www.amazon.in/dp/1"))
    }
}
