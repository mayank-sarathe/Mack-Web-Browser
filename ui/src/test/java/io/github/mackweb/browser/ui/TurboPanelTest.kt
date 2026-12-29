package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.DownloadStage
import io.github.mackweb.browser.engine.DownloadState
import io.github.mackweb.browser.ui.DownloadsPayload.Item
import io.github.mackweb.browser.ui.DownloadsPayload.Msg
import io.github.mackweb.browser.ui.DownloadsPayload.Verb
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The Start Pages' Turbo downloads panel: the payload it is drawn from, the messages it may send, and the wiring on both sides. */
class TurboPanelTest {
    private val now = 1_800_000_000_000L
    private fun id(minutesAgo: Long) = (now - minutesAgo * 60_000) * 1000 + minutesAgo
    private fun running(m: Long, name: String = "ubuntu.iso", done: Long = 38_400_000, total: Long = 100_000_000, bps: Double = 3_800_000.0, threads: Int = 8, priv: Boolean = false, profile: String = "default") =
        Item(id(m), name, "http", DownloadState.RUNNING, DownloadStage.DOWNLOADING, done, total, bps, threads, null, priv, profile)
    private fun paused(m: Long, error: String? = null, kind: String = "http") = Item(id(m), "video.mp4", kind, DownloadState.PAUSED, DownloadStage.PAUSED, 12_000_000, 100_000_000, error = error)
    private fun done(m: Long, hasFile: Boolean = true) = Item(id(m), "notes.pdf", "http", DownloadState.COMPLETED, DownloadStage.COMPLETED, 2_100_000, 2_100_000, hasFile = hasFile)
    private fun failed(m: Long, error: String?, expired: Boolean = false, kind: String = "http") = Item(id(m), "pack.zip", kind, DownloadState.FAILED, DownloadStage.FAILED, 5, 100, error = error, linkExpired = expired)
    private fun json(items: List<Item>, wifi: Boolean = false, ask: Boolean = true, max: Int = 2) = DownloadsPayload.json(items, wifi, ask, max, now)

    // ---- the payload
    @Test fun aRunningDownloadCarriesRealFiguresAndNoAddress() {
        val j = json(listOf(running(1)))
        val a = j.getJSONArray("active").getJSONObject(0)
        assertEquals(id(1).toString(), a.getString("id")); assertEquals("ubuntu.iso", a.getString("name")); assertEquals("downloading", a.getString("stage"))
        assertEquals(38, a.getInt("pct")); assertEquals(38.4, a.getDouble("fill"), 0.001)
        assertEquals("38.4 MB", a.getString("done")); assertEquals("100 MB", a.getString("total")); assertEquals("3.8 MB/s", a.getString("speed")); assertEquals("16 s left", a.getString("left"))
        assertEquals(8, a.getInt("conns")); assertEquals("[\"pause\",\"cancel\"]", a.getJSONArray("can").toString())
        assertEquals(1, j.getInt("running")); assertEquals(0, j.getInt("paused")); assertEquals(0, j.getJSONArray("recent").length())
        // a page is never handed a web address, a file path or a content URI
        val text = j.toString()
        listOf("http", "content:", "file:", "/storage", "url", "uri", "etag", "\"ua\"").forEach { assertFalse(it, text.contains(it)) }
    }

    @Test fun anUnknownSizeHasNoPercentAndSaysSoFar() {
        val a = json(listOf(running(1, total = -1, done = 12_400_000, threads = 1))).getJSONArray("active").getJSONObject(0)
        assertTrue(a.isNull("pct")); assertTrue(a.isNull("fill")); assertTrue(a.isNull("total")); assertEquals("12.4 MB", a.getString("done")); assertEquals("", a.getString("left")); assertEquals(1, a.getInt("conns"))
    }

    @Test fun waitingForTheNetworkIsItsOwnStageWithTheRealReason() {
        val j = json(listOf(paused(1, "Waiting for Wi-Fi"), paused(2, "Waiting for network"), paused(3)))
        val a = j.getJSONArray("active")
        assertEquals("waiting", a.getJSONObject(0).getString("stage")); assertEquals("Waiting for Wi-Fi", a.getJSONObject(0).getString("note"))
        assertEquals("Waiting for network", a.getJSONObject(1).getString("note"))
        assertEquals("paused", a.getJSONObject(2).getString("stage")); assertEquals("", a.getJSONObject(2).getString("note"))
        assertEquals("", a.getJSONObject(0).getString("speed")); assertEquals(0, a.getJSONObject(0).getInt("conns"))   // nothing moves while it waits
        assertEquals(0, j.getInt("running")); assertEquals(3, j.getInt("paused"))
        assertEquals("[\"resume\",\"cancel\"]", a.getJSONObject(0).getJSONArray("can").toString())
    }

