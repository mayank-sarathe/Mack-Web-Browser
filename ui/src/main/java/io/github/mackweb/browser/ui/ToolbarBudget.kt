package io.github.mackweb.browser.ui

/** Decides which toolbar buttons fit. Pure, so it can be tested at any width. */
object ToolbarBudget {
    /** Phone bars (Split, Top, Bottom) narrower than this give up the idle Reload button inside the pill first. */
    const val SPLIT_RELOAD_MIN_DP = 440
    fun hideIdleReload(phoneBar: Boolean, widthDp: Int) = phoneBar && widthDp < SPLIT_RELOAD_MIN_DP

    /** The mic stays in the unfocused phone pill only while the address keeps room for a site name. */
    fun micFits(addressRoomPx: Int, siteNamePx: Float) = addressRoomPx >= siteNamePx

    /** Priority of a phone-bar slot: the mode switch first, then Home, then everything else in bar order (tab count, profile). */
    fun phonePriority(id: String) = when (id) { "desktop" -> 0; "home" -> 1; else -> 2 }

    /** [widths] are in priority order (most important first). Returns, per button, whether it stays on the bar. */
    fun fit(available: Int, widths: List<Int>): List<Boolean> {
        var left = available
        return widths.map { w -> if (w <= left) { left -= w; true } else false }
    }
}
