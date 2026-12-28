package io.github.mackweb.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClearOnCloseTest {
    @Test fun offByDefault() {
        assertFalse(ClearOnClose.Choice().any)
        assertTrue(ClearOnClose.Choice(history = true).any)
        assertTrue(ClearOnClose.Choice(tabs = true).any)
        assertTrue(ClearOnClose.Choice(cookies = true).any)
    }

    @Test fun aNewProcessFollowsAClose() = assertTrue(ClearOnClose.Starts().take(restarting = false))

    @Test fun aRebuiltActivityDoesNot() {
        val s = ClearOnClose.Starts()
        s.take(false)
        assertFalse(s.take(false))
    }

    @Test fun closingArmsTheNextStart() {
        val s = ClearOnClose.Starts()
        s.take(false); s.closed()
        assertTrue(s.take(false))
    }

    @Test fun aRestartMackAskedForKeepsTheTabs() {
        val s = ClearOnClose.Starts()
        assertFalse(s.take(restarting = true))
        assertFalse(s.take(restarting = false))
    }
}
