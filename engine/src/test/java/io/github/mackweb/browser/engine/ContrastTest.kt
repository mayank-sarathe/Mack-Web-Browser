package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    @Test fun theRatioRunsFromOneToTwentyOne() {
        assertEquals(21.0, Contrast.ratio(white, black), 0.01)
        assertEquals(1.0, Contrast.ratio(white, white), 0.001)
        assertEquals(4.48, Contrast.ratio(0xFF777777.toInt(), white), 0.01)
    }

    @Test fun aReadableColourIsLeftAlone() {
        val ink = 0xFF1F2430.toInt()
        assertEquals(ink, Contrast.readable(ink, listOf(white, 0xFFE3E3E8.toInt())))
    }

    @Test fun aPaleColourIsDarkenedOnLightAndLightenedOnDarkUntilItPasses() {
        val light = listOf(white, 0xFFEAEAF0.toInt(), 0xFFD6E0EE.toInt())
        val dark = listOf(0xFF121214.toInt(), 0xFF2E2E34.toInt(), 0xFF36363C.toInt())
        for ((colour, surfaces) in listOf(0xFF98A0B3.toInt() to light, 0xFF667085.toInt() to light, 0xFF7C8497.toInt() to dark, 0xFFE5484D.toInt() to light)) {
            val out = Contrast.readable(colour, surfaces)
            surfaces.forEach { assertTrue(Contrast.ratio(out, it) >= Contrast.TEXT) }
        }
    }

    @Test fun theChangeIsNoLargerThanItHasToBe() {
        val out = Contrast.readable(0xFF808080.toInt(), listOf(white))
        assertTrue(Contrast.ratio(out, white) in Contrast.TEXT..5.0)
    }

    @Test fun textOnAFillIsWhiteWhereWhiteReadsAndDarkOtherwise() {
        assertEquals(white, Contrast.on(0xFF0047AB.toInt()))
        // White on the dark theme's coral is under 3:1.
        for (fill in listOf(0xFFFF6B6B, 0xFF8AB4F8, 0xFFFFC15A)) {
            val on = Contrast.on(fill.toInt())
            assertTrue(on != white)
            assertTrue(Contrast.ratio(on, fill.toInt()) >= Contrast.TEXT)
        }
    }
}
