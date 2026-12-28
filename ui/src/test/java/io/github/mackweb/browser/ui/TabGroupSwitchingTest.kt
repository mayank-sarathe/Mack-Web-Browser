package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.EngineTab
import java.io.File
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tabs model while one group is shown: what is listed, what a new tab joins, and which groups stay. */
class TabGroupSwitchingTest {
    private fun tab(id: Int, private: Boolean = false): EngineTab = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(EngineTab::class.java)) { self, m, args ->
        when (m.name) {
            "getId" -> id; "isPrivate" -> private; "hashCode" -> id; "equals" -> (args[0] === self); "toString" -> "tab$id"
            else -> when (m.returnType) { java.lang.Boolean.TYPE -> false; Integer.TYPE -> 0; java.lang.Long.TYPE -> 0L; else -> null }
        }
    } as EngineTab

    private fun shown(m: TabsModel) = m.visible().map { it.id }

    @Test fun aChosenGroupShowsItsTabsAndANewTabJoinsIt() {
        val m = DefaultTabsModel(); val a = tab(1); val b = tab(2); m.add(a); m.add(b)
        val work = m.groups.create(b.id, "Work")
        m.activeGroup = work.id
        assertEquals(listOf(2), shown(m))
        m.add(tab(3)); m.addAt(tab(4), 0)
        assertEquals(listOf(4, 2, 3), shown(m))
        m.activeGroup = null
        assertEquals("All tabs: every tab, none lost", listOf(4, 1, 2, 3), shown(m))
    }

    @Test fun nextAndPreviousStayInTheShownGroup() {
        val m = DefaultTabsModel(); val tabs = (1..4).map { tab(it) }; tabs.forEach(m::add)
        val g = m.groups.create(2, "Work"); m.groups.assign(4, g.id); m.activeGroup = g.id
        m.current = tabs[1]
        assertEquals(4, m.neighbour(1)?.id)
        assertEquals(4, m.neighbour(-1)?.id)
        m.current = tabs[3]
        assertEquals(2, m.neighbour(1)?.id)
    }

    @Test fun choosingAGroupAndChoosingAWorkspaceEndEachOther() {
        val m = DefaultTabsModel(); m.add(tab(1)); val g = m.groups.create(1)
        m.activeWorkspace = "Work"; m.activeGroup = g.id
        assertNull(m.activeWorkspace)
        m.activeWorkspace = "Work"
        assertNull(m.activeGroup)
    }

    @Test fun anEmptyGroupStaysUntilItIsDeleted() {
        val m = DefaultTabsModel(); val a = tab(1); m.add(a)
        val empty = m.groups.create(name = "Later"); val used = m.groups.create(1, "Work")
        m.remove(a)
        assertEquals(listOf("Later", "Work"), m.groups.all().map { it.name })
        assertEquals(setOf(empty.id, used.id), m.groups.savedIds())
        m.activeGroup = used.id
        m.groups.disband(used.id)
        assertNull("a deleted group is not shown", m.activeGroup)
    }

    @Test fun aGroupOfPrivateTabsAloneIsNeitherSavedNorLeftBehind() {
        val m = DefaultTabsModel(); val p = tab(1, private = true); val n = tab(2); m.add(p); m.add(n)
        val secret = m.groups.create(p.id, "Secret")
        assertTrue(secret.id !in m.groups.savedIds())
        m.remove(p)
        assertNull("its name goes with its last tab", m.groups.get(secret.id))
        val other = tab(3, private = true); m.add(other)
        val mixed = m.groups.create(other.id, "Mixed"); m.groups.assign(n.id, mixed.id)
        assertTrue("a normal tab joined", mixed.id in m.groups.savedIds())
    }

    @Test fun movingTheLastTabOutLeavesTheGroupAndANameIsNotReused() {
        val m = DefaultTabsModel(); m.add(tab(1))
        val one = m.groups.create(1); val two = m.groups.create(name = "")
        assertEquals("Group 1", one.name); assertEquals("Group 2", two.name)
        m.groups.assign(1, two.id)
        assertEquals(0, m.groups.count(one.id)); assertEquals(1, m.groups.count(two.id))
        assertEquals(2, m.groups.all().size)
    }

    @Test fun closingEveryTabCanKeepTheGroups() {
        val m = DefaultTabsModel(); m.add(tab(1)); m.groups.create(1, "Work"); m.activeGroup = 1
        m.clear(keepGroups = true)
        assertEquals(listOf("Work"), m.groups.all().map { it.name }); assertNull(m.activeGroup)
        m.clear()
        assertTrue(m.groups.all().isEmpty())
    }

    // ---- wiring ----
    private fun source(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name.kt").readText()

    @Test fun theChoiceIsSavedPerProfileAndClearedWithTheSession() {
        val s = source("SessionStore")
        assertTrue(s.contains("putInt(sk(PrefKeys.TGROUP_SHOWN), model.activeGroup?.takeIf { it in model.groups.savedIds() } ?: 0)"))
        assertTrue(source("CloseCleaner").contains("PrefKeys.TGROUP_SHOWN"))
        assertTrue(source("ProfileSession").contains("session.savedGroup()"))
    }

    @Test fun theTabInFrontIsAlwaysShownAndASwitchIsInEveryTabList() {
        assertTrue(source("TabController").contains("model.activeGroup = TabGroupScope.follow(model.activeGroup, model.groups.groupOf(tab.id))"))
        assertTrue(source("TabStripView").contains("chips.switcher.chip()"))
        assertTrue(source("TabPanelView").contains("chips.switcher.show()"))
        assertTrue(source("TabSwitcher").contains("chips.switcher.chip()"))
        assertTrue(source("MobileTabGrid").contains("chips.switcher.chip("))
    }
}
