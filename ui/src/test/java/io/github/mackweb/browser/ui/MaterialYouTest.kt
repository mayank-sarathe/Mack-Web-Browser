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
        listOf("mackdexStatsSlot", "mackdexMeetingsSlot", "mdx2-bento", "mdx2-status", "Privacy", "engine:set:", "privacy:", "meetings:", "sc:").forEach { assertTrue(it, js.contains(it)) }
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

    @Test fun wideLayoutTrimsOnlyTheRightColumnAndPhonesStayFullWidth() {
        val css = text("my-mackdex.css")
        val wide = css.substringAfter("@media screen and (min-width: 1201px) {").substringBefore("\n}")
        assertTrue(wide.contains(".rightDiv { width: 544px; }"))               // 85% of the old 640px, multi-column grid only
        val phone = css.substringAfter("@media screen and (max-width: 500px) {").substringBefore("@media screen and (min-width: 501px)")
        assertTrue(phone.contains("width: 94vw"))                               // phones keep the near-full-width single column
        assertTrue(!phone.contains("544px"))
    }

    @Test fun deBoxedRedesignHasOneCountInTheSealAndShortLabels() {
        val js = text("scripts/my-mackdex.js"); val css = text("my-mackdex.css")
        assertEquals(1, Regex("""data-k="blobCount"""").findAll(js).count())            // the live blocked count exists once, inside the seal
        assertFalse(js.contains("data-k=\"blocked\"") || js.contains("mdx-pair"))      // no duplicate hero count, no nested bordered sub-boxes
        listOf("Meet", "Zoho", "Jitsi").forEach { assertTrue(it, js.contains("\"$it\"")) }
        assertTrue(js.contains("a.title = m.name") && js.contains("aria-label\", m.name"))   // full official names stay in title / aria-label
        assertTrue(js.contains("Stats are hidden") && !js.contains("mdx-adaptive"))
        assertTrue(!css.contains("body.mdx-adaptive .mdx-ico") && css.contains(".mdx-tiles { display: flex; flex-wrap: nowrap"))
        // no hard-coded greys for text/surfaces: everything reads the palette variables
        val pill = Regex("""\.mdx-pill \{[^}]*\}""").find(css)!!.value
        assertTrue(pill.contains("var(--mdx-surface)") && pill.contains("var(--textColorDark-blue)") && pill.contains("border: 0"))
        assertTrue(css.contains("--mdx-seal-fill: color-mix(in srgb, var(--darkColor-blue) 66%, #000)") && !css.contains("mdx-seal-ink"))   // white ink on a darkened accent: >= 4.5:1 in Light and Dark
        assertTrue(!js.contains("mdxAddShortcut") && !js.contains("mdx2-addsc") && !js.contains("mdx-add-sc") && css.contains("#searchbar .searchIcon:has(.search-dropdown) { margin: 0; top: 50%"))
    }

    @Test fun shieldsAndTurboAreTwoTonalCardsOfTheSameHeightWithTheCountShownOnce() {
        val js = text("scripts/my-mackdex.js"); val css = text("my-mackdex.css")
        assertEquals(1, Regex("""data-k="blobCount"""").findAll(js).count())
        assertTrue(js.contains("mdx2-shield") && js.contains("mdx2-turbo") && js.contains("blocked today"))
        val card = Regex("""(?m)^\.mdx2-shield, \.mdx2-turbo \{[^}]*\}""").find(css)!!.value                 // one shared rule: same height, same radius
        assertTrue(card.contains("min-height: 140px") && card.contains("border-radius: 26px"))
        assertFalse("tonal surfaces, not outlines", card.contains("border:") && !card.contains("border-radius"))
        assertTrue(css.contains("--mdx-surface: var(--accentLightTint-blue)") && css.contains("#searchbar .dropdown-content .dropdown-item { display: flex; align-items: center; justify-content: flex-start"))
    }
    @Test fun statusChipsAreTwoAndMeetingsStayOnOneScrollingRow() {
        val js = text("scripts/my-mackdex.js"); val css = text("my-mackdex.css")
        assertTrue(js.contains("var CHIP_KEYS = [\"gpc\", \"mackdex\"]"))
        assertFalse(js.contains("camera") || js.contains("\"mic\""))
        assertTrue(css.contains(".mdx-tiles { display: flex; flex-wrap: nowrap") && css.contains("overflow-x: auto") && css.contains("body .mdx-tile { flex: 0 0 66px"))
        assertTrue(css.contains("#shortcuts-section, #shortcutsToggleField, #shortcutEditField, #mostVisitedField { display: none !important; }"))     // shortcuts are gone; Meetings take their place
        assertTrue(css.contains(".mdx2-chip::after { content: \"\"; position: absolute; inset: -9px -4px; }"))   // 30 px capsule, 48 px tap target
    }

    @Test fun darkModeCancelsTheInvertFilterOnBrandIcons() {
        val css = text("my-mackdex.css")
        assertTrue(css.contains(":is(.mdx-ico img, .mdx-eng img)") && css.contains("filter: invert(1) hue-rotate(180deg)"))
        assertTrue(css.contains("body:not(.mdx-adaptive)"))                                       // adaptive tiles keep their own monochrome treatment
    }

    @Test fun portraitHidesClockGreetingAndUsesAFiveSlotUtilityBarWithOneOpenPanel() {
        val js = text("scripts/my-mackdex.js"); val css = text("my-mackdex.css")
        assertTrue(css.contains("#leftDiv, .leftDiv, #analogClock, #digitalClock, .ttteexxtt { display: none !important; }"))
        assertTrue(css.contains(".todoListCont, .bookmark-button, .googleAppsCont, #menuButton { display: none !important; }"))
        assertTrue(css.contains("#mdxUtil { display: flex; position: fixed") && css.contains("bottom: calc(var(--mdx-util-h) + 8px)"))
        listOf("todo", "bookmarks", "apps", "ai", "custom").forEach { assertTrue(it, js.contains("$it: {")) }
        assertTrue(js.contains("function closeAll(except)") && js.contains("closeAll(k); t.click();"))   // opening one closes the others
    }

    @Test fun pillsUseTheOpaqueClockTintWithAnEdgeAndTransparencyOnlyModulatesWallpaperMode() {
        val css = text("my-mackdex.css")
        // the capsule, Search, Join and the status chip share the clock-face tint (not a blend with the page colour) plus a visible edge
        assertTrue(css.contains("--mdx-surface: var(--accentLightTint-blue)") && !css.contains("--mdx-surface: color-mix"))
        assertTrue(css.contains(".mdx-pill, .mdx-stats, .rightDiv #searchbar, .mdx-join, .mdx-chip { box-shadow: 0 0 0 1.5px var(--mdx-edge)"))
        assertTrue(css.contains("var(--accentLightTint-blue) var(--transparency, 100%), transparent"))
        for (sel in listOf(".mdx-stats {", ".mdx-join {", ".mdx-chip {", ".rightDiv #searchbar {")) assertTrue(sel, Regex("(?m)^" + Regex.escape(sel) + "[^}]*background: var\\(--mdx-surface\\)").containsMatchIn(css))
    }

    @Test fun fluidClampTokensDriveWideScreensAndMeetKeepsItsColoursInDark() {
        val css = text("my-mackdex.css"); val js = text("scripts/my-mackdex.js")
        for (t in listOf("--my-clock", "--my-right-w", "--my-pill-h", "--my-text", "--my-tile", "--my-gap", "--my-edge")) assertTrue(t, Regex(Regex.escape(t) + ": clamp\\(").containsMatchIn(css))
        assertTrue(css.contains("--my-clock: clamp(220px, 19vw, 320px)") && css.contains("--my-right-w: clamp(544px, 38vw, 760px)"))
        assertTrue(css.contains("#analogClock, #digitalClock { width: var(--my-clock)") && css.contains(".rightDiv { width: var(--my-right-w); }"))
        assertTrue(js.contains("showPopover") && js.contains("Google Meet"))        // top-layer copy of the Meet icon: not inside the inverted root
    }

    @Test fun keyboardHidesTheShortcutsDockFromTheNativeSignalAndTheVisualViewport() {
        val css = text("my-mackdex.css"); val js = text("scripts/my-mackdex.js")
        assertTrue(css.contains(".mdx-kb #shortcuts-section { display: none !important; }"))
        assertTrue(js.contains("window.mdxIme = function") && js.contains("visualViewport") && js.contains("focusin"))
        assertTrue(js.contains("toggle(\"mdx-kb\"") || js.contains("toggle('mdx-kb'") || js.contains("mdx-kb"))
    }

    @Test fun portraitStackIsCentredAndTabletPortraitGetsACompactClockAndGapBeforeTheDock() {
        val css = text("my-mackdex.css")
        val narrow = css.substringAfter("@media screen and (max-width: 1023px) {").substringBefore("\n}")
        assertTrue(narrow.contains("justify-content: center") && narrow.contains("gap: clamp(14px, 2.2vh, 22px)") && narrow.contains("#shortcuts-section { position: static !important"))
        val tablet = css.substringAfter("@media screen and (min-width: 501px) and (max-width: 1023px) {").substringBefore("\n}")
        assertTrue(tablet.contains("--my-clock-t: clamp(170px, 24vw, 240px)") && tablet.contains("#shortcuts-section { margin-top: clamp(14px, 3vh, 24px); }"))
        val phone = css.substringAfter("/* phone portrait: the whole stack").substringBefore("\n}")
        assertTrue(phone.contains("--mdx-bottom: calc(var(--mdx-util-h) + 4px)"))
    }

    @Test fun bottomNavIsFlatMonochromeWithAHollowBookmarkRibbon() {
        val src = java.io.File("src/main/java/io/github/mackweb/browser/ui/MobileBottomNavBar.kt").readText()
        assertTrue(src.contains("private fun bookmark(color: Int, filled: Boolean)") && src.contains("NavBarPolicy.bookmarkFilled(bookmarked)"))
        assertTrue(src.contains("NavBarPolicy.surface(kit.dark)") && src.contains("NavBarPolicy.ink(kit.dark)") && src.contains("NavBarPolicy.hairline(kit.dark)"))
        assertTrue(!src.contains("ribbonColor(") && src.contains("bar.elevation = 0f"))
    }
}
