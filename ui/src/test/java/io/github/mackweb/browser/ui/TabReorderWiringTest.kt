package io.github.mackweb.browser.ui

import android.view.KeyEvent
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.TabPanelList
import io.github.mackweb.browser.engine.TabReorder
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/** Drag to reorder against the real tabs model: what a drop leaves in the list that the session saves. */
class TabReorderModelTest {
    private fun tab(id: Int, private: Boolean = false): EngineTab =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(EngineTab::class.java)) { self, m, args ->
            when (m.name) {
                "getId" -> id; "getUrl" -> "https://e.com/$id"; "isPrivate" -> private
                "hashCode" -> id; "equals" -> (args[0] === self); "toString" -> "tab$id"
                else -> when (m.returnType) { java.lang.Boolean.TYPE -> false; Integer.TYPE -> 0; java.lang.Long.TYPE -> 0L; else -> null }
            }
        } as EngineTab
    private fun model(vararg n: Int, private: Set<Int> = emptySet()): DefaultTabsModel { val m = DefaultTabsModel(); n.forEach { m.add(tab(it, it in private)) }; return m }
    private fun ids(m: TabsModel) = m.tabs.map { it.id }
    private fun entries(m: TabsModel) = TabPanelList.build(ids(m), m.pinned, { m.groups.groupOf(it) }, { m.groups.get(it)?.collapsed == true }, m.current?.id)
    /** What [TabController.drop] does to the model, without the Android pieces around it. */
    private fun drop(m: DefaultTabsModel, drag: Int, over: Int, after: Boolean): Boolean {
        val plan = TabReorder.drop(entries(m), ids(m), m.pinned, { m.groups.groupOf(it) }, drag, over, after) ?: return false
        m.reorder(plan.ids)
        if (drag !in m.pinned && plan.groupId != m.groups.groupOf(drag)) { m.groups.ungroup(drag); plan.groupId?.let { m.groups.assign(drag, it) } }
        return true
    }
    private fun at(m: TabsModel, tab: Int) = entries(m).indexOfFirst { (it is TabPanelList.Entry.Tab && it.tabId == tab) || (it is TabPanelList.Entry.Pinned && it.tabId == tab) }

    @Test fun reorderPutsTheTabsInTheGivenOrder() { val m = model(1, 2, 3); assertTrue(m.reorder(listOf(3, 1, 2))); assertEquals(listOf(3, 1, 2), ids(m)) }
    @Test fun reorderRefusesAListThatWouldLoseOrInventATab() {
        val m = model(1, 2, 3)
        assertFalse(m.reorder(listOf(1, 2))); assertFalse(m.reorder(listOf(1, 2, 2))); assertFalse(m.reorder(listOf(1, 2, 9))); assertFalse(m.reorder(listOf(1, 2, 3, 4)))
        assertFalse("the same order is not a change", m.reorder(listOf(1, 2, 3))); assertEquals(listOf(1, 2, 3), ids(m))
    }
    @Test fun reorderRefusesToPutAnUnpinnedTabAmongThePinnedOnes() {
        val m = model(1, 2, 3); m.pin(m.byId(1)!!); m.pin(m.byId(2)!!)
        assertFalse(m.reorder(listOf(1, 3, 2))); assertTrue(m.reorder(listOf(2, 1, 3))); assertEquals(listOf(2, 1, 3), ids(m))
    }
    @Test fun theTabInUseAndTheSplitPairStayWhoTheyWere() {
        val m = model(1, 2, 3, 4); m.current = m.byId(2); m.split = m.byId(4)
        assertTrue(drop(m, 2, at(m, 4), true))
        assertEquals(listOf(1, 3, 4, 2), ids(m)); assertEquals(2, m.current!!.id); assertEquals(4, m.split!!.id)
    }
    @Test fun draggingTheLastTabOutOfAGroupLeavesTheGroupEmpty() {
        val m = model(1, 2, 3); val g = m.groups.create(2)
        assertTrue(drop(m, 2, at(m, 3), true)); assertNull(m.groups.groupOf(2)); assertNotNull("a group stays until it is deleted", m.groups.get(g.id)); assertEquals(0, m.groups.count(g.id)); assertEquals(listOf(1, 3, 2), ids(m))
    }
    @Test fun draggingOntoAGroupsTabJoinsItAndTheGroupItLeftStays() {
        val m = model(1, 2, 3, 4); val a = m.groups.create(1); val b = m.groups.create(3); m.groups.assign(4, b.id)
        assertTrue(drop(m, 1, at(m, 3), true))
        assertEquals(b.id, m.groups.groupOf(1)); assertEquals(0, m.groups.count(a.id)); assertEquals(listOf(2, 3, 1, 4), ids(m))
    }
    @Test fun aCollapsedGroupTakesADroppedTabAndKeepsItHidden() {
        val m = model(1, 2, 3); val g = m.groups.create(2); m.groups.assign(3, g.id); m.groups.toggle(g.id); m.current = m.byId(2)
        val header = entries(m).indexOfFirst { it is TabPanelList.Entry.Group }
        assertTrue(drop(m, 1, header, true))
        assertEquals(g.id, m.groups.groupOf(1)); assertEquals(listOf(2, 3, 1), ids(m))
        assertFalse("it went into the collapsed group", entries(m).any { it is TabPanelList.Entry.Tab && it.tabId == 1 })
    }
    @Test fun pinnedTabsStayFirstWhateverIsDragged() {
        val m = model(1, 2, 3, 4); m.pin(m.byId(1)!!); m.pin(m.byId(2)!!)
        assertTrue(drop(m, 4, at(m, 1), false)); assertEquals(listOf(1, 2, 4, 3), ids(m))
        assertTrue(drop(m, 1, at(m, 3), true)); assertEquals(listOf(2, 1, 4, 3), ids(m)); assertEquals(setOf(1, 2), m.pinned)
    }
    @Test fun theSavedListIsTheDroppedOrderWithPrivateTabsLeftOut() {
        // SessionStore.save writes model.tabs in order and skips private tabs: the order on disk is the order just dropped.
        val m = model(1, 2, 3, 4, private = setOf(3))
        assertTrue(drop(m, 4, at(m, 1), false)); assertTrue(drop(m, 3, at(m, 4), false))
        assertEquals(listOf(3, 4, 1, 2), ids(m))
        assertEquals(listOf("https://e.com/4", "https://e.com/1", "https://e.com/2"), m.tabs.filter { !it.isPrivate }.map { it.url })
        val store = File("src/main/java/io/github/mackweb/browser/ui/SessionStore.kt").readText()
        assertTrue(store.contains("val tabs = model.tabs")); assertTrue(store.contains("tabs.filter { !it.isPrivate }.map { it.url }"))
    }
    @Test fun aDropThatChangesNothingIsNotADrop() { val m = model(1, 2, 3); assertFalse(drop(m, 2, at(m, 2), true)); assertFalse(drop(m, 2, at(m, 1), true)) }
}

