package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import io.github.mackweb.browser.engine.SegmentView

/** A thin bar that shows each download range filling in parallel: one tinted block per segment, with a hairline gap between blocks. */
class SegmentBar(context: Context, private val track: Int, private val fill: Int) : View(context) {
    private var segs: List<SegmentView> = emptyList(); private var total = 0L
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    fun set(segments: List<SegmentView>, totalBytes: Long) { segs = segments; total = totalBytes; invalidate() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); if (w <= 0 || total <= 0) return
        val gap = resources.displayMetrics.density.coerceAtLeast(1f)
        val rad = h / 2
        if (layoutDirection == LAYOUT_DIRECTION_RTL) c.scale(-1f, 1f, w / 2, 0f) // fills from the start edge
        for (s in segs) {
            val x0 = w * s.start / total; val x1 = w * s.end / total
            val a = x0 + (if (s.start > 0) gap / 2 else 0f); val b = x1 - (if (s.end < total) gap / 2 else 0f)
            if (b <= a) continue
            p.color = track; r.set(a, 0f, b, h); c.drawRoundRect(r, rad, rad, p)
            val wx = w * s.written / total
            if (wx > a) { p.color = fill; r.set(a, 0f, minOf(wx, b).coerceAtLeast(a + 1f), h); c.drawRoundRect(r, rad, rad, p) }
        }
    }
}
