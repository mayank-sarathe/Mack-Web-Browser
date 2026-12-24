package io.github.mackdex.browser.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.DecelerateInterpolator
import io.github.mackdex.browser.engine.DownloadIconState

/**
 * The ring around the toolbar Download icon, one look per stage: a spinning arc while connecting, an arc that fills while downloading,
 * a pulsing full ring while saving, an amber arc (with a pause pip) when paused, a green check dot after a download finished and a red
 * dot after one failed. From two running downloads a small count sits in the corner.
 */
class DownloadRingView(context: Context) : View(context) {
    private val stroke = context.dpPx(2).toFloat()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD; textSize = context.dpPx(9).toFloat() }
    private val rect = RectF()
    private var state = DownloadIconState.IDLE
    private var fraction: Float? = null
    private var count = 0
    private var spin = 0f
    private var breathe = 0f
    private var pulseT = 0f
    private val spinner = ValueAnimator.ofFloat(0f, 360f).apply { duration = 1100; repeatCount = ValueAnimator.INFINITE; interpolator = null; addUpdateListener { spin = it.animatedValue as Float; invalidate() } }
    private val breather = ValueAnimator.ofFloat(0f, 1f).apply { duration = 900; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; addUpdateListener { breathe = it.animatedValue as Float; invalidate() } }
    private var color = 0xFF2F6BFF.toInt()
    private val amber = 0xFFE8A317.toInt()
    private val red = 0xFFE5484D.toInt()
    private val green = 0xFF2FB36B.toInt()

    fun setColor(c: Int) { color = c; invalidate() }

    /** Back-compat for callers that only know a fraction: null idle, 0..1 progress, negative unknown. */
    fun set(f: Float?) = set(when { f == null -> DownloadIconState.IDLE; f < 0f -> DownloadIconState.PROBING; else -> DownloadIconState.DOWNLOADING }, f, 0)

    fun set(s: DownloadIconState, f: Float?, running: Int) {
        state = s; fraction = f; count = running
        val spins = s == DownloadIconState.PROBING || (s == DownloadIconState.DOWNLOADING && (f ?: 0f) < 0f)
        if (spins) { if (!spinner.isRunning) spinner.start() } else spinner.cancel()
        if (s == DownloadIconState.SAVING) { if (!breather.isRunning) breather.start() } else breather.cancel()
        invalidate()
    }

    fun pulse() {
        ValueAnimator.ofFloat(0f, 1f).apply { duration = 700; interpolator = DecelerateInterpolator(); addUpdateListener { pulseT = it.animatedValue as Float; invalidate() }; start() }
    }

    override fun onDetachedFromWindow() { spinner.cancel(); breather.cancel(); super.onDetachedFromWindow() }

    private fun ring(c: Canvas, col: Int, sweep: Float) {
        track.color = (col and 0x00FFFFFF) or 0x33000000; c.drawOval(rect, track)
        paint.color = col; c.drawArc(rect, -90f, sweep, false, paint)
    }

    override fun onDraw(c: Canvas) {
        val inset = stroke / 2 + 1f
        rect.set(inset, inset, width - inset, height - inset)
        val f = fraction
        when (state) {
            DownloadIconState.IDLE -> {}
            DownloadIconState.PROBING -> { track.color = (color and 0x00FFFFFF) or 0x33000000; c.drawOval(rect, track); paint.color = color; c.drawArc(rect, spin, 70f, false, paint) }
            DownloadIconState.DOWNLOADING -> if (f == null || f < 0f) { track.color = (color and 0x00FFFFFF) or 0x33000000; c.drawOval(rect, track); paint.color = color; c.drawArc(rect, spin, 70f, false, paint) } else ring(c, color, 360f * f.coerceIn(0.02f, 1f))
            DownloadIconState.SAVING -> { track.color = (color and 0x00FFFFFF) or 0x33000000; c.drawOval(rect, track); paint.color = (color and 0x00FFFFFF) or ((90 + breathe * 165).toInt() shl 24); c.drawArc(rect, -90f, 360f, false, paint) }
            DownloadIconState.PAUSED -> {
                ring(c, amber, 360f * (f ?: 0.5f).coerceIn(0.02f, 1f))
                fill.color = amber; val s = width * .09f; val cx = width * .86f; val cy = height * .86f
                c.drawRoundRect(cx - s * 1.6f, cy - s * 1.6f, cx - s * .4f, cy + s * 1.6f, s * .3f, s * .3f, fill); c.drawRoundRect(cx + s * .4f, cy - s * 1.6f, cx + s * 1.6f, cy + s * 1.6f, s * .3f, s * .3f, fill)
            }
            DownloadIconState.COMPLETED -> {
                val r = width * .2f; val cx = width * .82f; val cy = height * .82f
                fill.color = green; c.drawCircle(cx, cy, r, fill)
                paint.color = 0xFFFFFFFF.toInt(); paint.strokeWidth = stroke * .8f
                c.drawLine(cx - r * .5f, cy, cx - r * .1f, cy + r * .4f, paint); c.drawLine(cx - r * .1f, cy + r * .4f, cx + r * .5f, cy - r * .4f, paint); paint.strokeWidth = stroke
            }
            DownloadIconState.FAILED -> { ring(c, red, 360f); fill.color = red; c.drawCircle(width * .82f, height * .82f, width * .13f, fill) }
        }
        if (count >= 2 && (state == DownloadIconState.DOWNLOADING || state == DownloadIconState.PROBING || state == DownloadIconState.SAVING)) {
            val r = width * .21f; val cx = width * .84f; val cy = height * .16f
            fill.color = color; c.drawCircle(cx, cy, r, fill)
            c.drawText(minOf(count, 9).toString(), cx, cy + text.textSize * .35f, text)
        }
        if (pulseT in 0.001f..0.999f) {
            paint.color = (color and 0x00FFFFFF) or (((1f - pulseT) * 200).toInt() shl 24)
            val grow = pulseT * stroke * 3
            val r = RectF(rect.left - grow, rect.top - grow, rect.right + grow, rect.bottom + grow); c.drawOval(r, paint)
        }
    }
}
