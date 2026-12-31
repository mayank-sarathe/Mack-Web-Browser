package io.github.mackweb.browser.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.MiniPlayerPolicy
import kotlin.math.abs

/** Where the small video is and where its controls are, in the page area's pixels. */
data class MiniPlace(val video: android.graphics.Rect, val controls: android.graphics.Rect)

/**
 * The phone miniplayer. The watch page stays alive in its own tab, shrunk to a corner and showing only its video, while a
 * second tab with the site's home takes the screen.
 * The small window starts at the bottom (right, or left if it was left there) and rests in one of the four corners, gliding to the
 * one it is dragged toward; pushed off a side edge it waits there behind an arrow. Tapping it brings the
 * watch page back; only its close button closes it.
 */
class MiniPlayer(
    private val context: Context, private val model: TabsModel, private val tabs: TabController, private val pages: FrameLayout,
    private val media: MediaController, private val signals: UiSignals,
    /** True in the phone (Touch) layout. */
    private val phone: () -> Boolean,
    /** Full-screen video, a sheet or the tab grid is over the page. */
    private val covered: () -> Boolean,
) {
    /** The watch page shown small, or null. */
    var tab: EngineTab? = null
        private set
    private var browse: EngineTab? = null
    /** The site's home, loaded ahead or kept from the last time, and not a tab until the video is minimised. */
    private var spare: EngineTab? = null
    /** The watched address seen on the last tick: the page behind loads once the video's own page has had a moment. */
    private var seen = ""
    /** For an embedded player, whose state cannot be read from the page: what the last tap asked of it. */
    private var framePaused = false
    /** The small video's width and height, which the small window takes. */
    var shape = 16 to 9
        private set
    private var shownUrl = ""
    /** How far along its room the small window sits, left to right and top to bottom: it starts in the bottom right corner. */
    private var atX = 1f
    private var atY = 1f
    /** The edge the window is tucked away at: -1 left, 1 right, 0 while it shows. */
    private var side = 0
    private val tucked get() = side != 0
    /** A let-go window on its way to its corner. */
    private var glide: ValueAnimator? = null
    /** The window's top left while a finger drags it, else null. */
    private var dragged: Pair<Int, Int>? = null

    private var downX = 0f
    private var downY = 0f
    private var watching = false
    private var video: FloatArray? = null

    private fun dp(v: Int) = context.dpPx(v)

    private val playPause by lazy { icon(android.R.drawable.ic_media_pause, R.string.mini_player_toggle) { toggle() } }
    private val progress by lazy { View(context).apply { setBackgroundColor(Color.RED) } }

    /** Keeps the progress line and the play or pause picture true while the small video is on screen. */
    private val follow = object : Runnable {
        override fun run() {
            val watch = tab ?: return
            watch.evaluate(MediaScript.STATE) { r ->
                if (tab !== watch) return@evaluate
                val n = runCatching { org.json.JSONArray(r).let { a -> FloatArray(5) { a.getDouble(it).toFloat() } } }.getOrNull()
                reshape(if (n != null) n[3].toInt() to n[4].toInt() else watch.frameShape ?: watch.frameVideoSize)
                if (n == null) {
                    // An embedded player is asked again each time: it answers with the shape of the video it shows now.
                    watch.frameCommand(io.github.mackweb.browser.engine.FrameAudio.FLOAT)
                    playPause.setImageResource(if (framePaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
                    return@evaluate
                }
                playPause.setImageResource(if (n[2] > 0f) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
                val width = if (n[1] > 0f) (overlay.width * (n[0] / n[1]).coerceIn(0f, 1f)).toInt() else 0
                if (progress.layoutParams.width != width) progress.layoutParams = progress.layoutParams.apply { this.width = width }
            }
            signals.ui.postDelayed(this, 500)
        }
    }

    private val controls = FrameLayout(context).apply {
        addView(corner("\u2922", R.string.mini_player_open) { restore() }, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.TOP or Gravity.START))
        addView(corner("\u2715", R.string.mini_player_close) { dismiss() }, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.TOP or Gravity.END))
        addView(LinearLayout(context).apply {
            addView(icon(android.R.drawable.ic_media_rew, R.string.pip_back) { seek(-10) }, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(playPause, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(12); marginEnd = dp(12) })
            addView(icon(android.R.drawable.ic_media_ff, R.string.pip_forward) { seek(10) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(progress, FrameLayout.LayoutParams(0, dp(3), Gravity.BOTTOM or Gravity.START))
    }

    /** All that shows of a tucked away window. */
    private val chevron by lazy { ImageView(context).apply { setImageDrawable(Icons.get("chevronDown", Color.WHITE)); scaleType = ImageView.ScaleType.FIT_CENTER } }
    private val arrow by lazy {
        FrameLayout(context).apply {
            isVisible = false
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(0xF2121316.toInt()) }
            addView(chevron, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        }
    }

    /** Taps and drags on the small video land here, not in its page. */
    val overlay: FrameLayout = object : FrameLayout(context) {
        /** A finger that starts on a button and moves is dragging the window, not pressing the button. */
        override fun onInterceptTouchEvent(ev: MotionEvent) = dragTouch(this, ev)
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean { dragTouch(this, ev); return true }
    }.apply {
        isVisible = false
        translationZ = dp(9).toFloat()
        contentDescription = context.getString(R.string.mini_player_open)
        isClickable = true; isFocusable = true
        addView(controls, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(arrow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setOnClickListener {
            if (!tucked) { restore(); return@setOnClickListener }
            atY = if (atY < 0.5f) 0f else 1f // out from behind the arrow, into the nearer corner
            tuck(0)
        }
    }

    private var downAtX = 0f
    private var downAtY = 0f
    private var fromLeft = 0
    private var fromTop = 0
    /** How fast the finger is going, in screen pixels: it is what throws the window past its corner. */
    private var speed: VelocityTracker? = null
    private val slop by lazy { ViewConfiguration.get(context).scaledTouchSlop }

    init { pages.addView(overlay, FrameLayout.LayoutParams(0, 0)) }

    /** True once the finger is dragging the window. A tap that did not move is left to what was tapped, or restores. */
    private fun dragTouch(v: View, ev: MotionEvent): Boolean {
        val dx = ev.rawX - downAtX; val dy = ev.rawY - downAtY
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) { speed?.recycle(); speed = VelocityTracker.obtain() }
        // In the screen's pixels: the window the finger is on moves under it, so its own would lie.
        MotionEvent.obtain(ev).let { e -> e.setLocation(ev.rawX, ev.rawY); speed?.addMovement(e); e.recycle() }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                settle()
                val lp = v.layoutParams as FrameLayout.LayoutParams
                downAtX = ev.rawX; downAtY = ev.rawY; fromLeft = lp.leftMargin; fromTop = lp.topMargin
                v.parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> if (!tucked && (dragged != null || abs(dx) > slop || abs(dy) > slop)) {
                dragged = (fromLeft + dx.toInt()).coerceIn(-v.width, pages.width) to (fromTop + dy.toInt()).coerceIn(0, (pages.height - v.height - dp(BELOW)).coerceAtLeast(0))
                shift()
            }
            MotionEvent.ACTION_UP -> if (dragged != null) drop(v.width, v.height) else if (v === overlay && abs(dx) < slop * 2 && abs(dy) < slop * 2 && !onButton(ev)) v.performClick()
            MotionEvent.ACTION_CANCEL -> if (dragged != null) drop(v.width, v.height)
        }
        return dragged != null
    }

    private fun onButton(ev: MotionEvent): Boolean {
        if (tucked) return false
        val at = IntArray(2)
        val buttons = listOf(controls.getChildAt(0), controls.getChildAt(1)) + (controls.getChildAt(2) as LinearLayout).let { row -> (0 until row.childCount).map(row::getChildAt) }
        return buttons.any { b -> b.getLocationOnScreen(at); ev.rawX >= at[0] && ev.rawX < at[0] + b.width && ev.rawY >= at[1] && ev.rawY < at[1] + b.height }
    }

    /** Whether this point of the screen is on the small window: a drag from there is its own, not the page's. */
    fun holds(rawX: Float, rawY: Float): Boolean {
        if (!overlay.isVisible) return false
        val at = IntArray(2); overlay.getLocationOnScreen(at)
        return rawX >= at[0] && rawX < at[0] + overlay.width && rawY >= at[1] && rawY < at[1] + overlay.height
    }

    private fun drop(width: Int, height: Int) {
        val (left, top) = dragged ?: return
        settle()
        val x = MiniPlayerPolicy.along(left, dp(MARGIN), pages.width - width - dp(MARGIN))
        val y = MiniPlayerPolicy.along(top, dp(MARGIN), pages.height - height - dp(BELOW))
        val edge = MiniPlayerPolicy.tuckSide(left, pages.width, width)
        // The arrow stays at the height the window was pushed off at.
        if (edge != 0) { atX = if (edge < 0) 0f else 1f; atY = y; tuck(edge); return }
        val dx = (left - fromLeft).toFloat(); val dy = (top - fromTop).toFloat()
        atX = MiniPlayerPolicy.cornerAt(x, dx, dy, dp(FLICK).toFloat())
        atY = MiniPlayerPolicy.cornerAt(y, dy, dx, dp(FLICK).toFloat())
        signals.layoutPanes()
        val (toLeft, toTop) = MiniPlayerPolicy.spot(pages.width, pages.height, width, height, atX, atY, dp(MARGIN), dp(BELOW))
        val most = dp(THROW).toFloat()
        speed?.computeCurrentVelocity(1000, most)
        slide((left - toLeft).toFloat(), (top - toTop).toFloat(), speed?.xVelocity ?: 0f, speed?.yVelocity ?: 0f)
    }

    /** Already laid out in its corner, the window is drawn from where the finger left it and springs home, a little past and back. */
    private fun slide(x: Float, y: Float, xSpeed: Float, ySpeed: Float, grown: Float = 1f) {
        val views = listOfNotNull(overlay, tab?.view)
        fun draw(t: Float) {
            val rest = t >= MiniPlayerPolicy.SPRING_SECONDS
            for (v in views) {
                v.pivotX = 0f; v.pivotY = 0f
                (if (rest) 1f else 1f + MiniPlayerPolicy.spring(t, grown - 1f, 0f)).let { v.scaleX = it; v.scaleY = it }
                v.translationX = if (rest) 0f else MiniPlayerPolicy.spring(t, x, xSpeed)
                v.translationY = if (rest) 0f else MiniPlayerPolicy.spring(t, y, ySpeed)
            }
        }
        draw(0f)
        glide = ValueAnimator.ofFloat(0f, MiniPlayerPolicy.SPRING_SECONDS).apply {
            duration = (MiniPlayerPolicy.SPRING_SECONDS * 1000).toLong()
            interpolator = LinearInterpolator()
            addUpdateListener { draw(it.animatedValue as Float) }
            start()
        }
    }

    /** While a finger drags it the window is only moved, not laid out again, so that it keeps up with the finger. */
    private fun shift() {
        val (left, top) = dragged ?: return
        for (v in listOfNotNull(overlay, tab?.view)) { v.translationX = (left - fromLeft).toFloat(); v.translationY = (top - fromTop).toFloat() }
    }

    /** The drag, or the glide after it, is over: what comes next is laid out from the window's own place again. */
    private fun settle() {
        glide?.cancel(); glide = null
        dragged = null
        for (v in listOfNotNull(overlay, tab?.view)) { v.translationX = 0f; v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f }
    }

    private fun tuck(edge: Int) {
        side = edge
        controls.isVisible = edge == 0; arrow.isVisible = edge != 0
        chevron.rotation = if (edge > 0) 90f else -90f // the chevron points back into the screen
        overlay.contentDescription = context.getString(if (edge != 0) R.string.mini_player_show else R.string.mini_player_open)
        signals.layoutPanes()
    }

    /** Where a window of this size goes now. Tucked away, the video waits below the screen, playing on, and the arrow stays. */
    fun place(width: Int, height: Int): MiniPlace {
        val (x, y) = MiniPlayerPolicy.spot(pages.width, pages.height, width, height, atX, atY, dp(MARGIN), dp(BELOW))
        // A Short has the whole screen, and the small video is paused meanwhile: both wait out of sight.
        if (model.current?.url?.contains("/shorts") == true || away()) return android.graphics.Rect(x, pages.height, x + width, pages.height + height).let { MiniPlace(it, it) }
        if (!tucked) return android.graphics.Rect(x, y, x + width, y + height).let { MiniPlace(it, it) }
        val w = dp(32); val h = dp(72)
        val left = if (side < 0) 0 else pages.width - w
        val top = (y + (height - h) / 2).coerceIn(0, (pages.height - h - dp(BELOW)).coerceAtLeast(0))
        // Past the edge it went to, at its full size, where it plays on unseen.
        val away = if (side < 0) -width else pages.width
        return MiniPlace(android.graphics.Rect(away, y, away + width, y + height), android.graphics.Rect(left, top, left + w, top + h))
    }

    private fun icon(picture: Int, label: Int, onClick: () -> Unit) = ImageView(context).apply {
        setImageResource(picture); scaleType = ImageView.ScaleType.CENTER; setColorFilter(Color.WHITE)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x99000000.toInt()) }
        contentDescription = context.getString(label)
        setOnClickListener { onClick() }
    }

    private fun corner(glyph: String, label: Int, onClick: () -> Unit) = TextView(context).apply {
        text = glyph; textSize = 16f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x99000000.toInt()) }
        contentDescription = context.getString(label)
        setOnClickListener { onClick() }
    }

    /** Asked of the settings: may the window come along to other tabs? */
    var everywhere: () -> Boolean = { true }
    /** Asked of the settings: does the sound go on while the window is kept off another tab? */
    var soundAway: () -> Boolean = { true }
    /** The video was paused because its window left the screen with a tab switch. */
    private var held = false
    private fun away() = !everywhere() && model.current !== browse

    fun canMinimise(): Boolean {
        val t = model.current ?: return false
        // Never a private tab: its lock must be able to take it off the screen at any time.
        return phone() && !covered() && model.split == null && t !== tab && !t.isPrivate && !t.isSleeping && !t.isErrorPage && MiniPlayerPolicy.canMinimise(t.url)
    }

    /** [fromTop] is where the video's top was, in the page area, and [speed] how fast the finger pulled it down. */
    fun minimise(fromTop: Float = 0f, speed: Float = 0f): Boolean {
        if (!canMinimise()) return false
        val watch = model.current ?: return false
        release() // one video at a time; the other one keeps its tab
        tab = watch
        framePaused = false
        settle()
        atX = MiniPlayerPolicy.startsAt(atX, atY); atY = 1f
        if (tucked) tuck(0)
        shape = media.shape
        media.shrink(watch)
        val ready = spare?.takeIf { sameSite(it, watch) }
        val home = if (ready != null && tabs.adoptPrepared(ready, watch)) ready.also { spare = null }
        else tabs.openTab(MiniPlayerPolicy.homeOf(watch.url), private = watch.isPrivate, place = { tabs.sameHome(it, watch) })
        if (home == null) { tab = null; media.unshrink(watch); return false }
        browse = home
        watch.onResume()
        signals.layoutPanes()
        // Drawn from the big video it was, the window springs down into its corner.
        val (w, h) = MiniPlayerPolicy.size(pages.width, pages.height, shape.first, shape.second, context.resources.displayMetrics.density)
        val (toLeft, toTop) = MiniPlayerPolicy.spot(pages.width, pages.height, w, h, atX, atY, dp(MARGIN), dp(BELOW))
        if (w > 0) slide(-toLeft.toFloat(), fromTop - toTop, 0f, speed, pages.width.toFloat() / w)
        signals.refreshStrip()
        signals.ui.removeCallbacks(follow); signals.ui.post(follow)
        return true
    }

    /** The small video fills the screen again, and the home page opened for it goes. */
    fun restore(): Boolean {
        val watch = tab ?: return false
        val home = browse
        val inFront = model.current
        clear()
        if (watch !in model.tabs) return false
        media.unshrink(watch)
        tabs.select(watch)
        // The page behind stays loaded for next time, where the user left it. One taken to another site stays as a tab.
        if (home != null && home === inFront && home !== watch && home in model.tabs && sameSite(home, watch)) {
            dropSpare()
            tabs.unadopt(home); spare = home
            signals.refreshStrip(); signals.sessionChanged()
        }
        signals.layoutPanes()
        return true
    }

    fun dismiss() {
        val watch = tab ?: return
        clear()
        if (watch in model.tabs) tabs.closeTab(watch)
        signals.layoutPanes()
    }

    /** The page in front changed: another video replaces the small one, and going to the small one's tab makes it full again. */
    fun onShown(front: EngineTab) {
        val watch = tab ?: return
        if (watch !in model.tabs) { clear(); return }
        val lastFront = shownUrl
        shownUrl = front.url
        if (front !== watch && front.url != lastFront) signals.layoutPanes()
        if (front !== watch) {
            if (away()) { if (!soundAway() && !held && watch.isAudible) { held = true; watch.runScript(MediaScript.PAUSE); watch.frameCommand(io.github.mackweb.browser.engine.FrameAudio.TOGGLE) } }
            else if (held) { held = false; watch.runScript(MediaScript.RESUME); watch.frameCommand(io.github.mackweb.browser.engine.FrameAudio.TOGGLE); signals.layoutPanes() }
        }
        if (front === watch) { clear(); media.unshrink(watch); signals.layoutPanes() }
        // Shorts plays at once with its own sound: the small video waits, as it does in the app.
        else if (front.url != lastFront && front.url.contains("/shorts")) watch.runScript(MediaScript.PAUSE)
        // A video picked from the page behind replaces the small one. Another tab's video only takes its place on screen.
        else if (MiniPlayerPolicy.canMinimise(front.url)) signals.ui.post {
            if (tab === watch && model.current === front) { if (front === browse) dismiss() else release() }
        }
    }

    /** Ends the miniplayer and keeps the tab: its page is whole again, and paused unless it is the one in front. */
    fun release() {
        val watch = tab ?: return
        clear()
        if (watch !in model.tabs || watch.isSleeping) return
        media.unshrink(watch)
        if (watch !== model.current) { watch.runScript(MediaScript.PAUSE); watch.onPause() }
        signals.layoutPanes()
    }

    /** The small video's tab is being closed. */
    fun forget(closing: EngineTab) {
        if (closing === tab) clear()
        // With the window kept to its own page, closing that page ends it: there is nowhere left to show it.
        else if (closing === browse) { browse = null; if (!everywhere()) signals.ui.post { release() } }
    }

    /** Split view and the wide layout have no miniplayer. Also keeps the page behind ready while a video is watched. */
    fun validate() {
        if (tab != null) { if (!phone() || model.split != null) release(); return }
        val front = model.current
        val kept = spare
        val settled = front != null && front.url == seen
        seen = front?.url.orEmpty()
        val watchable = front != null && phone() && model.split == null && !front.isPrivate && !front.isSleeping && !front.isErrorPage && MiniPlayerPolicy.canMinimise(front.url)
        if (!watchable) { if (kept != null && !covered()) dropSpare() }
        else if (kept != null && (!sameSite(kept, front!!) || kept.isErrorPage)) dropSpare()
        else if (kept == null && settled) spare = tabs.prepare(MiniPlayerPolicy.homeOf(front!!.url))
    }

    fun dropSpare() { spare?.let { spare = null; tabs.dropPrepared(it) } }

    /** A page outside the tabs whose renderer died. */
    fun lost(dead: EngineTab) { if (dead === spare) dropSpare() }

    fun onPause() { spare?.onPause() }
    fun onResume() { spare?.onResume() }

    private fun sameSite(a: EngineTab, b: EngineTab) = MiniPlayerPolicy.homeOf(a.url) == MiniPlayerPolicy.homeOf(b.url)

    private fun seek(seconds: Int) {
        val watch = tab ?: return
        watch.runScript(MediaScript.seek(seconds))
        watch.frameCommand(io.github.mackweb.browser.engine.FrameAudio.SEEK + seconds)
    }

    private fun toggle() {
        val watch = tab ?: return
        framePaused = !framePaused
        watch.runScript(MediaScript.TOGGLE)
        watch.frameCommand(io.github.mackweb.browser.engine.FrameAudio.TOGGLE)
    }

    private fun clear() { settle(); held = false; tab = null; browse = null; overlay.isVisible = false }

    private fun reshape(to: Pair<Int, Int>?) {
        if (to == null || to.first <= 0 || to.second <= 0 || to == shape) return
        shape = to
        signals.layoutPanes()
    }

    /** Watches touches on the screen; never takes them. A pull down that starts on the video minimises it. */
    /** A drag that ended before the page had said where its video is: it is judged when the answer comes. */
    private var waiting: ((FloatArray) -> Unit)? = null
    private var touches = 0

    fun onTouch(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                video = null; waiting = null
                val touch = ++touches
                val at = IntArray(2); pages.getLocationOnScreen(at)
                watching = canMinimise() && ev.rawX >= at[0] && ev.rawX <= at[0] + pages.width && ev.rawY >= at[1] && ev.rawY <= at[1] + pages.height
                if (!watching) return
                downX = ev.rawX; downY = ev.rawY
                val view = model.current?.view ?: return
                model.current?.evaluate(VIDEO_BOX) { r ->
                    // CSS pixels of the page to pixels of the screen.
                    val n = runCatching { org.json.JSONArray(r).let { a -> FloatArray(3) { a.getDouble(it).toFloat() } } }.getOrNull() ?: return@evaluate
                    if (n[2] <= 0f) return@evaluate
                    val scale = view.width / n[2]
                    val v = IntArray(2); view.getLocationOnScreen(v)
                    if (touch != touches) return@evaluate
                    val found = floatArrayOf(v[1] + n[0] * scale, v[1] + n[1] * scale)
                    video = found
                    waiting?.invoke(found); waiting = null
                }
            }
            MotionEvent.ACTION_UP -> {
                if (watching && MiniPlayerPolicy.isMinimiseDrag(ev.rawX - downX, ev.rawY - downY, MiniPlayerPolicy.DRAG_DP * context.resources.displayMetrics.density)) {
                    val top = downY
                    val speed = ((ev.rawY - downY) * 1000 / (ev.eventTime - ev.downTime).coerceAtLeast(1)).coerceAtMost(dp(THROW).toFloat())
                    val judge = { box: FloatArray ->
                        if (top >= box[0] && top <= box[1]) {
                            val at = IntArray(2); pages.getLocationOnScreen(at)
                            minimise(box[0] - at[1], speed)
                        }
                    }
                    video?.let { judge(it) } ?: run { waiting = judge }
                }
                watching = false
            }
            MotionEvent.ACTION_CANCEL -> watching = false
        }
    }

    private companion object {
        /** The gap to the screen's edges, and what stays free at the bottom for the site's own bar, in dp. */
        const val MARGIN = 8
        const val BELOW = 64
        /** How far (dp) a drag has to go one way to send the window to that side. */
        const val FLICK = 40
        /** The fastest throw (dp a second) that counts, so that a hard flick still bounces only so far. */
        const val THROW = 1200
        /** [top, bottom, window width] of the video, or of the frame a player is embedded in. */
        // YouTube slides a finished video off the top of the page: its player box stays where the picture is.
        const val VIDEO_BOX = """(function(){var e=document.querySelector('#movie_player')||document.querySelector('video');if(!e||!e.getBoundingClientRect().height){
            e=[].slice.call(document.querySelectorAll('iframe')).filter(function(f){var r=f.getBoundingClientRect();return r.width>=200&&r.height>=110})[0]}
            if(!e)return null;var r=e.getBoundingClientRect();return [r.top,r.bottom,window.innerWidth]})()"""
    }
}
