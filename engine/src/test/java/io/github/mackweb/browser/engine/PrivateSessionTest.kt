package io.github.mackweb.browser.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator

class PrivateSessionTest {
    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val session = SavedPrivateSession(
        "default", 1,
        listOf(
            SavedPrivateTab("https://a.example/x", "A", 0, pinned = true),
            SavedPrivateTab("about:blank", "पेज\n\t🔒", 3, muted = true, workspace = "Work", groupName = "G", groupColor = 2),
            SavedPrivateTab("https://long.example/" + "q".repeat(100_000), ""),
        ),
    )

    private val stay = PrivateLock.OnClose.KEEP_SIGNED_IN
    private val out = PrivateLock.OnClose.KEEP_SIGNED_OUT
    private val clean = PrivateLock.OnClose.DELETE

    @Test fun savedOnlyWithTheLockOnOutsideGuestWithSeparateProfiles() {
        assertEquals(PrivateSession.Action.SAVE, PrivateSession.action(lockOn = true, guest = false, multiProfile = true, privateTabs = 1, onClose = stay))
        assertEquals(PrivateSession.Action.SAVE, PrivateSession.action(true, false, true, 1, out))
        assertEquals(PrivateSession.Action.DELETE, PrivateSession.action(true, false, true, 1, clean))
        assertEquals(PrivateSession.Action.DELETE, PrivateSession.action(false, false, true, 1, stay))  // lock off
        assertEquals(PrivateSession.Action.DELETE, PrivateSession.action(true, true, true, 1, stay))    // Guest never saves
        assertEquals(PrivateSession.Action.DELETE, PrivateSession.action(true, false, false, 1, stay))  // shared cookie store
        assertEquals(PrivateSession.Action.DELETE, PrivateSession.action(true, false, true, 0, stay))   // the last tab closed
    }

    @Test fun signInsSurviveAStartOnlyWhenTheUserChoseThat() {
        assertTrue(PrivateSession.keepsData(lockOn = true, multiProfile = true, savedExists = true, onClose = stay))
        assertFalse(PrivateSession.keepsData(true, true, true, out))
        assertFalse(PrivateSession.keepsData(true, true, true, clean))
        assertFalse(PrivateSession.keepsData(false, true, true, stay))   // a crash with the lock off leaves nothing
        assertFalse(PrivateSession.keepsData(true, true, false, stay))
        assertFalse(PrivateSession.keepsData(true, false, true, stay))
    }

    @Test fun restoredOnlyForItsOwnProfileAndAChoiceThatKeepsTabs() {
        assertTrue(PrivateSession.restores(true, false, true, "default", "default", stay))
        assertTrue(PrivateSession.restores(true, false, true, "default", "default", out))
        assertFalse(PrivateSession.restores(true, false, true, "default", "default", clean))
        assertFalse(PrivateSession.restores(true, false, true, "default", "p2", stay))
        assertFalse(PrivateSession.restores(true, true, true, "default", "default", stay))
        assertFalse(PrivateSession.restores(false, false, true, "default", "default", stay))
        assertFalse(PrivateSession.restores(true, false, false, "default", "default", stay))
    }

    @Test fun noChoiceKeepsNothingAndOnlyAStricterOneRemovesAtOnce() {
        assertNull(PrivateLock.OnClose.chosen(null))
        assertNull(PrivateLock.OnClose.chosen("junk"))
        assertEquals(clean, PrivateLock.OnClose.of(null))
        for (c in PrivateLock.OnClose.entries) assertEquals(c, PrivateLock.OnClose.chosen(c.name))
        assertTrue(out.stricterThan(stay)); assertTrue(clean.stricterThan(out)); assertTrue(clean.stricterThan(stay))
        assertFalse(stay.stricterThan(clean)); assertFalse(out.stricterThan(out))
    }

    @Test fun afterLockingTheMostRecentlyUsedNormalTabShows() {
        assertEquals(2, PrivateSession.tabAfterLock(recentFirst = listOf(9, 2, 1), normal = listOf(1, 2)))
        assertEquals(3, PrivateSession.tabAfterLock(listOf(9), listOf(1, 3)))  // never used in this run: the last one
        assertNull(PrivateSession.tabAfterLock(listOf(9), emptyList<Int>()))   // none: a new Start Page
    }

