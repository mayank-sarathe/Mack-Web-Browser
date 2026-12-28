package io.github.mackweb.browser.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A PDF that crashes the renderer must not have it started again for ever. */
class PdfCrashLimitTest {
    @Test fun aPageIsTriedAgainOnceAndThenLeftBlank() {
        val limit = PdfCrashLimit()
        limit.died(4)
        assertTrue(limit.allows(4))
        limit.died(4)
        assertFalse(limit.allows(4))
        assertTrue(limit.allows(5))
    }

    @Test fun deathsWithNoPageDrawnInBetweenEndTheDrawing() {
        val limit = PdfCrashLimit()
        limit.died(0); limit.died(0); limit.died(1)
        assertFalse(limit.allows(2))
    }

    @Test fun aDrawnPageStartsTheCountAgainButNotForTheBadPage() {
        val limit = PdfCrashLimit()
        repeat(5) { page -> limit.died(page); limit.drew() }
        assertTrue(limit.allows(9))
        limit.died(0)
        limit.drew()
        assertFalse(limit.allows(0))
    }
}
