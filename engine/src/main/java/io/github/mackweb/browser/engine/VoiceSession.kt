package io.github.mackweb.browser.engine

/**
 * One turn of voice search on Mack's own listening screen: what the speech service reports goes in, what the screen has to do
 * comes out. Pure, so every order of events can be tested. The caller keeps one timer: a step that restarts it sets it to
 * [waitMs], and its end is reported with [timedOut].
 */
class VoiceSession {
    /** [USE_SYSTEM]: the service will not work for Mack, so the device's own speech screen takes over. */
    enum class Problem { NOTHING_HEARD, OFFLINE, MIC_BUSY, USE_SYSTEM }

    sealed class Step {
        /** Show [words] ("" for none yet). [restartTimer] when the wait starts over. */
        data class Show(val words: String, val restartTimer: Boolean) : Step()
        /** The user has stopped: ask the service for its final text, and start the timer. */
        object Stop : Step()
        data class Search(val words: String) : Step()
        data class Fail(val problem: Problem, val words: String) : Step()
        object Ignore : Step()
    }

    private var words = ""
    private var heard = false
    private var finishing = false
    private var over = false

    var waitMs = SILENT_MS
        private set

    /** The service hears a voice. */
    fun speaking(): Step {
        if (over || finishing || heard || words.isNotEmpty()) return Step.Ignore
        heard = true; waitMs = SPEAKING_MS
        return Step.Show("", true)
    }

    /** The words so far. Only a change restarts the pause: some services repeat the same text while it is quiet. */
    fun partial(text: String?): Step {
        val said = text?.trim().orEmpty()
        if (over || said.isEmpty() || said == words) return Step.Ignore
        words = said
        if (finishing) return Step.Show(words, false)
        waitMs = PAUSE_MS
        return Step.Show(words, true)
    }

    /** The service says the voice has stopped. */
    fun speechEnded(): Step {
        if (over || finishing) return Step.Ignore
        finishing = true; waitMs = FINAL_MS
        return Step.Show(words, true)
    }

    /** The user taps the mic to say they are done. */
    fun stopAsked(): Step = if (over || finishing || (words.isEmpty() && !heard)) Step.Ignore else stop()

    fun timedOut(): Step = when {
        over -> Step.Ignore
        finishing -> settle(Problem.NOTHING_HEARD)
        // Quiet after words, or a voice from a service that shows none until asked to finish.
        words.isNotEmpty() || heard -> stop()
        else -> settle(Problem.NOTHING_HEARD)
    }

    /** The final text. An empty one keeps what was shown. */
    fun result(text: String?): Step {
        if (over) return Step.Ignore
        words = text?.trim().orEmpty().ifEmpty { words }
        return settle(Problem.NOTHING_HEARD)
    }

    /** [code] is one of `SpeechRecognizer.ERROR_*`. */
    fun error(code: Int): Step {
        if (over) return Step.Ignore
        val problem = when (code) {
            NO_MATCH, SPEECH_TIMEOUT -> Problem.NOTHING_HEARD
            NETWORK_TIMEOUT, NETWORK, SERVER, SERVER_DISCONNECTED -> Problem.OFFLINE
            AUDIO, BUSY -> Problem.MIC_BUSY
            else -> Problem.USE_SYSTEM
        }
        // After the user has finished, or when the service merely failed to tidy the words up, what was shown is what they said.
        if (words.isNotEmpty() && (finishing || problem == Problem.NOTHING_HEARD)) return settle(problem)
        over = true
        return Step.Fail(problem, words)
    }

    private fun stop(): Step {
        finishing = true; waitMs = FINAL_MS
        return Step.Stop
    }

    private fun settle(otherwise: Problem): Step {
        over = true
        return if (words.isEmpty()) Step.Fail(otherwise, "") else Step.Search(words)
    }

    companion object {
        /** Quiet after the last new word before the search runs. */
        const val PAUSE_MS = 1000L
        const val FINAL_MS = 1500L
        const val SILENT_MS = 8000L
        const val SPEAKING_MS = 15000L
        // The values of SpeechRecognizer.ERROR_*.
        private const val NETWORK_TIMEOUT = 1
        private const val NETWORK = 2
        private const val AUDIO = 3
        private const val SERVER = 4
        private const val SPEECH_TIMEOUT = 6
        private const val NO_MATCH = 7
        private const val BUSY = 8
        private const val SERVER_DISCONNECTED = 11
    }
}
