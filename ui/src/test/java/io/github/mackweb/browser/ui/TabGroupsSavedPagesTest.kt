package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.GroupPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The groups as they are written and read back: nothing an older version wrote is lost, and saved pages survive a restart. */
class TabGroupsSavedPagesTest {
    private fun read(json: String) = TabGroups().apply { load(json) }

    @Test fun groupsWrittenByAnOlderVersionComeBackAsTheyWere() {
        val g = read("""[{"i":3,"n":"Work","c":1,"x":true},{"i":7,"n":"Later","c":4,"x":false}]""")
        assertEquals(listOf("Work", "Later"), g.all().map { it.name })
        assertEquals(listOf(3, 7), g.all().map { it.id })
        assertEquals(listOf(1, 4), g.all().map { it.color })
        assertEquals(listOf(true, false), g.all().map { it.collapsed })
        assertTrue(g.all().all { it.saved.isEmpty() })
        assertEquals("an id is not used twice", 8, g.create(name = "New").id)
    }

    @Test fun savedPagesAndTheCollapsedStateSurviveARestart() {
        val first = TabGroups()
        val work = first.create(name = "Work").apply { saved = listOf(GroupPage("https://example.com/a", "A \"quoted\"\nline"), GroupPage("mack://settings", "Settings")) }
        first.toggle(work.id)
        val again = read(first.toJson(only = first.savedIds()))
        assertEquals(work.saved, again.get(work.id)!!.saved)
        assertTrue(again.get(work.id)!!.collapsed)
    }

    @Test fun aDamagedPageIsSkippedAndTheGroupsStay() {
        val g = read("""[{"i":1,"n":"Work","c":0,"t":[5,{"t":"no address"},{"u":"about:blank"},{"u":"https://example.com/","t":"Kept"}]},{"i":2,"n":"Other","c":1,"t":"not a list"}]""")
        assertEquals(listOf(GroupPage("https://example.com/", "Kept")), g.get(1)!!.saved)
        assertEquals("Other", g.get(2)!!.name)
    }

    @Test fun forgettingASiteTakesItsPagesOutOfEveryGroup() {
        val groups = TabGroups()
        val g = groups.create(name = "Work").apply { saved = listOf(GroupPage("https://gone.example/a"), GroupPage("https://example.com/")) }
        groups.forgetSaved { "gone.example" in it }
        assertEquals(listOf(GroupPage("https://example.com/")), g.saved)
    }

    @Test fun aGroupOfPrivateTabsIsNeverWritten() {
        val groups = TabGroups().apply { isPrivate = { true } }
        groups.create(1, "Secret")
        assertFalse("Secret" in groups.toJson(only = groups.savedIds()))
    }
}
