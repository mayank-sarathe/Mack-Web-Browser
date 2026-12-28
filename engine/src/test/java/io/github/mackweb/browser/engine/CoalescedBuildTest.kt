package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class CoalescedBuildTest {
    private val threads = ArrayDeque<Runnable>()
    private val builds = CoalescedBuild { threads.addLast(it) }
    private var built = 0

    @Test fun requestsDuringABuildCauseExactlyOneMore() {
        fun build() { built++; if (built == 1) repeat(3) { builds.request(::build) } }
        builds.request(::build)
        threads.removeFirst().run()
        assertEquals(2, built)
        assertEquals(0, threads.size)
        builds.request(::build) // and a later change is built again
        threads.removeFirst().run()
        assertEquals(3, built)
    }

    @Test fun aPartAskedForOnEveryRequestRebuildsOnce() {
        val maximum = OnDemand()
        var rebuilds = 0
        repeat(100) { maximum.ask { rebuilds++ } } // the list is not there: the part stays missing, the queries go on
        assertEquals(1, rebuilds)
    }
}