    @Test fun finishedAndFailedGoToRecentWithTheReasonAndTheRightAction() {
        val j = json(listOf(done(4), failed(2, "java.net.SocketException: Connection reset"), failed(9, "HTTP 403", expired = true), done(30, hasFile = false),
            Item(id(50), "x.bin", "http", DownloadState.CANCELED, DownloadStage.CANCELED, 0, 10)))
        val r = j.getJSONArray("recent"); assertEquals(4, r.length()); assertEquals(0, j.getJSONArray("active").length())   // a canceled download is not listed
        val f = r.getJSONObject(0); assertEquals("failed", f.getString("stage")); assertEquals("Connection lost", f.getString("note")); assertEquals("[\"retry\"]", f.getJSONArray("can").toString())
        val d = r.getJSONObject(1); assertEquals("done", d.getString("stage")); assertEquals("2.10 MB", d.getString("size")); assertEquals("[\"open\"]", d.getJSONArray("can").toString()); assertEquals(now - 4 * 60_000, d.getLong("at"))
        val e = r.getJSONObject(2); assertEquals("Link expired", e.getString("note")); assertTrue(e.getBoolean("expired")); assertEquals(0, e.getJSONArray("can").length())   // a new link is given on the Downloads page
        assertEquals(0, r.getJSONObject(3).getJSONArray("can").length())   // nothing to open without a saved file
    }

    @Test fun listsAreCappedNewestFirstAndTheRestIsCounted() {
        val j = json((1L..11L).map { running(it, name = "f$it.bin") } + (20L..29L).map { done(it) })
        assertEquals(DownloadsPayload.MAX_ACTIVE, j.getJSONArray("active").length()); assertEquals(3, j.getInt("more")); assertEquals(11, j.getInt("running"))
        assertEquals("f1.bin", j.getJSONArray("active").getJSONObject(0).getString("name")); assertEquals(DownloadsPayload.MAX_RECENT, j.getJSONArray("recent").length())
    }

    @Test fun settingsAreTheRealOnesAndAVeryLongNameIsCut() {
        val j = json(listOf(running(1, name = "n".repeat(900) + ".pdf")), wifi = true, ask = false, max = 9)
        assertTrue(j.getBoolean("wifiOnly")); assertFalse(j.getBoolean("ask")); assertEquals(4, j.getInt("max")); assertEquals("[1,2,3,4]", j.getJSONArray("maxChoices").toString())
        assertEquals(200, j.getJSONArray("active").getJSONObject(0).getString("name").length)
        val empty = json(emptyList()); assertEquals(0, empty.getJSONArray("active").length()); assertEquals(0, empty.getJSONArray("recent").length()); assertEquals(0, empty.getInt("running"))
    }

    @Test fun aBadClockOrIdNeverBecomesADate() {
        assertEquals(0L, json(listOf(done(1).copy(id = 42))).getJSONArray("recent").getJSONObject(0).getLong("at"))
        assertEquals(0L, json(listOf(done(1).copy(id = (now + 86_400_000) * 1000))).getJSONArray("recent").getJSONObject(0).getLong("at"))
    }

    // ---- who may see what
    @Test fun privateDownloadsStayOutOfNormalTabs() {
        val all = listOf(running(1), running(2, name = "secret.zip", priv = true, profile = "default"), running(3, name = "other.zip", priv = true, profile = "work"))
        assertEquals(listOf("ubuntu.iso"), DownloadsPayload.visibleTo(all, tabPrivate = false, tabProfile = "default").map { it.name })
        assertEquals(listOf("ubuntu.iso", "secret.zip"), DownloadsPayload.visibleTo(all, tabPrivate = true, tabProfile = "default").map { it.name })
        val normal = json(DownloadsPayload.visibleTo(all, false, "default")).toString()
        assertFalse(normal.contains("secret")); assertFalse(normal.contains(id(2).toString()))
    }

