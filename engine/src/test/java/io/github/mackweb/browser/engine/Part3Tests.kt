package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

private const val RULES = "||ads.example.com^\n||tracker.example.net^$" + "third-party\n"

private fun listBody(n: Int = 60, tag: String = "a") = buildString { append("[Adblock Plus 2.0]\n! Title: test $tag\n"); repeat(n) { append("||h$it.$tag.example^\n") } }

class FilterUpdaterTest {
    @get:Rule val tmp = TemporaryFolder()
    private val list = FilterList("t", "Test", "https://lists.example/t.txt", "GPL-3.0", ListTier.CORE, 1000, 1 shl 20, "t.lst")
    private var now = 10_000_000L
    private lateinit var seen: MutableList<Pair<String?, String?>>

    private fun updater(reply: (String, String?, String?) -> HttpReply): FilterUpdater {
        seen = ArrayList()
        return FilterUpdater(tmp.newFolder(), { u, e, lm -> seen += e to lm; reply(u, e, lm) }, { now })
    }
    private fun ok(body: String, etag: String? = "\"v1\"", lm: String? = "Thu, 24 Dec 2026 00:00:00 GMT", url: String = list.url, len: Long = body.length.toLong()) =
        HttpReply(200, url, etag, lm, len, ByteArrayInputStream(body.toByteArray()))

    @Test fun listUrlsMustBeHttps() { assertThrows(IllegalArgumentException::class.java) { list.copy(url = "http://lists.example/t.txt") }; assertTrue(FilterLists.ALL.all { it.url.startsWith("https://") }) }

