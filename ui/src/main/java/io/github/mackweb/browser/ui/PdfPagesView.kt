package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import io.github.mackweb.browser.engine.PdfLayout
import io.github.mackweb.browser.engine.PdfPlacement
import io.github.mackweb.browser.engine.PdfRect
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * The pages of one PDF, one under the other: drag or fling to scroll, pinch or double-tap to zoom, mouse wheel (with Ctrl: zoom)
 * and the arrow and page keys. Only the pages on screen are drawn, on a thread of their own. [text] adds search, selection (long
 * press, or the other mouse button) and links.
 */
class PdfPagesView(context: Context, private val sizes: List<Pair<Int, Int>>, private val render: (Int, Int) -> Bitmap?) : View(context) {
    /** The first page on screen changed (counted from 0). */
    var onPage: (Int) -> Unit = {}
    internal var text: PdfTextLayer? = null
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "mdx-pdf-pages").apply { isDaemon = true } }
    private val gap = context.dpPx(8).toFloat()
    private var layout = PdfLayout(sizes, 1f, gap)
    private var zoom = 1f
    private var scrollLeft = 0f
    private var scrollTop = 0f
    private var page = -1
    /** The first page on screen. */
    val firstPage get() = page.coerceAtLeast(0)
    /** Where the last frame was drawn, to tell [text] when the pages have moved. */
    private var drawnLeft = 0f
    private var drawnTop = 0f
    private var drawnZoom = 1f
    /** The width each page was last asked at: a failed or capped picture is not asked for again at the same width. */
    private val asked = HashMap<Int, Int>()
    /** How often a page's picture failed since it was last drawn. */
    private val failed = HashMap<Int, Int>()
    // Room for three pictures of the largest size; one that is pushed out is asked for again when its page shows.
    private val pictures = object : LruCache<Int, Bitmap>(96 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
        override fun entryRemoved(evicted: Boolean, key: Int, oldValue: Bitmap, newValue: Bitmap?) { if (evicted) asked.remove(key) }
    }
    @Volatile private var wantedPages = IntRange.EMPTY
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val paper = Paint().apply { color = Color.WHITE }
    private val box = RectF()
    private val scroller = OverScroller(context)

    init { isFocusable = true; isFocusableInTouchMode = true; describe(0) }

    private fun describe(first: Int) { contentDescription = context.getString(R.string.pdf_page_of, first + 1, sizes.size) }

    /** Frees the pictures; they are drawn again when the pages show. */
    fun trim() { pictures.evictAll(); asked.clear(); failed.clear(); invalidate() }

    fun dispose() { text?.dispose(); main.removeCallbacksAndMessages(null); worker.shutdownNow(); pictures.evictAll() }

    /** Runs [task] on the thread that talks to the renderer, after what is already waiting there. */
    fun submit(task: () -> Unit) { try { worker.execute(task) } catch (_: RejectedExecutionException) {} }

    fun placement() = PdfPlacement(sizes, layout, zoom, scrollLeft, scrollTop)

    /** Scrolls, if needed, so that [rect] of [page] is well inside the view. */
    fun reveal(page: Int, rect: PdfRect) {
        scroller.forceFinished(true)
        val r = placement().toView(page, rect)
        if (r.top < height * .1f || r.bottom > height * .8f) scrollTop += (r.top + r.bottom) / 2 - height * .4f
        if (r.left < 0 || r.right > width) scrollLeft += r.left - width * .1f
        clamp(); invalidate()
    }

    fun goToPage(index: Int) {
        scroller.forceFinished(true)
        scrollTop = layout.tops[index] * zoom
        clamp(); invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val at = if (layout.height > 0) scrollTop / (layout.height * zoom) else 0f
        layout = PdfLayout(sizes, w.coerceAtLeast(1).toFloat(), gap)
        scrollTop = at * layout.height * zoom
        clamp()
    }

    private val maxLeft get() = (layout.width * zoom - width).coerceAtLeast(0f)
    private val maxTop get() = (layout.height * zoom - height).coerceAtLeast(0f)
    private fun clamp() { scrollLeft = scrollLeft.coerceIn(0f, maxLeft); scrollTop = scrollTop.coerceIn(0f, maxTop) }

    private fun moveBy(dx: Float, dy: Float) { scrollLeft += dx; scrollTop += dy; clamp(); invalidate() }

    /** Zooms to [to], keeping the point ([x], [y]) of the view where it is. */
    private fun zoomTo(to: Float, x: Float, y: Float) {
        val next = to.coerceIn(1f, MAX_ZOOM)
        val f = next / zoom
        zoom = next
        scrollLeft = (scrollLeft + x) * f - x
        scrollTop = (scrollTop + y) * f - y
        clamp(); invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val shown = layout.visible(scrollTop / zoom, (scrollTop + height) / zoom)
        wantedPages = shown
        if (shown.isEmpty()) return
        val wide = (layout.width * zoom).toInt().coerceAtMost(MAX_WIDTH)
        for (i in shown) {
            box.set(-scrollLeft, layout.tops[i] * zoom - scrollTop, layout.width * zoom - scrollLeft, (layout.tops[i] + layout.heights[i]) * zoom - scrollTop)
            val picture = pictures.get(i)
            if (picture == null) canvas.drawRect(box, paper) else canvas.drawBitmap(picture, null, box, paint)
            // While two fingers are zooming the old picture is stretched; the sharp one is drawn when they lift.
            if (!pinch.isInProgress && (picture == null || asked[i] != wide)) request(i, wide)
        }
        text?.draw(canvas, shown, placement())
        if (scrollLeft != drawnLeft || scrollTop != drawnTop || zoom != drawnZoom) {
            drawnLeft = scrollLeft; drawnTop = scrollTop; drawnZoom = zoom
            main.post { text?.moved() }
        }
        if (shown.first != page) { page = shown.first; describe(page); main.post { onPage(page) } }
    }

    private fun request(i: Int, wide: Int) {
        if (asked[i] == wide) return
        asked[i] = wide
        submit {
            if (i !in wantedPages) { main.post { if (asked[i] == wide) asked.remove(i) }; return@submit } // scrolled past before its turn
            val picture = render(i, wide)
            main.post { if (picture != null) { failed.remove(i); pictures.put(i, picture); invalidate() } else renderFailed(i, wide) }
        }
    }

    /** Asked again, a little later and only a few times, so a passing failure does not leave a page blank. */
    private fun renderFailed(i: Int, wide: Int) {
        val times = (failed[i] ?: 0) + 1
        failed[i] = times
        if (times <= RENDER_RETRIES) main.postDelayed({ if (asked[i] == wide) { asked.remove(i); invalidate() } }, 300L * times)
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); return true }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean { moveBy(distanceX, distanceY); return true }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            scroller.fling(scrollLeft.toInt(), scrollTop.toInt(), -velocityX.toInt(), -velocityY.toInt(), 0, maxLeft.toInt(), 0, maxTop.toInt())
            postInvalidateOnAnimation(); return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean { zoomTo(if (zoom > 1.01f) 1f else 2.5f, e.x, e.y); return true }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { text?.tap(e.x, e.y); return true }
        override fun onLongPress(e: MotionEvent) { if (!pinch.isInProgress) text?.longPress(e.x, e.y) }
    })

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { zoomTo(zoom * d.scaleFactor, d.focusX, d.focusY); return true }
        override fun onScaleEnd(d: ScaleGestureDetector) = invalidate()
    })

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        scrollLeft = scroller.currX.toFloat(); scrollTop = scroller.currY.toFloat(); clamp()
        postInvalidateOnAnimation()
    }

    /** A selection handle is under the finger: the whole gesture moves it, nothing scrolls. */
    private var holding = false

    @android.annotation.SuppressLint("ClickableViewAccessibility") // nothing here is a click: the gestures scroll, zoom and select
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            requestFocus()
            holding = text?.grab(event.x, event.y) == true
            if (holding) { scroller.forceFinished(true); parent?.requestDisallowInterceptTouchEvent(true) }
        }
        if (holding) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> text?.dragTo(event.x, event.y)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { holding = false; text?.release() }
            }
            return true
        }
        pinch.onTouchEvent(event)
        if (!pinch.isInProgress) gestures.onTouchEvent(event)
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_BUTTON_PRESS && event.actionButton == MotionEvent.BUTTON_SECONDARY) {
            text?.longPress(event.x, event.y); return true
        }
        if (event.action != MotionEvent.ACTION_SCROLL) return super.onGenericMotionEvent(event)
        val v = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        val h = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
        if (event.metaState and KeyEvent.META_CTRL_ON != 0) zoomTo(zoom * if (v > 0) 1.2f else 1 / 1.2f, event.x, event.y)
        else moveBy(h * context.dpPx(64), -v * context.dpPx(64))
        return true
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) text?.clearSelection() // the Copy toolbar is a window of its own
    }

    override fun onDetachedFromWindow() { text?.clearSelection(); super.onDetachedFromWindow() }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val layer = text
        if (layer != null && event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_A) { layer.selectAll(); return true }
        if (layer != null && layer.hasSelection) {
            if (event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_C) { layer.copy(); return true }
            if (keyCode == KeyEvent.KEYCODE_ESCAPE) { layer.clearSelection(); return true }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> moveBy(0f, context.dpPx(64).toFloat())
            KeyEvent.KEYCODE_DPAD_UP -> moveBy(0f, -context.dpPx(64).toFloat())
            KeyEvent.KEYCODE_DPAD_LEFT -> moveBy(-context.dpPx(64).toFloat(), 0f)
            KeyEvent.KEYCODE_DPAD_RIGHT -> moveBy(context.dpPx(64).toFloat(), 0f)
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_SPACE -> moveBy(0f, height * .9f)
            KeyEvent.KEYCODE_PAGE_UP -> moveBy(0f, -height * .9f)
            KeyEvent.KEYCODE_MOVE_HOME -> moveBy(0f, -scrollTop)
            KeyEvent.KEYCODE_MOVE_END -> moveBy(0f, maxTop)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    private companion object {
        const val MAX_ZOOM = 4f
        const val MAX_WIDTH = 3200
        const val RENDER_RETRIES = 2
    }
}
