package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class WarmSlotTest {
    private class V(val profile: String) { var destroyed = false }
    private fun slot(allowed: () -> Boolean = { true }, log: MutableList<V> = ArrayList()) =
        WarmSlot<V>({ V(it).also(log::add) }, { it.destroyed = true }, allowed) to log

    @Test fun aViewOfADeadProcessIsDroppedNotHandedOutAndLeftForTheCallerToDestroy() {
        val (s, log) = slot()
        s.fill("default")
        assertSame(log[0], s.drop())
        assertFalse(log[0].destroyed); assertFalse(s.isHolding)
        assertNull(s.take("default")); assertNull(s.drop())
        assertTrue(s.fill("default")); assertEquals("the next one is new", 2, log.size)
    }
    @Test fun holdsAtMostOneViewAndReusesItForTheSameProfile() {
        val (s, log) = slot()
        assertTrue(s.fill("default")); assertTrue(s.fill("default"))
        assertEquals(1, log.size)
        val v = s.take("default")!!
        assertSame(log[0], v); assertFalse(v.destroyed); assertFalse(s.isHolding)
        assertNull(s.take("default"))
    }
    @Test fun neverBuildsOrServesThePrivateProfile() {
        val (s, log) = slot()
        assertFalse(s.fill(Profiles.PRIVATE)); assertTrue(log.isEmpty())
        s.fill("default"); assertNull(s.take(Profiles.PRIVATE))
        assertTrue(log[0].destroyed)
    }
    @Test fun aViewBuiltForOneProfileIsNeverHandedToAnother() {
        val (s, log) = slot()
        s.fill("work")
        assertNull(s.take("default"))
        assertTrue("stale view destroyed", log[0].destroyed); assertFalse(s.isHolding)
        s.fill("work"); s.fill("home")
        assertTrue(log[1].destroyed); assertEquals("home", s.heldProfile)
        assertEquals("home", s.take("home")!!.profile)
    }
    @Test fun profileSwitchOrSignOutClearsTheSlot() {
        val (s, log) = slot(); s.fill("default"); s.clear()
        assertTrue(log[0].destroyed); assertFalse(s.isHolding); assertNull(s.heldProfile); assertNull(s.take("default"))
    }
    @Test fun memoryPressureEvictsFromRunningModerateUp() {
        listOf(5, 10, 15, 20, 40, 60, 80).forEach { lvl ->
            val (s, log) = slot(); s.fill("default"); s.trim(lvl)
            assertTrue("level $lvl", log[0].destroyed); assertFalse(s.isHolding)
        }
        val (s, log) = slot(); s.fill("default"); s.trim(0); assertFalse(log[0].destroyed); assertTrue(s.isHolding)
    }
    @Test fun lowRamDeviceNeverKeepsOne() {
        var low = true
        val (s, log) = slot({ !low })
        assertFalse(s.fill("default")); assertTrue(log.isEmpty())
        low = false; assertTrue(s.fill("default")); low = true
        assertFalse(s.fill("default")); assertTrue(log[0].destroyed)
    }
}

class DataSaverTest {
    @Test fun isOffByDefaultAndSendsAndInjectsNothingWhenOff() {
        assertFalse(DataSaver.DEFAULT_ON)
        assertTrue(DataSaver.headers(false).isEmpty()); assertEquals("", DataSaver.script(false))
        assertFalse(DataSaver.shouldTag(false, "https://example.com/", "GET", false, emptyMap()))
    }
    @Test fun onSendsSaveDataOnAndInjectsTheHints() {
        assertEquals(mapOf("Save-Data" to "on"), DataSaver.headers(true))
        val js = DataSaver.script(true)
        assertTrue(js.contains("saveData")); assertTrue(js.contains("'lazy'")); assertTrue(js.contains("'preload','none'")); assertTrue(js.contains("autoplay"))
        assertFalse("must never block or remove images", js.contains("removeChild") || js.contains(".remove()") || js.contains("display"))
    }
    @Test fun linkTapsAreTaggedOnlyWhenSafe() {
        fun t(url: String = "https://example.com/a", m: String? = "GET", redirect: Boolean = false, h: Map<String, String> = emptyMap()) = DataSaver.shouldTag(true, url, m, redirect, h)
        assertTrue(t())
        assertFalse("POST keeps its body", t(m = "POST")); assertFalse(t(redirect = true))
        assertFalse("no loop on a tagged load", t(h = mapOf("save-data" to "on")))
        assertFalse(t(url = "mackdex://settings")); assertFalse(t(url = "intent://x")); assertFalse(t(url = "javascript:alert(1)"))
    }
}

class PreconnectTest {
    @Test fun omniboxFocusWarmsOnlyTheDefaultSearchEngineOrigin() {
        assertEquals("https://duckduckgo.com", Preconnect.target(Preconnect.Trigger.OMNIBOX_FOCUS, "https://evil.example/", "https://duckduckgo.com/?q=%s"))
        assertEquals("https://www.google.com", Preconnect.target(Preconnect.Trigger.OMNIBOX_FOCUS, null, "https://www.google.com/search?q=%s"))
        assertNull(Preconnect.target(Preconnect.Trigger.OMNIBOX_FOCUS, null, null))
    }
    @Test fun tileDownWarmsOnlyThatTilesOrigin() {
        assertEquals("https://meet.google.com", Preconnect.target(Preconnect.Trigger.TILE_DOWN, "https://meet.google.com/new?x=1", "https://duckduckgo.com/?q=%s"))
        assertEquals("http://127.0.0.1:8766", Preconnect.target(Preconnect.Trigger.TILE_DOWN, "http://127.0.0.1:8766/plain.html", null))
    }
    @Test fun nothingUnsafeIsEverWarmed() {
        listOf("mackdex://downloads", "javascript:alert(1)", "data:text/html,x", "file:///etc/passwd", "intent://x", "", "https://user:pw@host.example/", "https:///nohost", "ftp://h/")
            .forEach { assertNull(it, Preconnect.originOf(it)) }
    }
    @Test fun gateStopsRepeatsWithinTheWindowAndBoundsItsMemory() {
        val g = Preconnect.Gate(windowMs = 1000, max = 3)
        assertTrue(g.allow("https://a", 0)); assertFalse(g.allow("https://a", 500)); assertTrue(g.allow("https://a", 1500))
        g.allow("https://b", 1); g.allow("https://c", 2); g.allow("https://d", 3)
        assertTrue("oldest forgotten", g.allow("https://a", 1501))
    }
    @Test fun scriptCannotBeBrokenOutOf() {
        val js = Preconnect.script("https://a.example'+alert(1)+'")
        assertFalse(js.contains("'+alert")); assertTrue(js.contains("preconnect")); assertTrue(js.contains("dns-prefetch"))
    }
    @Test fun thereIsNoIdlePath() {
        // The only triggers are the two user actions; nothing else can produce a target.
        assertEquals(setOf("OMNIBOX_FOCUS", "TILE_DOWN"), Preconnect.Trigger.entries.map { it.name }.toSet())
    }
}
