package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class TextZoomTest {
    @Test fun theSystemFontSizeMultipliesTheZoom() {
        assertEquals(100, TextZoom.effective(100, 1f))
        assertEquals(130, TextZoom.effective(100, 1.3f))
        assertEquals(188, TextZoom.effective(125, 1.5f))
        assertEquals(85, TextZoom.effective(100, 0.85f))
    }

    @Test fun oddValuesAreKeptInRange() {
        assertEquals(300, TextZoom.effective(200, 2f))
        assertEquals(200, TextZoom.effective(100, 5f))
        assertEquals(50, TextZoom.effective(50, 0.85f))
        assertEquals(100, TextZoom.effective(100, 0f))
        assertEquals(100, TextZoom.effective(100, Float.NaN))
        assertEquals(200, TextZoom.effective(900, 1f))
    }
}
