package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import android.view.KeyEvent
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.TabBarPosition
import io.github.mackweb.browser.engine.TabLayoutPolicy
import io.github.mackweb.browser.engine.TabPanelMode
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/** A SharedPreferences that lives in a map, so the saved tab layout and its migration run on the JVM. */
internal class MapPrefs(val map: MutableMap<String, Any?> = HashMap()) : SharedPreferences {
    var writes = 0
    override fun getAll(): MutableMap<String, *> = map
    override fun getString(k: String, d: String?): String? = map[k] as String? ?: d
    @Suppress("UNCHECKED_CAST") override fun getStringSet(k: String, d: MutableSet<String>?): MutableSet<String>? = map[k] as MutableSet<String>? ?: d
    override fun getInt(k: String, d: Int): Int = map[k] as Int? ?: d
    override fun getLong(k: String, d: Long): Long = map[k] as Long? ?: d
    override fun getFloat(k: String, d: Float): Float = map[k] as Float? ?: d
    override fun getBoolean(k: String, d: Boolean): Boolean = map[k] as Boolean? ?: d
    override fun contains(k: String): Boolean = map.containsKey(k)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val ops = ArrayList<() -> Unit>()
        private fun put(k: String, v: Any?) = apply { ops += { map[k] = v } }
        override fun putString(k: String, v: String?) = put(k, v)
        override fun putStringSet(k: String, v: MutableSet<String>?) = put(k, v)
        override fun putInt(k: String, v: Int) = put(k, v)
        override fun putLong(k: String, v: Long) = put(k, v)
        override fun putFloat(k: String, v: Float) = put(k, v)
        override fun putBoolean(k: String, v: Boolean) = put(k, v)
        override fun remove(k: String) = apply { ops += { map.remove(k) } }
        override fun clear() = apply { ops += { map.clear() } }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() { writes++; ops.forEach { it() }; ops.clear() }
    }
}

