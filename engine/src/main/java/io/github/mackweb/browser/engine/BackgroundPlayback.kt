package io.github.mackweb.browser.engine

/**
 * Sound that goes on after Mack is left (read aloud, or the tab in front with "Play in background" on): the rules, with no Android
 * in them. Times are milliseconds since the device started.
 */
object BackgroundPlayback {
    /** A playback left paused this long is let go. */
    const val RELEASE_AFTER_PAUSE_MS = 10 * 60_000L
    const val READING = "Reading aloud"
    const val PLAYING = "Playing audio"

    const val TITLE = "Play in background"
    const val NOTE = "Off by default. Sound from the tab in front goes on after you leave Mack, with a notification to pause or stop it. " +
        "One tab at a time, let go 10 minutes after a pause. A private tab stops when it locks, and its notification shows no title."

    /** Whether the tab in front is kept running as Mack is left. A call or screen share has its own keep-alive and notification. */
    fun keeps(switchOn: Boolean, audible: Boolean, inCallOrSharing: Boolean, locked: Boolean) = switchOn && audible && !inCallOrSharing && !locked

    /** The notification's title. Nothing of a private tab's page is named: [kind] is all it says. */
    fun title(reading: Boolean, isPrivate: Boolean, pageTitle: String): String {
        val kind = if (reading) READING else PLAYING
        return if (isPrivate) kind else pageTitle.trim().ifEmpty { kind }
    }

    /**
     * How long after leaving Mack a private tab's sound must stop because its lock is due, or null when no time limit applies.
     * A lock that waits some minutes takes effect only on the way back, so the sound is stopped by the clock.
     */
    fun awayLimitMs(isPrivate: Boolean, lockOn: Boolean, whenLocks: PrivateLock.LockWhen): Long? =
        if (isPrivate && lockOn && whenLocks.minutes > 0) whenLocks.minutes * 60_000L else null

    enum class Due { NOTHING, PAUSED_TOO_LONG, LOCK }

    /** [pausedSinceMs] is null while it plays, [awaySinceMs] while Mack is in front. */
    fun due(nowMs: Long, pausedSinceMs: Long?, awaySinceMs: Long?, awayLimitMs: Long?): Due = when {
        awaySinceMs != null && awayLimitMs != null && nowMs - awaySinceMs >= awayLimitMs -> Due.LOCK
        pausedSinceMs != null && nowMs - pausedSinceMs >= RELEASE_AFTER_PAUSE_MS -> Due.PAUSED_TOO_LONG
        else -> Due.NOTHING
    }
}