class TabMoveShortcutTest {
    private fun r(k: Int, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false) = ShortcutMap.resolve(k, ctrl, shift, alt)
    @Test fun ctrlShiftPageUpAndDownMoveTheTab() {
        assertEquals(Command.MOVE_TAB_BACK, r(KeyEvent.KEYCODE_PAGE_UP, ctrl = true, shift = true)); assertEquals(Command.MOVE_TAB_FORWARD, r(KeyEvent.KEYCODE_PAGE_DOWN, ctrl = true, shift = true))
        assertNull("plain Page Up scrolls the page", r(KeyEvent.KEYCODE_PAGE_UP)); assertNull(r(KeyEvent.KEYCODE_PAGE_UP, ctrl = true)); assertNull(r(KeyEvent.KEYCODE_PAGE_DOWN, shift = true))
    }
    @Test fun altShiftUpAndDownMoveTheTabAndAltAloneIsStillTheTabLists() {
        assertEquals(Command.MOVE_TAB_BACK, r(KeyEvent.KEYCODE_DPAD_UP, alt = true, shift = true)); assertEquals(Command.MOVE_TAB_FORWARD, r(KeyEvent.KEYCODE_DPAD_DOWN, alt = true, shift = true))
        assertNull(r(KeyEvent.KEYCODE_DPAD_UP, alt = true)); assertNull(r(KeyEvent.KEYCODE_DPAD_DOWN, alt = true)); assertNull(r(KeyEvent.KEYCODE_DPAD_UP, shift = true))
        assertEquals("Back and Forward are untouched", Command.BACK, r(KeyEvent.KEYCODE_DPAD_LEFT, alt = true)); assertEquals(Command.FORWARD, r(KeyEvent.KEYCODE_DPAD_RIGHT, alt = true))
    }
}

/** Source wiring: drag to reorder and the phone's List view are connected where they must be, and nothing is drag-only. */
class TabReorderWiringTest {
    private val src = "src/main/java/io/github/mackweb/browser/ui/"
    private fun read(n: String) = File(src + n).readText()

