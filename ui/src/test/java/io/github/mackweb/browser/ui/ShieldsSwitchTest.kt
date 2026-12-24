package io.github.mackweb.browser.ui

import io.github.mackweb.browser.shields.ShieldsMode
import org.junit.Assert.*
import org.junit.Test

class ShieldsSwitchTest {
    @Test fun downIsOffForTheSite() {
        assertEquals(ShieldsMode.OFF, ShieldsSwitch.modeAfterToggle(false, ShieldsMode.STANDARD))
        assertEquals(ShieldsMode.OFF, ShieldsSwitch.modeAfterToggle(false, ShieldsMode.MAXIMUM))
    }
    @Test fun upReturnsToTheGlobalDefault() {
        assertEquals(ShieldsMode.STRICT, ShieldsSwitch.modeAfterToggle(true, ShieldsMode.STRICT))
        assertEquals(ShieldsMode.STANDARD, ShieldsSwitch.modeAfterToggle(true, ShieldsMode.OFF))
    }
    @Test fun upDownState() { assertTrue(ShieldsSwitch.isUp(ShieldsMode.STANDARD)); assertFalse(ShieldsSwitch.isUp(ShieldsMode.OFF)) }
    @Test fun onlyRealChangesReload() {
        assertTrue(ShieldsSwitch.needsReload(ShieldsMode.STANDARD, ShieldsMode.OFF))
        assertFalse(ShieldsSwitch.needsReload(ShieldsMode.STRICT, ShieldsMode.STRICT))
    }
}
