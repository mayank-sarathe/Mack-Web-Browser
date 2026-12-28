package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.DownloadIconState
import io.github.mackweb.browser.engine.DownloadStage
import io.github.mackweb.browser.engine.DownloadStages

/** What the toolbar Download icon draws right now. [fraction]: 0..1 progress, negative when a size is unknown, null when there is none. */
data class DownloadIconInfo(val state: DownloadIconState, val fraction: Float?, val count: Int)

/**
 * Keeps the toolbar Downloads icon honest and stage-aware: a spinner while connecting, a ring that fills while downloading (all active
 * downloads together), a pulsing ring while saving, an amber ring when paused, a check or an error dot until the flyout was opened.
 * It polls only while something is active, so an idle browser does no work.
 */
class DownloadBadge(private val downloads: DownloadController, private val signals: UiSignals, private val apply: (info: DownloadIconInfo, finished: Boolean) -> Unit) {
    /** The stage each download was last seen in. Kept while a private one is hidden, so showing it again is not "just finished". */
    private val seen = HashMap<Long, DownloadStage>()
    private var first = true
    private val unseenCompleted = HashSet<Long>()
    private val unseenFailed = HashSet<Long>()
    private val born = System.currentTimeMillis() * 1000
    private val tick = object : Runnable { override fun run() { update() } }
    var last = DownloadIconInfo(DownloadIconState.IDLE, null, 0); private set

    /** Call whenever download state may have changed (start, finish, pause) and once at startup. */
    fun kick() { signals.ui.removeCallbacks(tick); update() }

    /** The user opened the flyout or the full list: the check and the error dot go away. */
    fun markSeen() { unseenCompleted.clear(); unseenFailed.clear(); kick() }

    private fun update() {
        val rows = downloads.rows()
        val stages = rows.map { it.stage }
        var finished = false
        rows.forEach { r ->
            val stage = r.stage
            val before = seen.put(r.d.id, stage)
            // News: a row that changed to done or failed, or one started just now that was over before it was looked at.
            if (!first && before != stage && (before != null || r.d.id > born)) {
                if (stage == DownloadStage.COMPLETED) { finished = true; unseenCompleted += r.d.id }
                if (stage == DownloadStage.FAILED) unseenFailed += r.d.id
            }
        }
        first = false
        // A check or an error dot is shown only where its row is listed.
        val state = DownloadStages.iconState(stages, rows.any { it.d.id in unseenCompleted }, rows.any { it.d.id in unseenFailed })
        val fraction = when (state) {
            DownloadIconState.DOWNLOADING -> DownloadStages.aggregateFraction(rows.map { Triple(it.stage, it.done, it.total) })
            DownloadIconState.PAUSED -> rows.filter { it.stage == DownloadStage.PAUSED && it.total > 0 }.let { p -> if (p.isEmpty()) null else p.sumOf { it.done }.toFloat() / p.sumOf { it.total }.coerceAtLeast(1L) }
            DownloadIconState.PROBING -> -1f
            else -> null
        }
        val info = DownloadIconInfo(state, fraction, DownloadStages.concurrent(stages))
        last = info
        apply(info, finished)
        if (stages.any { DownloadStages.isMoving(it) }) signals.ui.postDelayed(tick, 400)
        else if (downloads.hasPrivate()) signals.ui.postDelayed(tick, 1000)   // the tab in front may change what is listed
    }
}