    @Test fun theStripThePanelAndThePhoneListShareOneDragController() {
        assertTrue(read("TabStripView.kt").contains("drag.attach(c, t.id)"))
        val p = read("TabPanelView.kt")
        assertTrue("rows and pinned tiles", p.contains("drag.attach(v, tabId)"))
        assertEquals("one controller class, no second copy of the gesture", 1, File(src).listFiles()!!.count { it.readText().contains("class TabDragController(") })
        assertTrue("the phone's list is the same panel", read("MobileTabGrid.kt").contains("floating = false, phone = true"))
    }
    @Test fun aLongPressThatDoesNotMoveStillOpensTheTabMenu() {
        val d = read("TabDragController.kt")
        assertTrue(d.contains("Phase.LIFTED -> { finish(commit = false); surface.menu(id, v); true }"))
        assertTrue("TalkBack's long press, with no finger down, is the menu", d.contains("if (phase == Phase.PRESSING && view === v && surface.canDrag(id)) lift(v) else surface.menu(id, v)"))
        assertTrue("an ordinary tap is left to the view's own click", d.contains("Phase.PRESSING, Phase.IDLE -> { phase = Phase.IDLE; view = null; false }"))
    }
    @Test fun aMouseDragsPastTheSlopAndRightOrMiddleButtonsNeverStartADrag() {
        val d = read("TabDragController.kt")
        assertTrue(d.contains("mouse && hypot(dx, dy) > slop && surface.canDrag(id)"))
        assertTrue(d.contains("if (mouse && e.buttonState != 0 && (e.buttonState and MotionEvent.BUTTON_PRIMARY) == 0) return false"))
    }
    @Test fun theRulesAreTheEnginesAndTheDropIsSavedAtOnce() {
        val d = read("TabDragController.kt")
        assertTrue(d.contains("TabReorder.place(entries, tabId, it.over, it.after, groupOf)")); assertTrue(d.contains("TabReorder.edgeScroll("))
        val c = read("TabController.kt"); val drop = c.substring(c.indexOf("fun drop(tab: EngineTab"), c.indexOf("fun toggleMute"))
        assertTrue(drop.contains("TabReorder.drop(")); assertTrue(drop.contains("model.reorder(plan.ids)")); assertTrue(drop.contains("signals.refreshStrip(); signals.sessionChanged()"))
        assertFalse("the tab in use is not touched by a drop", drop.contains("model.current") || drop.contains("select("))
        assertTrue(read("BrowserComponent.kt").contains("= tabs.drop(tab, entries, over, after)"))
    }
    @Test fun escapeAndLettingGoOutsideCancel() {
        val d = read("TabDragController.kt")
        assertTrue(d.contains("fun cancel(): Boolean")); assertTrue(d.contains("commit && was == Phase.DRAGGING && !outside"))
        assertTrue(d.contains("Phase.LIFTED, Phase.DRAGGING -> finish(commit = false)"))
        assertTrue(read("TabBarHost.kt").contains("if (strip.cancelDrag() || docked.cancelDrag() || floating.cancelDrag()) return true"))
        assertTrue(read("BrowserView.kt").contains("if (c.switcher.onEscape()) return true"))
    }
    @Test fun noDraggingThroughAFilterAndTheStripWaitsToRebuild() {
        assertTrue(read("TabPanelView.kt").contains("override fun canDrag(tabId: Int) = query.isEmpty()"))
        val s = read("TabStripView.kt")
        assertTrue(s.contains("if (drag.active) { pending = true; return }")); assertTrue(s.contains("override fun dragEnded() { if (pending) { pending = false; render(lastWidth) } }"))
    }
    @Test fun theStripOnlyRebuildsWhenSomethingItShowsChanged() {
        val s = read("TabStripView.kt")
        assertTrue(s.contains("if (now == sig && strip.childCount > 0) return"))
        assertTrue("scrolling the strip by hand is not fought on every refresh", s.contains("if (cur != null && (cur.id != lastCurrent || vis.size != lastCount))"))
        assertTrue(read("TabBarHost.kt").contains("strip.restyle(); docked.restyle(); floating.restyle()"))
    }
    @Test fun nothingIsDragOnly() {
        val chips = read("TabChips.kt")
        assertTrue(chips.contains("addAccessibilityAction(this, context.getString(R.string.move_tab_start))")); assertTrue(chips.contains("addAccessibilityAction(this, context.getString(R.string.move_tab_end))"))
        assertTrue(chips.contains("if (vertical) context.getString(R.string.move_up) else context.getString(R.string.move_left)"))
        val p = read("TabPanelView.kt")
        assertTrue(p.contains("ViewCompat.addAccessibilityAction(v, context.getString(R.string.move_tab_up))")); assertTrue(p.contains("ViewCompat.addAccessibilityAction(v, context.getString(R.string.move_tab_down))"))
        val v = read("BrowserView.kt")
        assertTrue(v.contains("Command.MOVE_TAB_BACK -> { tab?.let { tabs.move(it, -1) }; true }")); assertTrue(v.contains("Command.MOVE_TAB_FORWARD -> { tab?.let { tabs.move(it, 1) }; true }"))
        assertTrue(read("MainMenu.kt").contains("\"Ctrl+Shift+PgUp / PgDn\" to"))
    }
    @Test fun aPressOnAPanelThePointerOpenedDoesNotStartItsCloseCountdown() {
        assertTrue(read("TabPanelView.kt").contains("if (floating) onPointer(true)"))
        assertTrue(read("TabBarHost.kt").contains("Runnable { if (floatByHover && !floating.dragging) closeFloating() }"))
    }