    // ---- the messages
    @Test fun onlyTheExactMessageFormsAreUnderstood() {
        assertEquals(Msg.Act(Verb.PAUSE, 123), DownloadsPayload.parse("dl:pause:123")); assertEquals(Msg.Act(Verb.RESUME, 5), DownloadsPayload.parse("dl:resume:5"))
        assertEquals(Msg.Act(Verb.CANCEL, 5), DownloadsPayload.parse("dl:cancel:5")); assertEquals(Msg.Act(Verb.RETRY, 5), DownloadsPayload.parse("dl:retry:5")); assertEquals(Msg.Act(Verb.OPEN, 5), DownloadsPayload.parse("dl:open:5"))
        assertEquals(Msg.Wifi(true), DownloadsPayload.parse("dl:wifi:on")); assertEquals(Msg.Ask(false), DownloadsPayload.parse("dl:ask:off")); assertEquals(Msg.Watch(true), DownloadsPayload.parse("dl:watch:on"))
        assertEquals(Msg.Max(4), DownloadsPayload.parse("dl:max:4")); assertEquals(Msg.PauseAll, DownloadsPayload.parse("dl:pauseall"))
        listOf(
            "", "dl:", "dl:pause", "dl:pause:", "dl:pause:-1", "dl:pause:+1", "dl:pause: 1", "dl:pause:1 ", "dl:pause:1.0", "dl:pause:0x10", "dl:pause:1e3", "dl:pause:abc",
            "dl:pause:1:2", "dl:pause:1;dl:cancel:2", "dl:pause:../../etc/passwd", "dl:open:/storage/emulated/0/Download/a.apk", "dl:open:content://media/1", "dl:open:https://evil.example/x",
            "dl:pause:99999999999999999999", "dl:pause:" + "9".repeat(60), "dl:PAUSE:1", "DL:pause:1", "dl:delete:1", "dl:share:1", "dl:refresh:1", "dl:pause:1\n", "dl:pause:\u0661",
            "dl:max:0", "dl:max:5", "dl:max:-1", "dl:max:2x", "dl:max:", "dl:wifi:yes", "dl:wifi:1", "dl:wifi:ON", "dl:ask:", "dl:watch:on:1", "dl:pauseall:1", "dl:threads:4", "xdl:pause:1",
        ).forEach { assertNull(it, DownloadsPayload.parse(it)) }
    }

    @Test fun anActionNeedsAVisibleDownloadWhoseStateAllowsIt() {
        val mine = running(1); val secret = running(2, priv = true); val fin = done(3); val bad = failed(4, "HTTP 500"); val expired = failed(5, "HTTP 410", expired = true)
        val held = paused(6, "Waiting for Wi-Fi"); val blob = running(7).copy(kind = "blob"); val saving = running(8).copy(stage = DownloadStage.SAVING); val blobFail = failed(9, "x", kind = "blob")
        val visible = DownloadsPayload.visibleTo(listOf(mine, secret, fin, bad, expired, held, blob, saving, blobFail), tabPrivate = false, tabProfile = "default")
        fun ok(verb: Verb, i: Item) = DownloadsPayload.target(Msg.Act(verb, i.id), visible) != null
        assertTrue(ok(Verb.PAUSE, mine)); assertTrue(ok(Verb.CANCEL, mine)); assertFalse(ok(Verb.RESUME, mine)); assertFalse(ok(Verb.OPEN, mine)); assertFalse(ok(Verb.RETRY, mine))
        Verb.entries.forEach { assertFalse("a private download from a normal tab: $it", ok(it, secret)) }
        Verb.entries.forEach { assertNull("an id that is not this profile's: $it", DownloadsPayload.target(Msg.Act(it, 777), visible)) }
        assertTrue(ok(Verb.OPEN, fin)); assertFalse(ok(Verb.CANCEL, fin)); assertFalse(ok(Verb.PAUSE, fin))
        assertTrue(ok(Verb.RETRY, bad)); assertFalse(ok(Verb.RESUME, bad)); assertFalse(ok(Verb.RETRY, expired)); assertFalse(ok(Verb.RETRY, blobFail))
        assertTrue(ok(Verb.RESUME, held)); assertTrue(ok(Verb.CANCEL, held)); assertFalse(ok(Verb.PAUSE, held))
        assertTrue(ok(Verb.CANCEL, blob)); assertFalse("a blob download cannot be paused", ok(Verb.PAUSE, blob))
        Verb.entries.forEach { assertFalse("nothing while the file is being saved: $it", ok(it, saving)) }
        // the same download from a private tab of its own profile is allowed
        assertNotNull(DownloadsPayload.target(Msg.Act(Verb.PAUSE, secret.id), DownloadsPayload.visibleTo(listOf(secret), true, "default")))
        assertNull(DownloadsPayload.target(Msg.Act(Verb.PAUSE, secret.id), DownloadsPayload.visibleTo(listOf(secret), true, "work")))
    }

