package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {
    private val hour = HistoryLogic.HOUR
    private val now = 1_000 * hour
    private fun history(max: Int = 100) = MemoryHistory(max = max)
    private fun urls(h: VisitStorage, query: String = "") = h.search(query, 100).map { it.url }

    // ---- the old list ----

    @Test fun oneBadRowDoesNotLoseTheRest() {
        val p = LegacyHistory.parse("""[{"t":"A","u":"https://a.test/","w":2},{"t":"no address"},7,null,{"u":" "},{"u":"https://b.test/"},{"t":"C","u":"https://c.test/","w":-5},{"t":"D","u":"https://d.test/","w":"x"}]""")
        assertEquals(listOf("https://a.test/", "https://b.test/", "https://c.test/", "https://d.test/"), p.visits.map { it.url })
        assertEquals("a missing title is the address", "https://b.test/", p.visits[1].title)
        assertEquals(listOf(2L, 0L, 0L, 0L), p.visits.map { it.time })
        assertEquals(4, p.skipped); assertFalse(p.unreadable)
    }

    @Test fun aTextThatIsNotAListIsSaidToBeUnreadable() {
        for (text in listOf("not json", "", "{}", """[{"t":"A","u":"https://a.te""")) assertTrue(text, LegacyHistory.parse(text).unreadable)
        assertFalse(LegacyHistory.parse("[]").unreadable)
    }

    @Test fun theListIsWrittenAsBefore() {
        val visits = listOf(Visit("A \"q\"", "https://a.test/?x=1&y=2", 5), Visit("B", "https://b.test/", 0))
        assertEquals(visits, LegacyHistory.parse(LegacyHistory.write(visits)).visits)
    }

    // ---- the move into the database ----

    private class Target(var hash: String? = null, var broken: Boolean = false) : HistoryMigration.Target {
        val rows = ArrayList<Visit>()
        var imports = 0
        override fun importedHash() = if (broken) throw IllegalStateException("disk") else hash
        override fun import(newestFirst: List<Visit>, hash: String) {
            if (broken) throw IllegalStateException("disk")
            imports++; rows.addAll(0, newestFirst); this.hash = hash
        }
    }

    private class Source(var text: String?) {
        var aside: String? = null
        fun run(t: Target) = HistoryMigration.run(text, t, remove = { text = null }, setAside = { aside = it; text = null })
    }

    private val two = """[{"t":"A","u":"https://a.test/","w":2},{"t":"B","u":"https://b.test/","w":1}]"""

    @Test fun theListIsImportedAndThenRemoved() {
        val source = Source(two); val target = Target()
        assertEquals(HistoryMigration.Outcome.IMPORTED, source.run(target).outcome)
        assertNull(source.text); assertEquals(listOf("https://a.test/", "https://b.test/"), target.rows.map { it.url })
        assertEquals(HistoryMigration.Outcome.NOTHING, source.run(target).outcome)
    }

    @Test fun aStartCutOffBeforeTheRemovalImportsNothingTwice() {
        val target = Target()
        HistoryMigration.run(two, target, remove = {}, setAside = {}) // killed: the text stays
        val source = Source(two)
        assertEquals(HistoryMigration.Outcome.IMPORTED, source.run(target).outcome)
        assertNull(source.text); assertEquals(1, target.imports); assertEquals(2, target.rows.size)
    }

    @Test fun aListAnOlderVersionWroteAfterwardsIsImportedToo() {
        val target = Target(); Source(two).run(target)
        Source("""[{"t":"New","u":"https://new.test/","w":9}]""").run(target)
        assertEquals(listOf("https://new.test/", "https://a.test/", "https://b.test/"), target.rows.map { it.url })
    }

    @Test fun aDatabaseThatCannotBeWrittenKeepsTheList() {
        val source = Source(two)
        assertEquals(HistoryMigration.Outcome.FAILED, source.run(Target(broken = true)).outcome)
        assertEquals(two, source.text); assertNull(source.aside)
    }

    @Test fun aListThatCannotBeReadIsSetAsideNotDestroyed() {
        for (text in listOf("garbage", """[{"t":"no address"}]""")) {
            val source = Source(text); val target = Target()
            assertEquals(HistoryMigration.Outcome.UNREADABLE, source.run(target).outcome)
            assertEquals(text, source.aside); assertNull(source.text); assertEquals(0, target.imports)
        }
        val some = Source("""[7,{"t":"A","u":"https://a.test/"}]""")
        assertEquals(HistoryMigration.Result(HistoryMigration.Outcome.IMPORTED, skipped = 1), some.run(Target()))
    }

    // ---- searching ----

    @Test fun everyWordMustBeInTheTitleOrTheAddress() {
        val h = history()
        h.add("Kotlin Playground", "https://play.kotlinlang.org/", 1); h.add("Weather", "https://weather.test/", 2)
        assertEquals(listOf("https://play.kotlinlang.org/"), urls(h, "  PLAY   kotlin "))
        assertTrue(urls(h, "kotlin weather").isEmpty()); assertEquals(2, urls(h, "  ").size)
        assertEquals(1, h.count("kotlin")); assertEquals(2, h.count())
    }

    @Test fun otherAlphabetsMatchWhateverTheCase() {
        assertTrue(HistorySearch.matches("МОСКВА élan", "Москва — ÉLAN", "https://a.test/"))
        assertTrue(HistorySearch.text("ÄRGER", "https://A.test/") == "ärger https://a.test/")
    }

    @Test fun percentAndUnderscoreAreOrdinaryLetters() {
        assertEquals("%50\\%\\_a\\\\b%", HistorySearch.likeTerm("50%_a\\b"))
        assertFalse(HistorySearch.matches("a_c", "abc", "https://x.test/"))
        assertTrue(HistorySearch.matches("a_c 5%", "a_c 5% off", "https://x.test/"))
    }

    @Test fun resultsComeAPageAtATimeNewestFirst() {
        val h = history()
        (1..5).forEach { h.add("Page $it", "https://p.test/$it", it.toLong()) }
        assertEquals(listOf("Page 3", "Page 2"), h.search("page", 2, 2).map { it.title })
        assertEquals(listOf("Page 1"), h.search("", 2, 4).map { it.title })
    }

    // ---- keeping and removing ----

    @Test fun theSameAddressAgainIsNotAddedTwiceInARow() {
        val h = history()
        h.add("A", "https://a.test/", 1); h.add("A again", "https://a.test/", 2); h.add("B", "https://b.test/", 3); h.add("A", "https://a.test/", 4)
        assertEquals(listOf("https://a.test/", "https://b.test/", "https://a.test/"), urls(h))
        assertEquals("each address once", listOf("https://a.test/", "https://b.test/"), h.urls())
    }

    @Test fun theOldestGoWhenItIsFull() {
        val h = history(max = 3)
        (1..5).forEach { h.add("$it", "https://p.test/$it", it.toLong()) }
        assertEquals(listOf("5", "4", "3"), h.search("", 10).map { it.title })
    }

    @Test fun clearingARecentTimeKeepsOlderAndUndatedVisits() {
        val h = MemoryHistory(listOf(Visit("new", "https://n.test/", now - 60_000), Visit("undated", "https://u.test/", 0), Visit("old", "https://o.test/", now - 2 * hour)))
        assertEquals(1, h.countSince(now - hour))
        assertEquals(1, h.removeSince(now - hour))
        assertEquals(listOf("undated", "old"), h.search("", 10).map { it.title })
    }

    @Test fun aSiteIsRemovedByAddress() {
        var written = -1
        val h = MemoryHistory(onChange = { written = it.size })
        h.add("A", "https://a.test/1", 1); h.add("B", "https://b.test/", 2); h.add("A", "https://a.test/2", 3)
        val epoch = h.epoch
        assertEquals(0, h.removeUrls { false }); assertEquals("nothing went", epoch, h.epoch)
        assertEquals(2, h.removeUrls { it.startsWith("https://a.test/") })
        assertEquals(listOf("https://b.test/"), urls(h)); assertEquals(1, written); assertTrue(h.epoch > epoch)
    }

    @Test fun oneRemovedVisitGoesBackToItsPlace() {
        val h = MemoryHistory(listOf(Visit("c", "https://c.test/", 3), Visit("b", "https://b.test/", 2), Visit("a", "https://a.test/", 1)))
        val gone = h.remove("https://b.test/", 2)!!
        assertEquals("one newer", 1, gone.newer); assertFalse(h.contains(gone.visit.id))
        h.add("d", "https://d.test/", 4)
        assertTrue(h.restore(gone.visit)); assertFalse("only once", h.restore(gone.visit))
        assertEquals(listOf("d", "c", "b", "a"), h.search("", 10).map { it.title })
        assertNull(h.remove("https://b.test/", 99))
    }

    @Test fun clearAndDestroyTellWhatElseHoldsTheVisits() {
        var cleared = 0; var writes = 0
        val h = MemoryHistory(listOf(Visit("a", "https://a.test/", 1)), onChange = { writes++ }, onClear = { cleared++ })
        h.clear(); assertEquals(1, cleared); assertEquals(1, writes)
        h.add("a", "https://a.test/", 1); h.destroy()
        assertEquals(2, cleared); assertEquals("destroy writes nothing back", 2, writes); assertEquals(0, h.count())
        h.add("b", "https://b.test/", 2); assertEquals(1, h.count())
    }
}
