package io.github.mackweb.browser.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class DeviceSyncTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 100 * day

    private fun device(id: String, vararg outbox: SentTab) = DevicePayload(id, id, now, emptyList(), outbox.toList())
    private fun sent(id: String, to: String, time: Long = now, url: String = "https://a.example/") = SentTab(id, to, id, url, time)

    @Test fun privateTabsAreNeverShared() {
        val got = DeviceSyncRules.tabs(listOf(OpenPage("secret", "https://secret.example/", true), OpenPage("a", "https://a.example/", false)))
        assertEquals(listOf("https://a.example/"), got.map { it.url })
    }

    @Test fun onlyWebAddressesTravel() {
        for (bad in listOf("mack://settings", "javascript:alert(1)", "file:///data/x", "about:blank", "data:text/html,x", "https://", "")) assertNull(bad, DeviceSyncRules.cleanUrl(bad))
        assertEquals("https://a.example/x?y=1#z", DeviceSyncRules.cleanUrl("https://a.example/x?y=1#z"))
        assertNull(DeviceSyncRules.cleanUrl("https://a.example/" + "x".repeat(DeviceSyncRules.MAX_URL)))
    }

    @Test fun passwordsInAnAddressAreDropped() {
        assertEquals("https://host.example/p", DeviceSyncRules.cleanUrl("https://bob:hunter2@host.example/p"))
        assertEquals("http://host.example", DeviceSyncRules.cleanUrl("http://a@b@host.example"))
        assertEquals("https://host.example/a@b", DeviceSyncRules.cleanUrl("https://host.example/a@b"))
    }

    @Test fun historyKeepsTheNewestFiveHundred() {
        val h = (0 until 600).map { SyncPage("t$it", "https://a.example/$it", (600 - it).toLong()) }
        val got = DeviceSyncRules.history(h)
        assertEquals(DeviceSyncRules.MAX_HISTORY, got.size)
        assertEquals("https://a.example/0", got.first().url)
    }

    @Test fun sentTabsReachOnlyTheirDeviceOnce() {
        val others = listOf(device("b", sent("1", "me"), sent("2", "c")), device("c", sent("3", "me", now - day)), device("me", sent("4", "me")))
        assertEquals(listOf("3", "1"), DeviceSyncRules.incoming(others, "me", emptyMap(), now).map { it.second.id })
        assertEquals(listOf("3"), DeviceSyncRules.incoming(others, "me", mapOf("1" to now), now).map { it.second.id })
    }

    @Test fun sentTabsExpireAfterSevenDaysAndSeenIdsWithThem() {
        val old = sent("1", "me", now - DeviceSyncRules.KEEP_MS - 1)
        assertEquals(0, DeviceSyncRules.incoming(listOf(device("b", old)), "me", emptyMap(), now).size)
        assertEquals(emptyList<SentTab>(), DeviceSyncRules.outbox(listOf(old), now))
        assertEquals(setOf("2"), DeviceSyncRules.pruneSeen(mapOf("1" to old.time, "2" to now - DeviceSyncRules.KEEP_MS), now).keys)
    }

    @Test fun aHostileAddressIsNotDelivered() {
        val box = device("b", sent("1", "me", url = "mack://settings"), sent("2", "me", url = "javascript:x"))
        assertEquals(0, DeviceSyncRules.incoming(listOf(box), "me", emptyMap(), now).size)
    }

    @Test fun sendRefusesWhatMayNotTravelAndCapsTheOutbox() {
        assertNull(DeviceSyncRules.send(emptyList(), "b", "t", "mack://history", now))
        var box = emptyList<SentTab>()
        repeat(DeviceSyncRules.MAX_OUTBOX + 5) { box = DeviceSyncRules.send(box, "b", "t", "https://a.example/$it", now, "$it")!! }
        assertEquals(DeviceSyncRules.MAX_OUTBOX, box.size)
        assertEquals("5", box.first().id)
    }

    @Test fun fileNames() {
        val id = DeviceSyncRules.randomId()
        assertEquals(id, DeviceSyncRules.deviceIdOf(DeviceSyncRules.fileName(id)))
        assertNull(DeviceSyncRules.deviceIdOf("mack-sync-v2.json"))
        assertNull(DeviceSyncRules.deviceIdOf(DeviceSyncRules.KEY_FILE))
    }

    @Test fun onlyTheRightPassphraseUnlocks() {
        val (file, key) = DeviceSyncCrypto.create("correct horse".toCharArray(), PasscodeHash.MIN_ITERATIONS)
        assertArrayEquals(key, DeviceSyncCrypto.unlock("correct horse".toCharArray(), file))
        assertNull(DeviceSyncCrypto.unlock("correct horsf".toCharArray(), file))
        assertNull(DeviceSyncCrypto.unlock("correct horse".toCharArray(), DeviceSyncCrypto.KeyFile(file.salt, 1, file.check)))
    }

    @Test fun sealedFilesCannotBeChangedOrRenamed() {
        val key = ByteArray(32) { 7 }
        val plain = "tabs".toByteArray()
        val sealed = DeviceSyncCrypto.seal(key, "mack-dev-a.json", plain)
        assertArrayEquals(plain, DeviceSyncCrypto.open(key, "mack-dev-a.json", sealed))
        assertNull(DeviceSyncCrypto.open(key, "mack-dev-b.json", sealed))
        assertNull(DeviceSyncCrypto.open(ByteArray(32), "mack-dev-a.json", sealed))
        assertNull(DeviceSyncCrypto.open(key, "mack-dev-a.json", sealed.copyOf().also { it[it.size - 1] = (it.last() + 1).toByte() }))
        assertNull(DeviceSyncCrypto.open(key, "mack-dev-a.json", sealed.copyOf(10)))
        assertNotNull(sealed)
    }

    // ---- an upload that waits follows what was deleted

    private fun page(host: String, time: Long = 0) = SyncPage(host, "https://$host/", time)
    private fun waiting(tabs: List<SyncPage>, history: List<SyncPage>?) = DevicePayload("aaaaaaaaaaaaaaaa", "Phone", 1, tabs, history = history)

    @Test fun oneDeletedVisitLeavesAloneWhatElseWaits() {
        val p = waiting(listOf(page("a.example"), page("b.example")), listOf(page("a.example", 2), page("b.example", 3), page("a.example", 4)))
        val got = DeviceSyncRules.without(p, HistoryRemoval.Visit("https://bob:pw@a.example/", 2))!!
        assertEquals(listOf(page("b.example")), got.tabs)
        assertEquals(listOf(page("b.example", 3), page("a.example", 4)), got.history)
        assertSame(p, DeviceSyncRules.without(p, HistoryRemoval.Visit("https://c.example/", 2)))
    }

    @Test fun aForgottenSiteLeavesTabsAndHistory() {
        val p = waiting(listOf(page("mail.a.example"), page("b.example")), listOf(page("a.example", 2), page("b.example", 3)))
        val got = DeviceSyncRules.without(p, HistoryRemoval.Addresses { SiteForget.coversUrl("a.example", it) })!!
        assertEquals(listOf(page("b.example")), got.tabs); assertEquals(listOf(page("b.example", 3)), got.history)
    }

    @Test fun aDeletionNeverTurnsIntoAnEmptyHistoryUpload() {
        val p = waiting(listOf(page("a.example")), listOf(page("a.example", 2)))
        assertNull(DeviceSyncRules.without(p, HistoryRemoval.Visit("https://a.example/", 2)))
        assertNull(DeviceSyncRules.without(p, HistoryRemoval.Addresses { true }))
        assertNull(DeviceSyncRules.without(p, HistoryRemoval.Since(10, 5)))
        // With history off there is nothing to wipe: the tabs that are left still go.
        assertEquals(emptyList<SyncPage>(), DeviceSyncRules.without(waiting(listOf(page("a.example")), null), HistoryRemoval.Addresses { true })!!.tabs)
    }

    @Test fun aClearedRangeTakesOnlyItsVisitsAndAllOfHistoryIsStillEmptied() {
        val p = waiting(listOf(page("a.example")), listOf(page("a.example", 100), page("b.example", 10)))
        val got = DeviceSyncRules.without(p, HistoryRemoval.Since(windowMs = 50, now = 120))!!
        assertEquals(listOf(page("b.example", 10)), got.history); assertEquals(p.tabs, got.tabs)
        assertEquals(emptyList<SyncPage>(), DeviceSyncRules.without(p, HistoryRemoval.All)!!.history)
    }
}