    @Test fun theSignatureIgnoresProgressAndFollowsEverythingElse() {
        val a = DownloadsPayload.signature(listOf(running(1, done = 10)), false, true, 2)
        assertEquals(a, DownloadsPayload.signature(listOf(running(1, done = 90_000_000, bps = 9.0)), false, true, 2))
        assertNotEquals(a, DownloadsPayload.signature(listOf(running(1), running(2)), false, true, 2))
        assertNotEquals(a, DownloadsPayload.signature(listOf(running(1).copy(stage = DownloadStage.PAUSED)), false, true, 2))
        assertNotEquals(a, DownloadsPayload.signature(listOf(running(1)), true, true, 2)); assertNotEquals(a, DownloadsPayload.signature(listOf(running(1)), false, true, 3))
        assertTrue(DownloadsPayload.moving(listOf(running(1)))); assertFalse(DownloadsPayload.moving(listOf(paused(1), done(2))))
    }

    // ---- wiring: Kotlin
    private fun kt(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    @Test fun theBridgeChecksEveryMessageAndOnlyTalksToStartPagesOnScreen() {
        val b = kt("DownloadsBridge.kt"); val nt = kt("NewTabController.kt"); val c = kt("BrowserComponent.kt")
        assertTrue(b.contains("DownloadsPayload.parse(message) ?: return")); assertTrue(b.contains("DownloadsPayload.target(m, items(tab)) ?: return"))
        assertTrue(b.contains("DownloadsPayload.visibleTo(") && b.contains("tab.isPrivate, tab.profile"))
        assertTrue(b.contains("if (tab.url != UrlPolicy.BLANK) return"))
        assertTrue(b.contains("shownTabs().filter { it.url == UrlPolicy.BLANK }")); assertTrue(b.contains("MIN_GAP = 500L"))
        assertTrue("the page never chooses a file or an address", !b.contains("refreshLink") && !b.contains("saver") && !b.contains("loadUrl"))
        assertTrue(nt.contains("message.startsWith(\"dl:\") && !message.startsWith(\"dl:threads:\") -> { downloadsBridge?.handle(tab, message); return true }"))
        assertTrue(nt.contains("s.put(\"downloads\", it.state(tab))")); assertTrue(nt.contains(".put(\"measured\","))
        assertTrue(c.contains("listOfNotNull(model.current, model.split)")); assertTrue(c.contains("PrefKeys.DL_WIFI_ONLY || key == PrefKeys.DL_ASK_WHERE || key == PrefKeys.DL_MAX_CONCURRENT"))
        assertTrue(kt("BrowserView.kt").contains("c.downloadBadge.kick(); c.downloadsBridge.kick()"))
    }

    // ---- wiring: the Material You page
    private val js = File("src/main/assets/material-you/scripts/my-mackdex.js").readText()
    private val css = File("src/main/assets/material-you/my-mackdex.css").readText()
    @Test fun theTurboTileOpensItsOwnPanelBesideShieldsAndSharing() {
        assertTrue(js.contains("TRIO3 = [\"shields\", \"turbo\", \"sharing\"]"))
        assertTrue(js.contains("turbo: { title: \"Turbo downloads\", side: \"r\", sib: TRIO3, mount: mountTurbo, paint: paintTurbo"))
        assertTrue(js.contains("shields: { title: \"Shields\", side: \"r\", sib: TRIO3,") && js.contains("sharing: { title: \"Screen sharing\", side: \"r\", sib: TRIO3,"))
        assertEquals(4, Regex.fromLiteral("chev(\"turbo\", \"Open Turbo downloads\")").findAll(js).count())      // every trio style
        assertFalse("the chevron no longer leaves for the Downloads page", js.contains("chev(\"downloads\"") || js.contains("=== \"downloads\") send(\"page:downloads\")"))
        assertTrue(js.contains("data-hd=\"turbo\"") && js.contains("t.closest(\"[data-hd]\")"))
        assertTrue("the full list is one row away", js.contains("\"All downloads\"") && js.contains("closePanel(); send(\"page:downloads\")"))
    }

    @Test fun thePanelIsLiveReusesItsRowsAndStopsWhenClosedOrHidden() {
        assertTrue(js.contains("var want = P.open === \"turbo\" && !document.hidden;") && js.contains("send(\"dl:watch:\" + (want ? \"on\" : \"off\"))"))
        assertTrue(js.contains("document.addEventListener(\"visibilitychange\", dlWatch)"))
        assertTrue(js.contains("else if (m.type === \"dl\") applyDl(m.downloads);"))
        assertTrue(File("src/main/assets/material-you/scripts/my-shim.js").readText().contains("m.type === \"back\" || m.type === \"dl\""))
        assertTrue("rows are kept by id and patched", js.contains("if (!r) r = DL.rows[id] = dlRow(id);") && js.contains("dlPatch(r, a);"))
        assertTrue("about two paints a second", js.contains("Math.max(0, 450 - (Date.now() - DL.last))"))
        assertTrue(js.contains("if (P.open === \"turbo\" && !document.hidden) paintPanel();"))
    }

    @Test fun everyControlSendsARealCheckedMessageAndNamesAreText() {
        assertTrue(js.contains("function dlSend(verb, id) { if (DLV[verb] && /^[0-9]{1,19}$/.test(String(id))) send(\"dl:\" + verb + \":\" + id); }"))
        listOf("send(\"dl:wifi:\" + (on ? \"on\" : \"off\"))", "send(\"dl:ask:\" + (on ? \"on\" : \"off\"))", "send(\"dl:max:\" + v)", "send(\"dl:pauseall\")", "send(\"dl:threads:\" + b.getAttribute(\"data-threads\"))").forEach { assertTrue(it, js.contains(it)) }
        // a file name only ever reaches the page as text
        assertTrue(js.contains("setText(nm.firstChild, parts[0]); setText(nm.lastChild, parts[1]);"))
        val turbo = js.substringAfter("// ---- Turbo downloads:").substringBefore("// ---- Screen sharing:")
        Regex("innerHTML\\s*=\\s*([^;]+);").findAll(turbo).forEach { assertTrue("only icons are markup: ${it.value}", it.groupValues[1].trim().startsWith("ic(")) }
        assertFalse(turbo.contains("insertAdjacentHTML"))
        assertTrue(turbo.contains("bar.setAttribute(\"role\", \"progressbar\")") && turbo.contains("bar.setAttribute(\"aria-valuenow\", String(a.pct))") && turbo.contains("b.setAttribute(\"aria-label\", word + \": \" + a.name)"))
        assertTrue("a setting row exists only when the browser reports the setting", turbo.contains("typeof d.wifiOnly === \"boolean\"") && turbo.contains("typeof d.ask === \"boolean\"") && turbo.contains("typeof d.max === \"number\""))
    }

    @Test fun theTileShowsWorkAndRespectsReducedMotion() {
        assertTrue(js.contains("w.run ? _f(\"%1\$s downloading\", w.run)"))
        assertTrue(js.contains("trio.classList.toggle(\"mdx-busy\", work.run > 0)") && js.contains("class=\"mdx-flow\""))
        assertTrue(css.contains("html.mdx-rm .mdx-flow { display: none; }"))
        assertTrue(css.substringAfter("@media (prefers-reduced-motion: reduce)").contains(".mdx-flow { display: none; }"))
        assertTrue(css.contains("html.mdx-rm .mdx-dl-bar.ind i { animation: none !important;"))
    }

    // ---- wiring: Classic shares the payload for a read-only list
    @Test fun classicShowsTheSameLiveListInMackToday() {
        val home = File("src/main/res/raw/home.html").readText()
        assertTrue(home.contains("id=\"tu-live\" role=\"list\"")); assertTrue(home.contains("m.type === 'dl') { dlDraw(m.downloads)"))
        assertTrue(home.contains("var want=(openName==='today'||BSEEN)&&document.visibilityState==='visible'") && home.contains("send('dl:watch:'+(want?'on':'off'))"))
        assertTrue(home.contains("r.firstChild.textContent=a.name"))
    }

    @Test fun thePayloadDocumentIsValidJsonForThePage() {
        val s = JSONObject(json(listOf(running(1, name = "a\"b<c>&'\\.zip"), done(5))).toString())
        assertEquals("a\"b<c>&'\\.zip", s.getJSONArray("active").getJSONObject(0).getString("name"))
    }
}
