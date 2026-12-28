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
        assertEquals(Step.Search("google.com"), turn.result("google.com", 2000))
    }

    @Test fun theSameWordsAgainDoNotRestartThePause() {
        turn.partial("news")
        assertEquals(Step.Ignore, turn.partial("news "))
        assertEquals(Step.Ignore, turn.partial(""))
    }

    @Test fun withoutAFinalTextTheShownWordsAreSearched() {
        turn.partial("weather today"); turn.timedOut()
        assertEquals(Step.Search("weather today"), turn.timedOut())
        assertEquals(Step.Ignore, turn.result("late", 9000))
    }

    @Test fun anEmptyFinalTextKeepsTheShownWords() {
        turn.partial("cricket score"); turn.speechEnded()
        assertEquals(Step.Search("cricket score"), turn.result("", 2000))
    }

    @Test fun aServiceThatGivesUpEarlyIsStartedAgain() {
        assertEquals(Step.Again, turn.error(7, 1000))
        assertEquals(7000L, turn.waitMs)
        turn.speechEnded()
        assertEquals(Step.Again, turn.result("", 2500))
        assertEquals(Step.Again, turn.error(8, 2700))
        assertEquals(Step.Show("news", true), turn.partial("news"))
        assertEquals(Step.Search("news"), turn.error(7, 3000))
    }

    @Test fun itGivesUpAfterSixSecondsOrFiveRestartsOrTheUsersTap() {
        assertEquals(Step.Fail(Problem.NOTHING_HEARD, ""), VoiceSession().error(7, 6000))
        repeat(5) { assertEquals(Step.Again, turn.error(7, 100)) }
        assertEquals(Step.Fail(Problem.NOTHING_HEARD, ""), turn.error(7, 100))
        val done = VoiceSession().apply { speaking(); stopAsked() }
        assertEquals(Step.Fail(Problem.NOTHING_HEARD, ""), done.error(7, 1000))
    }

    @Test fun silenceSaysNothingWasHeard() {
        assertEquals(8000L, turn.waitMs)
        assertEquals(Step.Fail(Problem.NOTHING_HEARD, ""), turn.timedOut())
    }

    @Test fun aVoiceWithoutLiveWordsIsGivenLongerAndThenAskedForItsText() {
        assertEquals(Step.Show("", true), turn.speaking())
        assertEquals(15000L, turn.waitMs)
        assertEquals(Step.Stop, turn.timedOut())
        assertEquals(Step.Search("maps"), turn.result("maps", 9000))
    }

    @Test fun errorsNeverLoseWhatWasSaid() {
        assertEquals(Step.Search("flight status"), VoiceSession().run { partial("flight status"); error(7, 2000) })
        assertEquals(Step.Search("flight status"), VoiceSession().run { partial("flight status"); speechEnded(); error(2, 2000) })
        assertEquals(Step.Fail(Problem.OFFLINE, "flight"), VoiceSession().run { partial("flight"); error(2, 2000) })
    }

    @Test fun errorsAreNamedForWhatTheUserCanDo() {
        assertEquals(Step.Fail(Problem.NOTHING_HEARD, ""), VoiceSession().error(6, 7000))
        assertEquals(Step.Fail(Problem.MIC_BUSY, ""), VoiceSession().error(8, 100))
        for (code in listOf(5, 9, 10, 12, 13)) assertEquals(Step.Fail(Problem.USE_SYSTEM, ""), VoiceSession().error(code, 100))
    }

    @Test fun theMicTapFinishesOnlyOnceSomethingWasHeard() {
        assertEquals(Step.Ignore, turn.stopAsked())
        turn.partial("yt")
        assertEquals(Step.Stop, turn.stopAsked())
        assertEquals(Step.Ignore, turn.stopAsked())
        assertEquals(Step.Show("youtube", false), turn.partial("youtube"))
    }
}
