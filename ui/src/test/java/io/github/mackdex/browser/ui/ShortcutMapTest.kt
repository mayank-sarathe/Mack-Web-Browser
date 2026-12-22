package io.github.mackdex.browser.ui

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortcutMapTest {
    private fun r(k: Int, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false) = ShortcutMap.resolve(k, ctrl, shift, alt)

    @Test fun ctrlShortcuts() {
        assertEquals(Command.NEW_TAB, r(KeyEvent.KEYCODE_T, ctrl = true))
        assertEquals(Command.CLOSE_TAB, r(KeyEvent.KEYCODE_W, ctrl = true))
        assertEquals(Command.FOCUS_OMNIBOX, r(KeyEvent.KEYCODE_L, ctrl = true))
        assertEquals(Command.COPY_COORDINATES, r(KeyEvent.KEYCODE_L, ctrl = true, shift = true))
    }

    @Test fun shiftIsRequiredForTheRiskyOnes() {
        assertNull(r(KeyEvent.KEYCODE_N, ctrl = true))
        assertEquals(Command.NEW_PRIVATE_TAB, r(KeyEvent.KEYCODE_N, ctrl = true, shift = true))
        assertNull(r(KeyEvent.KEYCODE_I, ctrl = true))
        assertEquals(Command.DEVTOOLS, r(KeyEvent.KEYCODE_I, ctrl = true, shift = true))
        assertNull(r(KeyEvent.KEYCODE_DEL, ctrl = true))
    }

    @Test fun tabCyclingFollowsShift() {
        assertEquals(Command.NEXT_TAB, r(KeyEvent.KEYCODE_TAB, ctrl = true))
        assertEquals(Command.PREVIOUS_TAB, r(KeyEvent.KEYCODE_TAB, ctrl = true, shift = true))
    }

    @Test fun escapeAndAlt() {
        assertEquals(Command.ESCAPE, r(KeyEvent.KEYCODE_ESCAPE))
        assertEquals(Command.TASK_MANAGER, r(KeyEvent.KEYCODE_ESCAPE, shift = true))
        assertEquals(Command.BACK, r(KeyEvent.KEYCODE_DPAD_LEFT, alt = true))
        assertEquals(Command.FORWARD, r(KeyEvent.KEYCODE_DPAD_RIGHT, alt = true))
        assertNull(r(KeyEvent.KEYCODE_DPAD_LEFT))
    }

    @Test fun unmappedCtrlKeyDoesNotFallThroughToAlt() {
        assertNull(r(KeyEvent.KEYCODE_HOME, ctrl = true, alt = true))
    }
}
