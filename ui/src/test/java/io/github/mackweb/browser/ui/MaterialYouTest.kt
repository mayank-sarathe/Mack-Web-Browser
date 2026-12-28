package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.HomePageTarget
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** An in-memory SharedPreferences, enough for LayoutPrefs. */
private class MemPrefs : android.content.SharedPreferences {
    val map = HashMap<String, Any?>()
    override fun getAll(): MutableMap<String, *> = map
    override fun getString(k: String, d: String?) = map[k] as String? ?: d
    override fun getStringSet(k: String, d: MutableSet<String>?): MutableSet<String>? = d
    override fun getInt(k: String, d: Int) = map[k] as Int? ?: d
    override fun getLong(k: String, d: Long) = map[k] as Long? ?: d
    override fun getFloat(k: String, d: Float) = map[k] as Float? ?: d
    override fun getBoolean(k: String, d: Boolean) = map[k] as Boolean? ?: d
    override fun contains(k: String) = map.containsKey(k)
    override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
        private val pending = HashMap<String, Any?>(); private val removed = HashSet<String>()
        override fun putString(k: String, v: String?) = apply { pending[k] = v }
        override fun putStringSet(k: String, v: MutableSet<String>?) = apply { pending[k] = v }
        override fun putInt(k: String, v: Int) = apply { pending[k] = v }
        override fun putLong(k: String, v: Long) = apply { pending[k] = v }
        override fun putFloat(k: String, v: Float) = apply { pending[k] = v }
        override fun putBoolean(k: String, v: Boolean) = apply { pending[k] = v }
        override fun remove(k: String) = apply { removed += k }
        override fun clear() = apply { map.clear() }
        override fun commit(): Boolean { removed.forEach { map.remove(it) }; map.putAll(pending); return true }
        override fun apply() { commit() }
    }
}

private class FakeBackend(var items: MutableList<BrowserStore.Entry> = mutableListOf()) : BookmarkBackend {
    override fun list() = items.toList()
    override fun has(url: String) = items.any { it.url == url }
    override fun add(title: String, url: String) { if (!has(url)) items += BrowserStore.Entry(title, url, 1000L + items.size) }
    override fun remove(url: String) { items.removeAll { it.url == url } }
    override fun rename(url: String, title: String) { items.replaceAll { if (it.url == url) it.copy(title = title) else it } }
    override fun changeUrl(url: String, newUrl: String, title: String): Boolean {
        items.replaceAll { if (it.url == url) it.copy(url = newUrl, title = title) else it }; return true
    }
}

class MaterialYouTest {
    private val assets = File("src/main/assets/material-you")
    private fun text(rel: String) = File(assets, rel).readText()

    // ---- the preference ----
    @Test fun materialYouIsOffByDefaultAndKeyIsMaterialYouStart() {
        val p = MemPrefs()
        assertFalse(LayoutPrefs(p).materialYou)
        assertEquals("material_you_start", PrefKeys.MATERIAL_YOU_START)
    }

    @Test fun toggleIsSavedReadBackAndAnnouncedOnce() {
        val p = MemPrefs(); val a = LayoutPrefs(p); var calls = 0; a.onStartPageChange = { calls++ }
        a.materialYou = true; a.materialYou = true
        assertEquals(1, calls)                                   // only a real change reloads the Start Pages
        assertTrue(LayoutPrefs(p).materialYou)                   // persisted
        a.materialYou = false; assertFalse(LayoutPrefs(p).materialYou); assertEquals(2, calls)
    }

    @Test fun classicStaysTheDefaultStartPageTarget() {
        assertNotEquals("", HomePageTarget.MATERIAL_YOU); assertTrue(HomePageTarget.MATERIAL_YOU_URL.startsWith("https://"))
        assertTrue(HomePageTarget.MATERIAL_YOU_URL.startsWith(HomePageTarget.ORIGIN))
    }

    // ---- chrome.bookmarks backend ----
    @Test fun treeIsRootWithOneBookmarksFolder() {
        val api = ChromeBookmarksApi(FakeBackend(mutableListOf(BrowserStore.Entry("A", "https://a.test/", 5), BrowserStore.Entry("B", "https://b.test/", 9))))
        val kids = api.tree().getJSONObject(0).getJSONArray("children").getJSONObject(0).getJSONArray("children")
        assertEquals(2, kids.length()); assertEquals("b:https://a.test/", kids.getJSONObject(0).getString("id")); assertEquals("1", kids.getJSONObject(0).getString("parentId"))
    }

    @Test fun createRenameRemoveAndRecentWork() {
        val b = FakeBackend(); val api = ChromeBookmarksApi(b)
        val made = api.call("create", JSONArray("""[{"parentId":"1","title":"Site","url":"https://s.test/"}]""")) as JSONObject
        assertEquals("Site", made.getString("title")); assertTrue(b.has("https://s.test/"))
        api.call("update", JSONArray("""["b:https://s.test/",{"title":"Renamed"}]"""))
        assertEquals("Renamed", b.items.single().title)
        api.call("update", JSONArray("""["b:https://s.test/",{"url":"https://moved.test/"}]"""))
        assertEquals("https://moved.test/", b.items.single().url); assertEquals("Renamed", b.items.single().title)
        api.call("update", JSONArray("""["b:https://moved.test/",{"url":"https://s.test/"}]"""))
        api.call("create", JSONArray("""[{"title":"Two","url":"https://two.test/"}]"""))
        val recent = api.call("getRecent", JSONArray("[1]")) as JSONArray
        assertEquals("https://two.test/", recent.getJSONObject(0).getString("url"))
        api.call("remove", JSONArray("""["b:https://s.test/"]"""))
        assertFalse(b.has("https://s.test/"))
    }

