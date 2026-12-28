package io.github.mackweb.browser.engine

import kotlin.math.roundToInt

/** How large a page's text is drawn: the browser's zoom for pages times the font size set in Android. Only the zoom is shown and saved. */
object TextZoom {
    fun effective(zoomPercent: Int, fontScale: Float): Int {
        val zoom = zoomPercent.coerceIn(50, 200)
        // Android offers 0.85 to 2.0; anything outside is a device's own invention.
        val scale = if (fontScale > 0f && fontScale.isFinite()) fontScale.coerceIn(0.85f, 2f) else 1f
        return (zoom * scale).roundToInt().coerceIn(50, 300)
    }
}
