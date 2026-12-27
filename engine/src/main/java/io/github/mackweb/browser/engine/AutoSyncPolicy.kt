package io.github.mackweb.browser.engine

/** When bookmark sync runs by itself. The Sync button is always the user's own tap and is not decided here. */
object AutoSyncPolicy {
    enum class Reason {
        /** The profile was just signed in: the first sync, which may show Google's permission question once. */
        SIGN_IN,
        /** The app started, or the user came back to it, or switched profile. */
        OPEN,
        /** A bookmark was added, removed, renamed or imported on this device. */
        LOCAL_CHANGE,
    }

    /** No more than one routine sync in this time. A sign-in and a local change do not wait for it. */
    const val INTERVAL_MS = 15 * 60_000L
    /** A local change is sent this long after the last one, so a burst of edits is one sync. */
    const val DEBOUNCE_MS = 5_000L

    /** After failures in a row: 1 minute, 5 minutes, 30 minutes, then 6 hours. */
    fun backoffMs(failures: Int): Long = when {
        failures <= 0 -> 0L
        failures == 1 -> 60_000L
        failures == 2 -> 5 * 60_000L
        failures == 3 -> 30 * 60_000L
        else -> 6 * 60 * 60_000L
    }

    /**
     * Times are wall-clock milliseconds, 0 for never. [needsConsent]: Google wants its permission question answered, which only
     * the Sync button (or a sign-in) may show. [busy]: a screen share or the setup guide is up, so nothing is redrawn under it.
     */
    fun shouldRun(
        now: Long, lastSuccess: Long, lastAttempt: Long, failures: Int, signedIn: Boolean, guest: Boolean,
        inFlight: Boolean, enabled: Boolean, busy: Boolean, needsConsent: Boolean, reason: Reason,
    ): Boolean {
        if (!enabled || !signedIn || guest || inFlight || busy) return false
        if (reason == Reason.SIGN_IN) return true
        if (needsConsent) return false
        if (failures > 0 && now - lastAttempt < backoffMs(failures)) return false
        return reason == Reason.LOCAL_CHANGE || now - maxOf(lastSuccess, lastAttempt) >= INTERVAL_MS
    }
}
