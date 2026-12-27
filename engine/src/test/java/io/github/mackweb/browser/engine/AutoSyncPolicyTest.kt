package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.AutoSyncPolicy.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSyncPolicyTest {
    private val now = 10_000_000_000L
    private fun run(
        lastSuccess: Long = 0, lastAttempt: Long = 0, failures: Int = 0, signedIn: Boolean = true, guest: Boolean = false, inFlight: Boolean = false,
        enabled: Boolean = true, busy: Boolean = false, needsConsent: Boolean = false, reason: Reason = Reason.OPEN,
    ) = AutoSyncPolicy.shouldRun(now, lastSuccess, lastAttempt, failures, signedIn, guest, inFlight, enabled, busy, needsConsent, reason)

    @Test fun runsOnOpenWhenNeverSynced() { assertTrue(run()) }
    @Test fun neverWhenOffSignedOutGuestBusyOrAlreadyRunning() {
        for (r in Reason.entries) {
            assertFalse(run(enabled = false, reason = r)); assertFalse(run(signedIn = false, reason = r)); assertFalse(run(guest = true, reason = r))
            assertFalse(run(inFlight = true, reason = r)); assertFalse(run(busy = true, reason = r))
        }
    }
    @Test fun routineSyncWaitsForTheInterval() {
        assertFalse(run(lastSuccess = now - AutoSyncPolicy.INTERVAL_MS + 1)); assertTrue(run(lastSuccess = now - AutoSyncPolicy.INTERVAL_MS))
        assertFalse("an attempt counts too", run(lastAttempt = now - 1000))
    }
    @Test fun aLocalChangeAndASignInDoNotWaitForTheInterval() {
        assertTrue(run(lastSuccess = now - 1000, reason = Reason.LOCAL_CHANGE)); assertTrue(run(lastSuccess = now - 1000, reason = Reason.SIGN_IN))
    }
    @Test fun googlesPermissionQuestionIsOnlyForASignInOrTheButton() {
        assertFalse(run(needsConsent = true)); assertFalse(run(needsConsent = true, reason = Reason.LOCAL_CHANGE)); assertTrue(run(needsConsent = true, reason = Reason.SIGN_IN))
    }
    @Test fun failuresBackOff() {
        assertEquals(0L, AutoSyncPolicy.backoffMs(0)); assertEquals(60_000L, AutoSyncPolicy.backoffMs(1)); assertEquals(300_000L, AutoSyncPolicy.backoffMs(2))
        assertEquals(1_800_000L, AutoSyncPolicy.backoffMs(3)); assertEquals(21_600_000L, AutoSyncPolicy.backoffMs(4)); assertEquals(21_600_000L, AutoSyncPolicy.backoffMs(99))
        assertFalse(run(failures = 1, lastAttempt = now - 59_000, reason = Reason.LOCAL_CHANGE)); assertTrue(run(failures = 1, lastAttempt = now - 60_000, reason = Reason.LOCAL_CHANGE))
        assertFalse(run(failures = 4, lastAttempt = now - 3_600_000)); assertTrue(run(failures = 4, lastAttempt = now - 21_600_000))
    }
}