    @Test fun theListSurvivesAWriteAndARead() {
        assertEquals(session, PrivateSession.decode(PrivateSession.encode(session)))
        assertEquals(SavedPrivateSession("p", 0, emptyList()), PrivateSession.decode(PrivateSession.encode(SavedPrivateSession("p", 0, emptyList()))))
    }

    @Test fun damagedBytesDecodeToNothing() {
        val good = PrivateSession.encode(session)
        assertNull(PrivateSession.decode(ByteArray(0)))
        assertNull(PrivateSession.decode(byteArrayOf(9, 0, 0)))
        assertNull(PrivateSession.decode(good.copyOf(good.size - 1)))
        assertNull(PrivateSession.decode(good + 0))
    }

    @Test fun sealedBytesHideTheAddressesAndOpenOnlyUnchangedWithTheirKey() {
        val k = key()
        val plain = PrivateSession.encode(session)
        val a = PrivateSession.seal(plain, k)
        val b = PrivateSession.seal(plain, k)
        assertNotEquals(a.toList(), b.toList())  // a fresh IV each time
        assertFalse(String(a, Charsets.ISO_8859_1).contains("a.example"))
        assertArrayEquals(plain, PrivateSession.open(a, k))
        assertNull(PrivateSession.open(a, key()))
        assertNull(PrivateSession.open(a.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }, k))
        assertNull(PrivateSession.open(a.copyOf(10), k))
        assertNull(PrivateSession.open(ByteArray(0), k))
    }

    @Test fun leavingLocksOnlyWithTheDefaultChoice() {
        val all = PrivateLock.LockWhen.entries
        assertEquals(listOf(PrivateLock.LockWhen.LEAVE), all.filter { PrivateLock.locksOnLeaving(it) })
        assertEquals(listOf(PrivateLock.LockWhen.LEAVE, PrivateLock.LockWhen.SCREEN_OFF), all.filter { PrivateLock.locksOnScreenOff(it) })
        assertEquals(listOf(0, 0, 1, 5, 15), all.map { it.minutes })
    }

    @Test fun theChoiceDefaultsToLeavingAndIsReadByName() {
        assertEquals(PrivateLock.LockWhen.LEAVE, PrivateLock.LockWhen.of(null))
        assertEquals(PrivateLock.LockWhen.LEAVE, PrivateLock.LockWhen.of("junk"))
        for (w in PrivateLock.LockWhen.entries) assertEquals(w, PrivateLock.LockWhen.of(w.name))
    }

    @Test fun minutesAwayDecideOnTheWayBack() {
        val five = PrivateLock.LockWhen.AFTER_5
        assertFalse(PrivateLock.locksOnReturn(five, 0))
        assertFalse(PrivateLock.locksOnReturn(five, 299_999))
        assertTrue(PrivateLock.locksOnReturn(five, 300_000))
        assertTrue(PrivateLock.locksOnReturn(five, -1))
        assertFalse(PrivateLock.locksOnReturn(PrivateLock.LockWhen.SCREEN_OFF, Long.MAX_VALUE))
        assertFalse(PrivateLock.locksOnReturn(PrivateLock.LockWhen.LEAVE, Long.MAX_VALUE))
    }

    @Test fun anAbandonedOwnScreenLocksUnlessOnlyTheScreenMatters() {
        assertEquals(listOf(PrivateLock.LockWhen.SCREEN_OFF), PrivateLock.LockWhen.entries.filterNot { PrivateLock.locksOnLateReturn(it) })
    }

    @Test fun aRestoredSessionStartsLocked() {
        val s = PrivateLock.Session()
        s.onRestored(0); assertFalse(s.locked)
        s.onRestored(2); assertTrue(s.locked); assertTrue(s.asksBeforeNewPrivateTab)
        s.onTabs(2, dataLeft = true); assertTrue(s.locked)
        s.onUnlocked(); assertFalse(s.locked)
    }

    private fun aes() = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val one = SavedPrivateSession("default", 0, listOf(SavedPrivateTab("https://example.org/", "Example")))

    @Test fun aReadErrorIsNotTakenForBadData() {
        val key = aes()
        val sealed = PrivateSession.seal(PrivateSession.encode(one), key)
        assertEquals(PrivateSession.Load.Loaded(one), PrivateSession.load({ sealed }, { key }))
        assertEquals(PrivateSession.Load.Unavailable, PrivateSession.load({ throw java.io.IOException() }, { key }))
        assertEquals(PrivateSession.Load.Unavailable, PrivateSession.load({ sealed }, { throw java.security.KeyStoreException() }))
    }

    @Test fun aLostKeyOrChangedFileIsCorrupt() {
        val key = aes()
        val sealed = PrivateSession.seal(PrivateSession.encode(one), key)
        val changed = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertEquals(PrivateSession.Load.Corrupt, PrivateSession.load({ sealed }, { null }))
        assertEquals(PrivateSession.Load.Corrupt, PrivateSession.load({ changed }, { key }))
        assertEquals(PrivateSession.Load.Corrupt, PrivateSession.load({ sealed }, { aes() }))
        assertEquals(PrivateSession.Load.Corrupt, PrivateSession.load({ ByteArray(0) }, { key }))
        assertEquals(PrivateSession.Load.Corrupt, PrivateSession.load({ PrivateSession.seal(byteArrayOf(9), key) }, { key }))
    }

    @Test fun restoredTabsKeepTheirPlacesAndPinnedOrder() {
        // was: [1 private pinned, 2 pinned, 3, 4 private, 5]
        assertEquals(listOf(1, 2, 3, 4, 5), PrivateSession.restoreOrder(listOf(2, 3, 5), listOf(4 to 3, 1 to 0), setOf(1, 2)))
        // past the tab limit nothing is dropped, and a place beyond the end goes last
        assertEquals((1..20).toList(), PrivateSession.restoreOrder((1..12).toList(), (13..20).map { it to 99 }, emptySet()))
    }

    @Test fun eachProfileHasItsOwnPrivateProfile() {
        assertTrue(Profiles.isPrivate(Profiles.PRIVATE))
        assertTrue(Profiles.isPrivate(Profiles.privateFor("default")))
        assertTrue(TabRequest(profile = Profiles.privateFor("p_work")).isPrivate)
        assertNotEquals(Profiles.privateFor("default"), Profiles.PRIVATE)
        assertNotEquals(Profiles.privateFor("default"), Profiles.privateFor("p_work"))
        assertFalse(Profiles.isPrivate("p_private"))
        assertFalse(Profiles.isPrivate(Profiles.DEFAULT))
    }

    @Test fun beforeAndroid13TheWindowStaysSecureWhilePrivateTabsAreUnlocked() {
        val s = PrivateLock.Session()
        assertFalse(s.secureWindow(true, false, false, false, 1))
        assertTrue(s.secureWindow(true, false, false, false, 1, recentsByFlag = true))
        assertFalse(s.secureWindow(true, false, false, false, 0, recentsByFlag = true))
        assertFalse(s.secureWindow(false, false, false, false, 1, recentsByFlag = true))
        assertFalse(s.secureWindow(true, false, false, false, 1, sharing = true, recentsByFlag = true))
    }

    @Test fun thePrivateAreaAsksForThePasscodeUnlessTheTabsWereJustUnlocked() {
        assertFalse(PrivateLock.asksPasscode(on = false, locked = false, privateTabs = 0, inArea = false))
        assertTrue(PrivateLock.asksPasscode(on = true, locked = true, privateTabs = 2, inArea = true))
        assertFalse(PrivateLock.asksPasscode(on = true, locked = false, privateTabs = 2, inArea = false))
        // no private tab: nothing is locked, yet the settings must not be open to whoever taps
        assertTrue(PrivateLock.asksPasscode(on = true, locked = false, privateTabs = 0, inArea = false))
        assertFalse(PrivateLock.asksPasscode(on = true, locked = false, privateTabs = 0, inArea = true))
    }

    @Test fun whatSettingsSaysAboutPrivateTabsTellsNothingAboutTheLock() {
        for (word in listOf("lock", "passcode", "fingerprint", "face", "delete", "sign")) {
            assertFalse((PrivateLock.AREA_TITLE + " " + PrivateLock.AREA_NOTE).lowercase().contains(word))
        }
    }
}