    @Test fun foldersAndUnknownCallsAnswerWithAnErrorNotACrash() {
        val api = ChromeBookmarksApi(FakeBackend())
        fun reply(json: String) = JSONObject(api.handle(json))
        assertFalse(reply("""{"id":1,"op":"create","args":[{"title":"Folder"}]}""").getBoolean("ok"))
        assertFalse(reply("""{"id":2,"op":"nope","args":[]}""").getBoolean("ok"))
        assertFalse(reply("not json").getBoolean("ok"))
        val ok = reply("""{"id":3,"op":"getTree","args":[]}"""); assertTrue(ok.getBoolean("ok")); assertEquals(3, ok.getInt("id"))
    }

    // ---- my-shim.js: every call the page makes exists and reaches the browser ----
    @Test fun shimDefinesTheChromeApisAndTalksToTheBrowserChannel() {
        val shim = text("scripts/my-shim.js")
        listOf("bookmarks:", "getTree", "getRecent", "tabs:", "create:", "update:", "getCurrent", "search:", "query:", "runtime:", "getURL", "sendMessage",
            "permissions:", "request:", "readingList:", "commands:").forEach { assertTrue(it, shim.contains(it)) }
        listOf("\"bm:\"", "\"tab:\"", "\"open:\"", "\"suggest:\"", "\"fav:\"", "\"my:\"").forEach { assertTrue(it, shim.contains(it)) }
        assertTrue(shim.indexOf("window.chrome = ") > 0)
        assertFalse(shim.contains("http://") || shim.contains("fetch("))                  // the shim itself never touches the network
    }

    @Test fun shimLoadsBeforeEveryOtherScript() {
        val html = text("index.html")
        val first = html.indexOf("<script"); assertTrue(html.substring(first).startsWith("<script src=\"scripts/my-shim.js\">"))
    }

    // ---- the page: what is gone and what is kept ----
    @Test fun noRemoteTrackerOrWeatherOrFontServiceIsReferenced() {
        val banned = listOf("mynt-proxy", "rhythmcorehq", "api.weatherapi.com", "cdn.weatherapi.com", "ipinfo.io", "picsum.photos", "fonts.googleapis.com", "s2.googleusercontent.com", "google.com/s2/favicons", "multilingual-quotes-api")
        assets.walkTopDown().filter { it.isFile && (it.extension in setOf("js", "html", "css")) }.forEach { f ->
            val t = f.readText(); banned.forEach { assertFalse("${f.path} mentions $it", t.contains(it)) }
        }
        assertFalse(File(assets, "scripts/weather.js").exists()); assertFalse(File(assets, "scripts/quotes.js").exists()); assertFalse(File(assets, "scripts/background.js").exists())
    }

    @Test fun weatherAndSearchWithChipsAreGoneAndTheSlotsExist() {
        val html = text("index.html")
        listOf("hideWeather", "conditionText", "humidityBar", "id=\"temp\"", "Search With", "searchWithHint\">Search", "motivationalQuotesCont").forEach { assertFalse(it, html.contains(it)) }
        assertTrue(html.contains("id=\"mackdexStatsSlot\"")); assertTrue(html.contains("id=\"mackdexMeetingsSlot\""))
        assertFalse(html.contains("engine-name\" id=\"defaultEngine\""))                  // no visible chip labels
        assertTrue(html.contains("id=\"searchbar\""))
    }

    @Test fun realExtensionCoreIsKept() {
        val html = text("index.html")
        listOf("id=\"todoListCont\"", "id=\"todoContainer\"", "id=\"bookmarkButton\"", "id=\"bookmarkSidebar\"", "id=\"googleAppsCont\"", "id=\"analogClock\"", "id=\"userText\"",
            "id=\"aiToolsCont\"", "id=\"shortcutsContainer\"", "id=\"menuButton\"").forEach { assertTrue(it, html.contains(it)) }
        listOf("ChatGPT", "Gemini", "Copilot", "Claude", "DeepSeek").forEach { assertTrue(it, text("scripts/ai-tools.js").contains(it) || html.contains(it)) }
    }

    @Test fun allThirtyThreeLocalesAndTheBundledFontAndLicenseArePresent() {
        val locales = File(assets, "locales").listFiles { f -> f.extension == "js" }!!
        assertEquals(33, locales.size); assertTrue(File(assets, "locales/en.js").exists()); assertTrue(File(assets, "locales/hi.js").exists())
        assertTrue(File(assets, "fonts/Poppins-Regular.ttf").length() > 100_000); assertTrue(File(assets, "images/Loading.png").exists())
        assertTrue(text("LICENSE").contains("GNU GENERAL PUBLIC LICENSE")); assertTrue(text("style.css").contains("@font-face"))
    }

    // ---- Part 4: slots bound, lookalike gone ----
    @Test fun slotsAreFilledByTheMackDexLayerAndLoaded() {
        val html = text("index.html"); val js = text("scripts/my-mackdex.js")
        assertTrue(html.contains("scripts/my-mackdex.js")); assertTrue(html.contains("my-mackdex.css"))
        assertTrue("the trio lives in the stats slot", html.contains("<div id=\"mackdexStatsSlot\"><div id=\"mdxTrio\""))
        listOf("mdxTrio", "mackdexMeetingsSlot", "privacy", "engine:set:", "show(\"privacy\", on)", "show(\"meetings\", on)", "sc:").forEach { assertTrue(it, js.contains(it)) }
        assertFalse(js.contains("fetch(") || js.contains("http://") || js.contains("backdrop-filter"))
        assertFalse("the redundant join-with-a-link bar and its IPC chip are gone", js.contains("Join with a link") || js.contains("mdx-joinrow") || js.contains("MDX IPC"))
        assertFalse(text("my-mackdex.css").contains("backdrop-filter"))                       // flat tonal surfaces, no frosted glass
    }