/** The saved tab layout: defaults, the one-time migration of the old "Vertical tabs" switch, and what each setter writes. */
class TabLayoutPrefsTest {
    @Test fun aFreshInstallHasTabsOnTopAndWritesNothing() {
        val p = MapPrefs(); val l = LayoutPrefs(p)
        assertEquals(TabBarPosition.TOP, l.tabLayout); assertEquals(TabPanelMode.EXPANDED, l.tabPanelMode); assertEquals(240, l.tabPanelWidthDp); assertTrue(l.tabPanelHoverOpen)
        assertTrue("nothing to migrate, nothing written", p.map.isEmpty())
    }
    @Test fun whoHadVerticalTabsKeepsThemOnTheSameEdge() {
        val p = MapPrefs(hashMapOf("vertical_tabs" to true, "vertical_tabs_collapsed" to false)); val l = LayoutPrefs(p)
        assertEquals(TabBarPosition.SIDE_START, l.tabLayout); assertEquals(TabPanelMode.EXPANDED, l.tabPanelMode); assertEquals(240, l.tabPanelWidthDp)
        assertEquals("SIDE_START", p.map[PrefKeys.TAB_LAYOUT]); assertEquals("EXPANDED", p.map[PrefKeys.TAB_PANEL_MODE])
        assertFalse("the old keys are gone", p.contains("vertical_tabs") || p.contains("vertical_tabs_collapsed"))
    }
    @Test fun aCollapsedRailComesBackCompact() {
        val l = LayoutPrefs(MapPrefs(hashMapOf("vertical_tabs" to true, "vertical_tabs_collapsed" to true)))
        assertEquals(TabBarPosition.SIDE_START, l.tabLayout); assertEquals(TabPanelMode.COMPACT, l.tabPanelMode)
    }
    @Test fun whoHadHorizontalTabsStaysOnTop() {
        val p = MapPrefs(hashMapOf("vertical_tabs" to false, "vertical_tabs_collapsed" to true)); val l = LayoutPrefs(p)
        assertEquals(TabBarPosition.TOP, l.tabLayout); assertEquals(TabPanelMode.EXPANDED, l.tabPanelMode); assertFalse(p.contains("vertical_tabs_collapsed"))
    }
    @Test fun theNewKeyWinsOverALeftoverOldOne() {
        val p = MapPrefs(hashMapOf("vertical_tabs" to true, PrefKeys.TAB_LAYOUT to "SIDE_END", PrefKeys.TAB_PANEL_MODE to "AUTO_HIDE", PrefKeys.TAB_PANEL_WIDTH to 320)); val l = LayoutPrefs(p)
        assertEquals(TabBarPosition.SIDE_END, l.tabLayout); assertEquals(TabPanelMode.AUTO_HIDE, l.tabPanelMode); assertEquals(320, l.tabPanelWidthDp); assertFalse(p.contains("vertical_tabs"))
    }
    @Test fun migrationRunsOnce() {
        val p = MapPrefs(hashMapOf("vertical_tabs" to true)); LayoutPrefs(p).tabLayout = TabBarPosition.TOP
        assertEquals("a second start must not bring the rail back", TabBarPosition.TOP, LayoutPrefs(p).tabLayout)
    }
    @Test fun everySetterSavesAtOnceAndTellsTheListeners() {
        val p = MapPrefs(); val l = LayoutPrefs(p); var heard = 0; l.onChange = { heard++ }
        l.tabLayout = TabBarPosition.SIDE_END; assertEquals("SIDE_END", p.map[PrefKeys.TAB_LAYOUT]); assertEquals(1, heard)
        l.tabPanelMode = TabPanelMode.COMPACT; assertEquals("COMPACT", p.map[PrefKeys.TAB_PANEL_MODE]); assertEquals(2, heard)
        l.tabPanelWidthDp = 300; assertEquals(300, p.map[PrefKeys.TAB_PANEL_WIDTH]); assertEquals(3, heard)
        l.tabPanelHoverOpen = false; assertEquals(false, p.map[PrefKeys.TAB_PANEL_HOVER]); assertEquals(4, heard)
        // the same value again is not a change: no write, no redraw of every open Start Page
        val writes = p.writes; l.tabLayout = TabBarPosition.SIDE_END; l.tabPanelMode = TabPanelMode.COMPACT; l.tabPanelWidthDp = 300; l.tabPanelHoverOpen = false
        assertEquals(writes, p.writes); assertEquals(4, heard)
        val again = LayoutPrefs(p); assertEquals(TabBarPosition.SIDE_END, again.tabLayout); assertEquals(TabPanelMode.COMPACT, again.tabPanelMode); assertEquals(300, again.tabPanelWidthDp); assertFalse(again.tabPanelHoverOpen)
    }
    @Test fun theWidthIsAlwaysKeptInsideTwoHundredToFourHundred() {
        val l = LayoutPrefs(MapPrefs()); l.tabPanelWidthDp = 90; assertEquals(200, l.tabPanelWidthDp); l.tabPanelWidthDp = 5000; assertEquals(400, l.tabPanelWidthDp)
        assertEquals("a damaged saved value is clamped on load", 400, LayoutPrefs(MapPrefs(hashMapOf(PrefKeys.TAB_PANEL_WIDTH to 9999))).tabPanelWidthDp)
    }
    @Test fun theShortcutGoesBackToTheSideUsedLast() {
        val p = MapPrefs(); val l = LayoutPrefs(p)
        assertEquals(TabBarPosition.SIDE_START, l.tabLayoutLastSide)
        l.tabLayout = TabBarPosition.SIDE_END; l.tabLayout = TabBarPosition.TOP
        assertEquals(TabBarPosition.SIDE_END, l.tabLayoutLastSide); assertEquals(TabBarPosition.SIDE_END, LayoutPrefs(p).tabLayoutLastSide)
        assertEquals(TabBarPosition.SIDE_END, TabLayoutPolicy.toggledPosition(l.tabLayout, l.tabLayoutLastSide))
    }
    @Test fun aMigratedRailIsAlsoTheLastSide() = assertEquals(TabBarPosition.SIDE_START, LayoutPrefs(MapPrefs(hashMapOf("vertical_tabs" to true))).tabLayoutLastSide)
    @Test fun resetGoesBackToTheTopStripAtTheDefaultWidth() {
        val l = LayoutPrefs(MapPrefs()); l.tabLayout = TabBarPosition.SIDE_END; l.tabPanelMode = TabPanelMode.AUTO_HIDE; l.tabPanelWidthDp = 380
        l.resetTabLayout(); assertEquals(TabBarPosition.TOP, l.tabLayout); assertEquals(TabPanelMode.EXPANDED, l.tabPanelMode); assertEquals(240, l.tabPanelWidthDp)
    }
    @Test fun thePhonesCardsOrListChoiceIsRememberedAndLeavesTheLandscapeLayoutAlone() {
        val p = MapPrefs(); val l = LayoutPrefs(p); l.tabLayout = TabBarPosition.SIDE_END; var heard = 0; l.onChange = { heard++ }
        assertEquals(io.github.mackweb.browser.engine.PhoneTabView.CARDS, l.phoneTabView)
        l.phoneTabView = io.github.mackweb.browser.engine.PhoneTabView.LIST
        assertEquals("LIST", p.map[PrefKeys.PHONE_TAB_VIEW]); assertEquals(io.github.mackweb.browser.engine.PhoneTabView.LIST, LayoutPrefs(p).phoneTabView)
        assertEquals("turning the tablet upright and back keeps the side the user chose", TabBarPosition.SIDE_END, LayoutPrefs(p).tabLayout)
        assertEquals("it is not a layout change: no Start Page is redrawn for it", 0, heard)
    }
    @Test fun anAutomaticLayoutHintIsSaidOncePerReason() {
        val p = MapPrefs(); val l = LayoutPrefs(p)
        assertTrue(l.firstTabLayoutHint(TabLayoutPolicy.Reason.COMPACTED_FOR_PAGE)); assertFalse(l.firstTabLayoutHint(TabLayoutPolicy.Reason.COMPACTED_FOR_PAGE))
        assertTrue(l.firstTabLayoutHint(TabLayoutPolicy.Reason.HIDDEN_FOR_PAGE))
        assertFalse("remembered after a restart", LayoutPrefs(p).firstTabLayoutHint(TabLayoutPolicy.Reason.HIDDEN_FOR_PAGE))
    }
}

