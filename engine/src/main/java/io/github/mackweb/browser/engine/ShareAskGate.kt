package io.github.mackweb.browser.engine

/**
 * Whether a page may put the screen-share question on screen: only a tab in front, only right after the user pressed on it (a touch, a
 * click, or Enter or Space), one question per press, and not for a while after "Not now". [now] is a clock in milliseconds that only
 * goes forward. The caller uses one thread.
 */
class ShareAskGate(private val now: () -> Long) {
    enum class Answer { ASK, NOT_IN_FRONT, NO_PRESS, COOLING }

    /** Tab id to the time of the last press on its page. */
    private val presses = HashMap<Int, Long>()
    /** Origin to how many times in a row it was declined, and until when it may not ask. */
    private val declines = HashMap<String, Pair<Int, Long>>()

    fun pressed(tabId: Int) {
        val at = now()
        presses.values.removeAll { at - it > PRESS_MS }
        presses[tabId] = at
    }

    /** A new page loaded: the tap that led to it is not a tap on it. */
    fun navigated(tabId: Int) { presses.remove(tabId) }

    /**
     * [assisted]: an accessibility service is on. It clicks for the user without a touch reaching the window, so no press is asked for.
     * [Answer.ASK] uses the press up: the same one raises no second question.
     */
    fun ask(tabId: Int, origin: String, inFront: Boolean, assisted: Boolean = false): Answer {
        if (!inFront) return Answer.NOT_IN_FRONT
        val at = now()
        val press = presses[tabId]
        if (!assisted && (press == null || at - press > PRESS_MS)) return Answer.NO_PRESS
        if (at < (declines[origin]?.second ?: Long.MIN_VALUE)) return Answer.COOLING
        presses.remove(tabId)
        return Answer.ASK
    }

    fun declined(origin: String) {
        val times = (declines[origin]?.first ?: 0) + 1
        declines[origin] = times to now() + if (times == 1) COOL_MS else COOL_AGAIN_MS
    }

    fun accepted(origin: String) { declines.remove(origin) }

    companion object {
        /** A little more than the 5 seconds a desktop browser gives a click: meeting pages do some work before they ask. */
        const val PRESS_MS = 6_000L
        const val COOL_MS = 10_000L
        const val COOL_AGAIN_MS = 60_000L
    }
}
