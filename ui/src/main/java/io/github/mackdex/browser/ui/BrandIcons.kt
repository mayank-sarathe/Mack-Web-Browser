package io.github.mackdex.browser.ui

import android.content.Context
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
import io.github.mackdex.browser.engine.MarkPath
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

/** Sign-in provider marks: Google uses its bundled icon; Microsoft's four squares and Apple's logo are plain geometry (Apple path: Simple Icons, CC0). */
object ProviderMarks {
    private val APPLE = BrandMark("apple", 0, listOf(MarkPath("M12.152 6.896c-.948 0-2.415-1.078-3.96-1.04-2.04.027-3.91 1.183-4.961 3.014-2.117 3.675-.546 9.103 1.519 12.09 1.013 1.454 2.208 3.09 3.792 3.039 1.52-.065 2.09-.987 3.935-.987 1.831 0 2.35.987 3.96.948 1.637-.026 2.676-1.48 3.676-2.948 1.156-1.688 1.636-3.325 1.662-3.415-.039-.013-3.182-1.221-3.22-4.857-.026-3.04 2.48-4.494 2.597-4.559-1.429-2.09-3.623-2.324-4.39-2.376-2-.156-3.675 1.09-4.61 1.09zM15.53 3.83c.843-1.012 1.4-2.427 1.245-3.83-1.207.052-2.662.805-3.532 1.818-.78.896-1.454 2.338-1.273 3.714 1.338.104 2.715-.688 3.559-1.701", 0xFF111111.toInt())))
    private val APPLE_DARK = BrandMark("apple_dark", 0, listOf(MarkPath(APPLE.paths[0].d, 0xFFFFFFFF.toInt())))
    private val MS = BrandMark("microsoft", 0, listOf(
        MarkPath("M2 2h9.500v9.500H2z", 0xFFF25022.toInt()), MarkPath("M12.500 2H22v9.500h-9.500z", 0xFF7FBA00.toInt()),
        MarkPath("M2 12.500h9.500V22H2z", 0xFF00A4EF.toInt()), MarkPath("M12.500 12.500H22V22h-9.500z", 0xFFFFB900.toInt())))

    fun of(context: Context, p: WebProvider, dark: Boolean): Drawable? = when (p) {
        WebProvider.GOOGLE -> androidx.core.content.res.ResourcesCompat.getDrawable(context.resources, R.drawable.brand_google, null)
        WebProvider.MICROSOFT -> BrandIcons.drawable(MS)
        WebProvider.APPLE -> BrandIcons.drawable(if (dark) APPLE_DARK else APPLE)
    }
}

object BrandIcons {
    private val parsed = HashMap<String, List<Path>>()
    private val res = mapOf(
        "google" to R.drawable.brand_google, "bing" to R.drawable.brand_bing, "ddg" to R.drawable.brand_ddg, "brave" to R.drawable.brand_brave,
        "startpage" to R.drawable.brand_startpage, "ecosia" to R.drawable.brand_ecosia, "meet" to R.drawable.brand_meet, "teams" to R.drawable.brand_teams,
        "zoom" to R.drawable.brand_zoom, "discord" to R.drawable.brand_discord, "zoho" to R.drawable.brand_zoho, "webex" to R.drawable.brand_webex,
        "jitsi" to R.drawable.brand_jitsi,
    )
    private val dataUrls = HashMap<String, String>()

    fun drawable(mark: BrandMark): Drawable = MarkDrawable(mark, parsed.getOrPut(mark.id) {
        mark.paths.map { PathParser.createPathFromPathData(it.d).apply { fillType = Path.FillType.EVEN_ODD } }
    })

    private fun bundled(context: Context, id: String): Drawable? = res[id]?.let { androidx.core.content.res.ResourcesCompat.getDrawable(context.resources, it, null) }

    /** The built-in engine's official icon, or null for a custom engine. */
    fun engine(context: Context, e: SearchEngine): Drawable? = if (e.builtIn && e.id in BrandMarks.ENGINE_IDS) bundled(context, e.id) else null
    fun meeting(context: Context, nameOrHost: String): Drawable? = BrandMarks.meetingFor(nameOrHost)?.let { bundled(context, it) }
    fun heart(): Drawable = drawable(BrandMarks.HEART)

    /** The icon as a `data:` URL for the start page; null when [id] has no bundled icon. */
    fun dataUrl(context: Context, id: String): String? = res[id]?.let { r ->
        dataUrls.getOrPut(id) { "data:image/png;base64," + android.util.Base64.encodeToString(context.resources.openRawResource(r).use { it.readBytes() }, android.util.Base64.NO_WRAP) }
    }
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
