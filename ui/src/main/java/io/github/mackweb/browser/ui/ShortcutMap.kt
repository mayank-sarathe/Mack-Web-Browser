package io.github.mackweb.browser.ui

import android.view.KeyEvent

/** Everything a keyboard shortcut can ask the browser to do. */
enum class Command {
    NEW_TAB, NEW_PRIVATE_TAB, CLOSE_TAB, NEXT_TAB, PREVIOUS_TAB, TAB_SWITCHER, SIDEBAR, SPLIT_VIEW,
    /** Ctrl+Shift+, : tabs on top <-> on the side. */
    TAB_LAYOUT,
    /** Ctrl+Alt+B : the side panel expanded <-> compact (or shown / hidden over the page when it cannot be fully open). */
    TAB_PANEL,
    /** F6 / Shift+F6 : the focus moves between the address bar, the tab list and the page. */
    FOCUS_NEXT_REGION, FOCUS_PREVIOUS_REGION,
    /** Ctrl+Shift+PageUp / PageDown, or Alt+Shift+Up / Down : the tab in use moves one place (the keyboard's drag to reorder). */
    MOVE_TAB_BACK, MOVE_TAB_FORWARD,
    RELOAD, FIND, BOOKMARK, BOOKMARKS_BAR, HISTORY, DOWNLOADS, FOCUS_OMNIBOX, COPY_COORDINATES, SHIELDS,
    PRINT, SCREENSHOT, PICTURE_IN_PICTURE, REOPEN_TAB, DUPLICATE_TAB, PIN_TAB, MUTE_TAB, CONTEXT_MENU, DEVTOOLS, ELEMENT_PICKER, DEVICE_MODE, TASK_MANAGER, SETTINGS, CLEAR_DATA,
    ZOOM_IN, ZOOM_OUT, ZOOM_RESET, BACK, FORWARD, HOME, ESCAPE,
}

/** The shortcut table, kept apart from the code that runs the commands so it can be read, tested and extended in one place. */
object ShortcutMap {
    fun resolve(keyCode: Int, ctrl: Boolean, shift: Boolean, alt: Boolean): Command? {
        if (keyCode == KeyEvent.KEYCODE_ESCAPE) return if (shift) Command.TASK_MANAGER else Command.ESCAPE
        if (keyCode == KeyEvent.KEYCODE_F5) return Command.RELOAD
        if (keyCode == KeyEvent.KEYCODE_F6 && !ctrl && !alt) return if (shift) Command.FOCUS_PREVIOUS_REGION else Command.FOCUS_NEXT_REGION
        if (keyCode == KeyEvent.KEYCODE_F10 && shift || keyCode == KeyEvent.KEYCODE_MENU) return Command.CONTEXT_MENU
        if (keyCode == KeyEvent.KEYCODE_M && ctrl && !shift) return Command.MUTE_TAB
        if (ctrl) return when (keyCode) {
            KeyEvent.KEYCODE_T -> if (shift) Command.REOPEN_TAB else Command.NEW_TAB
            KeyEvent.KEYCODE_P -> if (alt) Command.PICTURE_IN_PICTURE else if (shift) Command.PIN_TAB else Command.PRINT
            KeyEvent.KEYCODE_S -> if (shift) Command.SCREENSHOT else null
            KeyEvent.KEYCODE_E -> if (shift) Command.DUPLICATE_TAB else null
            KeyEvent.KEYCODE_N -> if (shift) Command.NEW_PRIVATE_TAB else null
            KeyEvent.KEYCODE_K -> Command.SHIELDS
            KeyEvent.KEYCODE_A -> if (shift) Command.TAB_SWITCHER else null
            KeyEvent.KEYCODE_B -> if (alt && !shift) Command.TAB_PANEL else if (shift) Command.BOOKMARKS_BAR else Command.SIDEBAR
            KeyEvent.KEYCODE_BACKSLASH -> Command.SPLIT_VIEW
            KeyEvent.KEYCODE_W -> Command.CLOSE_TAB
            KeyEvent.KEYCODE_R -> Command.RELOAD
            KeyEvent.KEYCODE_F -> Command.FIND
            KeyEvent.KEYCODE_D -> Command.BOOKMARK
            KeyEvent.KEYCODE_H -> Command.HISTORY
            KeyEvent.KEYCODE_L -> if (shift) Command.COPY_COORDINATES else Command.FOCUS_OMNIBOX
            KeyEvent.KEYCODE_I -> if (shift) Command.DEVTOOLS else null
            KeyEvent.KEYCODE_C -> if (shift) Command.ELEMENT_PICKER else null
            KeyEvent.KEYCODE_M -> if (shift) Command.DEVICE_MODE else null
            KeyEvent.KEYCODE_COMMA -> if (shift) Command.TAB_LAYOUT else Command.SETTINGS // Ctrl+, stays Settings; with Shift it used to mean the same and now moves the tabs
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> if (shift) Command.CLEAR_DATA else null
            KeyEvent.KEYCODE_J -> Command.DOWNLOADS
            KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD -> Command.ZOOM_IN
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> Command.ZOOM_OUT
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> Command.ZOOM_RESET
            KeyEvent.KEYCODE_TAB -> if (shift) Command.PREVIOUS_TAB else Command.NEXT_TAB
            KeyEvent.KEYCODE_PAGE_UP -> if (shift && !alt) Command.MOVE_TAB_BACK else null
            KeyEvent.KEYCODE_PAGE_DOWN -> if (shift && !alt) Command.MOVE_TAB_FORWARD else null
            else -> null
        }
        if (alt) return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> Command.BACK
            KeyEvent.KEYCODE_DPAD_RIGHT -> Command.FORWARD
            KeyEvent.KEYCODE_HOME -> Command.HOME
            KeyEvent.KEYCODE_DPAD_UP -> if (shift) Command.MOVE_TAB_BACK else null
            KeyEvent.KEYCODE_DPAD_DOWN -> if (shift) Command.MOVE_TAB_FORWARD else null
            else -> null
        }
        return null
    }
}
