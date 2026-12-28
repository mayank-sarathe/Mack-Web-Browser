package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.DevicePayload
import io.github.mackweb.browser.engine.DeviceSyncCrypto
import io.github.mackweb.browser.engine.DeviceSyncRules
import io.github.mackweb.browser.engine.HistoryRemoval
import io.github.mackweb.browser.engine.PasscodeHash
import io.github.mackweb.browser.engine.SyncPage
import io.github.mackweb.browser.engine.SyncRetryPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class PendingUploadsTest {
    private class FakeDrive : DeviceRemote {
        val files = LinkedHashMap<String, String>()
        /** Set to make every call fail: offline, or an HTTP answer. */
        var failure: Exception? = null
        private fun check() { failure?.let { throw it } }
        override fun list(token: String): List<DriveFile> { check(); return files.keys.map { DriveFile(it, it) } }
        override fun read(token: String, id: String): String { check(); return files.getValue(id) }
        override fun write(token: String, name: String, data: String) { check(); files[name] = data }
        override fun delete(token: String, id: String) { check(); files.remove(id) }
    }

    private val drive = FakeDrive()
    private val prefs = MapPrefs()
    private val queue = DeviceSyncQueue(prefs)
    private var now = 1_000_000_000L
    private var signedIn = true
    private val uploads = PendingUploads(queue, drive, { now }) { _, _ -> signedIn }
    private val made = DeviceSyncCrypto.create("a long passphrase".toCharArray(), PasscodeHash.MIN_ITERATIONS)
    private val salt = Base64.getEncoder().encodeToString(made.first.salt)
    private val key = made.second
    private val device = "aaaaaaaaaaaaaaaa"
    private val file = DeviceSyncRules.fileName(device)

    private fun setUp() {
        DeviceRounds.create(drive, "token", made.first)
        prefs.edit().putString("p.email", "me@example.com").putString("p.salt", salt).putString("p.key", "wrapped").apply()
    }

    private fun payload(url: String, history: List<SyncPage>? = null) = DevicePayload(device, "Phone", now, listOf(SyncPage("t", url)), history = history)
    private fun put(url: String, history: List<SyncPage>? = null) = queue.put("p", "me@example.com", salt, payload(url, history), key, now)
    private fun inDrive() = DeviceCodec.open(drive.files.getValue(file), file, key)!!
    private fun attempt() = uploads.due().forEach { uploads.send(it.profile, "token") }

    @Test fun whatWaitsIsSealedAndGoesUpOnceTheNetworkIsBack() {
        setUp(); put("https://one.example/")
        assertFalse(prefs.map.values.joinToString().contains("one.example"))
        drive.failure = java.io.IOException("offline")
        attempt()
        assertEquals(1, queue.get("p")!!.tries)
        drive.failure = null
        attempt()
        assertEquals(listOf("https://one.example/"), inDrive().tabs.map { it.url })
        assertTrue(queue.isEmpty)
        assertEquals(DeviceCodec.digest(payload("https://one.example/")), prefs.getString("p.digest", ""))
        assertEquals(now, prefs.getLong("p.last", 0))
    }

    @Test fun itGivesUpAfterTheLastTry() {
        setUp(); put("https://one.example/")
        drive.failure = SyncException(503, "busy")
        repeat(SyncRetryPolicy.MAX_TRIES) { assertNotNull("try $it", queue.get("p")); attempt() }
        assertTrue(queue.isEmpty)
    }

    @Test fun aRefusedSignInEndsItAtOnce() {
        setUp(); put("https://one.example/")
        drive.failure = SyncException(401, "no")
        attempt()
        assertTrue(queue.isEmpty)
    }

    @Test fun oldSignedOutOrTurnedOffIsThrownAway() {
        setUp(); put("https://one.example/")
        now += SyncRetryPolicy.MAX_AGE_MS + 1
        assertTrue(uploads.due().isEmpty()); assertTrue(queue.isEmpty)
        put("https://one.example/"); signedIn = false
        assertTrue(uploads.due().isEmpty()); assertTrue(queue.isEmpty)
        signedIn = true; put("https://one.example/"); prefs.edit().remove("p.key").apply()
        assertTrue(uploads.due().isEmpty()); assertTrue(queue.isEmpty)
        assertNull(drive.files[file])
    }

    @Test fun dataDeletedElsewhereIsNeverWrittenTo() {
        setUp(); put("https://one.example/")
        DeviceRounds.deleteAll(drive, "token")
        attempt()
        assertTrue(drive.files.isEmpty()); assertTrue(queue.isEmpty)
    }

    @Test fun anOlderListNeverReplacesANewerUpload() {
        setUp(); put("https://old.example/")
        val mark = queue.mark("p")
        queue.settled("p", mark) // the app's own sync, built after the queued list, got through
        attempt()
        assertNull(drive.files[file])
    }

    @Test fun aListQueuedWhileASyncWasOnItsWayStays() {
        setUp(); put("https://old.example/")
        val mark = queue.mark("p")
        put("https://new.example/")
        queue.settled("p", mark)
        attempt()
        assertEquals(listOf("https://new.example/"), inDrive().tabs.map { it.url })
    }

    @Test fun turningSyncOffWhileTryingWritesNothingBack() {
        setUp(); put("https://one.example/")
        val p = uploads.due().single()
        queue.forget("p")
        uploads.send("p", "token")
        uploads.settle(p, SyncRetryPolicy.Outcome.SENT)
        assertTrue(prefs.map.keys.none { it.startsWith("p.") })
        assertNull(drive.files[file])
    }

    @Test fun clearedHistoryLeavesWhatWaits() {
        setUp(); put("https://one.example/", history = listOf(SyncPage("h", "https://hist.example/", 5)))
        queue.follow("p", HistoryRemoval.All) { key }
        attempt()
        assertEquals(listOf("https://one.example/"), inDrive().tabs.map { it.url })
        assertEquals(emptyList<SyncPage>(), inDrive().history)
    }

    @Test fun withoutTheKeyAListWithHistoryIsDroppedWhole() {
        setUp(); put("https://one.example/", history = emptyList())
        queue.follow("p", HistoryRemoval.All) { null }
        assertTrue(queue.isEmpty)
    }

    @Test fun oneDeletedEntryLeavesTheRestOfTheWaitingHistory() {
        setUp(); put("https://one.example/", history = listOf(SyncPage("g", "https://gone.example/", 5), SyncPage("k", "https://kept.example/", 6)))
        queue.follow("p", HistoryRemoval.Visit("https://gone.example/", 5)) { key }
        assertEquals(DeviceCodec.digest(DeviceCodec.open(queue.get("p")!!.data, file, key)!!), queue.get("p")!!.digest)
        attempt()
        assertEquals(listOf("https://kept.example/"), inDrive().history!!.map { it.url })
    }

    @Test fun aDeletionThatWouldEmptyTheHistoryDropsTheUpload() {
        setUp(); put("https://one.example/", history = listOf(SyncPage("g", "https://gone.example/", 5)))
        queue.follow("p", HistoryRemoval.Visit("https://gone.example/", 5)) { key }
        assertTrue(queue.isEmpty)
    }

    @Test fun aForgottenSiteLeavesTheWaitingTabsAlsoWithHistoryOff() {
        setUp(); put("https://one.example/")
        queue.follow("other", HistoryRemoval.All) { key }
        queue.follow("p", HistoryRemoval.Since(10, 20)) { null } // tabs are not history: nothing to open
        assertFalse(queue.isEmpty)
        queue.follow("p", HistoryRemoval.Addresses { it.contains("one.example") }) { key }
        attempt()
        assertTrue(inDrive().tabs.isEmpty())
    }
}
