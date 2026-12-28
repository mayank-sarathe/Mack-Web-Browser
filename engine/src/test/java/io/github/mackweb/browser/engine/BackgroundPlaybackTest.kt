package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.BackgroundPlayback.Due
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundPlaybackTest {
    @Test fun onlyAnAudibleUnlockedTabWithTheSwitchOnIsKept() {
        assertTrue(BackgroundPlayback.keeps(switchOn = true, audible = true, inCallOrSharing = false, locked = false))
        assertFalse(BackgroundPlayback.keeps(switchOn = false, audible = true, inCallOrSharing = false, locked = false))
        assertFalse(BackgroundPlayback.keeps(switchOn = true, audible = false, inCallOrSharing = false, locked = false))
        assertFalse(BackgroundPlayback.keeps(switchOn = true, audible = true, inCallOrSharing = true, locked = false))
        assertFalse(BackgroundPlayback.keeps(switchOn = true, audible = true, inCallOrSharing = false, locked = true))
    }

    @Test fun aPrivateTabIsNeverNamed() {
        assertEquals("Reading aloud", BackgroundPlayback.title(reading = true, isPrivate = true, pageTitle = "Secret page"))
        assertEquals("Playing audio", BackgroundPlayback.title(reading = false, isPrivate = true, pageTitle = "Secret page"))
        assertEquals("A song", BackgroundPlayback.title(reading = false, isPrivate = false, pageTitle = " A song "))
        assertEquals("Playing audio", BackgroundPlayback.title(reading = false, isPrivate = false, pageTitle = " "))
    }

    @Test fun onlyADelayedLockNeedsAClock() {
        assertEquals(5 * 60_000L, BackgroundPlayback.awayLimitMs(true, true, PrivateLock.LockWhen.AFTER_5))
        assertNull(BackgroundPlayback.awayLimitMs(false, true, PrivateLock.LockWhen.AFTER_5))
        assertNull(BackgroundPlayback.awayLimitMs(true, false, PrivateLock.LockWhen.AFTER_5))
        // These lock at the moment Mack is left or the screen goes off, which stops the sound then.
        assertNull(BackgroundPlayback.awayLimitMs(true, true, PrivateLock.LockWhen.LEAVE))
        assertNull(BackgroundPlayback.awayLimitMs(true, true, PrivateLock.LockWhen.SCREEN_OFF))
    }

    @Test fun releasedTenMinutesAfterAPauseAndAtTheLockTime() {
        val ten = BackgroundPlayback.RELEASE_AFTER_PAUSE_MS
        assertEquals(600_000L, ten)
        assertEquals(Due.NOTHING, BackgroundPlayback.due(10_000_000, null, 0, null))
        assertEquals(Due.NOTHING, BackgroundPlayback.due(1000 + ten - 1, 1000, 0, null))
        assertEquals(Due.PAUSED_TOO_LONG, BackgroundPlayback.due(1000 + ten, 1000, null, null))
        assertEquals(Due.LOCK, BackgroundPlayback.due(60_000, null, 0, 60_000))
        assertEquals(Due.NOTHING, BackgroundPlayback.due(60_000, null, null, 60_000))
    }
}
