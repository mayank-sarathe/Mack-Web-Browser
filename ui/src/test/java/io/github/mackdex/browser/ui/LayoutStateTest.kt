package io.github.mackdex.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutStateTest {
    private fun st(w: Float, h: Float, pointer: Boolean = false, keyboard: Boolean = false, mackdex: Boolean = false, choice: ModeChoice = ModeChoice.AUTO) =
        LayoutState(w, h, isPortrait = h > w, multiWindow = false, hasPointer = pointer, hasKeyboard = keyboard, fromMackDex = mackdex, externalDisplay = false, choice = choice)

    @Test fun phonePortraitIsTouchAndNeverSplits() {
        val s = st(412f, 915f)
        assertEquals(ChromeMode.TOUCH, s.mode); assertFalse(s.canSplit)
    }

    @Test fun automaticIgnoresInputDevicesAndFollowsOrientation() {
        assertEquals(ChromeMode.TOUCH, st(412f, 915f, pointer = true).mode)
        assertEquals(ChromeMode.TOUCH, st(412f, 915f, keyboard = true).mode)
        assertEquals(ChromeMode.DESKTOP, st(412f, 915f, mackdex = true).mode) // started from MackDex: Desktop Application Mode
        assertEquals(ChromeMode.DESKTOP, st(1280f, 800f).mode)
    }

    @Test fun orientationLockWinsOverGeometryOnlyOnAutomatic() {
        val land = io.github.mackdex.browser.engine.OrientationLock.LANDSCAPE
        assertEquals(ChromeMode.DESKTOP, LayoutState(412f, 915f, true, false, false, false, false, false, ModeChoice.AUTO, land).mode)
        assertEquals(ChromeMode.TOUCH, LayoutState(412f, 915f, true, false, false, false, false, false, ModeChoice.TOUCH, land).mode)
    }

    @Test fun narrowLandscapeIsDesktop() {
        val s = st(640f, 360f)
        assertEquals(ChromeMode.DESKTOP, s.mode)
        assertTrue(s.canSplit) // halves are 320 dp wide, which is at least 3/4 of the 360 dp height
    }

    @Test fun splitRuleIsRelativeToHeightNotAFixedWidth() {
        assertTrue(st(1280f, 800f).canSplit)         // 640 >= 600
        assertFalse(st(900f, 800f).canSplit)         // 450 < 600
        assertTrue(st(640f, 360f).canSplit)          // 320 >= 270: a wide short window still splits
        assertFalse(st(700f, 700f).canSplit)         // square: aspect below 1.2
    }

    @Test fun userChoiceOverridesAuto() {
        assertEquals(ChromeMode.TOUCH, st(1280f, 800f, choice = ModeChoice.TOUCH).mode)
        assertEquals(ChromeMode.DESKTOP, st(412f, 915f, choice = ModeChoice.DESKTOP).mode)
    }
}
