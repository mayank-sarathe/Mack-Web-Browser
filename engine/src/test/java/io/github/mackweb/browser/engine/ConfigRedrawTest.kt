package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigRedrawTest {
    private val look = ConfigRedraw.Look(densityDpi = 320, fontScale = 1f, boldText = 0, languages = "en-US", rtl = false)

    @Test fun nothingThatIsDrawnChangedMeansNothingToRedraw() {
        assertFalse(ConfigRedraw.change(look, look.copy()).any)
    }

    @Test fun eachSettingIsToldApart() {
        assertTrue(ConfigRedraw.change(look, look.copy(densityDpi = 280)).displaySize)
        assertTrue(ConfigRedraw.change(look, look.copy(fontScale = 1.3f)).textSize)
        assertTrue(ConfigRedraw.change(look, look.copy(boldText = 300)).textSize)
        assertTrue(ConfigRedraw.change(look, look.copy(languages = "de-DE")).language)
        val arabic = ConfigRedraw.change(look, look.copy(languages = "ar-EG", rtl = true))
        assertTrue(arabic.language && arabic.direction)
        assertFalse(arabic.displaySize || arabic.textSize)
    }

    @Test fun lengthsFollowTheDisplaySize() {
        assertEquals(120, ConfigRedraw.scaled(96, 1.25f))
        assertEquals(84, ConfigRedraw.scaled(96, 0.875f))
        assertEquals(-20, ConfigRedraw.scaled(-16, 1.25f))
    }

    @Test fun hairlinesAndLayoutConstantsStay() {
        for (px in listOf(0, 1, -1, -2)) assertEquals(px, ConfigRedraw.scaled(px, 1.5f))
        assertEquals(1, ConfigRedraw.scaled(2, 0.3f))
        assertEquals(96, ConfigRedraw.scaled(96, 0f))
    }
}