/** The tab layout over the Start Page bridge: message names in, the `tabs` state object out. */
class TabLayoutBridgeTest {
    private fun prefs() = LayoutPrefs(MapPrefs())
    @Test fun thePagesSetThePosition() {
        val l = prefs()
        assertTrue(TabLayoutBridge.apply("tabs:SIDE_END", l)); assertEquals(TabBarPosition.SIDE_END, l.tabLayout)
        assertTrue(TabLayoutBridge.apply("tabs:top", l)); assertEquals(TabBarPosition.TOP, l.tabLayout)
        assertTrue(TabLayoutBridge.apply("tabs: side_start ", l)); assertEquals(TabBarPosition.SIDE_START, l.tabLayout)
    }
    @Test fun theModeTheHoverSwitchAndTheWidth() {
        val l = prefs()
        assertTrue(TabLayoutBridge.apply("tabmode:AUTO_HIDE", l)); assertEquals(TabPanelMode.AUTO_HIDE, l.tabPanelMode)
        assertTrue(TabLayoutBridge.apply("tabhover:off", l)); assertFalse(l.tabPanelHoverOpen); assertTrue(TabLayoutBridge.apply("tabhover:on", l)); assertTrue(l.tabPanelHoverOpen)
        l.tabPanelWidthDp = 360; assertTrue(TabLayoutBridge.apply("tabwidth:reset", l)); assertEquals(240, l.tabPanelWidthDp)
    }
    @Test fun unknownValuesChangeNothingButTheMessageIsStillOurs() {
        val l = prefs(); l.tabLayout = TabBarPosition.SIDE_END
        for (m in listOf("tabs:left", "tabs:", "tabmode:tiny", "tabhover:maybe")) { assertTrue(m, TabLayoutBridge.owns(m)); assertFalse(m, TabLayoutBridge.apply(m, l)) }
        assertEquals(TabBarPosition.SIDE_END, l.tabLayout); assertEquals(TabPanelMode.EXPANDED, l.tabPanelMode); assertTrue(l.tabPanelHoverOpen)
        assertFalse("the same value again is not a change", TabLayoutBridge.apply("tabs:SIDE_END", l))
    }
    @Test fun otherMessagesAreNotOurs() { for (m in listOf("style:MACOS", "tab", "tabsX", "bar:ALWAYS", "tabwidth:300", "my:on")) assertFalse(m, TabLayoutBridge.owns(m)) }
    @Test fun theStateSaysWhatWasChosenAndWhatIsShown() {
        val l = prefs(); l.tabLayout = TabBarPosition.SIDE_START; l.tabPanelWidthDp = 300
        val now = TabLayoutPolicy.resolve(TabLayoutPolicy.Request(true, 700, l.tabLayout, l.tabPanelMode, l.tabPanelWidthDp))
        val j = TabLayoutBridge.json(l, now, touch = false, rtl = false)
        assertEquals("SIDE_START", j.getString("position")); assertEquals("EXPANDED", j.getString("mode")); assertEquals(300, j.getInt("width")); assertTrue(j.getBoolean("hover")); assertTrue(j.getBoolean("available"))
        val shown = j.getJSONObject("shown"); assertEquals("SIDE_START", shown.getString("position")); assertEquals("COMPACT", shown.getString("mode")); assertEquals(56, shown.getInt("width"))
        assertEquals("Tabs compacted to keep the page wide.", j.getString("note"))
        assertEquals("Left", j.getJSONObject("labels").getString("SIDE_START")); assertEquals("Top strip", j.getJSONObject("labels").getString("TOP")); assertEquals("Auto-hide", j.getJSONObject("modes").getString("AUTO_HIDE"))
    }
    @Test fun noNoteWhenTheWindowShowsTheChoice() {
        val l = prefs(); l.tabLayout = TabBarPosition.SIDE_END
        val j = TabLayoutBridge.json(l, TabLayoutPolicy.resolve(TabLayoutPolicy.Request(true, 1280, l.tabLayout, l.tabPanelMode, l.tabPanelWidthDp)), touch = false, rtl = false)
        assertTrue(j.isNull("note")); assertEquals(240, j.getJSONObject("shown").getInt("width"))
    }
    @Test fun thePhoneLayoutReportsTheRowAsUnavailable() {
        val l = prefs(); l.tabLayout = TabBarPosition.SIDE_START
        val j = TabLayoutBridge.json(l, TabLayoutPolicy.resolve(TabLayoutPolicy.Request(false, 400, l.tabLayout)), touch = true, rtl = false)
        assertFalse(j.getBoolean("available")); assertEquals("TOP", j.getJSONObject("shown").getString("position")); assertEquals("SIDE_START", j.getString("position"))
        assertEquals("Applies in landscape. In portrait, tabs open as cards or a list.", j.getString("note"))
    }
    @Test fun rightToLeftSwapsTheLabelsNotTheNames() {
        val j = TabLayoutBridge.json(prefs(), null, touch = false, rtl = true)
        assertEquals("Right", j.getJSONObject("labels").getString("SIDE_START")); assertEquals("Left", j.getJSONObject("labels").getString("SIDE_END"))
        assertEquals("before the first layout pass the choice is reported as shown", "TOP", j.getJSONObject("shown").getString("position"))
    }
    @Test fun theMaterialYouMessageCarriesTheSameObject() {
        val l = prefs(); l.tabLayout = TabBarPosition.SIDE_END
        val nt = JSONObject().put(TabLayoutBridge.STATE_KEY, TabLayoutBridge.json(l, null, touch = false, rtl = false))
        val my = MyState.build(nt, io.github.mackweb.browser.engine.SearchEngines.BUILT_IN, "google", { null }, "ready")
        assertEquals("SIDE_END", my.getJSONObject("tabs").getString("position"))
        assertEquals("an older state without it is an empty object, never a crash", 0, MyState.build(JSONObject(), io.github.mackweb.browser.engine.SearchEngines.BUILT_IN, "google", { null }, "ready").getJSONObject("tabs").length())
    }
}

