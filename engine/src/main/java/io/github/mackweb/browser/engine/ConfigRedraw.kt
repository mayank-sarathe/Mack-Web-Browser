package io.github.mackweb.browser.engine

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What an Android settings change means for a screen that is kept: the browser is not rebuilt when the display size, the font size or
 * the language change, so it has to redraw what needs it.
 */
object ConfigRedraw {
    /** The parts of Android's configuration that change how the browser is drawn. */
    data class Look(val densityDpi: Int, val fontScale: Float, val boldText: Int, val languages: String, val rtl: Boolean)

    data class Change(val displaySize: Boolean, val textSize: Boolean, val language: Boolean, val direction: Boolean) {
        val any get() = displaySize || textSize || language || direction
    }

    fun change(old: Look, new: Look) = Change(
        displaySize = old.densityDpi != new.densityDpi,
        textSize = old.fontScale != new.fontScale || old.boldText != new.boldText,
        language = old.languages != new.languages,
        direction = old.rtl != new.rtl,
    )

    /**
     * A length of [px] made for the old display size, for the new one ([factor] = new density / old density). Zero, the one-pixel
     * hairline and the layout constants (-1, -2) stay; nothing longer shrinks away.
     */
    fun scaled(px: Int, factor: Float): Int {
        if (px == 0 || abs(px) == 1 || px == -2 || factor <= 0f || factor == 1f) return px
        val out = maxOf(1, (abs(px) * factor).roundToInt())
        return if (px < 0) -out else out
    }
}
