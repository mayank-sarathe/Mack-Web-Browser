package io.github.mackweb.browser.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import androidx.core.graphics.PathParser
import io.github.mackweb.browser.engine.SiteBarPolicy
import org.json.JSONArray

/** A filled icon from the site's own bar: path data on its 24 x 24 grid. */
internal class SiteIcon(private val shapes: List<Path>) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        shapes.forEach { canvas.drawPath(it, paint) }
        canvas.restoreToCount(save)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** The site's own bar as [SiteBarPolicy.LOOK_SCRIPT] answers it. It comes from a web page: anything odd is left out. */
internal class SiteLook(val items: List<Item>, val picture: Bitmap?) {
    class Item(val label: String, val outline: List<Path>, val filled: List<Path>)

    companion object {
        fun of(json: String): SiteLook? = runCatching {
            val all = JSONArray(json)
            if (all.length() != SiteBarPolicy.Item.entries.size) return null
            fun shapes(list: JSONArray) = (0 until minOf(list.length(), 8)).map(list::getString).filter(SiteBarPolicy::isPath)
                .mapNotNull { runCatching { PathParser.createPathFromPathData(SiteBarPolicy.spaced(it)) }.getOrNull() }
            val items = (0 until all.length()).map { all.getJSONArray(it) }.map { Item(it.getString(0).take(30), shapes(it.getJSONArray(1)), shapes(it.getJSONArray(2))) }
            SiteLook(items, picture(all.getJSONArray(SiteBarPolicy.Item.YOU.ordinal).getString(3)))
        }.getOrNull()

        /** What may be written down: the words and shapes, never the account's picture. */
        fun withoutPicture(json: String): String = runCatching {
            JSONArray(json).also { all -> for (i in 0 until all.length()) all.getJSONArray(i).put(3, "") }.toString()
        }.getOrDefault("")

        private fun picture(data: String): Bitmap? {
            val head = "data:image/png;base64,"
            if (!data.startsWith(head) || data.length > 200_000) return null
            val bytes = android.util.Base64.decode(data.substring(head.length), android.util.Base64.DEFAULT)
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }
}