class TabLayoutShortcutTest {
    private fun r(k: Int, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false) = ShortcutMap.resolve(k, ctrl, shift, alt)
    @Test fun ctrlShiftCommaMovesTheTabsAndCtrlCommaIsStillSettings() {
        assertEquals(Command.TAB_LAYOUT, r(KeyEvent.KEYCODE_COMMA, ctrl = true, shift = true))
        assertEquals(Command.SETTINGS, r(KeyEvent.KEYCODE_COMMA, ctrl = true))
        assertNull(r(KeyEvent.KEYCODE_COMMA)); assertNull(r(KeyEvent.KEYCODE_COMMA, shift = true))
    }
    @Test fun ctrlAltBIsTheTabPanelAndItsNeighboursAreUnchanged() {
        assertEquals(Command.TAB_PANEL, r(KeyEvent.KEYCODE_B, ctrl = true, alt = true))
        assertEquals(Command.SIDEBAR, r(KeyEvent.KEYCODE_B, ctrl = true)); assertEquals(Command.BOOKMARKS_BAR, r(KeyEvent.KEYCODE_B, ctrl = true, shift = true))
        assertEquals(Command.BOOKMARKS_BAR, r(KeyEvent.KEYCODE_B, ctrl = true, shift = true, alt = true)); assertNull(r(KeyEvent.KEYCODE_B, alt = true))
    }
    @Test fun f6MovesBetweenRegionsAndShiftGoesBack() {
        assertEquals(Command.FOCUS_NEXT_REGION, r(KeyEvent.KEYCODE_F6)); assertEquals(Command.FOCUS_PREVIOUS_REGION, r(KeyEvent.KEYCODE_F6, shift = true))
        assertNull(r(KeyEvent.KEYCODE_F6, ctrl = true)); assertNull(r(KeyEvent.KEYCODE_F6, alt = true)); assertEquals(Command.RELOAD, r(KeyEvent.KEYCODE_F5))
    }
    @Test fun noNewShortcutTookAnOldOne() {
        assertEquals(Command.TAB_SWITCHER, r(KeyEvent.KEYCODE_A, ctrl = true, shift = true)); assertEquals(Command.SPLIT_VIEW, r(KeyEvent.KEYCODE_BACKSLASH, ctrl = true))
        assertEquals(Command.PICTURE_IN_PICTURE, r(KeyEvent.KEYCODE_P, ctrl = true, alt = true)); assertEquals(Command.BACK, r(KeyEvent.KEYCODE_DPAD_LEFT, alt = true))
        assertNull("Alt+Up and Alt+Down are left for the tab list (move the focused tab)", r(KeyEvent.KEYCODE_DPAD_UP, alt = true)); assertNull(r(KeyEvent.KEYCODE_DPAD_DOWN, alt = true))
    }
}

class TabLayoutSplitTest {
    private fun st(w: Float, h: Float) = LayoutState(w, h, isPortrait = h > w, multiWindow = false, hasPointer = false, hasKeyboard = false, fromMackDex = false, externalDisplay = false)
    @Test fun splitViewIsJudgedOnThePageNotTheWindow() {
        val s = st(1280f, 800f)
        assertTrue(s.canSplit); assertTrue(s.canSplitAt(1280f)); assertTrue("600 per pane is exactly three quarters of 800", s.canSplitAt(1200f))
        assertFalse("with a 240 dp panel each pane would be 520 dp", s.canSplitAt(1040f))
    }
    @Test fun thePanelGivesWayBeforeSplitViewIsRefused() {
        // The owner's tablet, 1280 x 800, tabs on the side at 240 dp: two panes of 520 dp would fail the 3/4 rule, so the panel
        // becomes a rail while split view is on (panes of 612 dp) instead of split view being greyed out.
        val s = st(1280f, 800f)
        assertEquals(1200, s.splitPageMinDp)
        val d = TabLayoutPolicy.resolve(TabLayoutPolicy.Request(true, 1280, TabBarPosition.SIDE_START, split = true, splitPageMinDp = s.splitPageMinDp))
        assertEquals(TabPanelMode.COMPACT, d.mode); assertEquals(1224, d.pageWidthDp); assertTrue(s.canSplitAt(d.pageWidthDp.toFloat()))
        // a shorter window (a freeform window, the keyboard up) splits beside the full panel
        val low = st(1280f, 600f)
        val e = TabLayoutPolicy.resolve(TabLayoutPolicy.Request(true, 1280, TabBarPosition.SIDE_START, split = true, splitPageMinDp = low.splitPageMinDp))
        assertEquals(TabPanelMode.EXPANDED, e.mode); assertTrue(low.canSplitAt(e.pageWidthDp.toFloat()))
        assertTrue("the host passes the window's need on", File("src/main/java/io/github/mackweb/browser/ui/TabBarHost.kt").readText().contains("split = split, splitPageMinDp = st.splitPageMinDp)"))
    }
    @Test fun withTheTabsOnTopOrThePanelHiddenSplitViewIsExactlyTheOldRule() {
        for ((w, h) in listOf(1280f to 800f, 900f to 800f, 640f to 360f, 700f to 700f)) {
            val s = st(w, h)
            val page = TabLayoutPolicy.resolve(TabLayoutPolicy.Request(true, w.toInt(), TabBarPosition.SIDE_END, split = true, splitPageMinDp = s.splitPageMinDp)).pageWidthDp
            assertEquals("$w x $h: a side panel never costs the user split view", s.canSplit, s.canSplitAt(page.toFloat()))
        }
    }
    @Test fun thePhoneLayoutStillNeverSplits() { assertFalse(st(412f, 915f).canSplitAt(412f)); assertFalse(st(1280f, 0f).canSplitAt(1280f)) }
}