    // ---- the phone's List view ----
    @Test fun thePhoneListReusesThePanelAndClosesWithTheSameUndo() {
        val g = read("MobileTabGrid.kt")
        assertTrue(g.contains("it.closeTab = { tab -> closeWithUndo(tab) }"))
        assertTrue(g.contains("prefs.phoneTabView = v")); assertTrue(g.contains("PhoneTabView.entries.forEach"))
        assertEquals("one Undo snackbar for cards and list", 1, Regex("showSnack\\(context\\.getString\\(R\\.string\\.tab_closed\\)").findAll(g).count())
        assertEquals("Tab closed", StringResources.en("tab_closed"))
        val p = read("TabPanelView.kt")
        assertTrue("swipe a row away", p.contains("override val swipeClose: ((Int) -> Unit)? get() = if (phone)"))
        assertTrue("the search field is under the list", p.substring(p.indexOf("} else {\n            // The phone's list")).let { it.indexOf("addView(scroll") < it.indexOf("addView(searchBox") })
        assertTrue("the site under the title", p.contains("site.isVisible = siteName != null"))
        assertTrue("a 48 dp close button", p.contains("lp.width = dp(if (touch) 48 else 32)")); assertTrue(g.contains("override val touchInput = true"))
    }
    @Test fun thePhoneListHasPrivateAndNewTabUnderTheThumbAndFollowsTheTabsLive() {
        val g = read("MobileTabGrid.kt")
        assertTrue(g.contains("contentDescription = context.getString(R.string.new_private_tab)")); assertTrue(g.contains("actions.open(null, private = true)")); assertTrue(g.contains("text = context.getString(R.string.add_new_tab)"))
        assertEquals("New private tab", StringResources.en("new_private_tab")); assertEquals("+ New tab", StringResources.en("add_new_tab"))
        assertTrue(g.contains("context.tabCountLabel(model.size, PrefKeys.MAX_TABS)"))
        assertTrue(g.contains("fun tabsChanged()")); assertTrue(read("TabSwitcher.kt").contains("if ((m != null && touchMode()) != shownMobile) render() else if (shownMobile) m?.tabsChanged()"))
        assertTrue(read("BrowserView.kt").contains("c.tabBar.render(width); c.switcher.tabsChanged()"))
        assertTrue("a tablet held upright gets a centred column, not an 800 dp wide list", g.contains("const val LIST_MAX_DP = 640"))
    }
    @Test fun closingTheSwitcherClearsTheListsFilter() {
        assertTrue(read("TabSwitcher.kt").contains("fun hide() { if (root.isVisible) mobile?.closed(); pictures.clear(); root.isVisible = false }"))
        assertTrue(read("MobileTabGrid.kt").contains("fun closed() { pictures.clear(); privateOnly = false; tabList.only = null; tabList.cancelDrag(); tabList.reset() }"))
    }
    @Test fun theStartPageRowStillCarriesTheRealLogoNotALetter() {
        assertTrue(read("TabPanelView.kt").contains("start -> { icon.setImageResource(R.drawable.brand_logo_clear)"))
    }
    @Test fun theSelectedRowsAccentBarIsNotHiddenByAGroupsColourBar() {
        assertTrue(read("TabPanelView.kt").contains("val x = if (selected && style.sideAccentBar) dp(5).toFloat() else 0f"))
        assertTrue(read("ChromeStyle.kt").contains("val sideAccentBar: Boolean get() = kind == LayoutStyle.WIN11 || kind == LayoutStyle.WIN10"))
    }
}
