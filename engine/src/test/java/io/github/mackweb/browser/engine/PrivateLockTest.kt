package io.github.mackweb.browser.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateLockTest {
    /** The fewest rounds a record may have: the tests hash with it to stay quick. */
    private val N = PasscodeHash.MIN_ITERATIONS
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // ---- hashing: known answers for PBKDF2-HMAC-SHA256 ("password" / "salt", 32 bytes) ----

    @Test fun knownAnswers() {
        val salt = "salt".toByteArray()
        assertArrayEquals(hex("120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b"), PasscodeHash.derive("password".toCharArray(), salt, 1))
        assertArrayEquals(hex("ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43"), PasscodeHash.derive("password".toCharArray(), salt, 2))
        assertArrayEquals(hex("c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a"), PasscodeHash.derive("password".toCharArray(), salt, 4096))
    }

    @Test fun knownAnswerWithLongInputs() {
        assertArrayEquals(
            hex("348c89dbcbd32b2f32d814b8116e84cf2b17347ebc1800181c4e2a1fb8dd53e1c635518c7dac47e9"),
            PasscodeHash.derive("passwordPASSWORDpassword".toCharArray(), "saltSALTsaltSALTsaltSALTsaltSALTsalt".toByteArray(), 4096, 40),
        )
    }

    @Test fun recordVerifiesOnlyItsPasscode() {
        val record = PasscodeHash.create("2580".toCharArray(), iterations = N)
        assertTrue(PasscodeHash.isValid(record))
        assertTrue(PasscodeHash.verify("2580".toCharArray(), record))
        assertFalse(PasscodeHash.verify("2581".toCharArray(), record))
        assertFalse(PasscodeHash.verify("".toCharArray(), record))
        assertFalse(PasscodeHash.verify("25800".toCharArray(), record))
    }

    @Test fun recordHoldsSaltAndRoundsButNeverThePasscode() {
        val record = PasscodeHash.create("correct horse".toCharArray(), iterations = N)
        val parts = record.split('$')
        assertEquals(listOf("pbkdf2-sha256", "$N"), parts.take(2))
        assertEquals(PasscodeHash.SALT_BYTES, java.util.Base64.getDecoder().decode(parts[2]).size)
        assertEquals(PasscodeHash.HASH_BYTES, java.util.Base64.getDecoder().decode(parts[3]).size)
        assertFalse(record.contains("correct horse"))
    }

    @Test fun saltIsRandomSoTheSamePasscodeGivesDifferentRecords() {
        val a = PasscodeHash.create("2580".toCharArray(), iterations = N)
        val b = PasscodeHash.create("2580".toCharArray(), iterations = N)
        assertNotEquals(a, b)
        assertTrue(PasscodeHash.verify("2580".toCharArray(), a) && PasscodeHash.verify("2580".toCharArray(), b))
    }

    @Test fun unicodePasscodesAreHashedAsUtf8() {
        val record = PasscodeHash.create("पासवर्ड🔒".toCharArray(), iterations = N)
        assertTrue(PasscodeHash.verify("पासवर्ड🔒".toCharArray(), record))
        assertFalse(PasscodeHash.verify("पासवर्ड".toCharArray(), record))
    }

    @Test fun damagedRecordsNeverVerify() {
        val good = PasscodeHash.create("2580".toCharArray(), iterations = N)
        val p = good.split('$')
        for (bad in listOf(null, "", "2580", "md5$1000$${p[2]}$${p[3]}", "${p[0]}$0$${p[2]}$${p[3]}", "${p[0]}$-5$${p[2]}$${p[3]}",
            "${p[0]}$99999999999$${p[2]}$${p[3]}", "${p[0]}$$N$$${p[3]}", "${p[0]}$$N$${p[2]}$", "${p[0]}$$N$!!$${p[3]}", "${good}\$extra")) {
            assertFalse("$bad", PasscodeHash.isValid(bad))
            assertFalse("$bad", PasscodeHash.verify("2580".toCharArray(), bad))
        }
    }

    @Test fun theDefaultIsSlow() { assertTrue(PasscodeHash.ITERATIONS >= 600_000) }

    @Test fun weakRecordsAreRefused() {
        assertTrue(PasscodeHash.MIN_ITERATIONS >= 100_000)
        val salt = ByteArray(PasscodeHash.SALT_BYTES) { it.toByte() }
        for (n in listOf(1, 1000, PasscodeHash.MIN_ITERATIONS - 1)) {
            val weak = PasscodeHash.encode(salt, n, PasscodeHash.derive("2580".toCharArray(), salt, n))
            assertFalse("$n", PasscodeHash.isValid(weak))
            assertFalse("$n", PasscodeHash.verify("2580".toCharArray(), weak))
            assertFalse("$n", PasscodeHash.needsRehash(weak))
        }
    }

    @Test fun aRecordWithFewerRoundsThanTodayIsMadeAgainAfterARightPasscode() {
        val old = PasscodeHash.create("2580".toCharArray(), iterations = N)
        assertTrue(PasscodeHash.needsRehash(old))
        assertTrue(PasscodeHash.verify("2580".toCharArray(), old))
        val now = PasscodeHash.create("2580".toCharArray())
        assertEquals(PasscodeHash.ITERATIONS.toString(), now.split('$')[1])
        assertFalse(PasscodeHash.needsRehash(now))
        assertTrue(PasscodeHash.verify("2580".toCharArray(), now))
        assertFalse(PasscodeHash.needsRehash(null)); assertFalse(PasscodeHash.needsRehash("nonsense"))
    }

    // ---- passcode rules ----

    @Test fun passcodeRules() {
        assertEquals(PrivateLock.Problem.TOO_SHORT, PrivateLock.problem("123", "123"))
        assertEquals(PrivateLock.Problem.TOO_SHORT, PrivateLock.problem("", ""))
        assertNull(PrivateLock.problem("1234", "1234"))
        assertNull(PrivateLock.problem("a long pass phrase", "a long pass phrase"))
        assertEquals(PrivateLock.Problem.MISMATCH, PrivateLock.problem("1234", "1235"))
        assertEquals(PrivateLock.Problem.MISMATCH, PrivateLock.problem("1234", "12345"))
        assertEquals(PrivateLock.Problem.MISMATCH, PrivateLock.problem("abcd", "ABCD"))
        assertNull(PrivateLock.problem("x".repeat(PrivateLock.MAX_LENGTH), "x".repeat(PrivateLock.MAX_LENGTH)))
        assertEquals(PrivateLock.Problem.TOO_LONG, PrivateLock.problem("x".repeat(PrivateLock.MAX_LENGTH + 1), "x".repeat(PrivateLock.MAX_LENGTH + 1)))
    }

    // ---- wrong attempts ----

    @Test fun fourWrongTriesAreFreeThenTheWaitsGrow() {
        assertEquals(listOf(0L, 0L, 0L, 0L, 0L), (0..4).map { PrivateLock.waitAfter(it) })
        assertEquals(listOf(30_000L, 60_000L, 300_000L, 900_000L, 3_600_000L, 3_600_000L, 3_600_000L), (5..11).map { PrivateLock.waitAfter(it) })
        assertEquals(3_600_000L, PrivateLock.waitAfter(Int.MAX_VALUE))
    }

    @Test fun attemptsCountAndBlockUntilTheWaitIsOver() {
        var a = PrivateLock.Attempts.NONE
        val now = 1_000_000L
        repeat(4) { a = a.failed(now); assertTrue(a.canTry(now)) }
        assertEquals(0, a.freeLeft)
        a = a.failed(now)
        assertEquals(5, a.failures)
        assertFalse(a.canTry(now))
        assertEquals(30_000L, a.waitMs(now))
        assertFalse(a.canTry(now + 29_999))
        assertTrue(a.canTry(now + 30_000))
        a = a.failed(now + 30_000)
        assertEquals(60_000L, a.waitMs(now + 30_000))
    }

    @Test fun freeTriesLeftCountDown() {
        assertEquals(listOf(4, 3, 2, 1, 0, 0), (0..5).map { PrivateLock.Attempts(it).freeLeft })
    }

    @Test fun theWaitIsNeverLongerThanTheCountEarns() {
        val a = PrivateLock.Attempts(5, retryAtMs = 10_000_000_000L)
        assertEquals(30_000L, a.waitMs(0))
        assertEquals(0L, a.waitMs(10_000_000_001L))
        assertEquals(0L, PrivateLock.Attempts(2, retryAtMs = 10_000_000_000L).waitMs(0)) // free tries never wait, whatever was stored
    }

    @Test fun aRestartBeginsTheWholeWaitAgain() {
        // Seven wrong tries: 5 minutes. 4 minutes were served when the device restarted; its clock since start is back near zero.
        val a = PrivateLock.Attempts(4, bootId = 7).failed(1_000_000, 7).failed(1_030_000, 7).failed(1_090_000, 7)
        assertEquals(7, a.failures)
        assertEquals(60_000L, a.waitMs(1_090_000 + 240_000, boot = 7))
        assertEquals(300_000L, a.waitMs(5_000, boot = 8))            // not 0, though 5 000 is long "before" the stored moment
        assertFalse(a.canTry(999_999_999, boot = 8))                 // and no time since start of another boot can end it
        val b = a.rebased(5_000, 8)
        assertEquals(PrivateLock.Attempts(7, 305_000, 8), b)
        assertEquals(300_000L, b.waitMs(5_000)); assertEquals(1L, b.waitMs(304_999)); assertTrue(b.canTry(305_000))
        assertEquals(b, b.rebased(200_000, 8))                       // the same boot: nothing starts over
    }

    @Test fun aRecordFromBeforeTheBootWasKeptCountsAsAnotherBoot() {
        val legacy = PrivateLock.Attempts(6, retryAtMs = 1_700_000_000_000L, bootId = -1) // a wall-clock time, no boot number
        assertEquals(60_000L, legacy.waitMs(50_000, boot = 3))
        assertEquals(PrivateLock.Attempts(6, 110_000, 3), legacy.rebased(50_000, 3))
    }

    @Test fun freeTriesSurviveARestartWithoutAWait() {
        val a = PrivateLock.Attempts(3, bootId = 1)
        assertTrue(a.canTry(0, boot = 2))
        assertEquals(3, a.rebased(0, 2).failures)
        assertEquals("Wrong passcode. One more try before a wait.", PrivateLock.wrongText(a.rebased(0, 2), 0))
    }

    @Test fun aFailedTryKeepsTheBootItWasMadeIn() {
        assertEquals(PrivateLock.Attempts(5, 1_030_000, 9), PrivateLock.Attempts(4, bootId = 2).failed(1_000_000, 9))
    }

    @Test fun theFailureCountCannotOverflow() {
        val a = PrivateLock.Attempts(Int.MAX_VALUE - 1).failed(0)
        assertTrue(a.failures > 0)
        assertEquals(PrivateLock.MAX_WAIT_MS, a.waitMs(0))
        assertEquals(PrivateLock.MAX_WAIT_MS, a.waitMs(-1_000_000))
    }

    @Test fun messages() {
        assertEquals("1 second", PrivateLock.waitText(1)); assertEquals("30 seconds", PrivateLock.waitText(30_000))
        assertEquals("1 minute", PrivateLock.waitText(60_000)); assertEquals("5 minutes", PrivateLock.waitText(240_001))
        assertEquals("Wrong passcode.", PrivateLock.wrongText(PrivateLock.Attempts(1), 0))
        assertEquals("Wrong passcode. One more try before a wait.", PrivateLock.wrongText(PrivateLock.Attempts(3), 0))
        assertEquals("Wrong passcode. Try again in 30 seconds.", PrivateLock.wrongText(PrivateLock.Attempts(4).failed(0), 0))
    }

    // ---- locked or not ----

    @Test fun startsUnlockedBecausePrivateTabsAreNeverRestored() { assertFalse(PrivateLock.Session().locked) }

    @Test fun leavingLocksOnlyWhenTheLockIsOnAndPrivateTabsExist() {
        assertFalse(PrivateLock.Session().apply { onLeave(enabled = false, guest = false, privateTabs = 2) }.locked)
        assertFalse(PrivateLock.Session().apply { onLeave(enabled = true, guest = false, privateTabs = 0) }.locked)
        assertFalse(PrivateLock.Session().apply { onLeave(enabled = true, guest = true, privateTabs = 2) }.locked)
        assertTrue(PrivateLock.Session().apply { onLeave(enabled = true, guest = false, privateTabs = 1) }.locked)
    }

    @Test fun oneUnlockShowsEveryPrivateTabUntilMackIsLeftAgain() {
        val s = PrivateLock.Session()
        s.onLeave(true, false, 3)
        assertTrue(s.hides(tabIsPrivate = true)); assertTrue(s.asksBeforeNewPrivateTab)
        s.onUnlocked()
        assertFalse(s.hides(true)); assertFalse(s.asksBeforeNewPrivateTab)
        s.onTabs(4)
        assertFalse(s.locked)
        s.onLeave(true, false, 4)
        assertTrue(s.hides(true))
    }

    @Test fun normalTabsAreNeverHidden() {
        val s = PrivateLock.Session().apply { onLeave(true, false, 1) }
        assertFalse(s.hides(tabIsPrivate = false))
    }

    @Test fun closingTheLastPrivateTabEndsTheLock() {
        val s = PrivateLock.Session().apply { onLeave(true, false, 2) }
        s.onTabs(1); assertTrue(s.locked)
        s.onTabs(0); assertFalse(s.locked)
        assertFalse(s.asksBeforeNewPrivateTab)
    }

    @Test fun turningTheLockOffUnlocks() {
        val s = PrivateLock.Session().apply { onLeave(true, false, 2) }
        s.onDisabled()
        assertFalse(s.locked)
    }

    @Test fun windowIsSecureWheneverPrivateContentCouldBeOnScreen() {
        val s = PrivateLock.Session()
        fun secure(enabled: Boolean = true, guest: Boolean = false, front: Boolean = false, grid: Boolean = false, n: Int = 1) = s.secureWindow(enabled, guest, front, grid, n)
        assertTrue(secure(front = true)); assertTrue(secure(grid = true))
        assertFalse(secure()); assertFalse(secure(enabled = false, front = true)); assertFalse(secure(guest = true, front = true)); assertFalse(secure(front = true, n = 0))
        s.onLeave(true, false, 1)
        assertTrue(secure(front = true))      // the lock screen is in front: the flag stays, so nothing flashes in Recents
        assertFalse(secure(grid = true))      // locked thumbnails are blank already
    }

    @Test fun closingPrivateTabsWithoutDeletingTheirDataKeepsTheLock() {
        val s = PrivateLock.Session().apply { onLeave(true, false, 2) }
        s.onTabs(0, dataLeft = true)
        assertTrue(s.locked); assertTrue(s.asksBeforeNewPrivateTab) // a new private tab would see the old cookies: the passcode first
        s.onTabs(0, dataLeft = false)
        assertFalse(s.locked)
    }

    @Test fun dataLeftBehindDoesNotLockAnUnlockedSession() {
        val s = PrivateLock.Session()
        s.onTabs(0, dataLeft = true)
        assertFalse(s.locked)
    }

    // ---- calls and screen shares ----

    @Test fun aLockedTabInACallOrSharingKeepsItsPageRunning() {
        assertTrue(PrivateLock.hidesPage(tabIsPrivate = true, locked = true, inCallOrSharing = false))
        assertFalse(PrivateLock.hidesPage(tabIsPrivate = true, locked = true, inCallOrSharing = true))
        assertFalse(PrivateLock.hidesPage(tabIsPrivate = true, locked = false, inCallOrSharing = false))
        assertFalse(PrivateLock.hidesPage(tabIsPrivate = false, locked = true, inCallOrSharing = false))
        assertFalse(PrivateLock.hidesPage(tabIsPrivate = false, locked = true, inCallOrSharing = true))
    }

    @Test fun theTitleAndPictureOfATabInACallAreStillHidden() {
        val s = PrivateLock.Session().apply { onLeave(true, false, 1) }
        assertTrue(s.hides(tabIsPrivate = true))
        assertFalse(s.hidesPage(tabIsPrivate = true, inCallOrSharing = true))
        assertTrue(s.hidesPage(tabIsPrivate = true, inCallOrSharing = false))  // the call ended: now the page goes too
        s.onUnlocked()
        assertFalse(s.hides(true)); assertFalse(s.hidesPage(true, false))
    }

    @Test fun theUsersOwnScreenShareIsNotBlackedOutWhileUnlocked() {
        val s = PrivateLock.Session()
        assertTrue(s.secureWindow(true, false, privateInFront = true, gridOpen = false, privateTabs = 1, sharing = false))
        assertFalse(s.secureWindow(true, false, privateInFront = true, gridOpen = false, privateTabs = 1, sharing = true))
        assertFalse(s.secureWindow(true, false, privateInFront = false, gridOpen = true, privateTabs = 1, sharing = true))
        s.onLeave(true, false, 1)
        assertTrue(s.secureWindow(true, false, privateInFront = true, gridOpen = false, privateTabs = 1, sharing = true)) // locked: the flag stays, share or not
    }

    @Test fun theShareWarningIsSaidOncePerShare() {
        val s = PrivateLock.Session()
        fun warns(front: Boolean, sharing: Boolean, enabled: Boolean = true, n: Int = 1) = s.warnsShare(enabled, false, front, false, n, sharing)
        assertFalse(warns(front = true, sharing = false))
        assertFalse(warns(front = false, sharing = true))   // sharing, but a normal tab is in front: nothing private shows
        assertTrue(warns(front = true, sharing = true))
        assertFalse(warns(front = true, sharing = true))    // once
        assertFalse(warns(front = false, sharing = true)); assertFalse(warns(front = true, sharing = true))
        assertFalse(warns(front = true, sharing = false))   // the share ended: armed again
        assertTrue(warns(front = true, sharing = true))
    }

    @Test fun noShareWarningWithoutTheLockOrWhileLocked() {
        val off = PrivateLock.Session()
        assertFalse(off.warnsShare(false, false, true, false, 1, true))
        assertFalse(off.warnsShare(true, true, true, false, 1, true))   // Guest
        assertFalse(off.warnsShare(true, false, true, false, 0, true))
        val locked = PrivateLock.Session().apply { onLeave(true, false, 1) }
        assertFalse(locked.warnsShare(true, false, true, false, 1, true)) // the lock screen is what shows
        locked.onUnlocked()
        assertTrue(locked.warnsShare(true, false, true, false, 1, true))  // said when the private tab really shows
    }

    // ---- screens Mack opens itself ----

    private val window = PrivateLock.Away.START_WINDOW_MS
    private val longest = PrivateLock.Away.MAX_AWAY_MS

    @Test fun leavingMackLocks() {
        val a = PrivateLock.Away()
        assertTrue(a.locksOnStop(1_000))
        assertFalse(a.locksOnResume(2_000))
        assertTrue(a.locksOnStop(3_000))
    }

    @Test fun aScreenMackOpenedDoesNotLock() {
        val a = PrivateLock.Away()
        a.started(1_000)
        assertFalse(a.locksOnStop(1_400))       // the file chooser covers Mack
        assertFalse(a.locksOnResult(20_000))    // a file was picked
        assertFalse(a.locksOnResume(20_010))
        assertTrue(a.locksOnStop(30_000))       // the next stop is the user leaving
    }

    @Test fun onlyOneStopIsExcused() {
        val a = PrivateLock.Away()
        a.started(1_000)
        assertFalse(a.locksOnStop(1_400))
        assertTrue(a.locksOnStop(2_000))
        assertFalse(a.locksOnResult(3_000)); assertFalse(a.locksOnResume(3_000))
    }

    @Test fun aStopLongAfterTheScreenOpenedIsTheUserLeaving() {
        val a = PrivateLock.Away()
        a.started(1_000)                        // a question that does not cover Mack, still open
        assertTrue(a.locksOnStop(1_000 + window + 1))
        assertFalse(a.locksOnResult(60_000))
        val b = PrivateLock.Away()
        b.started(1_000)
        assertFalse(b.locksOnStop(1_000 + window))
    }

    @Test fun aClockThatRunsBackwardsLocks() {
        val a = PrivateLock.Away()
        a.started(5_000)
        assertTrue(a.locksOnStop(4_000))
    }

    @Test fun comingBackWithoutAnAnswerLocks() {
        val a = PrivateLock.Away()
        a.started(1_000)
        assertFalse(a.locksOnStop(1_300))
        assertTrue(a.locksOnResume(9_000))      // Mack is in front, the screen it opened never reported: the user went elsewhere
        assertFalse(a.locksOnResult(9_500))     // a late answer changes nothing
        assertTrue(a.locksOnStop(9_600))
    }

    @Test fun anAnswerAfterTooLongLocks() {
        val a = PrivateLock.Away()
        a.started(1_000)
        assertFalse(a.locksOnStop(1_300))
        assertTrue(a.locksOnResult(1_000 + longest + 1))
        val b = PrivateLock.Away()
        b.started(1_000)
        assertFalse(b.locksOnStop(1_300))
        assertFalse(b.locksOnResult(1_000 + longest))
    }

    @Test fun anAnswerFromAScreenThatNeverCoveredMackDoesNotLock() {
        val a = PrivateLock.Away()
        a.started(1_000)
        assertFalse(a.locksOnResume(1_500))                 // nothing stopped: nothing to decide
        assertFalse(a.locksOnResult(1_000 + longest + 1))   // Mack was in front the whole time
    }

    @Test fun aScreenThatDoesNotReportBackIsJudgedByTimeAlone() {
        val a = PrivateLock.Away()
        a.started(1_000, answers = false)       // print
        assertFalse(a.locksOnStop(1_500))
        assertFalse(a.locksOnResume(60_000))
        assertTrue(a.locksOnStop(61_000))       // the allowance is used up
        val b = PrivateLock.Away()
        b.started(1_000, answers = false)
        assertFalse(b.locksOnStop(1_500))
        assertTrue(b.locksOnResume(1_000 + longest + 1))
    }

    @Test fun theScreenGoingDarkEndsTheAllowance() {
        val a = PrivateLock.Away()
        a.started(1_000)
        a.left()
        assertTrue(a.locksOnStop(1_200))
        val b = PrivateLock.Away()
        b.started(1_000)
        assertFalse(b.locksOnStop(1_200))
        b.left()                                // the caller locks at once; nothing is pending afterwards
        assertFalse(b.locksOnResult(2_000)); assertFalse(b.locksOnResume(2_000))
    }

    @Test fun aNewScreenStartsANewAllowance() {
        val a = PrivateLock.Away()
        a.started(1_000)
        assertFalse(a.locksOnStop(1_200)); assertFalse(a.locksOnResult(5_000))
        a.started(6_000)
        assertFalse(a.locksOnStop(6_300)); assertFalse(a.locksOnResult(9_000))
    }

    @Test fun theLockScreenOffersToEndOnlyWhatIsLive() {
        assertTrue(PrivateLock.liveActions(inCall = false, sharing = false).isEmpty())
        assertEquals(listOf(PrivateLock.END_CALL), PrivateLock.liveActions(inCall = true, sharing = false))
        assertEquals(listOf(PrivateLock.STOP_SHARING), PrivateLock.liveActions(inCall = false, sharing = true))
        assertEquals(listOf(PrivateLock.STOP_SHARING, PrivateLock.END_CALL), PrivateLock.liveActions(inCall = true, sharing = true))
        assertTrue(PrivateLock.SETTING_NOTE.contains("Calls and screen shares keep running while locked"))
    }
    @Test fun screenshotsAreBlockedInPrivateTabsWithoutTheLock() {
        val s = PrivateLock.Session()
        fun secure(block: Boolean = true, guest: Boolean = false, front: Boolean = true, grid: Boolean = false, n: Int = 1, sharing: Boolean = false) =
            s.secureWindow(false, guest, front, grid, n, sharing, blockShots = block)
        assertTrue(secure())
        assertTrue(secure(front = false, grid = true))
        assertFalse(secure(front = false))
        assertFalse(secure(n = 0))
        assertFalse(secure(guest = true))
        assertFalse(secure(block = false))
        assertFalse(secure(sharing = true)) // the user's own share is not blacked out
        assertTrue(s.warnsShare(false, false, true, false, 1, true, blockShots = true))
    }

    @Test fun turningTheScreenshotSwitchOffDoesNotUnblockALockedSession() {
        val s = PrivateLock.Session()
        assertTrue(s.secureWindow(true, false, privateInFront = true, gridOpen = false, privateTabs = 1, blockShots = false))
    }
}
