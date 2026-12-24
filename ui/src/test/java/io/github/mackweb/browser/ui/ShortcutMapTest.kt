package io.github.mackweb.browser.ui

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortcutMapTest {
    private fun r(k: Int, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false) = ShortcutMap.resolve(k, ctrl, shift, alt)

    @Test fun printScreenshotAndPip() {
        assertEquals(Command.PRINT, r(KeyEvent.KEYCODE_P, ctrl = true))
        assertEquals(Command.SCREENSHOT, r(KeyEvent.KEYCODE_S, ctrl = true, shift = true))
        assertEquals(Command.PICTURE_IN_PICTURE, r(KeyEvent.KEYCODE_P, ctrl = true, alt = true))
        assertEquals(Command.PIN_TAB, r(KeyEvent.KEYCODE_P, ctrl = true, shift = true))
        assertNull(r(KeyEvent.KEYCODE_S, ctrl = true)); assertNull(r(KeyEvent.KEYCODE_P))
    }

    @Test fun bookmarksBarAndSidebarAndDownloads() {
        assertEquals(Command.BOOKMARKS_BAR, r(KeyEvent.KEYCODE_B, ctrl = true, shift = true))
        assertEquals(Command.SIDEBAR, r(KeyEvent.KEYCODE_B, ctrl = true))
        assertEquals(Command.DOWNLOADS, r(KeyEvent.KEYCODE_J, ctrl = true))
        assertEquals(Command.TAB_SWITCHER, r(KeyEvent.KEYCODE_A, ctrl = true, shift = true))
        assertNull(r(KeyEvent.KEYCODE_B))
    }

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

    @Test fun ctrlShiftTReopensAndCtrlTOpens() {
        assertEquals(Command.NEW_TAB, r(KeyEvent.KEYCODE_T, ctrl = true))
        assertEquals(Command.REOPEN_TAB, r(KeyEvent.KEYCODE_T, ctrl = true, shift = true))
        assertNull(r(KeyEvent.KEYCODE_T, shift = true))
    }

    @Test fun tabErgonomicsShortcuts() {
        assertEquals(Command.PIN_TAB, r(KeyEvent.KEYCODE_P, ctrl = true, shift = true))
        assertEquals(Command.DUPLICATE_TAB, r(KeyEvent.KEYCODE_E, ctrl = true, shift = true))
        assertEquals(Command.MUTE_TAB, r(KeyEvent.KEYCODE_M, ctrl = true))
        assertEquals(Command.DEVICE_MODE, r(KeyEvent.KEYCODE_M, ctrl = true, shift = true))
        assertEquals(Command.PRINT, r(KeyEvent.KEYCODE_P, ctrl = true)) // Ctrl+P is Print since Step 4; pinning needs Shift
    }

    @Test fun contextMenuKeys() {
        assertEquals(Command.CONTEXT_MENU, r(KeyEvent.KEYCODE_F10, shift = true))
        assertEquals(Command.CONTEXT_MENU, r(KeyEvent.KEYCODE_MENU))
        assertNull(r(KeyEvent.KEYCODE_F10))
    }
}
