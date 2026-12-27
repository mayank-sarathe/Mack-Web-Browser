package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.KeyValue
import io.github.mackweb.browser.engine.NewTabPrefs
import io.github.mackweb.browser.engine.PrivacyStatsStore
import io.github.mackweb.browser.engine.SearchEngines
import io.github.mackweb.browser.engine.Shortcut
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

private class Mem : KeyValue {
    val m = HashMap<String, String?>()
    override fun get(key: String) = m[key]
    override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
}

class MyStateTest {
    private fun newtab(blocked: Long, shortcuts: List<Pair<String, String>> = emptyList(), mode: String = "SYSTEM", accent: String? = null, palette: String = "default") = JSONObject()
        .put("privacy", JSONObject().put("today", blocked).put("all", blocked * 2).put("dataToday", "1.2 MB").put("timeToday", "9 s").put("visible", true).put("meetings", true))
        .put("shortcuts", JSONArray().also { a -> shortcuts.forEach { a.put(JSONObject().put("n", it.first).put("u", it.second)) } })
        .put("icons", JSONObject()).put("mode", mode)
        .put("palette", JSONObject().put("id", palette).put("accent", accent ?: JSONObject.NULL))

    private fun build(nt: JSONObject, helper: String = "ready") = MyState.build(nt, SearchEngines.BUILT_IN, "google", { if (it == "meet") "data:image/png;base64,AA" else null }, helper)

    // ---- Privacy Stats bridge contract
    @Test fun bigScreenFlagIsPassedOnAndIsOffWhenAbsent() {
        assertFalse(build(newtab(1)).getBoolean("big"))
        assertTrue(build(newtab(1).put("big", true)).getBoolean("big"))
    }

    @Test fun privacyBlockIsPassedThroughWithEveryField() {
        val p = build(newtab(4321)).getJSONObject("privacy")
        assertEquals(4321L, p.getLong("today")); assertEquals(8642L, p.getLong("all")); assertEquals("1.2 MB", p.getString("dataToday")); assertEquals("9 s", p.getString("timeToday"))
        assertTrue(p.getBoolean("visible")); assertTrue(p.getBoolean("meetings"))
    }

    @Test fun messageTypeAndHelperAreStable() {
        val s = build(newtab(0), "missing")
        assertEquals("my", s.getString("type")); assertEquals("missing", s.getString("helper")); assertEquals("google", s.getString("engine"))
    }

    @Test fun liveCounterComesFromTheStoreNotFromConstants() {
        val store = PrivacyStatsStore(object : io.github.mackweb.browser.engine.StatsStorage {
            val m = HashMap<String, Any>()
            override fun getLong(key: String) = m[key] as Long? ?: 0L
            override fun putLong(key: String, value: Long) { m[key] = value }
            override fun getBoolean(key: String, default: Boolean) = m[key] as Boolean? ?: default
            override fun putBoolean(key: String, value: Boolean) { m[key] = value }
        })
        repeat(7) { store.recordBlocked("p1") }
        val snap = store.snapshot("p1")
        val j = JSONObject().put("blocked", snap.blocked).put("data", snap.dataSaved).put("time", snap.timeSaved)
        assertEquals(7L, j.getLong("blocked")); store.recordBlocked("p1"); assertEquals(8L, store.snapshot("p1").blocked)
        assertEquals(0L, store.snapshot("other").blocked)
    }

    // ---- Meetings + engines in the same message
    @Test fun sevenMeetingServicesWithBundledIconsWhereAvailable() {
        val m = build(newtab(0)).getJSONArray("meetings")
        assertEquals(7, m.length()); assertEquals("Google Meet", m.getJSONObject(0).getString("name"))
        assertTrue(m.getJSONObject(0).getString("img").startsWith("data:image/png")); assertTrue(m.getJSONObject(1).isNull("img"))
    }

    @Test fun enginesAreTheSearchBookList() {
        val e = build(newtab(0)).getJSONArray("engines")
        assertEquals(SearchEngines.BUILT_IN.size, e.length()); assertEquals(6, e.length())
        assertEquals(SearchEngines.BUILT_IN.map { it.id }, (0 until e.length()).map { e.getJSONObject(it).getString("id") })
    }

    // ---- shortcuts shared with Classic
    @Test fun classicShortcutsAppearInMaterialYouAndBack() {
        val prefs = NewTabPrefs(Mem())
        prefs.setShortcuts("p1", listOf(Shortcut("Wiki", "https://wikipedia.org/")))
        val fromClassic = JSONArray().also { a -> prefs.shortcuts("p1").forEach { a.put(JSONObject().put("n", it.name).put("u", it.url)) } }
        val shown = build(newtab(0).put("shortcuts", fromClassic)).getJSONArray("shortcuts")
        assertEquals("https://wikipedia.org/", shown.getJSONObject(0).getString("u"))

        // the page adds a tile and edits the first one: the whole list comes back and Classic sees it
        val page = JSONArray("""[{"name":"Wikipedia","url":"https://wikipedia.org/"},{"name":"","url":"github.com"},{"name":"bad","url":"javascript:alert(1)"}]""")
        prefs.setShortcuts("p1", ShortcutSync.fromPage(page))
        assertEquals(listOf("Wikipedia", "github.com", "bad"), prefs.shortcuts("p1").map { it.name })
        assertTrue(prefs.shortcuts("p1").all { it.url.startsWith("https://") })                 // a javascript: address can only become a plain web search
        assertEquals("https://github.com/".trimEnd('/'), prefs.shortcuts("p1")[1].url.trimEnd('/'))
        assertEquals(1, NewTabPrefs(Mem()).also { it.setShortcuts("p2", listOf(Shortcut("a", "https://a.test/"))) }.shortcuts("p2").size) // profiles stay separate
        assertTrue(prefs.shortcuts("p2").isEmpty())
    }

    @Test fun deletingEverythingEmptiesTheClassicList() {
        val prefs = NewTabPrefs(Mem()); prefs.setShortcuts("p", listOf(Shortcut("a", "https://a.test/")))
        prefs.setShortcuts("p", ShortcutSync.fromPage(JSONArray())); assertTrue(prefs.shortcuts("p").isEmpty())
    }

    @Test fun listIsCappedAtTheClassicLimit() {
        val a = JSONArray(); repeat(40) { a.put(JSONObject().put("name", "n$it").put("url", "https://s$it.test/")) }
        assertEquals(NewTabPrefs.MAX_SHORTCUTS, ShortcutSync.fromPage(a).size)
    }

    // ---- theme palette mapping
    @Test fun themeBlockMapsModeAndAccent() {
        val t = build(newtab(0, mode = "DARK", accent = "#ff5722", palette = "coral")).getJSONObject("theme")
        assertEquals("dark", t.getString("mode")); assertEquals("#ff5722", t.getString("accent")); assertEquals("coral", t.getString("palette"))
        val d = build(newtab(0)).getJSONObject("theme")
        assertEquals("light", d.getString("mode")); assertTrue(d.isNull("accent"))
        val sysDark = build(newtab(0, mode = "SYSTEM").also { it.getJSONObject("palette").put("dark", true) }).getJSONObject("theme")
        assertEquals("dark", sysDark.getString("mode"))
    }
}
