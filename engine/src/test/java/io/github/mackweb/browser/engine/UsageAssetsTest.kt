package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import kotlin.random.Random

class UsageAssetsTest {
    private class Store(override var on: Boolean = true, override var noticed: Boolean = true) : UsageStore {
        override var lastDay: Long? = null
        override var queue = ""
        override var log = ""
    }

    private val noon = LocalDate.parse("2026-12-28").toEpochDay() * 86_400_000 + 43_200_000
    private val state = UsageState(UsageLayout.WIN11, UsageShields.STRICT, privateLock = true, driveSync = false, sponsorBlock = false)
    private fun UsageCounter.plan(now: Long) = plan("2.0.10", 34, 411, state, now, Random(1))
    private fun sendAll(c: UsageCounter, now: Long, ok: Boolean = true): List<String> {
        val urls = ArrayList<String>()
        while (c.sendOne(now) { urls += it; ok }) Unit
        return urls.map { it.removePrefix(UsageAssets.BASE_URL).removeSuffix(".txt") }
    }

    private val first = listOf(
        "daily", "version-2.0.10", "android-13-14", "device-phone", "weekly", "monthly", "first",
        "layout-centered", "shields-strict", "private_lock-on", "drive_sync-off", "sponsorblock-off")

    @Test fun theAddressIsAFileOfTheCountersRelease() = assertEquals(
        "https://github.com/mayank-sarathe/mack-usage-counters/releases/download/usage-counters/daily.txt", UsageAssets.url("daily"))

    @Test fun nothingIsPlannedOrSentWhenOffOrBeforeTheNotice() {
        for (s in listOf(Store(on = false), Store(noticed = false))) {
            val c = UsageCounter(s)
            c.plan(noon)
            assertEquals("", s.queue); assertNull(s.lastDay)
            s.queue = "0 daily"
            assertFalse(c.sendOne(noon) { error("sent") })
            assertNull(c.nextDelay(noon, false, Random(1)))
        }
    }

    @Test fun theFirstDaySendsEveryCounterOnceAndTheNextDayOnlyThePing() {
        val s = Store(); val c = UsageCounter(s)
        c.plan(noon); c.plan(noon + 1000)
        assertTrue(c.pending().all { it.dueMillis - noon in 0..UsageCounts.MAX_DELAY_MS })
        assertEquals(first.sorted(), sendAll(c, noon + UsageCounts.MAX_DELAY_MS).sorted())
        c.plan(noon + 86_400_000)
        assertEquals(listOf("android-13-14", "daily", "device-phone", "version-2.0.10"), sendAll(c, noon + 2 * 86_400_000).sorted())
    }

    @Test fun aFailedSendIsNotRepeated() {
        val s = Store(); val c = UsageCounter(s)
        c.plan(noon)
        assertEquals(first.size, sendAll(c, noon + UsageCounts.MAX_DELAY_MS, ok = false).size)
        assertEquals("", s.queue)
        assertEquals(10, c.recent().size)
        assertTrue(c.recent().all { it.startsWith("2026-12-28 ") && it.endsWith(" failed") })
    }

    @Test fun turningItOffDropsWhatIsWaiting() {
        val s = Store(); val c = UsageCounter(s)
        c.plan(noon); c.setOn(false); c.setOn(true)
        assertEquals(emptyList<String>(), sendAll(c, noon + UsageCounts.MAX_DELAY_MS))
    }

    @Test fun oldCountsAreDroppedAndOverdueOnesAreSpacedOut() {
        val s = Store(); val c = UsageCounter(s)
        c.plan(noon)
        assertTrue(c.nextDelay(noon + 86_400_000, justSent = true, Random(1))!! >= UsageAssets.MIN_GAP_MS)
        assertEquals(0L, c.nextDelay(noon + 86_400_000, justSent = false, Random(1)))
        assertEquals(emptyList<String>(), sendAll(c, noon + 4 * 86_400_000))
    }

    @Test fun everyNameIsInTheToolsList() {
        val listed = File("../tools/usage-counters.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        val pings = listOf(30 to 411, 34 to 800, 35 to 411).flatMap { (sdk, w) -> UsageAssets.ping("2.0.10", sdk, w, 100, null) }
        val answers = (0 until maxOf(UsageLayout.entries.size, UsageShields.entries.size)).flatMap { i ->
            val on = i % 2 == 0
            UsageAssets.answers(UsageState(UsageLayout.entries[i % UsageLayout.entries.size], UsageShields.entries[i % UsageShields.entries.size], on, on, on))
        }
        assertEquals(listed.sorted(), (pings + answers).filterNot { it.startsWith("version-") }.distinct().sorted())
        assertEquals("version-other", UsageAssets.versionCounter("../x"))
    }

    private class Reply(url: URL, private val code: Int, private val location: String?) : HttpURLConnection(url) {
        val sent = HashMap<String, String>()
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getResponseCode() = code
        override fun getHeaderField(name: String) = if (name == "Location") location else null
        override fun getInputStream() = "daily\n".byteInputStream()
        override fun setRequestProperty(key: String, value: String) { sent[key] = value }
    }

    @Test fun theGetFollowsGitHubsRedirectWithNothingButAFixedUserAgent() {
        val asked = ArrayList<Reply>()
        val ok = UsageAssets.get(UsageAssets.url("daily")) { u ->
            (if (u.host == "github.com") Reply(u, 302, "https://release-assets.githubusercontent.com/x") else Reply(u, 200, null)).also { asked += it }
        }
        assertTrue(ok)
        assertEquals(listOf("github.com", "release-assets.githubusercontent.com"), asked.map { it.url.host })
        asked.forEach { assertEquals(mapOf("User-Agent" to "MackWebBrowser-UsageCount", "Accept" to "*/*"), it.sent); assertFalse(it.instanceFollowRedirects) }
    }

    @Test fun theGetNeverLeavesGitHubOrThrows() {
        var opened = 0
        for (bad in listOf("http://github.com/x", "https://example.com/x", "https://githubusercontent.com.example.com/x")) {
            assertFalse(UsageAssets.get(UsageAssets.url("daily")) { u -> opened++; Reply(u, 302, bad) })
        }
        assertEquals("only the first hop each time", 3, opened)
        assertFalse(UsageAssets.get(UsageAssets.url("daily")) { throw IOException("offline") })
        assertFalse(UsageAssets.get(UsageAssets.url("daily")) { u -> Reply(u, 404, null) })
    }
}
