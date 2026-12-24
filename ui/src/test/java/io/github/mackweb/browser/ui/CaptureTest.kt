package io.github.mackweb.browser.ui

import org.junit.Assert.*
import org.junit.Test

class CaptureTest {
    @Test fun smallPagesFitAndHugeOnesDoNot() {
        assertTrue(Capture.fits(1280, 6000)); assertFalse(Capture.fits(1280, 25_000)); assertFalse(Capture.fits(0, 100)); assertFalse(Capture.fits(1280, 40_000))
    }
    @Test fun slicesCoverThePageAndTheLastOneIsFlush() {
        val window = 700; val total = 2000; var at = 0; val drawn = mutableListOf(0)
        while (true) { val n = Capture.nextOffset(at, window, total); if (n < 0) break; drawn += n; at = n }
        assertEquals(listOf(0, 700, 1300), drawn); assertEquals(total, drawn.last() + window)
    }
    @Test fun aSinglePageNeedsNoMoreSlices() = assertEquals(-1, Capture.nextOffset(0, 800, 800))
}
