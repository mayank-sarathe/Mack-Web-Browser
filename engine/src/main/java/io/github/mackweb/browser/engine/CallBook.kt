package io.github.mackweb.browser.engine

/**
 * Which tabs are in a call, from what their pages report. The top page reports `live:camera:mic`. A frame that cannot hand its tracks to the
 * top page (another site's) reports for itself and adds its own id, `live:camera:mic:f...`; it counts only for what the user let that tab use.
 * Pure JVM, used from the main thread only.
 */
class CallBook<T> {
    /** [frame] is empty for the top page. */
    data class Report(val camera: Boolean, val mic: Boolean, val frame: String)

    private class Call { val live = HashSet<String>(); var camera = false; var mic = false }
    private val calls = HashMap<T, Call>()
    private val granted = HashMap<T, Pair<Boolean, Boolean>>()

    /** The tab's page was given the camera or the microphone. */
    fun granted(tab: T, camera: Boolean, mic: Boolean) {
        val had = granted[tab]
        granted[tab] = Pair(camera || had?.first == true, mic || had?.second == true)
    }

    /** False when [message] is not a report. */
    fun report(tab: T, message: String): Boolean {
        val r = parse(message) ?: return false
        val may = granted[tab]
        val camera = r.camera && (r.frame.isEmpty() || may?.first == true)
        val mic = r.mic && (r.frame.isEmpty() || may?.second == true)
        if (camera || mic) {
            val c = calls.getOrPut(tab) { Call() }
            if (c.live.size < MAX_FRAMES) c.live += r.frame
            // Kinds stay until the tab captures nothing at all.
            c.camera = c.camera || camera; c.mic = c.mic || mic
        } else calls[tab]?.let { it.live -= r.frame; if (it.live.isEmpty()) calls.remove(tab) }
        return true
    }

    /** The tab's page is gone: its call and what it was given go with it. True when it was in a call. */
    fun forget(tab: T): Boolean { granted.remove(tab); return calls.remove(tab) != null }

    operator fun contains(tab: T) = tab in calls
    val tabs: Set<T> get() = calls.keys
    val isEmpty: Boolean get() = calls.isEmpty()
    val camera: Boolean get() = calls.values.any { it.camera }
    val mic: Boolean get() = calls.values.any { it.mic }
    fun clear() { calls.clear(); granted.clear() }

    companion object {
        const val MAX_FRAMES = 32
        private val REPORT = Regex("live:([01]):([01])(?::(f[a-z0-9]{0,16}))?")

        fun parse(message: String): Report? = REPORT.matchEntire(message)?.destructured?.let { (c, m, f) -> Report(c == "1", m == "1", f) }

        /** The one thing a frame may say to the browser. */
        fun isFrameReport(message: String): Boolean = parse(message)?.frame?.isNotEmpty() == true
    }
}

/** Android tells a running service that one of Mack's tasks was removed. Only the browser's own one ends what is being shared. */
object TaskRemoval {
    /** [rootActivity] is the class of the removed task's first screen. Mack's two pass-through screens have tasks of their own. */
    fun endsBrowser(rootActivity: String?): Boolean =
        rootActivity == null || !(rootActivity.endsWith(".CaptureRequestActivity") || rootActivity.endsWith(".EntryActivity"))
}