    @Test fun oldFromScratchLookalikeIsGoneFromClassic() {
        val home = File("src/main/res/raw/home.html").readText()
        listOf(":root.my", "myonly", "myhead", "id=\"gcard\"", "GAPPS", "gstatic.com", "s2/favicons").forEach { assertFalse(it, home.contains(it)) }
        assertTrue(home.contains("id=\"mys\""))                                              // the Classic / Material You switch stays
    }

    // ---- Classic is untouched ----
    @Test fun classicHomeStillHasItsDrawerAndBridge() {
        val home = File("src/main/res/raw/home.html").readText()
        listOf("id=\"drawer\"", "id=\"mys\"", "id=\"abars\"", "window.mackdexHome").forEach { assertTrue(it, home.contains(it)) }
        assertTrue(home.indexOf("id=\"mys\"") < home.indexOf("id=\"modes\""))             // Material You switch sits before Theme
    }

    @Test fun meetingsStripScrollsInsideABoundedBoxAndJoinStaysAbove() {
        val css = text("my-mackdex.css"); val js = text("scripts/my-mackdex.js")
        val tiles = Regex("""(?m)^\.mdx-tiles \{[^}]*\}""").find(css)!!.value
        listOf("flex-wrap: nowrap", "overflow-x: auto", "scrollbar-width: none").forEach { assertTrue(it, tiles.contains(it)) }
        assertTrue(css.contains(".mdx-strip.mdx-more-r"))                      // edge fade only while more items exist
        assertTrue(js.indexOf("class=\"mdx-joinrow\"") < js.indexOf("class=\"mdx-strip\""))   // Join is built before (above) the scrolling strip
        assertTrue(js.contains("wireStrip(") && js.contains("addEventListener(\"wheel\""))  // mouse wheel maps to horizontal scroll
        assertTrue(js.contains("mdxMockMeetings"))                              // 12+ item test hook
    }

    @Test fun rightColumnWidthsFollowThePageWidthAndPhonesStayFullWidth() {
        val css = text("my-mackdex.css"); val js = text("scripts/my-mackdex.js")
        // the design's table: 744 / 684 for Expanded, 540 / 520 for Compact, by the page's own width
        assertTrue(js.contains("var rcw = exp ? (W >= 1200 ? 744 : 684) : (W >= 1000 ? 540 : 520), rcr = W >= 1200 ? (exp ? 48 : 64) : (W >= 1000 ? 32 : 24)"))
        assertTrue(css.contains("html.mdx-wide #rightDiv { position: absolute; right: var(--rcr, 32px); width: var(--rcw, 540px); top: var(--rct, 96px);"))
        assertTrue(css.contains("html.mdx-phone #mdxCanvas { display: flex; flex-direction: column; padding: 0 16px;"))   // phones: one full-width column, 16 dp side padding
        assertTrue(js.contains("(exp ? Math.min(704, W - 48) : Math.min(560, W - 48))"))                                      // tablet portrait
    }

    @Test fun meetingLabelsAreShortAndEveryColourIsAToken() {
        val js = text("scripts/my-mackdex.js"); val css = text("my-mackdex.css")
        listOf("Meet", "Zoho", "Jitsi").forEach { assertTrue(it, js.contains("\"$it\"")) }
        assertTrue(js.contains("a.title = m.name") && js.contains("aria-label\", m.name"))   // full official names stay in title / aria-label
        assertTrue(!css.contains("body.mdx-adaptive .mdx-ico") && css.contains(".mdx-tiles { display: flex; flex-wrap: nowrap"))
        // Mack's surfaces read the tokens, and the upstream sheet's variable family is mapped onto the same tokens
        for (t in listOf("--canvas: #F4F5FA", "--surface: #FFFFFF", "--ink: #1C2030", "--shields: #1F5FE0", "--turbo: #6D3FD6", "--share: #C2410C")) assertTrue(t, css.contains(t))
        for (t in listOf("--canvas: #14161D", "--surface: #1D2029", "--ink: #ECEEF6", "--shields: #6EA0FF", "--turbo: #B197FC", "--share: #FF7A52")) assertTrue(t, css.contains(t))
        assertTrue(css.contains("--bg-color-blue: var(--canvas) !important; --accentLightTint-blue: var(--surface) !important; --whitishColor-blue: var(--raised) !important;"))
        assertTrue(css.contains("--textColorDark-blue: var(--ink) !important; --darkColor-blue: var(--accent) !important; --darkerColor-blue: var(--accent) !important;"))
        assertTrue(!js.contains("mdxAddShortcut") && !js.contains("mdx2-addsc") && !js.contains("mdx-add-sc") && css.contains("#searchbar .searchIcon:has(.search-dropdown) { margin: 0; top: 50%"))
    }

