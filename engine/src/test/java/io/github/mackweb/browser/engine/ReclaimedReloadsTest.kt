package io.github.mackweb.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReclaimedReloadsTest {
    private val reloads = ReclaimedReloads(pauseMs = 1000)

    @Test fun aPageInFrontReloadsQuietlyOnceAndShowsTheMessageWhenLostAgainAtOnce() {
        assertTrue(reloads.quiet(1, inFront = true, now = 0))
        assertFalse(reloads.quiet(1, inFront = true, now = 500))
        assertTrue("another tab has its own count", reloads.quiet(2, inFront = true, now = 500))
        assertTrue("much later it is a new loss", reloads.quiet(1, inFront = true, now = 2000))
    }

    @Test fun backgroundTabsJustSleepAndAreNotCounted() {
        repeat(5) { assertTrue(reloads.quiet(1, inFront = false, now = it.toLong())) }
        assertTrue(reloads.quiet(1, inFront = true, now = 10))
        reloads.forget(1)
        assertTrue(reloads.quiet(1, inFront = true, now = 11))
    }
}
