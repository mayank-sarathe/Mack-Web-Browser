package io.github.mackweb.browser.engine

/**
 * What the Home screen search bar shows at a width. The mic is always there; the QR button and then the hint text join as the widget
 * gets wider, so a button is never squeezed below its 48 dp touch size.
 */
data class SearchWidgetShape(val showScan: Boolean, val showHint: Boolean) {
    companion object {
        private const val SCAN_FROM_DP = 160
        private const val HINT_FROM_DP = 250

        /** One width for each different shape, smallest first. */
        val WIDTHS_DP = listOf(110, SCAN_FROM_DP, HINT_FROM_DP)

        /** [widthDp] of 0 or less means the launcher did not say: the full bar. A device without a camera gets no QR button at any width. */
        fun forWidth(widthDp: Int, camera: Boolean = true): SearchWidgetShape {
            val w = if (widthDp > 0) widthDp else HINT_FROM_DP
            return SearchWidgetShape(showScan = camera && w >= SCAN_FROM_DP, showHint = w >= HINT_FROM_DP)
        }
    }
}