    @Test fun theTrioIsOneComponentWithTwoStylesOnTabletsAndPhones() {
        val js = text("scripts/my-mackdex.js"); val css = text("my-mackdex.css")
        for (m in listOf("\"wide-expanded\": function", "\"wide-compact\": function", "\"phone-compact\": function", "\"phone-expanded\": function")) assertTrue(m, js.contains(m))
        assertTrue(js.contains("var mode = (F === \"phone\" ? \"phone\" : \"wide\") + \"-\" + trioWant();"))
        // defaults per size while the setting is `auto`, and Compact whatever the setting on a page too narrow for three tiles
        assertTrue(js.contains("if (t === \"auto\") t = F === \"phone\" ? \"compact\" : \"expanded\"; return t === \"expanded\" && trioRoom() ? \"expanded\" : \"compact\";"))
        assertTrue(js.contains("function trioRoom() { return F === \"phone\" ? true : F === \"wide\" ? W >= 1000 : W - 48 >= 660; }"))
        assertTrue(js.contains("blocked today") && js.contains("Turbo downloads") && js.contains("Screen sharing"))
        assertTrue(css.contains(".mdx-trio.exp { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr));") && css.contains(".mdx-sg[data-x=\"true\"] { flex-basis: var(--ow, 292px); }"))
        assertTrue(css.contains(".mdx-tb3 { min-height: 60px;") && css.contains(".mdx-band3 { height: 34px;") && css.contains(".mdx-pr { min-height: 56px;"))
        // the selector comes from the browser's own choices and writes the real Connections setting
        assertTrue(js.contains("send(\"dl:threads:\" + b.getAttribute(\"data-threads\"))") && js.contains("tb.choices.map("))
    }
    @Test fun theTrioStyleIsARealSettingCarriedInTheStateAndSetOverTheBridge() {
        val js = text("scripts/my-mackdex.js")
        assertEquals("start_trio", PrefKeys.START_TRIO); assertEquals("start_clock", PrefKeys.START_CLOCK)
        val p = MemPrefs(); val a = LayoutPrefs(p)
        assertEquals("auto", a.startTrio); assertTrue(a.startClock)                                 // auto until the user chooses; the clock is on
        a.startTrio = "expanded"; assertEquals("expanded", LayoutPrefs(p).startTrio)
        a.startTrio = "nonsense"; assertEquals("auto", LayoutPrefs(p).startTrio)                    // a bad message can never store a bad style
        a.startClock = false; assertFalse(LayoutPrefs(p).startClock)
        assertEquals(listOf("auto", "compact", "expanded"), MyState.TRIO); assertEquals("compact", MyState.trio(" Compact ")); assertEquals("auto", MyState.trio(null))
        val controller = File("src/main/java/io/github/mackweb/browser/ui/NewTabController.kt").readText()
        assertTrue(controller.contains("message.startsWith(\"trio:\") -> layout.startTrio = message.removePrefix(\"trio:\")"))
        assertTrue(controller.contains("message.startsWith(\"clock:\") -> data.setClock("))   // one setting for both Start Pages now
        assertTrue(controller.contains("o.put(\"trio\", layout.startTrio).put(\"clock\", data.clock(profile) ?: true)"))
        assertTrue(js.contains("send(\"trio:\" + v)") && js.contains("show(\"clock\", on)"))
        assertTrue(File("src/main/java/io/github/mackweb/browser/ui/BrowserComponent.kt").readText().contains("key == PrefKeys.START_TRIO || key == PrefKeys.START_CLOCK"))
        val out = MyState.build(JSONObject().put("trio", "expanded").put("clock", false), emptyList(), "", { null }, "ready")
        assertEquals("expanded", out.getString("trio")); assertFalse(out.getBoolean("clock"))
        val bare = MyState.build(JSONObject(), emptyList(), "", { null }, "ready")
        assertEquals("auto", bare.getString("trio")); assertTrue(bare.getBoolean("clock")); assertFalse(bare.getBoolean("tour")); assertFalse(bare.has("whatsNew"))
    }
    @Test fun theRibbonIsDrawnFromRealDataAndNeverInventsACurve() {
        val js = text("scripts/my-mackdex.js")
        // Shields: the real daily totals; with fewer than two days a flat line and no dots
        assertTrue(js.contains("if (days.length >= 2) {") && js.contains("} else s += \"<path \" + st + ' stroke-width=\"' + SW + '\" d=\"M' + xs + \" \" + ym + \"H\" + x1 + '\"/>';"))
        assertTrue(js.contains("function daysNow() { var d = (state && state.shieldDays) || [];"))
        // Turbo: exactly as many lanes as the setting; nothing but one line before the state arrives
        assertTrue(js.contains("lanes: state && tb.known ? tb.n : 1, days: state ? days : []"))
        assertTrue(js.contains("for (var i = 0; i < n; i++) {"))
        // sharing: the ring follows the state; without a state from the browser the page says only "No app needed"
        assertTrue(js.contains("live = shs === \"live\", gap = shs === \"needs\"") && js.contains("k = SHARE[sh.state] ? sh.state : \"label\""))
        assertFalse("no claim the browser did not make", js.contains("\"Ready\"") || js.contains("Ready to share"))
        assertTrue("no numbers before the browser has answered", js.contains("setText(e, state ? (shown ? fmtCount(p.today || 0) : DOTS) : \"\")"))
        // redrawn only when something it shows changed
        assertTrue(js.contains("if (sig === T.sig) return; T.sig = sig;"))
        // the daily totals come from the stored Shields history: oldest first, today last, never padded
        var now = 1_766_620_800_000L
        val h = io.github.mackweb.browser.engine.ShieldsHistory(object : io.github.mackweb.browser.engine.HistoryStorage { var t = ""; override fun read() = t; override fun write(text: String) { t = text } }, { now }, java.time.ZoneOffset.UTC)
        assertEquals(emptyList<Long>(), h.dailyCounts(7))                                           // a new install: nothing, not seven zeros
        repeat(3) { h.record("a.example") }; assertEquals(listOf(3L), h.dailyCounts(7))             // one day = the page draws a flat line
        now += 2 * 86_400_000L; repeat(2) { h.record("b.example") }
        assertEquals(listOf(3L, 0L, 2L), h.dailyCounts(7))                                          // a quiet day in between is a real zero
        now += 9 * 86_400_000L; h.record("c.example")
        assertEquals(listOf(0L, 0L, 0L, 0L, 0L, 0L, 1L), h.dailyCounts(7))                          // never more than the days asked for
        assertTrue(File("src/main/java/io/github/mackweb/browser/ui/NewTabController.kt").readText().contains("o.put(\"shieldDays\", JSONArray(history.dailyCounts(7)))"))
        val out = MyState.build(JSONObject().put("shieldDays", JSONArray(listOf(3, 0, 2))), emptyList(), "", { null }, "ready")
        assertEquals("[3,0,2]", out.getJSONArray("shieldDays").toString())
    }
    @Test fun sharingStateIsOnlyWhatTheBrowserCanVouchFor() {
        assertEquals("label", MyState.share(null).getString("state")); assertFalse(MyState.share(null).has("host"))
        val live = MyState.share("https://user@www.meet.example:8443/room/abc?x=1#y")
        assertEquals("live", live.getString("state")); assertEquals("meet.example", live.getString("host"))
        assertEquals("label", MyState.build(JSONObject(), emptyList(), "", { null }, "ready").getJSONObject("share").getString("state"))
        val controller = File("src/main/java/io/github/mackweb/browser/ui/NewTabController.kt").readText()
        assertTrue(controller.contains("o.put(\"share\", MyState.share(sharingUrl()))") && controller.contains("message == \"share:stop\" -> stopSharing()"))
        val b = File("src/main/java/io/github/mackweb/browser/ui/BrowserComponent.kt").readText()
        assertTrue(b.contains("newTab.sharingUrl = { share.sharingTab?.url }; newTab.stopSharing = { share.stop() }") && b.contains("sharePresenter.onLiveChange ="))
        val js = text("scripts/my-mackdex.js")
        assertTrue(js.contains("send(\"share:fix\")") && js.contains("send(\"share:stop\")"))
    }
    @Test fun androidBackClosesAnOpenPagePanelFirst() {
        val panels = MyState.PagePanels<String>()
        assertFalse(panels.onMessage("tab", "hero:show")); assertFalse(panels.consume("tab"))
        assertTrue(panels.onMessage("tab", "panel:customize")); assertTrue(panels.isOpen("tab")); assertFalse(panels.isOpen("other"))
        assertTrue(panels.consume("tab")); assertFalse("Back is taken once, so a page that never answers cannot trap it", panels.consume("tab"))
        panels.onMessage("tab", "panel:todo"); panels.onMessage("tab", "panel:none"); assertFalse(panels.consume("tab"))
        panels.onMessage("tab", "panel:<script>"); assertFalse(panels.isOpen("tab")); assertFalse(panels.consume(null))
        val controller = File("src/main/java/io/github/mackweb/browser/ui/NewTabController.kt").readText()
        assertTrue(controller.contains("if (tab == null || tab.url != UrlPolicy.BLANK || !pagePanels.consume(tab)) return false"))
        assertTrue(File("src/main/java/io/github/mackweb/browser/ui/BrowserView.kt").readText().contains("if (c.newTab.consumeBack(tab)) return true"))
        val js = text("scripts/my-mackdex.js"); val shim = text("scripts/my-shim.js")
        assertTrue(js.contains("send(\"panel:\" + id)") && js.contains("send(\"panel:none\")") && js.contains("else if (m.type === \"back\") closePanel();"))
        assertTrue(shim.contains("m.type === \"my\" || m.type === \"newtab\" || m.type === \"back\""))
    }
    @Test fun theMackMarkIsTheRealLogoImage() {
        // the same file the app draws, next to the page; the developer photo too
        for (n in listOf("brand_logo_clear.webp", "dev_photo.webp"))
            assertArrayEquals(n, File("src/main/res/drawable-nodpi/$n").readBytes(), File(assets, "images/$n").readBytes())
        val js = text("scripts/my-mackdex.js"); val css = text("my-mackdex.css")
        assertTrue(js.contains("var LOGO = \"images/brand_logo_clear.webp\";") && js.contains("if (c[0] === \"projects\") o.appendChild(logoImg());"))
        assertTrue("it keeps its colours while the invert filter draws Dark", css.contains("html.mdx-inv :is(.mdx-logo, .mdx-ico img, .mdx-eng img, .mdx-pj-art, .mdx-dev img, .mdx-letter, .menuicon svg, .menuicon img) { filter: invert(1) hue-rotate(180deg);"))
        assertFalse("never a drawn or lettered M", js.contains("stroke=\"url(#lg") || js.contains(">M</") || js.contains("\"M\""))
    }
    @Test fun gpcSitsInTheShieldsHeaderMackDexInTheSharingPanelAndMeetingsStayOnOneScrollingRow() {
        val js = text("scripts/my-mackdex.js"); val css = text("my-mackdex.css")
        assertTrue(js.contains("var CHIP_KEYS = [\"gpc\", \"mackdex\"]"))
        assertFalse(js.contains("camera") || js.contains("\"mic\""))
        assertTrue("GPC is part of the Shields header (Compact) and footer (Expanded)", js.contains("gpcChip() + chev(\"shields\", \"Open Shields\")") && js.contains("<div class=\"mdx-ft\">' + gpcChip()"))
        val sharing = js.substring(js.indexOf("function mountSharing(s)"), js.indexOf("// ---- Customize, top to bottom"))
        assertTrue("the MackDex status moved into the sharing panel", sharing.contains("chip(\"mackdex\")") && sharing.contains("state.helper"))
        assertFalse("no MackDex chip on the canvas any more", js.substring(js.indexOf("var TRIO_HTML"), js.indexOf("function buildTrio()")).contains("mackdex"))
        assertTrue(css.contains(".mdx-tiles { display: flex; flex-wrap: nowrap") && css.contains("overflow-x: auto") && css.contains(".mdx-ico { position: relative; z-index: 0; width: 60px; height: 60px; border-radius: 50%;"))
        assertTrue(css.contains("#shortcuts-section, #shortcutsToggleField, #shortcutEditField, #mostVisitedField { display: none !important; }"))     // shortcuts are gone; Meetings take their place
        assertTrue(css.contains("button.mdx-chip::after { content: \"\"; position: absolute; inset: -10px -4px; }"))   // 28 dp capsule, 48 dp tap target
    }

