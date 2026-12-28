package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.SyncRetryPolicy.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRetryPolicyTest {
    private val now = 1_000_000_000L

    @Test fun aFewTriesWithinADay() {
        assertTrue(SyncRetryPolicy.mayTry(now, 0, now))
        assertTrue(SyncRetryPolicy.mayTry(now, SyncRetryPolicy.MAX_TRIES - 1, now))
        assertFalse(SyncRetryPolicy.mayTry(now, SyncRetryPolicy.MAX_TRIES, now))
        assertTrue(SyncRetryPolicy.mayTry(now, 0, now + SyncRetryPolicy.MAX_AGE_MS))
        assertFalse(SyncRetryPolicy.mayTry(now, 0, now + SyncRetryPolicy.MAX_AGE_MS + 1))
    }

    @Test fun aRefusedSignInIsNeverTriedAgain() {
        for (code in listOf(400, 401, 403, 404)) assertEquals("$code", Outcome.REFUSED, SyncRetryPolicy.ofHttp(code))
        for (code in listOf(-1, 408, 429, 500, 502, 503)) assertEquals("$code", Outcome.TEMPORARY, SyncRetryPolicy.ofHttp(code))
    }

    @Test fun onlyTroubleOnTheWayIsWorthAnotherTokenRequest() {
        for (code in listOf(7, 8, 14, 15)) assertEquals("$code", Outcome.TEMPORARY, SyncRetryPolicy.ofGoogleStatus(code))
        for (code in listOf(4, 5, 6, 10, 16)) assertEquals("$code", Outcome.REFUSED, SyncRetryPolicy.ofGoogleStatus(code))
    }
}
