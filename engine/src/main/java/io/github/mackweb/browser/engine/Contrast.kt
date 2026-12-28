package io.github.mackweb.browser.engine

import kotlin.math.pow

/** WCAG 2 contrast on ARGB ints, and the smallest change to a colour that makes it readable. */
object Contrast {
    /** AA for body text. Icons and large text need [LARGE]. */
    const val TEXT = 4.5
    const val LARGE = 3.0

    private const val WHITE = -1
    private const val BLACK = -0x1000000
    private const val NEAR_BLACK = 0xFF0B1020.toInt()
    private const val STEPS = 64

    fun luminance(color: Int): Double {
        fun channel(shift: Int): Double {
            val c = ((color shr shift) and 0xFF) / 255.0
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    /** The ratio between two opaque colours, 1 to 21. */
    fun ratio(a: Int, b: Int): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    private fun mix(from: Int, to: Int, t: Double): Int {
        fun channel(shift: Int): Int {
            val a = (from shr shift) and 0xFF
            val b = (to shr shift) and 0xFF
            return (a + (b - a) * t).toInt().coerceIn(0, 255) shl shift
        }
        return BLACK or channel(16) or channel(8) or channel(0)
    }

    /**
     * [color] as it is when it reaches [min] against every one of [backgrounds]; otherwise the nearest step towards black or white
     * that does, so the hue is kept as far as it can be.
     */
    fun readable(color: Int, backgrounds: List<Int>, min: Double = TEXT): Int {
        fun worst(c: Int) = backgrounds.minOfOrNull { ratio(c, it) } ?: 21.0
        if (worst(color) >= min) return color
        val end = if (worst(BLACK) >= worst(WHITE)) BLACK else WHITE
        for (i in 1..STEPS) {
            val c = mix(color, end, i.toDouble() / STEPS)
            if (worst(c) >= min) return c
        }
        return end
    }

    /** What to write on [fill]: white where white is readable, otherwise whichever of white and near-black stands out more. */
    fun on(fill: Int): Int {
        val white = ratio(WHITE, fill)
        return if (white >= TEXT || white >= ratio(NEAR_BLACK, fill)) WHITE else NEAR_BLACK
    }
}