    @Test fun darkModeCancelsTheInvertFilterOnBrandIcons() {
        val css = text("my-mackdex.css")
        assertTrue(css.contains(":is(.mdx-logo, .mdx-ico img, .mdx-eng img,") && css.contains("filter: invert(1) hue-rotate(180deg)"))
    }
    @Test fun trueDarkIsStageOneBehindASwitchAndTheInvertFilterStaysTheDefault() {
        val css = text("my-mackdex.css"); val js = text("scripts/my-mackdex.js"); val pre = text("scripts/preload.js")
        assertTrue(pre.contains("root.setAttribute('data-mack-theme', mackDark ? 'dark' : 'light');"))            // before first paint
        assertTrue("on unless the switch was turned off", pre.contains("var trueDark = localStorage.getItem('mdxTrueDark') !== '0';"))
        assertTrue(css.contains("html.mdx-td, html.mdx-td body > *, html.mdx-td :is(.menuCont, .bookmark-sidebar, #darkTheme, .favicon, #wIcon, .shortcutLogoContainer img) { filter: none !important;"))
        assertTrue(css.contains("html[data-mack-theme=\"dark\"]:not(.mdx-inv) {") && css.contains("html.mdx-inv {"))
        assertTrue(js.contains("function setTrueDark(on) { lset(\"mdxTrueDark\", on ? \"1\" : \"0\"); root.classList.toggle(\"mdx-td\", !!on);"))
        assertTrue("stage 2 is not done: the upstream invert block is still there as the fallback", text("style.css").contains("filter: invert(1) hue-rotate(180deg);"))
        // the tokens written for the invert filter come out as the Dark tokens: invert, then hue-rotate(180deg)
        fun hex(s: String) = listOf(1, 3, 5).map { s.substring(it, it + 2).toInt(16) / 255.0 }
        val m = listOf(listOf(-0.574, 1.430, 0.144), listOf(0.426, 0.430, 0.144), listOf(0.426, 1.430, -0.856))
        fun shown(pre: String): List<Int> { val c = hex(pre).map { 1 - it }; return m.map { r -> Math.round((r[0] * c[0] + r[1] * c[1] + r[2] * c[2]).coerceIn(0.0, 1.0) * 255).toInt() } }
        val dark = css.substringAfter("html[data-mack-theme=\"dark\"]:not(.mdx-inv) {").substringBefore("}")
        val inv = css.substringAfter("html.mdx-inv {").substringBefore("}")
        fun token(block: String, name: String) = Regex("--$name: (?:var\\(--mdx-user-[a-z]+, )?(#[0-9A-Fa-f]{6})").find(block)!!.groupValues[1]
        for (name in listOf("canvas", "surface", "raised", "pill", "ink", "mute", "outline", "outlineStrong", "accent", "onAccent", "shields", "turbo", "share", "ok", "heart")) {
            val want = hex(token(dark, name)).map { Math.round(it * 255).toInt() }; val got = shown(token(inv, name))
            for (i in 0..2) assertTrue("$name: $got should show as $want", Math.abs(want[i] - got[i]) <= 2)
        }
    }

