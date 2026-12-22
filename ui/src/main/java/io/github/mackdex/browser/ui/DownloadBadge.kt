package io.github.mackdex.browser.ui

import io.github.mackdex.browser.engine.DownloadState

/**
 * Keeps the toolbar Downloads icon honest: a progress ring while anything downloads, one pulse when a download completes.
 * It polls only while something is active, so an idle browser does no work.
 */
class DownloadBadge(private val downloads: DownloadController, private val signals: UiSignals, private val apply: (fraction: Float?, finished: Boolean, count: Int) -> Unit) {
    private var completed = -1
    private val tick = object : Runnable { override fun run() { update() } }

    /** Call whenever download state may have changed (start, finish, pause) and once at startup. */
    fun kick() { signals.ui.removeCallbacks(tick); update() }

    private fun update() {
        val rows = downloads.rows()
        val active = rows.filter { it.state == DownloadState.RUNNING || it.state == DownloadState.QUEUED }
        val done = rows.count { it.state == DownloadState.COMPLETED }
        val finished = completed >= 0 && done > completed
        completed = done
        val known = active.isNotEmpty() && active.all { it.total > 0 }
        val fraction = when { active.isEmpty() -> null; known -> active.sumOf { it.done }.toFloat() / active.sumOf { it.total }.coerceAtLeast(1L); else -> -1f }
        apply(fraction, finished, active.size)
        if (active.isNotEmpty()) signals.ui.postDelayed(tick, 400)
    }
}
