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
        // a new profile is Balanced: logo and clock, tabs, no widget (the status line and the link are on by default in LayoutPrefs)
        assertEquals("balanced", StartLayout.presetOf(p.head("a"), line = true, proj = true, widgets = p.widgets("a")))
    }
    @Test fun minimalHasNoLineNoLinkNoWidgetAndEverythingTurnsOnTheFourCardsWithTheClockBesideTheLogo() {
        val min = StartLayout.preset("minimal")!!; val all = StartLayout.preset("everything")!!
        assertFalse(min.line); assertFalse(min.proj); assertTrue(min.on.isEmpty())
        assertTrue(all.line && all.proj); assertEquals(setOf("shields", "turbo", "todo", "share"), all.on); assertEquals("both", all.head)
        assertTrue(StartLayout.WIDGETS.containsAll(all.on))
        assertNull(StartLayout.preset("bogus"))
    }
    @Test fun theCardRowIsFourCardsAndTheClockIsAChoiceForTheTopOfThePage() {
        assertEquals(listOf("shields", "turbo", "todo", "share"), StartLayout.WIDGETS)
        assertEquals(listOf("logo", "both", "clock", "none"), StartLayout.HEADS)
        assertTrue(StartLayout.decode("todo:1,shields:1").first { it.id == "todo" }.on)
        assertFalse("a new install starts with it off (Balanced has no widgets)", StartLayout.decode(null).first { it.id == "todo" }.on)
        // the Clock and Dynamic Mack cards are gone: a saved row that names them simply loses them
        assertEquals(listOf("shields", "turbo", "share", "todo"), StartLayout.decode("clock:1,shields:1,proj:1,turbo:0,share:0").map { it.id })
    }

    // ---- a row saved while Clock and Dynamic Mack were cards
    @Test fun aRowWithoutTheOldCardsNeedsNoMigration() {
        assertNull(StartLayout.migrate(null, null)); assertNull(StartLayout.migrate("", "logo")); assertNull(StartLayout.migrate("shields:1,turbo:0,todo:1,share:0", "logo"))
    }
    @Test fun theClockCardBecomesTheClockAtTheTopOfThePage() {
        // the top was the logo (or never chosen): the clock goes beside it
        assertEquals("both", StartLayout.migrate("shields:0,turbo:0,todo:0,clock:1,share:0,proj:0", null)!!.head)
        assertEquals("both", StartLayout.migrate("clock:1,shields:1", "logo")!!.head)
        // the top was empty: the clock takes it; it already was the clock: nothing to change
        assertEquals("clock", StartLayout.migrate("clock:1", "none")!!.head); assertNull(StartLayout.migrate("clock:1", "clock")!!.head)
        // the Clock card was off: the top of the page is left alone, whatever it was
        for (h in listOf(null, "logo", "clock", "none")) assertNull(StartLayout.migrate("shields:1,clock:0,proj:1", h)!!.head)
    }
    @Test fun theOrderAndTheSwitchesOfTheCardsThatRemainAreKept() {
        val m = StartLayout.migrate("proj:1,share:1,clock:0,turbo:0,shields:1,todo:0", "logo")!!
        assertEquals(listOf("share", "turbo", "shields", "todo"), m.widgets.map { it.id })
        assertEquals(setOf("share", "shields"), m.widgets.filter { it.on }.map { it.id }.toSet())
        // a damaged or hostile value cannot invent a card or lose one
        val odd = StartLayout.migrate("clock:1,clock:0,<script>:1,shields:1,,:", null)!!
        assertEquals(StartLayout.WIDGETS.toSet(), odd.widgets.map { it.id }.toSet()); assertEquals(4, odd.widgets.size)
    }
    @Test fun theOldEverythingPresetStaysEverything() {
        // with To-Do, and from before To-Do existed (To-Do then goes after Turbo): all four cards on, the clock beside the logo
        for (saved in listOf("shields:1,turbo:1,todo:1,clock:1,share:0,proj:0", "clock:1,shields:1,turbo:1,share:0,proj:0")) {
            val m = StartLayout.migrate(saved, "logo")!!
            assertTrue(saved, m.widgets.all { it.on }); assertEquals("both", m.head)
            assertEquals("everything", StartLayout.presetOf(m.head!!, true, true, m.widgets))
        }
        assertEquals(listOf("shields", "turbo", "todo", "share"), StartLayout.migrate("clock:1,shields:1,turbo:1,share:0,proj:0", null)!!.widgets.map { it.id })
        // anything else is not Everything: Share stays off
        assertFalse(StartLayout.migrate("shields:1,turbo:1,todo:0,clock:1,share:0,proj:1", "logo")!!.widgets.first { it.id == "share" }.on)
    }
    @Test fun theStoreMigratesOnceAndKeepsWhatTheUserChoosesAfterwards() {
        val kv = Mem(); val p = NewTabPrefs(kv)
        kv.put("nt_widgets_a", "shields:1,turbo:0,todo:0,clock:1,share:0,proj:1")
        assertEquals("both", p.head("a"))                                                    // reading the top is enough to migrate
        assertEquals(listOf("shields", "turbo", "todo", "share"), p.widgets("a").map { it.id }); assertEquals(listOf("shields"), p.widgets("a").filter { it.on }.map { it.id })
        assertEquals("shields:1,turbo:0,todo:0,share:0", kv.get("nt_widgets_a"))             // rewritten: the old cards are gone from the store
        p.setHead("a", "logo"); assertEquals("the user's later choice is never migrated again", "logo", p.head("a"))
        // the first thing asked can also be the row, or a write
        kv.put("nt_widgets_b", "clock:1"); assertTrue(p.widgets("b").none { it.on }); assertEquals("both", p.head("b"))
        kv.put("nt_widgets_c", "clock:1,todo:0"); p.setWidgets("c", StartLayout.toggle(p.widgets("c"), "todo", true)); assertEquals("both", p.head("c")); assertTrue(p.widgets("c").first { it.id == "todo" }.on)
        assertEquals("a profile with nothing saved is not touched", "both", p.head("d")); assertNull(kv.get("nt_head_d")); assertNull(kv.get("nt_widgets_d"))
    }
    @Test fun anyLaterChangeReadsAsCustomAndPickingAPresetResetsToIt() {
        var w = StartLayout.decode(null)
        assertEquals("balanced", StartLayout.presetOf("both", true, true, w))
        w = StartLayout.toggle(w, "share", true)
        assertEquals("custom", StartLayout.presetOf("both", true, true, w))
        assertEquals("custom", StartLayout.presetOf("clock", true, true, StartLayout.decode(null)))
        assertEquals("taking the clock away is a change too", "custom", StartLayout.presetOf("logo", true, true, StartLayout.decode(null)))
        w = StartLayout.apply(StartLayout.preset("everything")!!, w)
        assertEquals("everything", StartLayout.presetOf("both", true, true, w))
        w = StartLayout.apply(StartLayout.preset("minimal")!!, w)
        assertEquals("minimal", StartLayout.presetOf("logo", false, false, w))
    }

    // ---- widgets: on/off and order
    @Test fun widgetOrderAndSwitchesSurviveTheStore() {
        val p = NewTabPrefs(Mem())
        assertEquals(StartLayout.WIDGETS, p.widgets("a").map { it.id }); assertTrue(p.widgets("a").none { it.on })
        p.setWidgets("a", StartLayout.reorder(StartLayout.toggle(p.widgets("a"), "share", true), listOf("share", "shields", "turbo", "todo")))
        assertEquals(listOf("share", "shields", "turbo", "todo"), p.widgets("a").map { it.id })
        assertEquals(listOf("share"), p.widgets("a").filter { it.on }.map { it.id })
        assertTrue("profiles never share them", p.widgets("b").none { it.on })
    }
    @Test fun aPresetKeepsTheUsersOrder() {
        val mine = StartLayout.reorder(StartLayout.decode(null), listOf("turbo", "share", "shields", "todo"))
        val out = StartLayout.apply(StartLayout.preset("everything")!!, mine)
        assertEquals(listOf("turbo", "share", "shields", "todo"), out.map { it.id })
        assertEquals(setOf("shields", "turbo", "todo", "share"), out.filter { it.on }.map { it.id }.toSet())
    }
    @Test fun aBadOrderFromThePageCannotLoseOrInventAWidget() {
        val out = StartLayout.reorder(StartLayout.decode("shields:1"), listOf("share", "share", "<script>", "notes", "clock"))
        assertEquals(StartLayout.WIDGETS.toSet(), out.map { it.id }.toSet()); assertEquals(4, out.size)
        assertEquals("share", out.first().id); assertTrue(out.first { it.id == "shields" }.on)
        assertEquals(StartLayout.WIDGETS.size, StartLayout.decode("shields:1,shields:0,nope:1,,:").size)
    }

    // ---- "Page scrolls" and the bands below the first screen
    @Test fun thePageScrollsUnlessTheUserTurnedThatOffAndTheChoiceIsPerProfile() {
        val kv = Mem(); val p = NewTabPrefs(kv)
        assertTrue("a new profile scrolls", p.scroll("a"))
        kv.put("nt_head_old", "clock"); assertTrue("so does one from before the choice existed", p.scroll("old"))
        p.setScroll("a", false); assertFalse(p.scroll("a")); assertTrue(p.scroll("b"))
        p.setScroll("a", true); assertTrue(p.scroll("a"))
        p.setScroll("a", false); p.forget("a"); assertTrue("dropped with the profile", p.scroll("a"))
    }
    @Test fun aBandBelowTheFirstScreenIsOffUntilChosenAndOnlyKnownNamesAreKept() {
        val kv = Mem(); val p = NewTabPrefs(kv)
        assertEquals(listOf("shields", "turbo", "share"), StartLayout.SECTIONS); assertTrue(p.below("a").isEmpty())
        p.setBelow("a", "turbo", true); p.setBelow("a", "shields", true); p.setBelow("a", "todo", true); p.setBelow("a", "<b>", true)
        assertEquals(setOf("shields", "turbo"), p.below("a")); assertEquals("shields,turbo", kv.get("nt_below_a"))
        p.setBelow("a", "shields", false); assertEquals(setOf("turbo"), p.below("a")); assertTrue(p.below("b").isEmpty())
        kv.put("nt_below_a", "share,nope,,share"); assertEquals(setOf("share"), p.below("a"))
        p.forget("a"); assertTrue(p.below("a").isEmpty())
    }
    @Test fun gettingBusyComesAtTheFifthWidgetAndAtTheThirdOnASmallPhone() {
        assertEquals(4, StartLayout.busyAbove(phone = false, heightDp = 800)); assertEquals(4, StartLayout.busyAbove(phone = true, heightDp = 852))
        assertEquals(2, StartLayout.busyAbove(phone = true, heightDp = 640))
    }

    // ---- stored choices
    @Test fun theTopIsLogoAndClockUntilTheUserChoosesAndEveryStoredChoiceIsKept() {
        assertEquals("both", StartLayout.DEFAULT_HEAD)
        for (h in StartLayout.HEADS) { val kv = Mem(); kv.put("nt_head_a", h); assertEquals(h, NewTabPrefs(kv).head("a")) }
        val off = NewTabPrefs(Mem()); off.setClock("a", false); assertEquals("the clock switched off stays off", "logo", off.head("a"))
        val my = NewTabPrefs(Mem()); my.adoptClock("a", materialYouClock = false, materialYouInUse = true); assertEquals("logo", my.head("a"))
    }
    @Test fun theClockStyleIsDigitalUntilChosenAndKeptPerProfile() {
        val kv = Mem(); val p = NewTabPrefs(kv)
        assertEquals(listOf("digital", "bold", "analog", "numbers"), StartLayout.CLOCK_STYLES)
        kv.put("nt_head_a", "clock"); assertEquals("an existing user keeps the digital clock", "digital", p.clockStyle("a"))
        p.setClockStyle("a", "analog"); p.setClockStyle("a", "<b>"); assertEquals("analog", p.clockStyle("a")); assertEquals("digital", p.clockStyle("b"))
        assertEquals("the style does not change what is at the top", "clock", p.head("a"))
        p.forget("a"); assertEquals("digital", p.clockStyle("a"))
    }
    @Test fun theStartPageLayoutIsCentredUntilChosenPerProfileAndValidated() {
        val p = NewTabPrefs(Mem())
        assertEquals(listOf("centred", "two"), StartLayout.LAYOUTS); assertEquals("centred", p.startLayout("a"))
        p.setStartLayout("a", "two"); p.setStartLayout("a", "<b>"); assertEquals("two", p.startLayout("a")); assertEquals("centred", p.startLayout("b"))
        p.forget("a"); assertEquals("centred", p.startLayout("a"))
    }
    @Test fun headRowTabAndWallAreValidatedAndPerProfile() {
        val p = NewTabPrefs(Mem())
        assertEquals("both", p.head("a")); assertEquals("both", p.row("a")); assertEquals("", p.tab("a")); assertEquals("", p.wall("a"))
        p.setHead("a", "clock"); p.setRow("a", "meet"); p.setTab("a", "fav")
        p.setHead("a", "<b>"); p.setRow("a", "nope"); p.setTab("a", "x")
        assertEquals("clock", p.head("a")); assertEquals("meet", p.row("a")); assertEquals("fav", p.tab("a"))
        assertEquals("both", p.head("b"))
        assertFalse(p.backgroundChosen("a"))
        p.setWall("a", "../etc"); assertFalse(p.backgroundChosen("a"))
        p.setWall("a", "tide"); assertEquals("tide", p.wall("a")); assertEquals(NewTabBackground.WALL, p.background("a")); assertTrue(p.backgroundChosen("a"))
        p.forget("a"); assertEquals("both", p.head("a")); assertEquals("", p.wall("a")); assertFalse(p.backgroundChosen("a"))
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