class TabsModelMoveTest {
    private fun tab(id: Int): EngineTab = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(EngineTab::class.java)) { self, m, args ->
        when (m.name) { "getId" -> id; "hashCode" -> id; "equals" -> (args[0] === self); "toString" -> "tab$id"
            else -> when (m.returnType) { java.lang.Boolean.TYPE -> false; Integer.TYPE -> 0; java.lang.Long.TYPE -> 0L; else -> null } }
    } as EngineTab
    private fun model(vararg n: Int): Pair<DefaultTabsModel, Map<Int, EngineTab>> { val m = DefaultTabsModel(); val t = n.associateWith { tab(it) }; n.forEach { m.add(t.getValue(it)) }; return m to t }
    private fun ids(m: TabsModel) = m.tabs.map { it.id }

    @Test fun aTabMovesOnePlaceAndTheSameObjectsStay() {
        val (m, t) = model(1, 2, 3, 4)
        assertTrue(m.move(t.getValue(3), -1)); assertEquals(listOf(1, 3, 2, 4), ids(m)); assertSame(t.getValue(3), m.tabs[1])
        assertTrue(m.move(t.getValue(3), 1)); assertEquals(listOf(1, 2, 3, 4), ids(m))
    }
    @Test fun theEndsDoNotMove() { val (m, t) = model(1, 2, 3); assertFalse(m.move(t.getValue(1), -1)); assertFalse(m.move(t.getValue(3), 1)); assertEquals(listOf(1, 2, 3), ids(m)) }
    @Test fun aTabNeverCrossesIntoThePinnedBlock() {
        val (m, t) = model(1, 2, 3, 4); m.pin(t.getValue(1)); m.pin(t.getValue(2))
        assertFalse(m.move(t.getValue(3), -1)); assertFalse(m.move(t.getValue(2), 1)); assertTrue(m.move(t.getValue(2), -1)); assertEquals(listOf(2, 1, 3, 4), ids(m))
        assertTrue(m.isPinned(t.getValue(2)) && m.isPinned(t.getValue(1)) && !m.isPinned(t.getValue(3)))
    }
    @Test fun movingKeepsTheCurrentTabAndTheSplit() {
        val (m, t) = model(1, 2, 3); m.current = t.getValue(2); m.split = t.getValue(3)
        m.move(t.getValue(2), 1); assertSame(t.getValue(2), m.current); assertSame(t.getValue(3), m.split); assertEquals(3, m.size)
    }
}

/** Source-wiring checks for the tab layout: the things the JVM cannot run, pinned where a regression would be silent. */
class TabLayoutWiringTest {
    private val src = "src/main/java/io/github/mackweb/browser/ui/"
    private fun read(n: String) = File(src + n).readText()

    // ---- step 0: the three defects of the old rail ----
    @Test fun aFullScreenVideoHidesTheTabsThroughTheHostOnly() {
        val v = read("BrowserView.kt")
        val show = v.substring(v.indexOf("override fun showCustomView"), v.indexOf("override fun hideCustomView"))
        assertTrue("the old rail stayed on screen beside a full-screen video", show.contains("c.tabBar.setCovered(true)"))
        val hide = v.substring(v.indexOf("override fun hideCustomView"), v.indexOf("override fun setChromeFullscreen"))
        assertTrue("the tabs come back as they were", hide.contains("applyTabBar(it)"))
        assertTrue(v.contains("c.tabBar.apply(st, split = model.split != null, cover = chromeFs || customView != null)"))
        val host = read("TabBarHost.kt"); val cover = host.substring(host.indexOf("fun setCovered"), host.indexOf("fun setExtraBottom"))
        listOf("strip.scroll.isVisible = false", "docked.root.isVisible = false", "closeFloating(animate = false)").forEach { assertTrue(it, cover.contains(it)) }
    }
    @Test fun theShellNeverTouchesTheStripOrThePanelItself() {
        val v = read("BrowserView.kt")
        listOf("layoutPrefs.verticalTabs", "c.verticalTabs", "c.strip", "strip.scroll.isVisible", "VerticalTabsView").forEach { assertFalse(it, v.contains(it)) }
        assertFalse(File(src + "VerticalTabsView.kt").exists())
        assertFalse(read("BrowserComponent.kt").contains("VerticalTabsView"))
    }
    @Test fun pictureInPictureHidesEveryTabView() {
        assertTrue(read("BrowserView.kt").contains("private val pipChromeViews get() = c.tabBar.views + listOf(toolbar.bar"))
        assertTrue(read("TabBarHost.kt").contains("val views: List<View> get() = listOf(strip.scroll, docked.root, floating.root, scrim, grip, edgeSensor)"))
    }
    @Test fun sideRowsNeverOverlap() {
        val s = read("ChromeStyle.kt")
        assertTrue(s.contains("val sideGapDp: Int get() = if (kind == LayoutStyle.WIN10) 0 else 2"))
        assertTrue("ChromeOS keeps its overlapping shoulders for the top strip only", s.contains("tabGapDp = -10"))
        val p = read("TabPanelView.kt")
        assertTrue(p.contains("lp.bottomMargin = dp(s.sideGapDp)")); assertFalse("the panel must not borrow the strip's gap or its tab shape", p.contains("tabGapDp") || p.contains("style.tab(") || p.contains("s.tab("))
        assertTrue(p.contains("s.sideTab(view, sel)"))
        assertFalse("no look may give the side rows a negative gap", Regex("sideGapDp[^\\n]*-\\d").containsMatchIn(s))
    }
    @Test fun splitViewIsMeasuredOnThePageArea() {
        val v = read("BrowserView.kt")
        assertTrue(v.contains("override val canSplit get() = layout?.let { it.canSplitAt(c.tabBar.pageWidthDpForSplit(it)) } == true"))
        assertTrue(v.contains("if (model.split != null && !st.canSplitAt(c.tabBar.pageWidthDpForSplit(st))) model.split = null"))
        assertTrue(v.contains("c.split.canSplit = { canSplit }"))
        assertFalse("the window-wide rule must not come back", v.contains("st.canSplit)") || v.contains("layout?.canSplit"))
        assertTrue("opening or closing split view lays the panel out again (800 dp rule)", v.contains("if ((model.split != null) != appliedSplit && layout != null) post { applyLayout() }"))
    }