    @Test fun phonesGetSixLabelledButtonsASmallClockInTheSpareRoomAndOnePanelAtATime() {
        val js = text("scripts/my-mackdex.js"); val css = text("my-mackdex.css")
        assertTrue(js.contains("var CORNERS = [[\"todo\", \"To-Do\", \"tl1\", \"l\"], [\"projects\", \"Projects\", \"tl2\", \"l\"], [\"ai\", \"AI tools\", \"bl\", \"l\"], [\"bookmarks\", \"Bookmarks\", \"tr1\", \"r\"], [\"apps\", \"Apps\", \"tr2\", \"r\"], [\"customize\", \"Customize\", \"br\", \"r\"]];"))
        assertTrue(css.contains("html.mdx-phone #mdxCorners { inset: auto 16px 10px 16px; display: grid; grid-template-columns: minmax(0, 1fr) 12px minmax(0, 1fr); }"))
        assertTrue(css.contains("html.mdx-phone .mdx-cb .o { width: 48px; height: 48px; border-radius: 17px; }") && css.contains(".mdx-cb .o { position: relative; width: 52px; height: 52px; border-radius: 18px;"))
        // labels: always there on touch, a tooltip with a pointer or the keyboard
        assertTrue(css.contains("html.mdx-ptr:not(.mdx-phone) .mdx-cb:is(:hover, :focus-visible) .l { opacity: 1; }") && js.contains("root.classList.toggle(\"mdx-ptr\", ev.pointerType === \"mouse\")"))
        // the phone clock: 116 dp, only while the top zone is at least 176 dp tall and "Clock and date" is on
        assertTrue(css.contains("html.mdx-phone #analogClock, html.mdx-phone #digitalClock { --mdx-clock: 116; }") && js.contains("root.classList.toggle(\"mdx-zone-s\", lc.clientHeight < 176);"))
        assertTrue(css.contains("body.mdx-no-clock #leftDiv > * { display: none !important; }") && js.contains("document.body.classList.toggle(\"mdx-no-clock\", s.clock === false);"))
        assertTrue(css.contains(".todoListCont, .bookmark-button, .googleAppsCont, #menuButton, .aiToolsCont, .aiToolsTooltip, #mdxUtil, #chromeFooterToast,"))   // the upstream buttons and the old bar are replaced
        // one panel at a time: the same side swaps in place, another side waits for the first to leave
        assertTrue(js.contains("if (old.side === d.side) { showPanel(id, true); return; }") && js.contains("P.wait = setTimeout(function () { showPanel(id, false); }, reduced() ? 0 : 160);"))
    }
    @Test fun thePanelShellIsASidePanelOnTabletsAndATwoStopSheetOnPhones() {
        val js = text("scripts/my-mackdex.js"); val css = text("my-mackdex.css"); val html = text("index.html")
        assertTrue(html.contains("<aside id=\"mdxPanel\" role=\"dialog\" aria-modal=\"true\" aria-labelledby=\"mdxPanelTitle\" aria-hidden=\"true\">") && html.contains("<div id=\"mdxScrim\" aria-hidden=\"true\"></div>"))
        assertTrue(css.contains("#mdxPanel { position: fixed; top: 12px; bottom: 12px; width: 380px; max-width: calc(100% - 24px);") && css.contains("border-radius: 28px;"))
        assertTrue(css.contains("#mdxPanel[data-side=\"l\"] { left: 12px;") && css.contains("#mdxPanel[data-side=\"r\"] { right: 12px;"))
        assertTrue(css.contains("height: 58%; border-radius: 28px 28px 0 0;") && css.contains("html.mdx-phone #mdxPanel.tall, html.mdx-phone.mdx-kb #mdxPanel { height: 94%; }"))
        assertTrue("search and the switcher sit at the bottom of a sheet", css.contains("html.mdx-phone #mdxPanel .mdx-swi { order: 4;") && css.contains("html.mdx-phone .mdx-ps .mdx-fld { order: 3;"))
        // each side's three panels; the trio's three panels (Shields, Turbo, sharing) are siblings with their own switcher
        assertTrue(js.contains("var LEFT = [\"todo\", \"projects\", \"ai\"], RIGHT = [\"bookmarks\", \"apps\", \"customize\"], TRIO3 = [\"shields\", \"turbo\", \"sharing\"];"))
        assertTrue(js.contains("shields: { title: \"Shields\", side: \"r\", sib: TRIO3, mount: mountShields, paint: paintShields }"))
        // close: the close button, a tap outside, Escape (after an upstream menu), Back; focus goes back to the button that opened it
        assertTrue(js.contains("panel.querySelector(\".mdx-px\").addEventListener(\"click\", function () { closePanel(); });") && js.contains("scrim.addEventListener(\"click\", function () { closePanel(); });"))
        assertTrue(js.contains("if (ev.key === \"Escape\") {") && js.contains("var f = P.from; P.from = null; if (f && f.focus && document.contains(f))"))
        assertTrue(js.contains("if (Math.abs(moved) < 8) panel.classList.toggle(\"tall\"); else if (moved < -40) panel.classList.add(\"tall\"); else if (moved > 80) { if (tall) panel.classList.remove(\"tall\"); else closePanel(); }"))
        // the upstream containers keep their own scripts: they are moved into the shell, not rebuilt
        for (id in listOf("todoContainer", "iconContainer", "toolsCont", "bookmarksContainer", "menuBar")) assertTrue(id, js.contains("$(\"$id\")") && html.contains("id=\"$id\""))
        assertTrue(css.contains("#mdxCanvas :focus-visible, #mdxPanel :focus-visible, #mdxCorners :focus-visible { outline: 2px solid var(--accent) !important; outline-offset: 2px; }"))   // keyboard focus stays visible
    }
    @Test fun customizeHasEveryControlOfTheDesignAndNoDeadButtons() {
        val js = text("scripts/my-mackdex.js"); val shim = text("scripts/my-shim.js")
        val c = js.substring(js.indexOf("function mountCustomize(s)"), js.indexOf("var PANELS = {"))
        assertTrue(c.contains("seg(\"Start Page\", \"page\", [[\"classic\", \"Classic\"], [\"my\", \"Material Mack\"]]);") && shim.contains("window.mackdexStartPage = function (materialYou) { send(\"my:\" + (materialYou ? \"on\" : \"off\")); };"))
        assertTrue(c.contains("seg(\"Theme\", \"mode\", [[\"SYSTEM\", \"System\"], [\"LIGHT\", \"Light\"], [\"DARK\", \"Dark\"]]);"))
        assertTrue(c.contains("seg(\"Shields, Turbo and sharing\", \"trio\", [[\"compact\", \"Compact\"], [\"expanded\", \"Expanded\"]]);"))
        assertTrue(c.contains("[\"hero\", \"clock\", \"meet\", \"nums\", \"proj\", \"motion\"].forEach(function (k) { g.appendChild(switchRow(k)); });"))
        for (t in listOf("Shields, Turbo and sharing", "The row with the ribbon", "Clock and date", "Meeting shortcuts", "Numbers", "Off: counts show as dots", "Projects and developer credit", "The Projects button and panel", "Motion", "Off: nothing slides or fades", "Take the tour", "About two minutes", "What is new"))
            assertTrue(t, js.contains("\"$t\""))
        // tabs: the messages and the state field the tab-layout work defines; hidden when the field is absent, and on phones
        assertTrue(c.contains("segEl(\"tabsPos\", [[\"TOP\", \"Top\"], [\"SIDE_START\", \"Left\"], [\"SIDE_END\", \"Right\"]], \"Tabs\")") && c.contains("segEl(\"tabsMode\", [[\"EXPANDED\", \"Expanded\"], [\"COMPACT\", \"Compact\"], [\"AUTO_HIDE\", \"Auto-hide\"]], \"Side tabs\")"))
        assertTrue(c.contains("send(\"tabs:\" + v)") && c.contains("send(\"tabmode:\" + v)") && c.contains("send(\"tabwidth:reset\")") && js.contains("send(\"tabhover:\" + (on ? \"on\" : \"off\"))"))
        assertFalse("the names the tab-layout work did not keep", js.contains("tabs:layout:") || js.contains("tabs:mode:") || js.contains("t.layout"))
        assertTrue(c.contains("var pos = t.position || \"TOP\", side = pos !== \"TOP\";") && c.contains("nt = typeof t.note === \"string\" ? t.note : \"\""))
        assertTrue(c.contains("var okT = !!t && typeof t === \"object\" && t.available !== false && F !== \"phone\";"))
        // the tour and the notes: a row only when the browser has something to open
        assertTrue(c.contains("send(\"page:tour\")") && c.contains("send(\"news:open\")") && c.contains("hasTour = s.tour === true, hasNews = typeof s.whatsNew === \"boolean\";"))
        val bridge = File("src/main/java/io/github/mackweb/browser/ui/MaterialYouBridge.kt").readText()
        assertTrue(bridge.contains("message == \"page:tour\" -> startTour()") && bridge.indexOf("message == \"page:tour\"") < bridge.indexOf("message.startsWith(\"page:\")"))
        assertTrue(File("src/main/java/io/github/mackweb/browser/ui/BrowserComponent.kt").readText().contains("newTab.tourAvailable = { true }"))
        // motion: the switch, and the system's reduced-motion setting
        val css = text("my-mackdex.css")
        assertTrue(css.contains("html.mdx-rm *, html.mdx-rm *::before, html.mdx-rm *::after {") && css.contains("@media (prefers-reduced-motion: reduce) {") && js.contains("root.classList.toggle(\"mdx-rm\", !on);"))
    }

