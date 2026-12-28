package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.ShareAskGate.Answer
import org.junit.Assert.assertEquals
import org.junit.Test

class ShareAskGateTest {
    private var time = 1_000L
    private val gate = ShareAskGate { time }
    private val meet = "https://meet.example"

    private fun ask(tab: Int = 1, front: Boolean = true, assisted: Boolean = false, origin: String = meet) = gate.ask(tab, origin, front, assisted)

    @Test fun nothingAsksWithoutAPress() {
        assertEquals(Answer.NO_PRESS, ask())
    }

    @Test fun aPressOnTheTabInFrontAsksOnce() {
        gate.pressed(1)
        assertEquals(Answer.ASK, ask())
        assertEquals("the same press raises no second question", Answer.NO_PRESS, ask())
    }

    @Test fun aTabBehindNeverAsks() {
        gate.pressed(1)
        assertEquals(Answer.NOT_IN_FRONT, ask(front = false))
        assertEquals(Answer.NOT_IN_FRONT, ask(front = false, assisted = true))
    }

    @Test fun aPressOnAnotherTabDoesNotCount() {
        gate.pressed(2)
        assertEquals(Answer.NO_PRESS, ask(tab = 1))
    }

    @Test fun anOldPressDoesNotCount() {
        gate.pressed(1)
        time += ShareAskGate.PRESS_MS + 1
        assertEquals(Answer.NO_PRESS, ask())
    }

    @Test fun afterNotNowThePageWaits() {
        gate.pressed(1)
        assertEquals(Answer.ASK, ask())
        gate.declined(meet)
        gate.pressed(1)
        assertEquals(Answer.COOLING, ask())
        time += ShareAskGate.COOL_MS
        gate.pressed(1)
        assertEquals(Answer.ASK, ask())
        gate.declined(meet)
        time += ShareAskGate.COOL_MS
        gate.pressed(1)
        assertEquals("a second no in a row waits longer", Answer.COOLING, ask())
        time += ShareAskGate.COOL_AGAIN_MS
        gate.pressed(1)
        assertEquals(Answer.ASK, ask())
    }

    @Test fun aYesEndsTheWaitingAndAnotherSiteWasNeverAffected() {
        gate.declined(meet)
        gate.pressed(1)
        assertEquals(Answer.ASK, ask(origin = "https://teams.example"))
        gate.accepted(meet)
        gate.pressed(1)
        assertEquals(Answer.ASK, ask())
    }

    @Test fun anAccessibilityServiceNeedsNoPressButStillWaitsAfterNo() {
        assertEquals(Answer.ASK, ask(assisted = true))
        gate.declined(meet)
        assertEquals(Answer.COOLING, ask(assisted = true))
    }

    @Test fun aTapThatLedToANewPageIsNotATapOnIt() {
        val gate = ShareAskGate { 1_000L }
        gate.pressed(1); gate.navigated(1)
        org.junit.Assert.assertEquals(ShareAskGate.Answer.NO_PRESS, gate.ask(1, "https://a.example", inFront = true))
    }
}