    // ---- step 2: placement ----
    @Test fun thePanelGoesOnTheChosenEdgeByStartAndEnd() {
        val h = read("TabBarHost.kt")
        assertTrue(h.contains("r.addView(panel, if (atEnd) r.childCount else 0)"))
        assertTrue(h.contains("val side = if (atEnd) Gravity.END else Gravity.START"))
        assertTrue("every decision goes through the policy", h.contains("val d = TabLayoutPolicy.resolve(req, previous)"))
        assertTrue("hysteresis only while the saved choice is unchanged", h.contains("decision.takeIf { request?.copy(windowWidthDp = req.windowWidthDp) == req }"))
        val place = h.substring(h.indexOf("private fun place"), h.indexOf("fun setCovered"))
        assertTrue("moved only when the edge changed", place.contains("if (r.indexOfChild(panel) == (if (atEnd) r.childCount - 1 else 0)) return"))
    }
    @Test fun theLibrarySidebarOpensOppositeTheTabs() {
        assertTrue(read("BrowserView.kt").contains("lp.gravity = if (tabsNow.libraryAtStart) Gravity.START else Gravity.END"))
    }
    @Test fun changingTheLayoutNeverRecreatesATabOrReloadsAPage() {
        val h = read("TabBarHost.kt")
        listOf("openTab", "loadUrl", "reload(", "loadHomePage", "closeTab", "destroy(").forEach { assertFalse(it, h.contains(it)) }
        assertTrue(h.contains("fun setPosition(p: TabBarPosition) { prefs.tabLayout = p; signals.applyLayout(); explainIfRefused() }"))
    }
    @Test fun settingsHasATabLayoutBlockAndNoVerticalTabsSwitch() {
        val s = read("SettingsPage.kt")
        assertTrue(s.contains("block(context.getString(R.string.tab_layout), seg)")); assertEquals("Tab layout", StringResources.en("tab_layout")); assertFalse(s.contains("\"Vertical tabs\"")); assertFalse(s.contains("host.verticalTabs"))
        assertTrue("old searches still find it", s.contains("Entry(\"tab layout tabs top strip side panel sidebar tabs vertical tabs left right"))
        assertTrue("the second row only when a side is chosen", s.contains("if (host.tabLayout.isSide && !host.touchChrome) {"))
        val layout = s.indexOf("block(context.getString(R.string.tab_layout)")
        assertTrue(s.indexOf("block(context.getString(R.string.layout_style)") < layout && layout < s.indexOf("block(context.getString(R.string.address_bar_position)"))
        listOf("R.string.panel_hover)", "R.string.reset_width)", "host.tabLayoutNote").forEach { assertTrue(it, s.contains(it)) }
        val o = read("OverlayHost.kt")
        assertTrue(o.contains("layoutPrefs.resetTabLayout()")); assertFalse(o.contains("verticalTabs"))
        assertTrue(o.contains("set(v) { layoutPrefs.tabLayout = v; shell.applyLayout() }"))
    }

    // ---- step 3: the ways in ----
    @Test fun theMainMenuHasOneRowAndTheHelpListHasTheShortcuts() {
        val m = read("MainMenu.kt")
        assertTrue(m.contains("m.item(\"tabsSide\", context.getString(R.string.tabs_on_side), \"Ctrl+Shift+,\", checked = shell().tabsOnSide) { shell().toggleTabLayout() }"))
        assertEquals("Tabs on the side", StringResources.en("tabs_on_side"))
        listOf(Triple("Ctrl+Shift+,", "sc_tabs_top_or_side", "Tabs on top or on the side"), Triple("Ctrl+Alt+B", "sc_side_panel", "Side tab panel: expanded or compact"), Triple("F6", "sc_move_focus", "Move between address bar, tabs and page")).forEach { (keys, name, words) ->
            assertTrue(name, m.contains("\"$keys\" to context.getString(R.string.$name)")); assertEquals(words, StringResources.en(name))
        }
        assertTrue(Icons.has("tabsSide") && Icons.has("moon") && Icons.has("plus") && Icons.has("chevronsLeft") && Icons.has("chevronsRight"))
    }
    @Test fun theStripAndThePanelOpenTheLayoutMenuOnRightClickAndLongPress() {
        val s = read("TabStripView.kt")
        assertTrue(s.contains("override fun onLongPress(e: MotionEvent) {") && s.contains("setOnContextClickListener { actions.layoutMenu(layoutAnchor(lastX)); true }"))
        val p = read("TabPanelView.kt")
        assertTrue(p.contains("setOnContextClickListener { actions.layoutMenu(anchorAtPress()); true }") && p.contains("actions.layoutMenu(anchorAtPress()) }"))
        assertTrue("and its gear", p.contains("setOnClickListener { actions.layoutMenu(it) }"))
        assertTrue(read("BrowserComponent.kt").contains("override fun layoutMenu(anchor: android.view.View) { tabBar.showLayoutMenu(anchor) }"))
        val h = read("TabBarHost.kt"); val menu = h.substring(h.indexOf("fun showLayoutMenu"), h.indexOf("// ---- keyboard ----"))
        listOf("p.sentenceWords(context, rtl)", "m.words(context)", "R.string.panel_hover)", "R.string.reset_width)", "R.string.tab_layout_settings)", "openSettings()").forEach { assertTrue(it, menu.contains(it)) }
    }
    @Test fun theKeysReachTheHost() {
        val v = read("BrowserView.kt")
        listOf("Command.TAB_LAYOUT -> { toggleTabLayout(); true }", "Command.TAB_PANEL -> { c.tabBar.togglePanel(); true }", "Command.FOCUS_NEXT_REGION -> { focusRegion(1); true }",
            "Command.FOCUS_PREVIOUS_REGION -> { focusRegion(-1); true }", "Command.TAB_SWITCHER -> { if (!c.tabBar.focusSearch()) toggleSwitcher(); true }",
            "if (!c.tabBar.menuForFocus()) tab?.requestContextMenuAtLastPoint()", "if (c.tabBar.onEscape()) return true").forEach { assertTrue(it, v.contains(it)) }
    }
    @Test fun theStartPagesCanReadAndSetTheLayout() {
        val n = read("NewTabController.kt")
        assertTrue(n.contains("TabLayoutBridge.owns(message) -> if (TabLayoutBridge.apply(message, layout)) signals.applyLayout()"))
        assertTrue(n.contains("o.put(TabLayoutBridge.STATE_KEY, TabLayoutBridge.json(layout, tabLayoutNow(), touchChrome()"))
        assertEquals("tabs:", TabLayoutBridge.POSITION); assertEquals("tabmode:", TabLayoutBridge.MODE); assertEquals("tabhover:", TabLayoutBridge.HOVER); assertEquals("tabwidth:reset", TabLayoutBridge.WIDTH_RESET); assertEquals("tabs", TabLayoutBridge.STATE_KEY)
        listOf("`tabs:TOP` | `tabs:SIDE_START` | `tabs:SIDE_END`", "`tabmode:EXPANDED` | `tabmode:COMPACT` | `tabmode:AUTO_HIDE`", "`tabhover:on` | `tabhover:off`", "`tabwidth:reset`").forEach { assertTrue("documented: $it", n.contains(it)) }
        assertTrue(read("BrowserComponent.kt").contains("newTab.tabLayoutNow = { tabBar.decision }"))
        assertTrue("a change of what the window shows reaches Settings and the open Start Pages", read("BrowserView.kt").contains("if (!first) { overlays.settings.refresh(); c.newTab.pushAll(model.tabs) }"))
    }