    @Test fun surfacesAreOpaqueTokensWithOneHairlineAndOneShadow() {
        val css = text("my-mackdex.css")
        assertTrue(css.contains("--mdx-surface: var(--surface); --mdx-edge: var(--outline);") && !css.contains("--mdx-surface: color-mix"))
        for (sel in listOf(".mdx-tl {", ".mdx-sg {", ".mdx-trio3 {", ".mdx-cb .o {", ".mdx-ico {"))
            assertTrue(sel, Regex("(?m)^" + Regex.escape(sel) + "[^}]*background: var\\(--surface\\)[^}]*box-shadow: 0 0 0 1px var\\(--outline\\), var\\(--e1\\)").containsMatchIn(css))
        assertTrue(css.contains("background: var(--surface) !important; box-shadow: 0 0 0 1px var(--outline), var(--e1); outline: 0;"))   // the search bar
    }

    @Test fun theLayoutAnswersToThePagesOwnSizeAndMeetKeepsItsColoursInDark() {
        val css = text("my-mackdex.css"); val js = text("scripts/my-mackdex.js"); val pre = text("scripts/preload.js")
        // beside side tabs the page is narrower than the window: sizes come from the canvas and are observed there
        assertTrue(js.contains("W = cv.clientWidth; H = cv.clientHeight;") && js.contains("new ResizeObserver(function () { layout(); }).observe(cv);"))
        assertTrue(js.contains("function formOf(w, hh) { return w < 600 || (w < 880 && hh < 560) ? \"phone\" : (hh > w || w < 880) ? \"col\" : \"wide\"; }"))
        assertTrue("the same rule before first paint", pre.contains("root.classList.add(pw < 600 || (pw < 880 && ph < 560) ? 'mdx-phone' : (ph > pw || pw < 880) ? 'mdx-col' : 'mdx-wide');"))
        assertFalse("no width media queries decide the Mack layout", Regex("@media[^{]*(min|max)-width").containsMatchIn(css))
        assertTrue(css.contains("#analogClock, #digitalClock { width: 300px; height: 300px; flex: 0 0 auto; zoom: calc(var(--mdx-clock, 240) / 300); }"))
        assertTrue(js.contains("showPopover") && js.contains("Google Meet"))        // top-layer copy of the Meet icon: not inside the inverted root
    }

