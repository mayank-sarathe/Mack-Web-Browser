package io.github.mackdex.browser.ui

import io.github.mackdex.browser.engine.DownloadIconState
import io.github.mackdex.browser.engine.DownloadStage
import io.github.mackdex.browser.engine.DownloadStages

/** What the toolbar Download icon draws right now. [fraction]: 0..1 progress, negative when a size is unknown, null when there is none. */
data class DownloadIconInfo(val state: DownloadIconState, val fraction: Float?, val count: Int)

/**
 * Keeps the toolbar Downloads icon honest and stage-aware: a spinner while connecting, a ring that fills while downloading (all active
 * downloads together), a pulsing ring while saving, an amber ring when paused, a check or an error dot until the flyout was opened.
 * It polls only while something is active, so an idle browser does no work.
 */
class DownloadBadge(private val downloads: DownloadController, private val signals: UiSignals, private val apply: (info: DownloadIconInfo, finished: Boolean) -> Unit) {
    private var completed = -1
    private var failed = -1
    private var unseenCompleted = false
    private var unseenFailed = false
    private val tick = object : Runnable { override fun run() { update() } }
    var last = DownloadIconInfo(DownloadIconState.IDLE, null, 0); private set

    /** Call whenever download state may have changed (start, finish, pause) and once at startup. */
    fun kick() { signals.ui.removeCallbacks(tick); update() }

    /** The user opened the flyout or the full list: the check and the error dot go away. */
    fun markSeen() { unseenCompleted = false; unseenFailed = false; kick() }

    private fun update() {
        val rows = downloads.rows()
        val stages = rows.map { it.stage }
        val done = stages.count { it == DownloadStage.COMPLETED }
        val bad = stages.count { it == DownloadStage.FAILED }
        val finished = completed >= 0 && done > completed
        if (finished) unseenCompleted = true
        if (failed >= 0 && bad > failed) unseenFailed = true
        completed = done; failed = bad
        val state = DownloadStages.iconState(stages, unseenCompleted, unseenFailed)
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
    }
}
