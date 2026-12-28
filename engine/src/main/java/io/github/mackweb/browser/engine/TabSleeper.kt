package io.github.mackweb.browser.engine

import java.util.WeakHashMap

/** Told what happens to tabs, so that only the recently used ones stay awake. Called on the main thread. */
interface TabResidency {
    /** [tab] was opened, chosen, left or woken. */
    fun used(tab: EngineTab)
    /** [tab] is gone. */
    fun forget(tab: EngineTab)
    /** Something changed: bring the awake pages back to the limit, soon. */
    fun enforceSoon()
}

/** Every tab stays as it is. */
object NoResidency : TabResidency {
    override fun used(tab: EngineTab) {}
    override fun forget(tab: EngineTab) {}
    override fun enforceSoon() {}
}

/** What the sleeper has to know about the open tabs. The chrome answers it. */
interface TabFacts {
    /** Every open tab that shows a web page: not Mack's own pages, not the PDF viewer. */
    fun pages(): List<EngineTab>
    /** In use in a way sleep would break: in front or in split view, sounding, in a call, loading, handing over a file. */
    fun inUse(tab: EngineTab): Boolean
    fun pinned(tab: EngineTab): Boolean
    /** The open windows that [tab]'s page opened. */
    fun openedBy(tab: EngineTab): List<EngineTab>
    /** Pages the user cannot see are about to be needed less than the ones asked next: they go first. */
    fun freeUnseen() {}
    /** A page was put to sleep. */
    fun slept() {}
}

/**
 * Puts the longest unused pages to sleep when more than [limit] are awake ([AwakeTabs]). A page is asked first ([UnsentInput]);
 * the answer comes later, so everything is checked again before [EngineTab.sleep]. [post] runs a job on the main thread later.
 */
class TabSleeper(private val facts: TabFacts, private val limit: () -> Int, private val post: (Runnable) -> Unit) : TabResidency {
    private var clock = 0L
    // By tab object, weakly: tabs torn down by a profile switch are not held.
    private val lastUsed = WeakHashMap<EngineTab, Long>()
    /** The address at which a page said it must stay. Asked again after it was used, or shows another address. */
    private val keeps = WeakHashMap<EngineTab, String>()
    private val asking = HashSet<EngineTab>()
    private var queued = false

    private val job = Runnable { queued = false; enforce() }

    override fun used(tab: EngineTab) { lastUsed[tab] = ++clock; keeps.remove(tab); asking.remove(tab) }

    override fun forget(tab: EngineTab) { lastUsed.remove(tab); keeps.remove(tab); asking.remove(tab) }

    override fun enforceSoon() { if (!queued) { queued = true; post(job) } }

    private fun awake() = facts.pages().filterNot { it.isSleeping }

    /** Asks enough pages to get back to the limit. Pages already asked are expected to go. */
    fun enforce() {
        val max = limit()
        val open = awake().filterNot { it in asking }
        if (open.size <= max) return
        facts.freeUnseen()
        ask(open, max) { keeps[it] == it.url }
    }

    /** Memory is short: every page that may sleep does, except the ones [spare] picks. */
    fun release(spare: (EngineTab) -> Boolean = { false }) = ask(awake(), 0, spare)

    private fun ask(open: List<EngineTab>, max: Int, spare: (EngineTab) -> Boolean) {
        val candidates = open.mapIndexed { i, t -> AwakeTabs.Candidate(i, lastUsed[t] ?: 0L, facts.inUse(t) || spare(t), facts.pinned(t)) }
        AwakeTabs.toSleep(candidates, max).forEach { question(open[it], max) }
    }

    private fun question(tab: EngineTab, max: Int) {
        asking.add(tab)
        val stamp = lastUsed[tab]
        val url = tab.url
        val questions = listOf(tab to UnsentInput.ASK) + facts.openedBy(tab).filterNot { it.isSleeping }.map { it to UnsentInput.HAS_OPENER }
        var waiting = questions.size
        var stays = false
        tab.refreshAudio() // what it plays is known by the time it answers
        questions.forEach { (page, script) ->
            page.evaluate(script) { answer ->
                if (!UnsentInput.allowsSleep(answer)) stays = true
                if (--waiting == 0) answered(tab, stays, stamp, url, max)
            }
        }
    }

    private fun answered(tab: EngineTab, stays: Boolean, stamp: Long?, url: String, max: Int) {
        asking.remove(tab)
        if (stays) {
            keeps[tab] = url
            if (max > 0) enforceSoon() // another page instead of this one
            return
        }
        // Used, navigated, closed or busy since the question, or enough others went meanwhile.
        if (lastUsed[tab] != stamp || tab.url != url || tab.isSleeping || facts.pages().none { it === tab } || facts.inUse(tab) || awake().size <= max) return
        tab.sleep()
        facts.slept()
    }
}
