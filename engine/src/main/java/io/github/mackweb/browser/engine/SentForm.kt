package io.github.mackweb.browser.engine

/**
 * Android reports a certificate error with an address and nothing that says what asked for it. For the page's own request the browser
 * knows the address. A form sent with POST and answered by a 307 or 308 goes on to an address the browser never saw, so that error
 * was taken for a broken picture: the load stopped with no warning.
 *
 * This remembers that a form is on its way, and what else was asked for meanwhile. It is called from the network thread and the
 * main thread.
 */
class SentForm(private val clock: () -> Long) {
    private var sentAt: Long? = null
    private val others = LinkedHashSet<String>()

    /** A request for a whole page began; the engine is not told about the redirects that follow it. */
    @Synchronized fun mainRequest(method: String) { sentAt = if (method.equals("POST", ignoreCase = true)) clock() else null }

    /** A picture, script or frame was asked for. Only the latest [KEPT] are remembered. */
    @Synchronized fun otherRequest(url: String) {
        others.remove(address(url)); others.add(address(url))
        if (others.size > KEPT) others.iterator().let { it.next(); it.remove() }
    }

    /** The load is over, one way or another: a page arrived, it failed, it was stopped or it became a download. */
    @Synchronized fun ended() { sentAt = null }

    /**
     * Whether a certificate error at [errorUrl], which is not an address the page's load was known by, is where the sent form was
     * redirected to: a form is on its way and nothing else asked for that address. Answers true once for a form.
     */
    @Synchronized fun isItsRedirect(errorUrl: String): Boolean {
        val at = sentAt ?: return false
        if (clock() - at > WAIT_MS || address(errorUrl) in others) return false
        sentAt = null
        return true
    }

    private fun address(url: String) = url.substringBefore('#')

    companion object {
        const val WAIT_MS = 60_000L
        const val KEPT = 400
    }
}
