package io.github.mackweb.browser.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.print.PrintAttributes
import android.print.PrintManager
import io.github.mackweb.browser.engine.EngineTab
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Print / Save as PDF through Android's own print dialog, and page screenshots saved under Pictures/Mack-Web-Browser. */
class CaptureController(
    private val context: Context, private val model: TabsModel, private val saver: MediaSaver, private val signals: UiSignals,
    private val theme: ChromeTheme,
) {
    private val pool = Executors.newSingleThreadExecutor()
    private var busy = false

    private fun activity(): Activity? { var c: Context? = context; while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }; return null }

    fun print() {
        val tab = model.current ?: return signals.toast(context.getString(R.string.nothing_to_print))
        val act = activity() ?: return signals.toast(context.getString(R.string.print_needs_window))
        val name = "Mack-" + (tab.title.ifBlank { hostOf(tab.url) }).take(48)
        val adapter = tab.printAdapter(name) ?: return signals.toast(context.getString(R.string.cannot_print))
        io.github.mackweb.browser.engine.PrivateLock.away.started(android.os.SystemClock.elapsedRealtime(), answers = false) // Android's print screen is Mack's own doing: it does not lock the private tabs
        (act.getSystemService(Context.PRINT_SERVICE) as PrintManager).print(name, adapter, PrintAttributes.Builder().build())
    }

    /** Asks what to capture (the visible area, or the whole page when it fits), then does it. */
    fun screenshot() {
        val tab = model.current ?: return signals.toast(context.getString(R.string.nothing_to_capture))
        if (busy) return
        val full = fullPageHeight(tab)
        if (full == null) { captureVisible(tab); return }
        StyledDialog.choices(context, theme.kit, context.getString(R.string.screenshot_word), buttons = listOf(
            StyledDialog.Btn(context.getString(R.string.visible_area), StyledDialog.Btn.Kind.PRIMARY) { captureVisible(tab) },
            StyledDialog.Btn(context.getString(R.string.full_page)) { captureFull(tab, full) },
            StyledDialog.Btn(context.getString(R.string.cancel))))
    }

    /** The page height when the whole page is taller than the window and small enough to hold in memory; otherwise null. */
    private fun fullPageHeight(tab: EngineTab): Int? {
        val v = tab.view; val h = tab.contentHeightPx
        if (v.width <= 0 || v.height <= 0 || h <= v.height + 8) return null
        return if (Capture.fits(v.width, h)) h else null
    }

    /** Copies what is on screen under [v] (the real composited pixels, dark mode and all). */
    private fun grab(v: android.view.View, done: (Bitmap?) -> Unit) {
        val win = activity()?.window ?: return done(null)
        if (v.width <= 0 || v.height <= 0 || !v.isShown) return done(null)
        val loc = IntArray(2); v.getLocationInWindow(loc)
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        try {
            android.view.PixelCopy.request(win, android.graphics.Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height), bmp,
                { r -> if (r == android.view.PixelCopy.SUCCESS) done(bmp) else { bmp.recycle(); done(null) } }, signals.ui)
        } catch (_: IllegalArgumentException) { bmp.recycle(); done(null) }
    }

    private fun captureVisible(tab: EngineTab) {
        busy = true
        grab(tab.view) { bmp -> if (bmp == null) { busy = false; signals.toast(context.getString(R.string.capture_failed)) } else save(tab, bmp) }
    }

    /** Scrolls the page one window at a time, copies each slice into one tall bitmap, then puts the scroll position back. */
    private fun captureFull(tab: EngineTab, total: Int) {
        val v = tab.view; val w = v.width; val h = v.height
        val out = try { Bitmap.createBitmap(w, total, Bitmap.Config.ARGB_8888) } catch (_: OutOfMemoryError) { return signals.toast(context.getString(R.string.capture_no_memory)) }
        val oc = Canvas(out); val start = v.scrollY; busy = true
        fun finish(ok: Boolean) { v.scrollTo(0, start); if (ok) save(tab, out) else { busy = false; out.recycle(); signals.toast(context.getString(R.string.capture_whole_failed)) } }
        fun step(y: Int, guard: Int) {
            v.scrollTo(0, y)
            signals.ui.postDelayed({
                val actual = v.scrollY // the page may not scroll all the way (bottom of the page)
                grab(v) { slice ->
                    if (slice == null) return@grab finish(false)
                    oc.drawBitmap(slice, 0f, actual.toFloat(), null); slice.recycle()
                    val next = Capture.nextOffset(actual, h, total)
                    if (next < 0 || next <= actual || guard > 60) finish(true) else step(next, guard + 1)
                }
            }, 260)
        }
        step(0, 0)
    }

    private fun save(tab: EngineTab, bmp: Bitmap) {
        busy = true
        val name = "Mack-" + hostOf(tab.url) + "-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".png"
        pool.execute {
            val uri = saver.savePicture(bmp, name); bmp.recycle()
            signals.ui.post {
                busy = false
                if (uri == null) signals.toast(context.getString(R.string.screenshot_failed))
                else signals.showPill(context.getString(R.string.screenshot_saved), listOf(context.getString(R.string.open) to { saver.open(uri.toString(), "image/png") }, context.getString(R.string.share) to { saver.share(uri.toString(), "image/png") }))
            }
        }
    }

    private fun hostOf(url: String) = (android.net.Uri.parse(url).host ?: "page").removePrefix("www.").replace(Regex("[^A-Za-z0-9.-]"), "_").ifBlank { "page" }
}

/** Arithmetic for stitched screenshots, kept pure. */
object Capture {
    const val MAX_BYTES = 96L * 1024 * 1024
    const val MAX_HEIGHT = 30_000
    fun fits(width: Int, height: Int) = width > 0 && height in 1..MAX_HEIGHT && width.toLong() * height * 4 <= MAX_BYTES

    /** Where to scroll next after drawing the slice at [drawnAt]; -1 when the page is covered. The last slice lands flush with the bottom. */
    fun nextOffset(drawnAt: Int, window: Int, total: Int): Int {
        val covered = drawnAt + window
        if (covered >= total) return -1
        return minOf(covered, total - window).coerceAtLeast(drawnAt + 1)
    }
}
