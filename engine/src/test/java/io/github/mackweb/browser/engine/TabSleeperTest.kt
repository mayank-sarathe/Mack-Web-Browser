package io.github.mackweb.browser.engine

import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sleeper: who is asked, and what is checked again when the answer comes. */
class TabSleeperTest {
    /** A tab that answers when the test says so, or at once with [atOnce]. */
    private class Page(val id: Int) {
        var url = "https://$id.example/"
        var asleep = false
        var atOnce: String? = null
        var held = false
        val scripts = ArrayList<String>()
        val waiting = ArrayList<(String?) -> Unit>()
        fun answer(a: String?) { val w = waiting.toList(); waiting.clear(); w.forEach { it(a) } }

        @Suppress("UNCHECKED_CAST")
        val tab: EngineTab = Proxy.newProxyInstance(EngineTab::class.java.classLoader, arrayOf(EngineTab::class.java)) { self, m, args ->
            when (m.name) {
                "getId" -> id
                "getUrl" -> url
                "isSleeping" -> asleep
                "sleep" -> { asleep = true; Unit }
                "evaluate" -> {
                    scripts += args!![0] as String
                    val done = args[1] as (String?) -> Unit
                    if (held) waiting.add(done) else done(atOnce ?: "false")
                    Unit
                }
                "hashCode" -> id
                "equals" -> self === args?.get(0)
                "toString" -> "tab $id"
                else -> null
            }
        } as EngineTab
    }

    private val pages = ArrayList<Page>()
    private val busy = HashSet<Page>()
    private val pinned = HashSet<Page>()
    private val windows = HashMap<Page, List<Page>>()
    private var limit = 2
    private var slept = 0
    private var freed = 0
    private val posted = ArrayList<Runnable>()

    private val sleeper = TabSleeper(object : TabFacts {
        override fun pages() = pages.map { it.tab }
        override fun inUse(tab: EngineTab) = busy.any { it.tab === tab }
        override fun pinned(tab: EngineTab) = pinned.any { it.tab === tab }
        override fun openedBy(tab: EngineTab) = windows.entries.firstOrNull { it.key.tab === tab }?.value?.map { it.tab }.orEmpty()
        override fun freeUnseen() { freed++ }
        override fun slept() { slept++ }
    }, { limit }, { posted += it })

    private fun open(n: Int) = List(n) { i -> Page(pages.size + 1).also { pages += it; sleeper.used(it.tab) } }
    private fun run() { while (posted.isNotEmpty()) posted.removeAt(0).run() }
    private fun enforce() { sleeper.enforceSoon(); run() }
    private fun asleep() = pages.filter { it.asleep }.map { it.id }

    @Test fun theLongestUnusedSleepDownToTheLimit() {
        open(5)
        sleeper.used(pages[0].tab)
        enforce()
        assertEquals(listOf(2, 3, 4), asleep())
        assertEquals(3, slept); assertEquals(1, freed)
    }

    @Test fun nothingIsAskedUnderTheLimit() {
        open(2); enforce()
        assertTrue(pages.all { it.scripts.isEmpty() }); assertEquals(0, freed)
    }

    @Test fun manyRequestsAreOneJob() {
        open(3)
        repeat(5) { sleeper.enforceSoon() }
        assertEquals(1, posted.size)
    }

    @Test fun aTabInUseStaysEvenOverTheLimit() {
        val all = open(4)
        busy += all.take(3); enforce()
        assertEquals(listOf(4), asleep())
    }

    @Test fun typedInputKeepsAPageAwakeAndAnotherGoesInstead() {
        val all = open(3); limit = 2
        all[0].atOnce = "true"
        enforce()
        assertEquals(listOf(2), asleep())
        // Not asked again while nothing changes; asked again once it was used.
        open(1); enforce()
        assertEquals(1, all[0].scripts.size)
        all[0].atOnce = null; sleeper.used(all[0].tab); open(2); enforce()
        assertEquals(2, all[0].scripts.size)
        assertTrue(all[0].asleep)
    }

    @Test fun aNewAddressIsAskedAboutAgain() {
        val all = open(3)
        all[0].atOnce = "true"; enforce()
        all[0].atOnce = null; all[0].url = "https://sent.example/"; open(1); enforce()
        assertTrue(all[0].asleep)
    }

    @Test fun noAnswerAndAnErrorKeepThePageAwake() {
        val all = open(4); limit = 1
        all[0].held = true
        all[1].atOnce = "null"
        enforce()
        assertEquals("the one that would not answer yet is expected to go, the refusing one is replaced", listOf(3, 4), asleep())
        all[0].answer(null); run()
        assertEquals(listOf(3, 4), asleep())
    }

    @Test fun whatChangedBeforeTheAnswerIsChecked() {
        for (change in listOf<(Page) -> Unit>({ sleeper.used(it.tab) }, { busy += it }, { it.url = "https://other.example/" }, { pages -= it }, { pages.last().asleep = true })) {
            pages.clear(); busy.clear(); limit = 1
            val first = open(2)[0]
            first.held = true; sleeper.enforce()
            change(first); first.answer("false"); posted.clear()
            assertTrue(!first.asleep)
        }
    }

    @Test fun aPageStillWaitingIsNotAskedTwiceAndNoExtraOneIsAsked() {
        val all = open(3)
        all[0].held = true
        sleeper.enforce(); sleeper.enforce()
        assertEquals(1, all[0].waiting.size)
        assertTrue(all[1].scripts.isEmpty() && all[2].scripts.isEmpty())
    }

    @Test fun aPageWithASignInWindowStaysUntilTheWindowHasNoOpener() {
        val all = open(3)
        windows[all[0]] = listOf(all[2])
        busy += all[2] // the window is in front
        all[2].atOnce = "true"
        enforce()
        assertEquals(listOf(UnsentInput.HAS_OPENER), all[2].scripts)
        assertEquals(listOf(2), asleep())
    }

    @Test fun shortOfMemoryEveryPageThatMayDoesExceptTheSpared() {
        val all = open(4); limit = 10
        busy += all[3]; pinned += all[0]; all[1].atOnce = "true"
        sleeper.release { it === all[0].tab }
        assertEquals(listOf(3), asleep())
        all[1].atOnce = null; sleeper.release() // asked again, and pinned is no longer spared
        assertEquals(listOf(1, 2, 3), asleep())
        assertTrue(posted.isEmpty())
    }
}
