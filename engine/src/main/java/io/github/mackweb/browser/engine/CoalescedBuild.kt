package io.github.mackweb.browser.engine

/** One build at a time. Requests that arrive during one are folded into exactly one more, and none is lost. */
class CoalescedBuild(private val start: (Runnable) -> Unit) {
    private var running = false
    private var again = false

    fun request(build: () -> Unit) {
        synchronized(this) {
            if (running) { again = true; return }
            running = true
        }
        start(Runnable {
            do {
                build()
                val more = synchronized(this) { if (again) again = false else running = false; running }
            } while (more)
        })
    }
}

/** A part that is only built once somebody wants it. Asked for on every request, it causes one rebuild, not one per asking. */
class OnDemand {
    @Volatile var wanted = false

    fun ask(rebuild: () -> Unit) {
        if (wanted) return
        wanted = true
        rebuild()
    }
}
