package io.github.mackdex.browser.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.DecelerateInterpolator

/** The accent ring around the toolbar Downloads icon: an arc while a download runs, a spinning dot when its size is unknown, one pulse on completion. */
class DownloadRingView(context: Context) : View(context) {
    private val stroke = context.dpPx(2).toFloat()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke }
    private val rect = RectF()
    private var fraction: Float? = null
    private var spin = 0f
    private var pulseT = 0f
    private val spinner = ValueAnimator.ofFloat(0f, 360f).apply { duration = 1100; repeatCount = ValueAnimator.INFINITE; interpolator = null; addUpdateListener { spin = it.animatedValue as Float; invalidate() } }
    private var color = 0xFF2F6BFF.toInt()

    fun setColor(c: Int) { color = c; invalidate() }

    /** null: idle (nothing drawn). 0..1: progress. Negative: active but size unknown. */
    fun set(f: Float?) {
        fraction = f
        if (f != null && f < 0f) { if (!spinner.isRunning) spinner.start() } else spinner.cancel()
        invalidate()
    }

    fun pulse() {
        ValueAnimator.ofFloat(0f, 1f).apply { duration = 700; interpolator = DecelerateInterpolator(); addUpdateListener { pulseT = it.animatedValue as Float; invalidate() }; start() }
    }

    override fun onDetachedFromWindow() { spinner.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val inset = stroke / 2 + 1f
        rect.set(inset, inset, width - inset, height - inset)
        val f = fraction
        if (f != null) {
            track.color = (color and 0x00FFFFFF) or 0x33000000; c.drawOval(rect, track)
            paint.color = color
            if (f < 0f) c.drawArc(rect, spin, 70f, false, paint) else c.drawArc(rect, -90f, 360f * f.coerceIn(0.02f, 1f), false, paint)
        }
        if (pulseT in 0.001f..0.999f) {
            paint.color = (color and 0x00FFFFFF) or (((1f - pulseT) * 200).toInt() shl 24)
            val grow = pulseT * stroke * 3
            val r = RectF(rect.left - grow, rect.top - grow, rect.right + grow, rect.bottom + grow); c.drawOval(r, paint)
        }
    }
}
