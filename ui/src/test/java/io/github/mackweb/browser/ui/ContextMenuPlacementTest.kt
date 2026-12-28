package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The long-press menu opens at the finger, stays on screen and is cut to the window when it is too tall. */
class ContextMenuPlacementTest {
    @Test fun opensAtTheFingerWhenThereIsRoom() = assertEquals(300 to 400, fitSpan(300, 400, 0, 1000, 8))

    @Test fun movesUpNearTheBottom() = assertEquals(592 to 400, fitSpan(900, 400, 0, 1000, 8))

    @Test fun isShortenedWhenTallerThanTheWindow() = assertEquals(8 to 344, fitSpan(200, 600, 0, 360, 8))

    @Test fun staysClearOfTheSystemBars() {
        assertEquals(56 to 400, fitSpan(10, 400, 48, 1000, 8))
        assertEquals(56 to 296, fitSpan(200, 600, 48, 360, 8))
    }

    @Test fun aWindowWithNoRoomDoesNotThrow() = assertEquals(8 to 0, fitSpan(50, 600, 0, 10, 8))
}
