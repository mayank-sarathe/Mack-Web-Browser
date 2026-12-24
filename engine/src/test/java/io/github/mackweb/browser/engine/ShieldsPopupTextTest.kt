package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class ShieldsPopupTextTest {
    @Test fun badgeFormatting() {
        assertNull(ShieldsPopupText.badge(0, false))
        assertEquals("1", ShieldsPopupText.badge(1, false))
        assertEquals("3", ShieldsPopupText.badge(3, false))
        assertEquals("99", ShieldsPopupText.badge(99, false))
        assertEquals("99+", ShieldsPopupText.badge(100, false))
        assertEquals("99+", ShieldsPopupText.badge(120, false))
        assertNull(ShieldsPopupText.badge(-4, false))
    }
    @Test fun badgeHiddenWhenShieldsOff() {
        assertNull(ShieldsPopupText.badge(3, true))
        assertNull(ShieldsPopupText.badge(500, true))
    }
    @Test fun blockedTextSingularPlural() {
        assertEquals("0 trackers, ads, and more blocked", ShieldsPopupText.blockedText(0))
        assertEquals("1 tracker, ad, or more blocked", ShieldsPopupText.blockedText(1))
        assertEquals("3 trackers, ads, and more blocked", ShieldsPopupText.blockedText(3))
        assertEquals("120 trackers, ads, and more blocked", ShieldsPopupText.blockedText(120))
        assertEquals("3", ShieldsPopupText.blockedParts(3).first)
    }
    @Test fun upDownLabel() {
        assertEquals("Shields up for this site", ShieldsPopupText.statusLabel(true))
        assertEquals("Shields down for this site", ShieldsPopupText.statusLabel(false))
        assertEquals("up", ShieldsPopupText.statusParts(true).second)
        assertEquals("down", ShieldsPopupText.statusParts(false).second)
    }
    @Test fun footerAndDefaults() {
        assertFalse(ShieldsPopupText.ADVANCED_DEFAULT_EXPANDED)
        assertEquals("If this site seems broken, try Shields down.", ShieldsPopupText.footer(true))
        assertEquals("This may reduce Mack's privacy protections.", ShieldsPopupText.footer(false))
        assertEquals("Shields are off for this site", ShieldsPopupText.OFF_NOTE)
    }
}