    @Test fun downloadsAtomicallyAndRecordsEtagAndCounts() {
        val u = updater { _, _, _ -> ok(listBody()) }
        val r = u.update(list)
        assertEquals(UpdateOutcome.UPDATED, r.outcome)
        assertEquals(listBody(), u.downloaded(list)!!.readText())
        val m = u.meta(list)!!
        assertEquals("\"v1\"", m.etag); assertEquals(60, m.rules); assertEquals(now, m.updatedAt)
        assertTrue("no temp files left", u.fileOf(list).parentFile!!.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test fun secondRequestIsConditionalAndA304KeepsTheFile() {
        var n = 0
        val u = updater { _, e, _ -> if (n++ == 0) ok(listBody()) else HttpReply(304, list.url, e, null, 0, null) }
        u.update(list)
        now += 5000
        val r = u.update(list)
        assertEquals(UpdateOutcome.NOT_MODIFIED, r.outcome)
        assertEquals("\"v1\"", seen[1].first); assertEquals("Thu, 24 Dec 2026 00:00:00 GMT", seen[1].second)
        assertEquals(listBody(), u.downloaded(list)!!.readText())
        assertEquals("checked time moves on a 304", now, u.meta(list)!!.checkedAt)
    }

    private fun rejectsAndKeeps(bad: HttpReply, why: String) {
        var first = true
        val u = updater { _, _, _ -> if (first) { first = false; ok(listBody(60, "good")) } else bad }
        u.update(list); now += 5000
        val r = u.update(list)
        assertTrue("$why: ${r.outcome}", r.outcome == UpdateOutcome.REJECTED || r.outcome == UpdateOutcome.FAILED)
        assertEquals("$why must leave the previous valid file", listBody(60, "good"), u.downloaded(list)!!.readText())
        assertTrue(u.fileOf(list).parentFile!!.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test fun htmlErrorPageIsRejected() = rejectsAndKeeps(ok("<!DOCTYPE html><html><body>503 Service Unavailable</body></html>" + "x\n".repeat(40)), "html")
    @Test fun emptyBodyIsRejected() = rejectsAndKeeps(ok(""), "empty")
    @Test fun tinyBodyIsRejected() = rejectsAndKeeps(ok("||a.example^\n"), "tiny")
    @Test fun oversizeByHeaderIsRejected() = rejectsAndKeeps(ok(listBody(), len = (2 shl 20).toLong()), "content-length cap")
    @Test fun oversizeWhileStreamingIsRejected() = rejectsAndKeeps(ok(listBody(60000, "big")), "stream cap")
    @Test fun serverErrorKeepsThePreviousFile() = rejectsAndKeeps(HttpReply(500, list.url, null, null, 0, null), "500")
    @Test fun redirectToPlainHttpIsRejected() = rejectsAndKeeps(ok(listBody(60, "evil"), url = "http://evil.example/t.txt"), "http redirect")

    @Test fun networkFailureKeepsThePreviousFile() {
        var first = true
        val u = updater { _, _, _ -> if (first) { first = false; ok(listBody()) } else throw IOException("offline") }
        u.update(list); now += 5000
        assertEquals(UpdateOutcome.FAILED, u.update(list).outcome)
        assertEquals(listBody(), u.downloaded(list)!!.readText())
    }

    @Test fun failedFirstDownloadLeavesNothingBehind() {
        val u = updater { _, _, _ -> throw IOException("offline") }
        assertEquals(UpdateOutcome.FAILED, u.update(list).outcome)
        assertNull(u.downloaded(list))
    }

    @Test fun refreshIntervalsAreHonouredAndForceOverridesThem() {
        val u = updater { _, _, _ -> ok(listBody()) }
        assertTrue(u.due(list)); u.update(list)
        assertFalse(u.due(list)); assertEquals(UpdateOutcome.SKIPPED, u.update(list).outcome)
        now += 1001; assertTrue(u.due(list))
        assertEquals(UpdateOutcome.UPDATED, u.update(list, force = true).outcome)
    }

    @Test fun quickFixesIsPolledEveryTenHoursAndTheRestEveryFewDays() {
        val h = 3_600_000L
        assertEquals(10 * h, FilterLists.byId(FilterLists.QUICK_FIXES)!!.refreshMs)
        assertTrue(FilterLists.ALL.filter { it.id != FilterLists.QUICK_FIXES }.all { it.refreshMs in (3 * 24 * h)..(7 * 24 * h) })
    }

    @Test fun aBundledListIsNotRedownloadedOnAFreshInstall() {
        val bundledAt = now - 3_600_000L
        val u = FilterUpdater(tmp.newFolder(), { _, _, _ -> ok(listBody()) }, { now }, bundledAt)
        val core = FilterLists.byId("easylist")!!
        assertFalse("bundled copy counts as fetched at build time", u.due(core))
        now += core.refreshMs
        assertTrue(u.due(core))
        assertTrue("a list that is download-only is due at once", u.due(FilterLists.byId("adg-mobile")!!))
    }

    @Test fun autoUpdateOffOrMeteredFetchesNothing() {
        val all = FilterLists.ALL
        assertTrue(UpdatePolicy.dueLists(false, true, all) { true }.isEmpty())
        assertTrue(UpdatePolicy.dueLists(true, false, all) { true }.isEmpty())
        assertEquals(all.size, UpdatePolicy.dueLists(true, true, all) { true }.size)
    }

    @Test fun tiersAreCumulativeAndMaximumIsOptIn() {
        assertTrue(FilterLists.forTier(ListTier.CORE).none { it.tier != ListTier.CORE })
        assertTrue(FilterLists.forTier(ListTier.ENHANCED).none { it.tier == ListTier.MAXIMUM })
        assertEquals("hagezi-pro", FilterLists.forTier(ListTier.MAXIMUM).last().id)
    }

    /** The engine snapshot is keyed by the content of the list inputs: a downloaded update must change the key, an identical one must not. */
    @Test fun aDownloadedListChangesTheSnapshotKey() {
        var body = listBody(60, "v1")
        val u = updater { _, _, _ -> ok(body) }
        val bundled = { _: String -> ByteArrayInputStream("||bundled.example^\n".toByteArray()) as java.io.InputStream }
        fun key() = ShieldCacheKey.compute("adblock-rust 0.14.0", listOf(FilterInputs.choose(u, list, bundled)!!))
        val k0 = key()                                 // bundled copy
        u.update(list); val k1 = key()
        assertNotEquals("switching from the bundled copy to a download", k0, k1)
        assertEquals("same content, same key", k1, key())
        body = listBody(60, "v2"); now += 5000
        u.update(list, force = true); val k2 = key()
        assertNotEquals("a changed list", k1, k2)
        body = listBody(60, "v2"); u.update(list, force = true)
        assertEquals("re-downloading identical content keeps the snapshot", k2, key())
    }
}

class ReplacementTest {
    @Test fun parsesAnAdblockRustRedirectDataUrl() {
        val gif = java.util.Base64.getEncoder().encodeToString(byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x39, 0x61))
        val r = Replacement.fromDataUrl("data:image/gif;base64,$gif")!!
        assertEquals("image/gif", r.mime); assertEquals(6, r.bytes.size); assertEquals('G'.code.toByte(), r.bytes[0])
        assertEquals("application/javascript", Replacement.fromDataUrl("data:application/javascript;base64,KGZ1bmN0aW9uKCl7fSkoKQ==")!!.mime)
    }
    @Test fun refusesAnythingElse() {
        assertNull(Replacement.fromDataUrl(null)); assertNull(Replacement.fromDataUrl("https://x.example/a.js"))
        assertNull(Replacement.fromDataUrl("data:text/html,<b>hi</b>")); assertNull(Replacement.fromDataUrl("data:text/plain;base64,@@@"))
        assertNull(Replacement.fromDataUrl("data:bad mime;base64,AAAA"))
        assertNull(Replacement.fromDataUrl("data:text/plain;base64," + "A".repeat(4 * 1024 * 1024)))
    }
}

class SafeHostsTest {
    @Test fun signInPaymentAndMeetingHostsNeverGetScriptletsOrHiding() {
        for (h in listOf("accounts.google.com", "login.microsoftonline.com", "appleid.apple.com", "checkout.razorpay.com", "api.razorpay.com", "paytm.com", "secure.paytm.com", "phonepe.com",
            "mercury.phonepe.com", "npci.org.in", "www.npci.org.in", "netbanking.hdfcbank.com", "retail.onlinesbi.sbi", "www.icicibank.com", "pay.google.com", "meet.google.com", "teams.microsoft.com"))
            assertTrue(h, SafeHosts.noPageEdits(h))
    }
    @Test fun ordinaryAndLookalikeHostsAreNotExempt() {
        for (h in listOf("www.youtube.com", "m.youtube.com", "www.dailymotion.com", "example.com", "razorpay.com.evil.example", "notpaytm.com", "fakeaccounts.google.com.example.org"))
            assertFalse(h, SafeHosts.noPageEdits(h))
    }
    @Test fun signInAndPaymentPagesAreLeftUntouched() {
        for (h in listOf("accounts.google.com", "ACCOUNTS.GOOGLE.COM", "accounts.youtube.com", "login.live.com", "x.okta.com", "checkout.stripe.com", "paypal.com")) assertTrue(h, SafeHosts.untouched(h))
        for (h in listOf("meet.google.com", "google.com", "myaccounts.google.com.evil.example", "notaccounts.google.com.example", "teams.live.com", "")) assertFalse(h, SafeHosts.untouched(h))
        val g = SafeHosts.guarded("window.x=1")
        assertTrue(g.contains("accounts\\.google\\.com") && g.contains("window.x=1") && g.trimEnd().endsWith("}"))
        assertEquals("accounts.google.com", UrlPolicy.hostOf("https://Accounts.Google.com/v3/signin?x=1")); assertEquals("", UrlPolicy.hostOf("not a url")); assertEquals("", UrlPolicy.hostOf(null))
    }
    @Test fun googleSignInIsAskedForAsTheRealDevice() {
        assertTrue(SafeHosts.needsDeviceIdentity("accounts.google.com")); assertTrue(SafeHosts.needsDeviceIdentity("Accounts.YouTube.com"))
        for (h in listOf("meet.google.com", "mail.google.com", "login.live.com", "accounts.google.com.example", "accounts.google.co.in.evil.example", "xaccounts.google.co.in", "")) assertFalse(h, SafeHosts.needsDeviceIdentity(h))
        for (h in listOf("accounts.google.co.in", "accounts.google.de", "accounts.google.com.au", "ACCOUNTS.GOOGLE.CO.UK")) { assertTrue(h, SafeHosts.needsDeviceIdentity(h)); assertTrue(h, SafeHosts.untouched(h)) }
        assertTrue(SafeHosts.guarded("x").contains("accounts\\.google\\.(?:com?\\.)?[a-z]{2,3}"))
    }
    @Test fun upperCaseHostsAreMatchedToo() { assertTrue(SafeHosts.noPageEdits("ACCOUNTS.GOOGLE.COM")) }
}

class SponsorBlockTest {
    @Test fun isOffByDefault() { assertFalse(SponsorBlock.DEFAULT_ON); assertEquals(setOf("sponsor"), SponsorBlock.DEFAULT_CATEGORIES) }

    @Test fun hashPrefixIsTheFirstFourHexOfSha256() {
        assertEquals("5f6b", SponsorBlock.hashPrefix("dQw4w9WgXcQ"))
        assertEquals(4, SponsorBlock.hashPrefix("abcdefghijk").length)
    }

    @Test fun requestNeverContainsTheVideoId() {
        val u = SponsorBlock.requestUrl("dQw4w9WgXcQ", setOf("sponsor", "intro"))
        assertTrue(u, u.startsWith("https://sponsor.ajay.app/api/skipSegments/5f6b?"))
        assertFalse(u.contains("dQw4w9WgXcQ"))
        assertTrue(u.contains("categories=%5B%22sponsor%22%2C%22intro%22%5D"))
        assertTrue(u.contains("service=YouTube"))
        assertTrue("an empty selection falls back to sponsor", SponsorBlock.requestUrl("dQw4w9WgXcQ", emptySet()).contains("%5B%22sponsor%22%5D"))
    }

    @Test fun videoIdsAreReadFromWatchShortsEmbedAndShortLinks() {
        val id = "dQw4w9WgXcQ"
        assertEquals(id, SponsorBlock.videoIdOf("https://www.youtube.com/watch?v=$id&t=5"))
        assertEquals(id, SponsorBlock.videoIdOf("https://m.youtube.com/watch?feature=share&v=$id"))
        assertEquals(id, SponsorBlock.videoIdOf("https://youtu.be/$id?si=x"))
        assertEquals(id, SponsorBlock.videoIdOf("https://www.youtube.com/shorts/$id"))
        assertEquals(id, SponsorBlock.videoIdOf("https://www.youtube.com/embed/$id"))
        for (u in listOf("https://www.youtube.com/", "https://www.youtube.com/results?search_query=a", "http://www.youtube.com/watch?v=$id", "https://evil.example/watch?v=$id",
            "https://www.youtube.com/watch?v=short", "https://notyoutube.com/watch?v=$id", null)) assertNull(u, SponsorBlock.videoIdOf(u))
    }

    private val json = """[
      {"videoID":"other111111","hash":"5f6b0000","segments":[{"segment":[1,2],"UUID":"x","category":"sponsor","actionType":"skip"}]},
      {"videoID":"dQw4w9WgXcQ","hash":"5f6b1111","segments":[
        {"segment":[60.5,90.25],"UUID":"u1","category":"sponsor","actionType":"skip","videoDuration":212},
        {"segment":[0,10],"UUID":"u2","category":"intro","actionType":"skip"},
        {"segment":[100,110],"UUID":"u3","category":"selfpromo","actionType":"mute"},
        {"segment":[5,5],"UUID":"u4","category":"sponsor","actionType":"skip"},
        {"segment":[-3,4],"UUID":"u5","category":"sponsor","actionType":"skip"},
        {"segment":[20,30],"UUID":"u6","category":"sponsor","actionType":"skip"}]}]"""

    @Test fun matchesOnlyThisVideoTheChosenCategoriesAndSkipActions() {
        val s = SponsorBlock.segmentsFor("dQw4w9WgXcQ", setOf("sponsor"), json)
        assertEquals(listOf("u6", "u1"), s.map { it.uuid })               // sorted by start; mute, empty and negative ranges dropped
        assertEquals(60.5, s[1].start, 0.0); assertEquals(90.25, s[1].end, 0.0)
        assertEquals(listOf("u2", "u6", "u1"), SponsorBlock.segmentsFor("dQw4w9WgXcQ", setOf("sponsor", "intro"), json).map { it.uuid })
        assertTrue(SponsorBlock.segmentsFor("nonexistent", setOf("sponsor"), json).isEmpty())
    }
    @Test fun garbageResponsesGiveNoSegments() {
        for (b in listOf("", "not json", "{}", "[1,2", "{\"a\":1}", "[{\"videoID\":3}]")) assertTrue(b, SponsorBlock.segmentsFor("dQw4w9WgXcQ", setOf("sponsor"), b).isEmpty())
    }
    @Test fun deliverEscapesIntoValidScriptText() {
        val js = SponsorBlock.deliver("dQw4w9WgXcQ", listOf(SponsorBlock.Segment(1.0, 2.5, "sponsor", "a\"b;</script>")))
        assertFalse(js.contains("</script>")); assertTrue(js.contains("u:\"abscript\"") || js.contains("u:\"ab")); assertTrue(js.contains("s:1.0,e:2.5"))
    }
    @Test fun miniJsonReadsNestedValues() {
        val v = MiniJson.parse("""{"a":[1,2.5e1,"x\u0041\n",true,null],"b":{"c":-1}}""") as Map<*, *>
        assertEquals(listOf(1.0, 25.0, "xA\n", true, null), v["a"]); assertEquals(-1.0, (v["b"] as Map<*, *>)["c"])
    }
}
