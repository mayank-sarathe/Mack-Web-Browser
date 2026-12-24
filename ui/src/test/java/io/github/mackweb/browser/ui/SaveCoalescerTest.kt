package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SaveCoalescerTest {
    private class Clock {
        var now = 0L
        val queue = mutableListOf<Pair<Long, Runnable>>()
        fun post(r: Runnable, d: Long) { queue += (now + d) to r }
        fun cancel(r: Runnable) { queue.removeAll { it.second === r } }
        fun advance(ms: Long) { now += ms; val due = queue.filter { it.first <= now }; queue.removeAll(due); due.forEach { it.second.run() } }
    }

    @Test fun burstOfChangesSavesOnceAfterTheDelay() {
        val c = Clock(); var saves = 0
        val s = SaveCoalescer(400, c::post, c::cancel) { saves++ }
        repeat(5) { s.touch(); c.advance(50) }
        assertEquals(0, saves)
        c.advance(400)
        assertEquals(1, saves)
    }

    @Test fun aNewTabIsOnDiskWithinTheDelayEvenIfNothingPauses() {
        val c = Clock(); var saves = 0
        val s = SaveCoalescer(400, c::post, c::cancel) { saves++ }
        s.touch(); c.advance(399); assertEquals(0, saves)
        c.advance(1); assertEquals(1, saves)
    }

    @Test fun flushSavesNowAndCancelsThePendingSave() {
        val c = Clock(); var saves = 0
        val s = SaveCoalescer(400, c::post, c::cancel) { saves++ }
        s.touch(); s.flush()
        assertEquals(1, saves)
        c.advance(1000)
        assertEquals(1, saves)
    }
}