    @Test fun keyboardHidesTheShortcutsDockFromTheNativeSignalAndTheVisualViewport() {
        val css = text("my-mackdex.css"); val js = text("scripts/my-mackdex.js")
        assertTrue(css.contains(".mdx-kb #shortcuts-section { display: none !important; }"))
        assertTrue(js.contains("window.mdxIme = function") && js.contains("visualViewport") && js.contains("focusin"))
        assertTrue(js.contains("toggle(\"mdx-kb\"") || js.contains("toggle('mdx-kb'") || js.contains("mdx-kb"))
    }

    @Test fun tabletPortraitIsOneCentredColumnAndShortPagesDropTheClockInsteadOfOverlapping() {
        val css = text("my-mackdex.css"); val js = text("scripts/my-mackdex.js")
        assertTrue(css.contains("html.mdx-col #mdxCanvas { display: flex; flex-direction: column; align-items: center; }") && css.contains("html.mdx-col #leftDiv { flex: 0 0 auto; margin-top: var(--mdx-col-top, 140px); }"))
        assertTrue(js.contains("root.classList.toggle(\"mdx-zone-s\", spare < 380);") && css.contains("html.mdx-col.mdx-zone-s #leftDiv > *"))
        assertTrue(js.contains("var short = H < stack + 96 + 96;") && css.contains("html.mdx-wide.mdx-short #leftDiv { display: none !important; }"))
        assertTrue("the stack sits 16 dp above centre, never under 96 dp from the top", js.contains("Math.max(96, Math.round((H - stack) / 2 - 16))"))
    }

    @Test fun bottomNavIsFlatMonochromeWithAHollowBookmarkRibbon() {
        val src = java.io.File("src/main/java/io/github/mackweb/browser/ui/MobileBottomNavBar.kt").readText()
        assertTrue(src.contains("private fun bookmark(color: Int, filled: Boolean)") && src.contains("NavBarPolicy.bookmarkFilled(bookmarked)"))
        assertTrue(src.contains("NavBarPolicy.surface(kit.dark)") && src.contains("NavBarPolicy.ink(kit.dark)") && src.contains("NavBarPolicy.hairline(kit.dark)"))
        assertTrue(!src.contains("ribbonColor(") && src.contains("bar.elevation = 0f"))
    }
}