    // ---- steps 4 to 6: the panel ----
    @Test fun rowsKeepTheirViewsAndRebindOnlyWhatChanged() {
        val p = read("TabPanelView.kt")
        assertTrue(p.contains("rows.getOrPut(e.tabId) { Row(e.tabId) }") && p.contains("tiles.getOrPut(e.tabId) { Tile(e.tabId) }") && p.contains("headers.getOrPut(e.groupId) { Header(e.groupId) }"))
        assertEquals("row, tile and header each skip an unchanged bind", 3, Regex("if \\(now == sig\\) return").findAll(p).count())
        assertFalse("no rebuild of the list on a refresh", p.contains("list.removeAllViews()") || p.contains("grid.removeAllViews()"))
        assertTrue(p.contains("if (parent.getChildAt(i) === child) continue"))
        assertTrue("holders of closed tabs are dropped", p.contains("rows.keys.retainAll(liveRows); tiles.keys.retainAll(liveTiles); headers.keys.retainAll(liveHeaders)"))
        // everything a row shows is part of what makes it rebind
        val bind = p.substring(p.indexOf("fun bind(tab: EngineTab, groupId: Int?"), p.indexOf("/** A pinned tab: a tile"))
        listOf("chips.tabTitle(tab)", "System.identityHashCode(tab.favicon)", "tab.isAudible", "tab.isMuted", "tab.isSleeping", "tab.isPrivate", "loading", "g?.name", "compact", "touch", "styleGen", "sel").forEach { assertTrue(it, bind.substring(0, bind.indexOf("if (now == sig) return")).contains(it)) }
    }
    @Test fun aLoadingTabUpdatesItsRowWithoutRebuildingTheStrip() {
        val l = read("BrowserTabListener.kt")
        assertEquals(2, Regex("signals\\.tabChanged\\(tab\\)").findAll(l).count())
        assertTrue("the side panel, and the phone's tab list when it is open", read("BrowserView.kt").contains("signals.tabChanged = { c.tabBar.renderTab(it); c.switcher.tabChanged(it) }"))
        assertTrue(read("TabBarHost.kt").contains("fun renderTab(tab: EngineTab) { docked.renderTab(tab); floating.renderTab(tab) }"))
    }
    @Test fun newTabAndTheFooterNeverScrollAway() {
        val p = read("TabPanelView.kt")
        val column = p.substring(p.indexOf("private val column = LinearLayout(context)"), p.indexOf("/** The line between panel and page"))
        val order = listOf("addView(header", "addView(searchBox", "addView(scroll", "addView(footLine", "addView(newTab", "addView(footer").map { column.indexOf(it) }
        assertTrue("$order", order.all { it >= 0 } && order == order.sorted())
        assertFalse("New tab is not a child of the scrolling list", p.contains("list.addView(newTab") || p.contains("want += newTab"))
        assertTrue(p.contains("context.tabCountLabel(model.size, PrefKeys.MAX_TABS)"))
        assertTrue("the limit is visible before it is hit", p.contains("context.getString(R.string.new_tab_limit, PrefKeys.MAX_TABS)"))
    }
    @Test fun theStartPageRowCarriesTheRealMackLogo() {
        val p = read("TabPanelView.kt")
        assertTrue(p.contains("start -> { icon.setImageResource(R.drawable.brand_logo_clear)"))
        assertTrue(File("src/main/res/drawable-nodpi/brand_logo_clear.webp").exists())
        assertFalse("never a drawn letter M as a stand-in", Regex("text = \"M\"|\"\\\\u2726\"").containsMatchIn(p))
    }
    @Test fun everyStopIsLabelledSelectableAndReachableByKeys() {
        val p = read("TabPanelView.kt")
        listOf("ViewCompat.setAccessibilityPaneTitle(this, context.getString(R.string.tabs_word))", "view.contentDescription = describe(tab, sel, false, g?.name)", "view.contentDescription = describe(tab, sel, true, null)",
            "view.isSelected = sel", "info.isSelected = selected()", "CollectionItemInfoCompat.obtain(position(), 1, 0, 1, false, selected())", "CollectionInfoCompat.obtain(",
            "ViewCompat.setAccessibilityHeading(this, true)", "ViewCompat.setStateDescription(view, context.getString(if (e.collapsed) R.string.state_collapsed else R.string.state_expanded))",
            "ViewCompat.addAccessibilityAction(v, context.getString(R.string.close_tab))", "contentDescription = context.getString(R.string.close_tab)", "contentDescription = context.getString(R.string.search_tabs)", "contentDescription = context.getString(R.string.tab_layout)", "handle.contentDescription = handleLabel",
            "v.setOnKeyListener(navKeys(tabId, null))", "setOnKeyListener(navKeys(null, groupId))", "TabListNav.next(all.size, i, k)", "TabListNav.collapseFor(",
            "focusSearch(String(Character.toChars(e.unicodeChar)))", "view.tooltipText = if (compact) chips.tabTitle(tab) else null").forEach { assertTrue(it, p.contains(it)) }
        assertEquals("same wording for both states was the old bug", 2, Regex("R\\.string\\.(expand|collapse)_tab_panel").findAll(read("TabBarHost.kt")).map { it.value }.toSet().size)
    }
    @Test fun touchGetsFortyEightDpTargetsAndAMouseForty() {
        val p = read("TabPanelView.kt")
        listOf("lp.height = dp(if (touch) 48 else 40)", "lp.width = dp(if (touch) 48 else 32)", "val target = dp(if (touch) 48 else 40)", "grid.cell = dp(if (touch) 48 else 44)", "lp.height = dp(if (touch) 48 else 36)").forEach { assertTrue(it, p.contains(it)) }
        assertTrue("a hidden close button keeps its place, so titles never shift", p.contains("View.VISIBLE else View.INVISIBLE"))
        assertTrue(read("ChromeStyle.kt").contains("addState(intArrayOf(android.R.attr.state_focused), body(hover = false, focus = true))"))
    }
    @Test fun theTabMenuSpeaksOfBelowInASideListAndMiddleClickCloses() {
        val c = read("TabChips.kt")
        assertTrue(c.contains("if (vertical) context.getString(R.string.close_tabs_below) else context.getString(R.string.close_tabs_right)")); assertTrue(c.contains("if (vertical) context.getString(R.string.move_up) else context.getString(R.string.move_left)"))
        assertEquals("Close tabs below", StringResources.en("close_tabs_below")); assertEquals("Close tabs to the right", StringResources.en("close_tabs_right"))
        assertTrue(c.contains("MotionEvent.BUTTON_TERTIARY")); assertTrue(read("TabPanelView.kt").contains("MotionEvent.BUTTON_TERTIARY"))
        assertTrue("a moved tab is saved with the session at once", read("TabController.kt").let { it.substring(it.indexOf("fun move(tab: EngineTab, step: Int)"), it.indexOf("fun toggleMute")) }.contains("signals.sessionChanged()"))
    }

