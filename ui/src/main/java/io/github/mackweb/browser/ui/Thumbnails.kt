package io.github.mackweb.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.app.Activity
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.TabGroupLogic
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsRequestFilter

/** Tab snapshots: a small memory cache plus a WebP copy on disk, so restored background tabs keep their last real picture. */
class Thumbnails(private val context: Context, private val ui: Handler, private val openTabs: () -> List<EngineTab>) {
    private val tabs get() = openTabs()
    /** Set by the composition root: true while this private tab is locked ([PrivateTabLock]); its picture is then not handed out. */
    var hidden: (EngineTab) -> Boolean = { false }
    /** Downscaled snapshots of tabs, taken while they are on screen. Evicted on memory pressure and when a tab closes. */
    private val thumbs = object : LruCache<Int, Bitmap>(6 * 1024 * 1024) { override fun sizeOf(key: Int, value: Bitmap) = value.byteCount }
    val sizeBytes: Int get() = thumbs.size()
    fun evictAll() = thumbs.evictAll()

    private fun activityWindow(): android.view.Window? {
        var c: Context? = context
        while (c is ContextWrapper) { if (c is Activity) return c.window; c = c.baseContext }
        return null
    }

    private val thumbDir = java.io.File(context.cacheDir, "thumbs")
    private val diskIo = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mdx-thumbs").apply { priority = Thread.MIN_PRIORITY } }

    private val loader = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mdx-thumbs-read") }

    /** File names by address. Closing a tab compares its picture's file with every other tab's, so a name is worked out once. */
    private val names = HashMap<String, String>()

    private fun thumbFile(url: String): java.io.File? {
        if (!url.startsWith("http")) return null
        if (names.size >= MAX_NAMES) names.clear()
        return java.io.File(thumbDir, names.getOrPut(url) { thumbName(url) })
    }

    private fun saveThumb(tab: EngineTab, bmp: Bitmap) {
        if (tab.isPrivate) return // private tabs leave nothing on disk
        val f = thumbFile(tab.url) ?: return
        diskIo.execute {
            try {
                thumbDir.mkdirs()
                @Suppress("DEPRECATION")
                java.io.FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.WEBP, 60, it) }
            } catch (_: Exception) { f.delete() }
        }
    }

    /** There is a picture of this tab to show: in memory, or saved. Nothing is read. */
    fun hasThumb(tab: EngineTab): Boolean = !hidden(tab) && (thumbs.get(tab.id) != null || !tab.isPrivate && thumbFile(tab.url)?.isFile == true)

    /** Hands [done] the tab's picture on the main thread: at once from memory, else when it has been read from disk. */
    fun loadThumb(tab: EngineTab, done: (Bitmap) -> Unit) {
        if (hidden(tab)) return
        thumbs.get(tab.id)?.let { done(it); return }
        if (tab.isPrivate) return
        val f = thumbFile(tab.url) ?: return
        val id = tab.id
        loader.execute {
            // Half the memory of the default form; a small picture of a page looks the same.
            val options = android.graphics.BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            val bmp = try { android.graphics.BitmapFactory.decodeFile(f.path, options) } catch (_: Exception) { null } ?: return@execute
            ui.post { if (!hidden(tab)) { thumbs.put(id, bmp); done(bmp) } }
        }
    }

    fun dropThumb(tab: EngineTab, remaining: List<EngineTab>) {
        thumbs.remove(tab.id)
        val f = thumbFile(tab.url) ?: return
        if (remaining.none { it !== tab && !it.isPrivate && thumbFile(it.url)?.name == f.name }) diskIo.execute { f.delete() }
    }

    /** Deletes thumbnails that belong to no open tab. */
    fun pruneThumbs() {
        val keep = tabs.filter { !it.isPrivate }.mapNotNull { thumbFile(it.url)?.name }.toSet()
        diskIo.execute { thumbDir.listFiles()?.forEach { if (it.name !in keep) it.delete() } }
    }

    /** Set by the shell: true while something (the tab grid, the address panel) lies over the page, which a screen copy would pick up. */
    var pageCovered: () -> Boolean = { false }

    /** Copies what the tab shows on screen into a small bitmap. Only works while the tab is visible. */
    fun captureThumb(tab: EngineTab, then: (() -> Unit)? = null) {
        val v = tab.view
        val win = activityWindow()
        if (win == null || tab.isSleeping || v.width == 0 || v.height == 0 || !v.isShown || pageCovered()) { then?.invoke(); return }
        val loc = IntArray(2); v.getLocationInWindow(loc)
        val tw = 360; val th = (tw * v.height.toFloat() / v.width).toInt().coerceIn(120, 640)
        val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(win, Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height), bmp, { r ->
                if (r == PixelCopy.SUCCESS) { thumbs.put(tab.id, bmp.copy(Bitmap.Config.RGB_565, false) ?: bmp); saveThumb(tab, bmp) }
                then?.invoke()
            }, ui)
        } catch (e: IllegalArgumentException) { then?.invoke() }
    }

    /** Memory pressure: drop thumbnails first, then ask [sleepBackground] to free background tabs. */
    fun onTrim(level: Int, sleepBackground: () -> Unit) {
        if (level >= 10) thumbs.trimToSize(thumbs.size() / 2)
        if (level == 15 || level >= 40) { thumbs.evictAll(); sleepBackground() } // disk copies stay; they are re-read when the switcher opens
    }
}

private const val MAX_NAMES = 1000
private const val HEX = "0123456789abcdef"

/** The file of a page's picture: the first ten bytes of the SHA-1 of its address without the fragment, in hex. */
internal fun thumbName(url: String): String {
    val digest = java.security.MessageDigest.getInstance("SHA-1").digest(url.substringBefore('#').toByteArray())
    val name = StringBuilder(25)
    for (i in 0 until 10) name.append(HEX[digest[i].toInt() shr 4 and 15]).append(HEX[digest[i].toInt() and 15])
    return name.append(".webp").toString()
}
