package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.VoiceSession.Problem
import io.github.mackweb.browser.engine.VoiceSession.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceSessionTest {
    private val turn = VoiceSession()

    @Test fun aSecondOfQuietAfterTheWordsStopsAndSearches() {
        assertEquals(Step.Show("google", true), turn.partial("google"))
        assertEquals(1000L, turn.waitMs)
        assertEquals(Step.Show("google dot com", true), turn.partial("google dot com"))
        assertEquals(Step.Stop, turn.timedOut())
        assertEquals(Step.Search("google.com"), turn.result("google.com"))
    }

    @Test fun theSameWordsAgainDoNotRestartThePause() {
        turn.partial("news")
        assertEquals(Step.Ignore, turn.partial("news "))
        assertEquals(Step.Ignore, turn.partial(""))
    }

    @Test fun withoutAFinalTextTheShownWordsAreSearched() {
        turn.partial("weather today"); turn.timedOut()
        assertEquals(Step.Search("weather today"), turn.timedOut())
        assertEquals(Step.Ignore, turn.result("late"))
    }

    @Test fun anEmptyFinalTextKeepsTheShownWords() {
        turn.partial("cricket score"); turn.speechEnded()
        assertEquals(Step.Search("cricket score"), turn.result(""))
    }

    @Test fun silenceSaysNothingWasHeard() {
        assertEquals(8000L, turn.waitMs)
        assertEquals(Step.Fail(Problem.NOTHING_HEARD, ""), turn.timedOut())
    }

    @Test fun aVoiceWithoutLiveWordsIsGivenLongerAndThenAskedForItsText() {
        assertEquals(Step.Show("", true), turn.speaking())
        assertEquals(15000L, turn.waitMs)
        assertEquals(Step.Stop, turn.timedOut())
        assertEquals(Step.Search("maps"), turn.result("maps"))
    }

    @Test fun errorsNeverLoseWhatWasSaid() {
        assertEquals(Step.Search("flight status"), VoiceSession().run { partial("flight status"); error(7) })
        assertEquals(Step.Search("flight status"), VoiceSession().run { partial("flight status"); speechEnded(); error(2) })
        assertEquals(Step.Fail(Problem.OFFLINE, "flight"), VoiceSession().run { partial("flight"); error(2) })
    }

    @Test fun errorsAreNamedForWhatTheUserCanDo() {
        assertEquals(Step.Fail(Problem.NOTHING_HEARD, ""), VoiceSession().error(6))
        assertEquals(Step.Fail(Problem.MIC_BUSY, ""), VoiceSession().error(8))
        for (code in listOf(5, 9, 10, 12, 13)) assertEquals(Step.Fail(Problem.USE_SYSTEM, ""), VoiceSession().error(code))
    }

    @Test fun theMicTapFinishesOnlyOnceSomethingWasHeard() {
        assertEquals(Step.Ignore, turn.stopAsked())
        turn.partial("yt")
        assertEquals(Step.Stop, turn.stopAsked())
        assertEquals(Step.Ignore, turn.stopAsked())
        assertEquals(Step.Show("youtube", false), turn.partial("youtube"))
    }
}