    // ---- step 5: resize, the panel over the page, auto-hide ----
    @Test fun resizingMovesAGuideAndResizesThePageOnce() {
        val h = read("TabBarHost.kt"); val drag = h.substring(h.indexOf("private fun drag("), h.indexOf("private fun endDrag"))
        assertTrue(drag.contains("TabLayoutPolicy.resize(wanted, windowDp, prefs.tabPanelWidthDp)")); assertTrue(drag.contains("if (moved) setWidth(r.widthDp, r.mode)"))
        assertFalse("the page must not be laid out on every move", drag.substring(drag.indexOf("if (Math.abs(x - dragStartX) <= dp(4)) return")).contains("applyLayout"))
        assertTrue("keys resize too", h.contains("TabLayoutPolicy.KEY_STEP_DP")); assertTrue("double-click resets", h.contains("override fun onDoubleTap(e: MotionEvent): Boolean { setWidth(TabLayoutPolicy.DEFAULT_WIDTH_DP, TabPanelMode.EXPANDED); return true }"))
        assertTrue(h.contains("contentDescription = context.getString(R.string.resize_tab_panel)"))
    }
    @Test fun theFloatingPanelNeverMovesThePageAndHoverCanBeSwitchedOff() {
        val h = read("TabBarHost.kt")
        assertTrue("it floats in the frame above the body row", h.contains("addView(floating.root, FrameLayout.LayoutParams(dp(TabLayoutPolicy.DEFAULT_WIDTH_DP), mp, Gravity.START))"))
        assertTrue(h.contains("if (inside && prefs.tabPanelHoverOpen && decision.mode == TabPanelMode.COMPACT && !floatOpen) ui.postDelayed(hoverOpen, HOVER_OPEN_MS)"))
        assertTrue("only a mouse opens by hover", read("TabPanelView.kt").contains("if (e.isFromSource(InputDevice.SOURCE_MOUSE)) when (e.actionMasked)"))
        assertTrue(h.contains("const val HOVER_OPEN_MS = 300L") && h.contains("const val HOVER_CLOSE_MS = 400L"))
        assertTrue("with animations off there is no slide", h.contains("val reduced = !ValueAnimator.areAnimatorsEnabled()"))
        val v = read("BrowserView.kt")
        assertTrue("choosing a tab closes it", v.contains("c.switcher.hide(); c.tabBar.closeFloating()"))
    }
    @Test fun autoHideShowsTheToolbarTabButton() {
        val t = read("Toolbar.kt")
        assertTrue(t.contains("Slot(\"tabs\", tabsButton) { (touchChrome && !split) || tabPanelHidden }"))
        assertTrue(t.contains("bar.addView(tabsButton, if (v) 0 else bar.indexOfChild(sidebarButton))"))
        val v = read("BrowserView.kt")
        assertTrue(v.contains("toolbar.tabPanelHidden = c.tabBar.autoHidden"))
        assertTrue(v.contains("if (appliedMode == ChromeMode.DESKTOP && c.tabBar.autoHidden) { c.omnibox.dismissEdit(); c.tabBar.toggleFloating(); return }"))
    }
}
