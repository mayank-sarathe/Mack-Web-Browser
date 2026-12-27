package io.github.mackweb.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultBrowserPromptTest {
    private fun ask(
        today: Long = 100, askedDay: Long? = null, guideDay: Long? = null, available: Boolean = true, held: Boolean = false,
        guidePending: Boolean = false, guest: Boolean = false, link: Boolean = false,
    ) = DefaultBrowserPrompt.shouldAsk(today, askedDay, guideDay, available, held, guidePending, guest, link)

    @Test fun asksOncePerCalendarDay() {
        assertTrue(ask())
        assertFalse(ask(askedDay = 100))
        assertTrue(ask(askedDay = 99))
    }

    @Test fun neverWhenItCannotOrNeedNotBe() {
        assertFalse(ask(held = true))
        assertFalse(ask(available = false))
    }

    @Test fun neverAroundTheSetupGuide() {
        assertFalse(ask(guidePending = true))
        assertFalse(ask(guideDay = 100))
        assertTrue(ask(guideDay = 99))
    }

    @Test fun neverInGuestOrWhenOpeningALink() {
        assertFalse(ask(guest = true))
        assertFalse(ask(link = true))
    }
}
