package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** The Classic Start Page ("Open Sky"): presets, the widget shelf, the stored choices, the readability rule and the per-day totals. */
class StartLayoutTest {
    private class Mem : KeyValue { val m = HashMap<String, String?>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String?) { m[key] = value } }
    private class Hist : HistoryStorage { var t = ""; override fun read() = t; override fun write(text: String) { t = text } }
    private fun at(day: String) = LocalDate.parse(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() + 3_600_000

    // ---- presets
    @Test fun thereAreThreePresetsAndBalancedIsTheDefault() {
        assertEquals(listOf("minimal", "balanced", "everything"), StartLayout.PRESETS.map { it.id })
        assertEquals("balanced", StartLayout.DEFAULT_PRESET)
        val p = NewTabPrefs(Mem())
        // a new profile is Balanced: logo, tabs, no widget (the status line and the link are on by default in LayoutPrefs)
        assertEquals("balanced", StartLayout.presetOf(p.head("a"), line = true, proj = true, widgets = p.widgets("a")))
    }
    @Test fun minimalHasNoLineNoLinkNoWidgetAndEverythingTurnsOnRealWidgetsOnly() {
        val min = StartLayout.preset("minimal")!!; val all = StartLayout.preset("everything")!!
        assertFalse(min.line); assertFalse(min.proj); assertTrue(min.on.isEmpty())
        assertTrue(all.line && all.proj); assertEquals(setOf("shields", "turbo", "todo", "clock"), all.on)
        assertTrue(StartLayout.WIDGETS.containsAll(all.on))
        assertNull(StartLayout.preset("bogus"))
    }
    @Test fun theToDoWidgetIsOfferedNowThatClassicHasATaskStore() {
        assertEquals(listOf("shields", "turbo", "todo", "clock", "share", "proj"), StartLayout.WIDGETS)
        assertTrue(StartLayout.decode("todo:1,shields:1").first { it.id == "todo" }.on)
        assertFalse("a new install starts with it off (Balanced has no widgets)", StartLayout.decode(null).first { it.id == "todo" }.on)
    }
    @Test fun aShelfSavedBeforeToDoExisted() {
        // exactly the old Everything preset: it stays Everything, with To-Do after Turbo; the user's order is kept
        val old = StartLayout.decode("clock:1,shields:1,turbo:1,share:0,proj:0")
        assertEquals(listOf("clock", "shields", "turbo", "todo", "share", "proj"), old.map { it.id })
        assertEquals("everything", StartLayout.presetOf("logo", true, true, old))
        // any other saved shelf: To-Do is added at the end, off, and nothing else moves
        val custom = StartLayout.decode("clock:1,shields:0,turbo:1,share:0,proj:0")
        assertEquals(listOf("clock", "shields", "turbo", "share", "proj", "todo"), custom.map { it.id }); assertFalse(custom.last().on)
        // once To-Do is part of what was saved, its switch is the user's and is never turned back on
        val off = StartLayout.decode(StartLayout.encode(StartLayout.toggle(old, "todo", false)))
        assertFalse(off.first { it.id == "todo" }.on); assertEquals("custom", StartLayout.presetOf("logo", true, true, off))
    }
    @Test fun anyLaterChangeReadsAsCustomAndPickingAPresetResetsToIt() {
        var w = StartLayout.decode(null)
        assertEquals("balanced", StartLayout.presetOf("logo", true, true, w))
        w = StartLayout.toggle(w, "clock", true)
        assertEquals("custom", StartLayout.presetOf("logo", true, true, w))
        assertEquals("custom", StartLayout.presetOf("clock", true, true, StartLayout.decode(null)))
        w = StartLayout.apply(StartLayout.preset("everything")!!, w)
        assertEquals("everything", StartLayout.presetOf("logo", true, true, w))
        w = StartLayout.apply(StartLayout.preset("minimal")!!, w)
        assertEquals("minimal", StartLayout.presetOf("logo", false, false, w))
    }

    // ---- widgets: on/off and order
    @Test fun widgetOrderAndSwitchesSurviveTheStore() {
        val p = NewTabPrefs(Mem())
        assertEquals(StartLayout.WIDGETS, p.widgets("a").map { it.id }); assertTrue(p.widgets("a").none { it.on })
        p.setWidgets("a", StartLayout.reorder(StartLayout.toggle(p.widgets("a"), "clock", true), listOf("clock", "proj", "shields", "turbo", "share", "todo")))
        assertEquals(listOf("clock", "proj", "shields", "turbo", "share", "todo"), p.widgets("a").map { it.id })
        assertEquals(listOf("clock"), p.widgets("a").filter { it.on }.map { it.id })
        assertTrue("profiles never share them", p.widgets("b").none { it.on })
    }
    @Test fun aPresetKeepsTheUsersOrder() {
        val mine = StartLayout.reorder(StartLayout.decode(null), listOf("proj", "clock", "turbo", "share", "shields", "todo"))
        val out = StartLayout.apply(StartLayout.preset("everything")!!, mine)
        assertEquals(listOf("proj", "clock", "turbo", "share", "shields", "todo"), out.map { it.id })
        assertEquals(setOf("shields", "turbo", "todo", "clock"), out.filter { it.on }.map { it.id }.toSet())
    }
    @Test fun aBadOrderFromThePageCannotLoseOrInventAWidget() {
        val out = StartLayout.reorder(StartLayout.decode("shields:1"), listOf("clock", "clock", "<script>", "notes"))
        assertEquals(StartLayout.WIDGETS.toSet(), out.map { it.id }.toSet()); assertEquals(6, out.size)
        assertEquals("clock", out.first().id); assertTrue(out.first { it.id == "shields" }.on)
        assertEquals(StartLayout.WIDGETS.size, StartLayout.decode("shields:1,shields:0,nope:1,,:").size)
    }
    @Test fun gettingBusyComesAtTheFifthWidgetAndAtTheThirdOnASmallPhone() {
        assertEquals(4, StartLayout.busyAbove(phone = false, heightDp = 800)); assertEquals(4, StartLayout.busyAbove(phone = true, heightDp = 852))
        assertEquals(2, StartLayout.busyAbove(phone = true, heightDp = 640))
    }

    // ---- stored choices
    @Test fun headRowTabAndWallAreValidatedAndPerProfile() {
        val p = NewTabPrefs(Mem())
        assertEquals("logo", p.head("a")); assertEquals("both", p.row("a")); assertEquals("", p.tab("a")); assertEquals("", p.wall("a"))
        p.setHead("a", "clock"); p.setRow("a", "meet"); p.setTab("a", "fav")
        p.setHead("a", "<b>"); p.setRow("a", "nope"); p.setTab("a", "x")
        assertEquals("clock", p.head("a")); assertEquals("meet", p.row("a")); assertEquals("fav", p.tab("a"))
        assertEquals("logo", p.head("b"))
        assertFalse(p.backgroundChosen("a"))
        p.setWall("a", "../etc"); assertFalse(p.backgroundChosen("a"))
        p.setWall("a", "tide"); assertEquals("tide", p.wall("a")); assertEquals(NewTabBackground.WALL, p.background("a")); assertTrue(p.backgroundChosen("a"))
        p.forget("a"); assertEquals("logo", p.head("a")); assertEquals("", p.wall("a")); assertFalse(p.backgroundChosen("a"))
    }
    @Test fun fiveBuiltInWallpapersEachCarryATone() {
        assertEquals(listOf("dusk", "ribbon", "aurora", "dawn", "tide"), StartLayout.WALLS.keys.toList())
        assertEquals("d", StartLayout.WALLS["dusk"]); assertEquals("l", StartLayout.WALLS["dawn"]); assertEquals("l", StartLayout.WALLS["tide"])
        assertEquals("dusk", StartLayout.defaultWall(dark = true)); assertEquals("dawn", StartLayout.defaultWall(dark = false))
    }

    // ---- readability rule for a user's picture
    @Test fun aCalmDarkOrLightBandNeedsNoPool() {
        val dark = WallpaperTone.measure(IntArray(400) { 0x101828 }); assertFalse(dark.light); assertEquals(0.0, dark.pool, 0.0)
        val light = WallpaperTone.measure(IntArray(400) { 0xF4F5FA }); assertTrue(light.light); assertEquals(0.0, light.pool, 0.0)
    }
    @Test fun aMixedBandGetsOnlyAsMuchPoolAsItNeedsToReach4Point5() {
        // a dark picture with a bright streak: white text over the streak fails, so a dark pool is drawn, just strong enough
        val px = IntArray(1000) { if (it < 100) 0xF0F0F0 else 0x202838 }
        val r = WallpaperTone.measure(px)
        assertFalse(r.light); assertTrue(r.pool > 0.0 && r.pool <= WallpaperTone.MAX_POOL)
        fun mixed(a: Double) = WallpaperTone.luminance((0xF0 * (1 - a)).toInt(), (0xF0 * (1 - a)).toInt(), (0xF0 * (1 - a)).toInt())
        assertTrue(WallpaperTone.contrast(1.0, mixed(r.pool)) >= 4.4)
        assertTrue("not stronger than needed", WallpaperTone.contrast(1.0, mixed(r.pool - 0.08)) < 4.5)
        // the mirror case: a light picture with a dark streak gets a white pool
        val l = WallpaperTone.measure(IntArray(1000) { if (it < 100) 0x101010 else 0xE8ECF4 })
        assertTrue(l.light); assertTrue(l.pool > 0.0)
    }
    @Test fun aFewStrayPixelsUnderThreePercentDoNotForceAPool() {
        val r = WallpaperTone.measure(IntArray(1000) { if (it < 20) 0xFFFFFF else 0x182030 })
        assertEquals(0.0, r.pool, 0.0)
    }
    @Test fun toneSurvivesTheStoreAndABadValueIsIgnored() {
        val p = NewTabPrefs(Mem()); assertNull(p.imageTone("a"))
        p.setImageTone("a", WallpaperTone.Result(true, 0.24)); assertEquals(WallpaperTone.Result(true, 0.24), p.imageTone("a"))
        assertNull(WallpaperTone.decode("x:1")); assertNull(WallpaperTone.decode("d:abc")); assertEquals(WallpaperTone.MAX_POOL, WallpaperTone.decode("d:9")!!.pool, 0.0)
        assertEquals(WallpaperTone.Result(false, 0.0), WallpaperTone.measure(IntArray(0)))
    }

    // ---- per-day totals for the bars
    @Test fun dailyTotalsStartAtTheFirstRecordedDayAndNeverInventEarlierDays() {
        var now = at("2026-12-20"); val h = ShieldsHistory(Hist(), { now }, ZoneOffset.UTC)
        assertTrue(h.dailyTotals().isEmpty())
        repeat(3) { h.record("a.example") }
        assertEquals(listOf("2026-12-20" to 3L), h.dailyTotals())                 // one day: the page draws no bars
        now = at("2026-12-23"); repeat(5) { h.record("b.example") }
        // the two quiet days in between are real zeros; nothing before the 20th is shown
        assertEquals(listOf("2026-12-20" to 3L, "2026-12-21" to 0L, "2026-12-22" to 0L, "2026-12-23" to 5L), h.dailyTotals())
        now = at("2026-12-30"); h.record("c.example")
        assertEquals(7, h.dailyTotals().size); assertEquals("2026-12-24" to 0L, h.dailyTotals().first()); assertEquals("2026-12-30" to 1L, h.dailyTotals().last())
        assertEquals(h.last7Days(), h.dailyTotals().sumOf { it.second })
    }
    @Test fun theSnapshotCarriesTheSameDays() {
        var now = at("2026-12-20"); val h = ShieldsHistory(Hist(), { now }, ZoneOffset.UTC)
        h.record("a.example"); now = at("2026-12-21"); h.record("a.example"); h.record("a.example")
        val s = PrivacyStatsSnapshot.of(h, showNumbers = true)
        assertEquals(listOf("2026-12-20" to 1L, "2026-12-21" to 2L), s.daily); assertEquals(2L, s.blockedToday)
        h.clear(); assertTrue(PrivacyStatsSnapshot.of(h, true).daily.isEmpty())
    }
}
