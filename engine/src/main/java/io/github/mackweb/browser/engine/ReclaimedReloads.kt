package io.github.mackweb.browser.engine

/**
 * Android taking a page's process back for memory is not a crash: the page is loaded again without a message. A page in front gets
 * that once in [pauseMs]; lost again sooner, it is too big for the device just now and gets the message instead, so it cannot reload
 * for ever. A page nobody sees is not loaded until it is chosen, so it is never counted.
 */
class ReclaimedReloads(private val pauseMs: Long = 120_000) {
    private val last = HashMap<Int, Long>()

    fun quiet(tabId: Int, inFront: Boolean, now: Long): Boolean {
        if (!inFront) return true
        val before = last[tabId]
        if (before != null && now - before < pauseMs) return false
        last[tabId] = now
        return true
    }

    fun forget(tabId: Int) { last.remove(tabId) }
}
