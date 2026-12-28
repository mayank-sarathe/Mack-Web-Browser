package io.github.mackweb.browser.engine

/**
 * When an upload of the tab list that did not get through is tried again. Android's job scheduler runs a try only when there is a
 * network and spaces them out exponentially, so nothing polls; these rules end it: a few tries, within a day, and never after an
 * answer that another try cannot change (a refused sign-in).
 */
object SyncRetryPolicy {
    /** The least wait before the first try, and the start of the exponential backoff. */
    const val FIRST_DELAY_MS = 60_000L
    const val MAX_TRIES = 5
    /** A tab list older than this is not worth sending. */
    const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    enum class Outcome {
        SENT,
        /** No network, or Google's trouble: worth another try. */
        TEMPORARY,
        /** The sign-in or the permission was refused, or the request itself: another try gets the same answer. */
        REFUSED,
        /** The synced data was deleted or set up again from another device: nothing may be written. */
        GONE,
    }

    fun mayTry(queuedAt: Long, triesMade: Int, now: Long) = triesMade < MAX_TRIES && now - queuedAt <= MAX_AGE_MS

    /** Drive's HTTP answer. A code under 100 means there was no answer at all. */
    fun ofHttp(code: Int): Outcome = if (code < 100 || code == 408 || code == 429 || code >= 500) Outcome.TEMPORARY else Outcome.REFUSED

    /** Google Play services' status code: network, internal, interrupted, timed out, or a lost connection to the service. */
    fun ofGoogleStatus(code: Int): Outcome = if (code in TEMPORARY_STATUS) Outcome.TEMPORARY else Outcome.REFUSED

    private val TEMPORARY_STATUS = setOf(7, 8, 14, 15, 20, 21, 22)
}
