package io.github.mackdex.browser.ui

/** Decides which toolbar buttons fit. Pure, so it can be tested at any width. */
object ToolbarBudget {
    /** [widths] are in priority order (most important first). Returns, per button, whether it stays on the bar. */
    fun fit(available: Int, widths: List<Int>): List<Boolean> {
        var left = available
        return widths.map { w -> if (w <= left) { left -= w; true } else false }
    }
}
