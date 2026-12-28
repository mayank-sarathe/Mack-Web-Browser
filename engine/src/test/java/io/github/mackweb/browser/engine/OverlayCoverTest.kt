package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayCoverTest {
    @Test fun nothingIsCoveredWhileNoLayerTakesOver() {
        assertEquals(0, OverlayCover.coveredBelow(listOf(false, false, false)))
        assertEquals(0, OverlayCover.coveredBelow(emptyList()))
    }

    @Test fun everythingUnderTheTopmostTakingOverLayerIsCovered() {
        assertEquals(2, OverlayCover.coveredBelow(listOf(false, false, true, false)))
        assertEquals(3, OverlayCover.coveredBelow(listOf(false, true, false, true)))
    }

    @Test fun theBottomLayerCoversNothing() {
        assertEquals(0, OverlayCover.coveredBelow(listOf(true, false)))
    }
}
