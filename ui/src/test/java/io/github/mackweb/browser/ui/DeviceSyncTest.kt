package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.DevicePayload
import io.github.mackweb.browser.engine.DeviceSyncCrypto
import io.github.mackweb.browser.engine.DeviceSyncRules
import io.github.mackweb.browser.engine.PasscodeHash
import io.github.mackweb.browser.engine.SentTab
import io.github.mackweb.browser.engine.SyncPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeviceSyncTest {
    private class FakeDrive : DeviceRemote {
        /** Oldest first, as Drive is asked to list. */
        val files = ArrayList<Triple<String, String, String>>()
        val writes = ArrayList<String>()
        val deleted = ArrayList<String>()
        private var next = 0
        override fun list(token: String) = files.map { DriveFile(it.first, it.second) }
        override fun read(token: String, id: String) = files.first { it.first == id }.third
        override fun write(token: String, name: String, data: String) {
            writes += name
            val at = files.indexOfFirst { it.second == name }
            if (at < 0) files += Triple("${next++}", name, data) else files[at] = Triple(files[at].first, name, data)
        }
        override fun delete(token: String, id: String) { deleted += files.first { it.first == id }.second; files.removeAll { it.first == id } }
        fun text() = files.joinToString("\n") { it.third }
    }

    private val drive = FakeDrive()
    private val made = DeviceSyncCrypto.create("a long passphrase".toCharArray(), PasscodeHash.MIN_ITERATIONS)
    private val salt = made.first.salt
    private val key = made.second
    private val now = 1_000_000_000L
    private val a = "aaaaaaaaaaaaaaaa"
    private val b = "bbbbbbbbbbbbbbbb"

    private fun payload(id: String, vararg urls: String, history: List<SyncPage>? = null) =
        DevicePayload(id, "Phone $id", now, urls.map { SyncPage("title of $it", it) }, listOf(SentTab("s-$id", "x", "t", "https://sent.example/", now)), history)

    private fun sync(p: DevicePayload, digest: String = "", uploaded: Long = 0L, at: Long = now) = DeviceRounds.sync(drive, "token", salt, key, p, digest, uploaded, at)

    private fun setUp() = assertTrue(DeviceRounds.create(drive, "token", made.first))

    @Test fun eachDeviceWritesItsOwnFileAndReadsTheOthers() {
        setUp()
        sync(payload(a, "https://one.example/", history = listOf(SyncPage("h", "https://hist.example/", 5))))
        val r = sync(payload(b, "https://two.example/")) as DeviceRounds.Result.Done
        assertEquals(listOf("Phone $a"), r.others.map { it.name })
        assertEquals(listOf("https://one.example/"), r.others[0].tabs.map { it.url })
        assertEquals(listOf("https://hist.example/"), r.others[0].history?.map { it.url })
        assertEquals("s-$a", r.others[0].outbox.single().id)
        assertEquals(setOf(DeviceSyncRules.KEY_FILE, DeviceSyncRules.fileName(a), DeviceSyncRules.fileName(b)), drive.files.map { it.second }.toSet())
    }

    @Test fun nothingReadableIsStoredInDrive() {
        setUp()
        sync(payload(a, "https://one.example/", history = listOf(SyncPage("h", "https://hist.example/", 5))))
        for (secret in listOf("one.example", "hist.example", "sent.example", "Phone", "title of")) assertFalse(secret, drive.text().contains(secret))
    }

    @Test fun historyIsAbsentUnlessSwitchedOn() {
        assertNull(DeviceCodec.parse(DeviceCodec.plain(payload(a, "https://one.example/")))!!.history)
        assertFalse(DeviceCodec.plain(payload(a)).contains("history"))
    }

    @Test fun anUnchangedFileIsNotWrittenAgainWithinADay() {
        setUp()
        val first = sync(payload(a, "https://one.example/")) as DeviceRounds.Result.Done
        assertTrue(first.uploaded)
        assertFalse((sync(payload(a, "https://one.example/"), first.digest, now) as DeviceRounds.Result.Done).uploaded)
        assertTrue((sync(payload(a, "https://two.example/"), first.digest, now) as DeviceRounds.Result.Done).uploaded)
        assertTrue((sync(payload(a, "https://one.example/"), first.digest, now, now + DeviceRounds.REFRESH_MS) as DeviceRounds.Result.Done).uploaded)
    }

    @Test fun deletedOrReplacedDataIsNeverWrittenTo() {
        assertEquals(DeviceRounds.Result.Gone, sync(payload(a)))
        DeviceRounds.create(drive, "token", DeviceSyncCrypto.create("another passphrase".toCharArray(), PasscodeHash.MIN_ITERATIONS).first)
        drive.writes.clear()
        assertEquals(DeviceRounds.Result.Gone, sync(payload(a)))
        assertTrue(drive.writes.isEmpty())
    }

    @Test fun removeOneDeviceOrEverything() {
        setUp()
        sync(payload(a)); sync(payload(b))
        drive.write("token", "mack-sync-v2.json", "bookmarks")
        DeviceRounds.removeDevice(drive, "token", a)
        assertEquals(listOf(DeviceSyncRules.fileName(a)), drive.deleted)
        DeviceRounds.deleteAll(drive, "token")
        assertEquals(DeviceSyncRules.KEY_FILE, drive.deleted[1])
        assertEquals(listOf("mack-sync-v2.json"), drive.files.map { it.second })
    }

    @Test fun aHostileFileCannotPlantOtherAddressesOrPoseAsAnotherDevice() {
        val bad = DevicePayload(a, "x", now, listOf(SyncPage("j", "javascript:alert(1)"), SyncPage("m", "mack://settings"), SyncPage("ok", "https://u:p@ok.example/")))
        val read = DeviceCodec.open(DeviceCodec.seal(bad, key), DeviceSyncRules.fileName(a), key)!!
        assertEquals(listOf("https://ok.example/"), read.tabs.map { it.url })
        assertNull(DeviceCodec.open(DeviceCodec.seal(bad, key), DeviceSyncRules.fileName(b), key))
        assertNull(DeviceCodec.open("not json", DeviceSyncRules.fileName(a), key))
    }

    @Test fun keyFileRoundTrips() {
        val read = DeviceCodec.decodeKey(DeviceCodec.encodeKey(made.first))!!
        assertTrue(DeviceSyncCrypto.unlock("a long passphrase".toCharArray(), read) != null)
        assertNull(DeviceCodec.decodeKey("{}"))
    }

    // ---- wiring ----

    private fun src(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()

    @Test fun privateTabsGuestsAndScreenSharesAreKeptOut() {
        val s = src("DeviceSync.kt")
        assertTrue(s.contains("OpenPage(it.title, it.url, it.isPrivate)"))
        assertTrue(s.contains("if (tab.isPrivate || !enabled"))
        assertTrue(s.contains("takeIf { !profiles.isGuest"))
        assertTrue(s.contains("profiles.isGuest || sharing()) return"))
        assertTrue(src("BrowserTabListener.kt").contains("if (!tab.isPrivate) session.store.addHistory"))
    }

    @Test fun syncRunsOnOpenAndOnLeavingAndIsReachable() {
        assertTrue(src("BrowserView.kt").contains("c.deviceSync.onOpen()"))
        assertTrue(src("BrowserView.kt").contains("c.deviceSync.onLeave()"))
        assertTrue(src("BrowserComponent.kt").contains("pageEntry.moreRows = deviceSync::pageRows"))
        assertTrue(src("BrowserComponent.kt").contains("DevicesPanel(panelEnv"))
        assertTrue(src("SettingsPage.kt").contains("host.deviceSyncView()"))
    }
}
