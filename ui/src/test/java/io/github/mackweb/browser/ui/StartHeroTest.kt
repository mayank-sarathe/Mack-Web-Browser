package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.ZoneOffset

class StartHeroTest {
    private val src = "src/main/java/io/github/mackweb/browser/ui/"
    private val home = File("src/main/res/raw/home.html").readText()
    private val my = File("src/main/assets/material-you/scripts/my-mackdex.js").readText()
    private val layout = File(src + "LayoutPrefs.kt").readText()
    private val controller = File(src + "NewTabController.kt").readText()
    private val state = File(src + "MyState.kt").readText()

    @Test fun heroToggleIsOnByDefaultAndStoredInTheSamePrefsAsTheOtherLayoutChoices() {
        assertTrue(layout.contains("prefs.getBoolean(PrefKeys.START_HERO, true)")) // default ON
        assertEquals("start_hero", PrefKeys.START_HERO)
        assertTrue(layout.contains("putBoolean(PrefKeys.START_HERO, v)"))
    }
    @Test fun bothCustomizeMenusSendTheSameMessageAndTheControllerStoresIt() {
        assertTrue(home.contains("'hero:'+(on?'hide':'show')")); assertTrue(my.contains("show(\"hero\", on)") && my.contains("function show(key, on) { send(key + \":\" + (on ? \"show\" : \"hide\")); }"))
        assertTrue(controller.contains("message.startsWith(\"hero:\") -> layout.startHero = message.removePrefix(\"hero:\") == \"show\""))
        // both pages are drawn from the one payload: Classic from `newtab`, Material You from `my` (built from the same newtab object)
        assertTrue(controller.contains("o.put(\"hero\", layout.startHero)") && controller.contains("o.put(\"turbo\", turboJson())"))
        assertTrue(state.contains("newtab.optBoolean(\"hero\", true)") && state.contains("newtab.optJSONObject(\"turbo\")"))
        // Classic ("Open Sky"): the hero is the one status line, and its Customize switch is the same stored choice
        assertTrue(home.contains("id=\"sw-line\"") && home.contains("L.hidden=n.hero===false||!segs.length"))
        assertTrue(my.contains("hero: { title: \"Shields, Turbo and sharing\"") && my.contains("s.hero !== false"))
    }
    @Test fun connectionsMessagesAreWhitelistedAndShareTheDownloadsSettingStore() {
        assertTrue(controller.contains("it == 0 || it in io.github.mackweb.browser.engine.ThreadPolicy.choices"))
        assertTrue(File(src + "BrowserComponent.kt").readText().contains("DownloadPrefs(prefs)")) // the very store Settings > Downloads writes
        assertTrue(File(src + "BrowserComponent.kt").readText().contains("key == PrefKeys.DL_THREADS")) // a Settings change redraws open Start Pages
        listOf(home, my).forEach { assertTrue(it.contains("dl:threads:")) }
    }
    @Test fun routesGoThroughPageMessagesNeverOpenMack() {
        listOf(home, my).forEach { assertTrue(it.contains("page:downloads")); assertFalse(it.contains("open:mack://")) }
        assertEquals(InternalPage.DOWNLOADS to null, PageRoutes.parse("page:downloads"))
        assertTrue(home.contains("page:shields") && my.contains("page:shields"))
    }

    private class Mem : HistoryStorage { var t = ""; override fun read() = t; override fun write(text: String) { t = text } }
    @Test fun classicDesktopClassicPhoneAndMaterialYouReceiveTheIdenticalSnapshot() {
        val h = ShieldsHistory(Mem(), { 1_766_620_800_000L }, ZoneOffset.UTC).also { it.seedOnce(102, 8091); repeat(5) { _ -> it.record("a.example") } }
        for (shown in listOf(true, false)) {
            val p = PrivacyPayload.json(PrivacyStatsSnapshot.of(h, shown), true, true)
            // the `newtab` payload (Classic desktop and phone: the same page, same message) and the `my` payload (Material You) carry this one object
            val newtab = JSONObject().put("privacy", p).put("hero", true)
            val my = MyState.build(newtab, emptyList(), "", { null }, "missing").getJSONObject("privacy")
            for (k in listOf("today", "all", "bytesToday", "bytesAll", "msToday", "msAll", "dataToday", "dataAll", "timeToday", "timeAll", "visible"))
                assertEquals(k, p.get(k), my.get(k))
            assertEquals(shown, my.getBoolean("visible")); assertEquals(5 + 102, my.getInt("today")); assertEquals(5 + 8091, my.getInt("all"))
            assertEquals((5 + 102) * 18_000L, my.getLong("bytesToday")); assertEquals((5 + 102) * 120L, my.getLong("msToday"))
        }
    }
    @Test fun turboPayloadReachesMaterialYouUnchanged() {
        val v = TurboDownloads.view(16)
        val newtab = JSONObject().put("turbo", JSONObject().put("pill", v.pill).put("subtitle", v.subtitle)).put("hero", false)
        val out = MyState.build(newtab, emptyList(), "", { null }, "ready")
        assertEquals(v.pill, out.getJSONObject("turbo").getString("pill")); assertFalse(out.getBoolean("hero"))
    }
    @Test fun meetingHostsTravelInTheSamePayloadToBothPages() {
        assertTrue(controller.contains("o.put(\"meetHosts\", org.json.JSONArray(io.github.mackweb.browser.engine.MeetingServices.HOSTS))"))
        assertTrue(state.contains("newtab.optJSONArray(\"meetHosts\")"))
        val newtab = JSONObject().put("meetHosts", org.json.JSONArray(MeetingServices.HOSTS))
        val out = MyState.build(newtab, emptyList(), "", { null }, "ready")
        assertEquals(MeetingServices.HOSTS, (0 until out.getJSONArray("meetHosts").length()).map { out.getJSONArray("meetHosts").getString(it) })
    }
}
