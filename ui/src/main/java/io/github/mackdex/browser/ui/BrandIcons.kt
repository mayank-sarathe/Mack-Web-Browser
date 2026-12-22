package io.github.mackdex.browser.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.core.graphics.PathParser
import io.github.mackdex.browser.engine.BrandMark
import io.github.mackdex.browser.engine.BrandMarks
import io.github.mackdex.browser.engine.SearchEngine

/** Draws a [BrandMark] (24 x 24 path data from the engine module) at any size, crisp on Light and Dark. */
class MarkDrawable(private val mark: BrandMark, private val paths: List<Path>) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF(0f, 0f, 24f, 24f)

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val save = canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat()); canvas.scale(b.width() / 24f, b.height() / 24f)
        if (mark.bg != 0) { paint.color = mark.bg; canvas.drawRoundRect(rect, 6f, 6f, paint) }
        mark.paths.forEachIndexed { i, mp -> paint.color = mp.fill; canvas.drawPath(paths[i], paint) }
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth() = 96
    override fun getIntrinsicHeight() = 96
}

object BrandIcons {
    private val parsed = HashMap<String, List<Path>>()

    fun drawable(mark: BrandMark): Drawable = MarkDrawable(mark, parsed.getOrPut(mark.id) {
        mark.paths.map { PathParser.createPathFromPathData(it.d).apply { fillType = Path.FillType.EVEN_ODD } }
    })

    /** The built-in engine's logo, or null for a custom engine. */
    fun engine(e: SearchEngine): Drawable? = if (e.builtIn) BrandMarks.ENGINES[e.id]?.let { drawable(it) } else null
    fun meeting(nameOrHost: String): Drawable? = BrandMarks.meetingFor(nameOrHost)?.let { drawable(it) }
    fun heart(): Drawable = drawable(BrandMarks.HEART)
}

/** A rounded coloured square with one letter: shown only while an icon is offline or not found yet. */
class LetterDrawable(private val letter: String, private val color: Int, private val radiusFrac: Float = .28f) : Drawable() {
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@LetterDrawable.color }
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFFFFFFFF.toInt(); typeface = android.graphics.Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    override fun draw(canvas: Canvas) {
        val b = bounds; if (b.isEmpty) return
        val r = b.height() * radiusFrac
        canvas.drawRoundRect(RectF(b), r, r, bg)
        fg.textSize = b.height() * .52f
        canvas.drawText(letter, b.exactCenterX(), b.exactCenterY() - (fg.descent() + fg.ascent()) / 2, fg)
    }
    override fun setAlpha(alpha: Int) { bg.alpha = alpha; fg.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { bg.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
