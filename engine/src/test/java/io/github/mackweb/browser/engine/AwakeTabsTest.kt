package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.AwakeTabs.Candidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How many pages stay awake, and which go to sleep first. */
class AwakeTabsTest {
    private fun gib(g: Double) = (g * (1L shl 30)).toLong()

    @Test fun theLimitFollowsTheMemory() {
        for ((memory, pages) in listOf(1.8 to 2, 2.99 to 2, 3.0 to 3, 4.49 to 3, 4.5 to 5, 6.49 to 5, 6.5 to 7, 8.99 to 7, 9.0 to 10, 16.0 to 10))
            assertEquals("$memory GiB", pages, AwakeTabs.limit(gib(memory), lowRam = false))
        assertEquals("a low-RAM device", 2, AwakeTabs.limit(gib(8.0), lowRam = true))
    }

    private fun c(id: Int, used: Long, protected: Boolean = false, pinned: Boolean = false) = Candidate(id, used, protected, pinned)

    @Test fun nothingSleepsUpToTheLimit() {
        assertTrue(AwakeTabs.toSleep(listOf(c(1, 1), c(2, 2)), 2).isEmpty())
        assertTrue(AwakeTabs.toSleep(emptyList(), 0).isEmpty())
    }

    @Test fun theLongestUnusedGoFirstAndPinnedOnesLast() {
        val tabs = listOf(c(1, 40), c(2, 10, pinned = true), c(3, 30), c(4, 20))
        assertEquals(listOf(4), AwakeTabs.toSleep(tabs, 3))
        assertEquals(listOf(4, 3, 1), AwakeTabs.toSleep(tabs, 1))
        assertEquals(listOf(4, 3, 1, 2), AwakeTabs.toSleep(tabs, 0))
    }

    @Test fun aProtectedPageIsNeverChosenAndCountsTowardsTheLimit() {
        val tabs = listOf(c(1, 1, protected = true), c(2, 2, protected = true), c(3, 3, protected = true), c(4, 4))
        assertEquals(listOf(4), AwakeTabs.toSleep(tabs, 2))
        assertEquals(listOf(4), AwakeTabs.toSleep(tabs, 0))
        assertTrue(AwakeTabs.toSleep(tabs.take(3), 2).isEmpty())
    }

    @Test fun onlyAPlainNoLetsAPageSleep() {
        assertTrue(UnsentInput.allowsSleep("false"))
        for (answer in listOf("true", "null", "\"false\"", "", null)) assertFalse("$answer", UnsentInput.allowsSleep(answer))
    }
}
