package io.github.mackweb.browser.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.View
import androidx.core.graphics.PathParser

/** MackDex's own line-icon set: 24 x 24 grid, 1.8 stroke, round caps. Drawn from path data so the APK carries no extra image files. */
class PathIcon(private val paths: List<Path>, color: Int, private var mirrors: Boolean = false) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.8f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; this.color = color
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val save = canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        canvas.scale(b.width() / 24f, b.height() / 24f)
        if (mirrors && layoutDirection == View.LAYOUT_DIRECTION_RTL) canvas.scale(-1f, 1f, 12f, 12f)
        paths.forEach { canvas.drawPath(it, paint) }
        canvas.restoreToCount(save)
    }

    override fun isAutoMirrored() = mirrors
    override fun setAutoMirrored(mirrored: Boolean) { mirrors = mirrored }
    override fun onLayoutDirectionChanged(layoutDirection: Int): Boolean { if (mirrors) invalidateSelf(); return mirrors }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth() = 24
    override fun getIntrinsicHeight() = 24
}

object Icons {
    private val data = mapOf(
        "tab" to "M4 6h16v13H4z M4 10h16 M12 13v3 M10.5 14.5h3",
        "translate" to "M4 6h9 M8.5 4v2 M11 6c-.8 4-3.500 7-7 8.500 M6 9.500c1.300 2 3 3.300 5 4.200 M12 20l4-9 4 9 M13.500 17h5",
        "moon" to "M19.5 14.2A8 8 0 0 1 9.8 4.5a8 8 0 1 0 9.7 9.7z",
        "plus" to "M12 5v14 M5 12h14",
        "chevronsLeft" to "M11.5 7l-5 5 5 5 M18 7l-5 5 5 5", "chevronsRight" to "M6 7l5 5-5 5 M12.5 7l5 5-5 5",
        "tabsTop" to "M4 5h16v14H4z M4 9.5h16 M8 5v4.5 M12 5v4.5", "tabsSide" to "M4 5h16v14H4z M9.5 5v14 M4 9h5.5 M4 13h5.5",
        "pencil" to "M4 20h4L19 9l-4-4L4 16z M13.5 6.5l4 4",
        "copy" to "M9 9h11v11H9z M5 15H4V4h11v1",
        "private" to "M3 12c2-5 16-5 18 0 M7 14.5a2.5 2.5 0 1 0 0 .01 M17 14.5a2.5 2.5 0 1 0 0 .01 M9.5 14.5h5",
        "zoomOut" to "M6 12h12", "zoomIn" to "M6 12h12 M12 6v12",
        "fullscreen" to "M4 9V4h5 M20 9V4h-5 M4 15v5h5 M20 15v5h-5",
        "star" to "M12 3.5l2.6 5.4 5.9.8-4.3 4.1 1 5.9L12 16.9l-5.2 2.8 1-5.9L3.5 9.7l5.9-.8z",
        "history" to "M4.5 12a7.5 7.5 0 1 0 2.2-5.3 M4 4v4h4 M12 8v4.2l2.8 1.6",
        "folder" to "M3.5 6.5h6l2 2.5h9v10h-17z",
        "file" to "M6 3.5h8l4 4v13H6z M14 3.5v4h4",
        "doc" to "M6 3.5h8l4 4v13H6z M14 3.5v4h4 M9 12h6 M9 15.5h6",
        "archive" to "M5 4.5h14v4H5z M6 8.5v11h12v-11 M10 12.5h4",
        "film" to "M4 6h16v12H4z M10 9.5v5l4.5-2.5z",
        "music" to "M9 17.5V6l10-2v11.5 M9 17.5a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0 M19 15.5a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0",
        "image" to "M4 5h16v14H4z M4 16l5-5 4 4 3-3 4 4",
        "apk" to "M6.5 10h11v8h-11z M8.5 6.5l-1.5-2 M15.5 6.5l1.5-2 M5 12v4 M19 12v4",
        "pause" to "M8.5 5.5v13 M15.5 5.5v13",
        "download" to "M12 4v11 M7.5 10.5L12 15l4.5-4.5 M5 19.5h14",
        "code" to "M9 7l-5 5 5 5 M15 7l5 5-5 5 M13.5 5l-3 14",
        "key" to "M8.5 15a4 4 0 1 1 3.4-2.1L20 13v3h-2.5v2.5H15V16h-3.2",
        "split" to "M4 5h16v14H4z M12 5v14",
        "find" to "M10.5 4a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13 M15.5 15.5L20 20",
        "trash" to "M4.5 7h15 M9 7V4.5h6V7 M6.5 7l1 12.5h9l1-12.5 M10 11v5 M14 11v5",
        "tools" to "M14.5 6.5a4 4 0 0 0-5 5L4.5 16.5l3 3 5-5a4 4 0 0 0 5-5l-2.5 2.5-2.5-.5-.5-2.5z",
        "devtools" to "M4 5h16v14H4z M4 9h16 M8 13l-1.5 1.5L8 16 M12 16h4",
        "tasks" to "M5 19V10 M10 19V5 M15 19v-7 M20 19V8",
        "reader" to "M6 4h12v16H6z M9 8.5h6 M9 12h6 M9 15.5h4",
        "layout" to "M4 5h16v14H4z M4 10h16 M10 10v9",
        "more" to "M12 5.5v.01 M12 12v.01 M12 18.5v.01",
        "phone" to "M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z M11 18h2",
        "eye" to "M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z M12 9.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5",
        "eyeOff" to "M3 3l18 18 M10.6 6c.45-.1.9-.15 1.4-.15 6 0 9.5 6.15 9.5 6.15a16 16 0 0 1-2.6 3.3 M6.4 7.6C3.9 9.4 2.5 12 2.5 12S6 18.15 12 18.15c1.2 0 2.3-.25 3.3-.65",
        "settings" to "M12 8.7a3.3 3.3 0 1 0 0 6.6 3.3 3.3 0 0 0 0-6.6 M10.2 3.5h3.6l.5 2.4 1.5.9 2.3-.8 1.8 3.1-1.8 1.6v1.8l1.8 1.6-1.8 3.1-2.3-.8-1.5.9-.5 2.4h-3.6l-.5-2.4-1.5-.9-2.3.8-1.8-3.1 1.8-1.6v-1.8L4.1 8.2l1.8-3.1 2.3.8 1.5-.9z",
        "warning" to "M12 4l9 16H3z M12 10v4.5 M12 17.2v.1",
        "contrast" to "M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17 M12 3.5v17 M12 7.5h3.8 M12 12h5 M12 16.5h3.8",
        "help" to "M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17 M9.6 9.6a2.5 2.5 0 1 1 3.6 2.2c-.8.4-1.2 1-1.2 1.8 M12 16.8v.2",
        "user" to "M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8 M4.5 20c.9-3.6 3.6-5.5 7.5-5.5s6.6 1.9 7.5 5.5",
        "userAdd" to "M10 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8 M3 20c.8-3.6 3.5-5.5 7-5.5 M18 14v6 M15 17h6",
        "guest" to "M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8 M4.5 20c.9-3.6 3.6-5.5 7.5-5.5s6.6 1.9 7.5 5.5 M9.5 8h5",
        "shield" to "M12 3.5l7 2.8v5.2c0 4.2-2.8 7.4-7 9-4.2-1.6-7-4.8-7-9V6.3z M9 12l2.2 2.2L15.5 10",
        "palette" to "M12 4a8 8 0 1 0 0 16c1.2 0 1.8-.8 1.4-1.8-.4-1 .2-2.2 1.4-2.2H17a3 3 0 0 0 3-3C20 7.5 16.5 4 12 4z M8 11a.5.5 0 1 0 0 .01 M11 8a.5.5 0 1 0 0 .01 M15 9a.5.5 0 1 0 0 .01",
        "lock" to "M6 11h12v9H6z M8.5 11V8a3.5 3.5 0 0 1 7 0v3",
        "monitor" to "M3 5h18v11H3z M9 20h6 M12 16v4",
        "pick" to "M4 4h6 M4 4v6 M20 4h-6 M20 4v6 M4 20h6 M4 20v-6 M11 11l8 3-3.2 1.8L14 19z",
        "gear" to "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6 M19 12l2-1-1.5-3-2.2.6-1.6-1.6.6-2.2-3-1.5-1 2h-2.4l-1-2-3 1.5.6 2.2-1.6 1.6L3.5 8 2 11l2 1v2.4l-2 1 1.5 3 2.2-.6 1.6 1.6-.6 2.2 3 1.5 1-2h2.4l1 2 3-1.5-.6-2.2 1.6-1.6 2.2.6 1.5-3-2-1z",
        "dockb" to "M4 5h16v14H4z M4 14h16",
        "dockr" to "M4 5h16v14H4z M14 5v14",
        "maxi" to "M5 5h14v14H5z",
        "play" to "M8 5l11 7-11 7z",
        "stop" to "M7 7h10v10H7z",
        "device" to "M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z M11 18h2",
        "print" to "M7 8V4h10v4 M7 17H4v-7h16v7h-3 M7 14h10v6H7z",
        "camera" to "M4 8h3l2-3h6l2 3h3v11H4z M12 11.5a3.5 3.5 0 1 0 0 7 3.5 3.5 0 0 0 0-7",
        "pip" to "M3 5h18v14H3z M12 11h7v6h-7z",
        "volume" to "M4 9v6h4l5 4V5L8 9H4z M16 9a4 4 0 0 1 0 6 M18.5 6.5a8 8 0 0 1 0 11",
        "mute" to "M4 9v6h4l5 4V5L8 9H4z M16.5 9.5l5 5 M21.5 9.5l-5 5",
        "pin" to "M12 21s6-5.6 6-10.5a6 6 0 1 0-12 0C6 15.4 12 21 12 21z M12 8.5a2 2 0 1 0 0 4 2 2 0 0 0 0-4",
        "camera" to "M4 8h3l1.5-2h7L17 8h3v11H4z M12 10.5a3 3 0 1 0 0 6 3 3 0 0 0 0-6",
        "mic" to "M12 4a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V7a3 3 0 0 0-3-3z M6.5 11.5a5.5 5.5 0 0 0 11 0 M12 17v3",
        "popup" to "M4 7h12v12H4z M9 7V4h11v11h-4",
        "reset" to "M4 12a8 8 0 1 0 2.6-5.9 M4 4v5h5",
        "heart" to "M12 20.2S4.2 15.4 4.2 9.6A4.4 4.4 0 0 1 12 7a4.4 4.4 0 0 1 7.8 2.6C19.8 15.4 12 20.2 12 20.2z",
        "share" to "M8 12.5l8-4.5 M8 11.5l8 4.5 M6.5 9.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5 M17.5 5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5 M17.5 14a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5",
        "mail" to "M4 6h16v12H4z M4 7l8 6 8-6",
        "info" to "M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17 M12 11v5.5 M12 7.8v.2",
        "meet" to "M4 7h11v10H4z M15 10.5l5-3v9l-5-3",
        "search" to "M10.5 4a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13 M15.5 15.5L20 20",
        "close" to "M6 6l12 12 M18 6L6 18",
        "back" to "M15 6l-6 6 6 6 M9 12h11",
        "forward" to "M9 6l6 6-6 6 M15 12H4",
        "chevron" to "M9 6l6 6-6 6",
        "chevronDown" to "M6 9l6 6 6-6",
        "check" to "M5 12.5l4.5 4.5L19 7.5",
        "home" to "M4 11l8-6.5 8 6.5 M6 10v9h4v-5h4v5h4v-9",
        "trackers" to "M12 3.5l7 2.8v5.2c0 4.2-2.8 7.4-7 9-4.2-1.6-7-4.8-7-9V6.3z M8.5 9l7 6 M15.5 9l-7 6",
        "qr" to "M4 4h6v6H4z M14 4h6v6h-6z M4 14h6v6H4z M14 14h2v2h-2z M18 14h2v2 M14 20h2 M18 19h2v1",
        "external" to "M14 4h6v6 M20 4l-9 9 M18 14v5H5V6h5",
    )

    /** Icons that point along the reading direction: turned over in a right-to-left layout. */
    private val directional = setOf("back", "forward", "chevron", "external")
    private val cache = HashMap<String, List<Path>>()

    fun get(name: String, color: Int): Drawable {
        val paths = cache.getOrPut(name) {
            // One path string may hold several sub-paths ("M ... M ..."): parse them together so the file stays compact.
            listOf(PathParser.createPathFromPathData(data[name] ?: data.getValue("info")))
        }
        return PathIcon(paths, color, name in directional)
    }

    fun has(name: String) = name in data
}
