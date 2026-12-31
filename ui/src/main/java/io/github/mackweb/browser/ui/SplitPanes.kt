package io.github.mackweb.browser.ui

import android.content.Context
import io.github.mackweb.browser.engine.MiniPlayerPolicy
import io.github.mackweb.browser.engine.EngineTab
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.isVisible

/**
 * The page area. It watches touches to learn which of two split panes the user is working in. It takes one only when a finger
 * drags sideways from beside the split divider's grip; a tap or a scroll there stays with the page.
 */
class PagesLayout(context: Context) : FrameLayout(context) {
    var onPaneTouch: ((Float) -> Unit)? = null
    /** Whether a press here is within reach of the divider's grip, and what dragging it [dx] pixels sideways does. */
    var nearGrip: (Float, Float) -> Boolean = { _, _ -> false }
    var onGripDrag: (dx: Float) -> Unit = {}
    private val grip = HandleDrag(android.view.ViewConfiguration.get(context).scaledTouchSlop, android.view.ViewConfiguration.getLongPressTimeout().toLong())

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) onPaneTouch?.invoke(ev.x)
        return grip.follow(ev, horizontal = true) { nearGrip(ev.x, ev.y) }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility") // only drags are taken: there is no click to perform
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val dragging = grip.follow(ev, horizontal = true) { nearGrip(ev.x, ev.y) }
        if (dragging) { parent?.requestDisallowInterceptTouchEvent(true); onGripDrag(ev.rawX - grip.downX) }
        return dragging || grip.watching || super.onTouchEvent(ev)
    }
}

@android.annotation.SuppressLint("RtlHardcoded") // the panes are placed by leftMargin, which START would ignore right to left
/** Two pages side by side: positions the tab views, draws the draggable divider and the marker over the active pane. */
class SplitPanes(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, val pages: PagesLayout,
    private val tabs: TabController, private val signals: UiSignals,
) {
    private fun dp(v: Int) = context.dpPx(v)
    /** Set by the chrome on every layout pass: whether the window is wide enough for two panes. */
    var canSplit: () -> Boolean = { false }
    private var ratio = 0.5f
    private var markerColor: Int? = null
    /** The tab sharing the screen stays laid out under the others, so the meeting keeps sending what the user is looking at. */
    var sharingTab: () -> EngineTab? = { null }
    /** Set by the composition root: true while this private tab is locked ([PrivateTabLock]). It is then never one of the two panes. */
    var hidden: (EngineTab) -> Boolean = { false }
    /** The miniplayer's page and the controls drawn over it; null and nothing while there is none. */
    var mini: () -> EngineTab? = { null }
    var miniShape: () -> Pair<Int, Int> = { 16 to 9 }
    var miniOverlay: View? = null
    var miniPlace: (Int, Int) -> MiniPlace = { w, h -> android.graphics.Rect(0, 0, w, h).let { MiniPlace(it, it) } }
    /**
     * Set by the composition root: this locked tab is in a call or sharing the screen ([PrivateTabLock.keepsRunning]). Its page is
     * never taken off the screen: it stays laid out, in front under the lock screen or underneath the tab that is in front.
     */
    var lockedButLive: (EngineTab) -> Boolean = { false }

    val divider = View(context).apply { isVisible = false }
    val marker = View(context).apply { isVisible = false }

    init {
        pages.onPaneTouch = { x -> onPaneTouch(x) }
        // The divider is 10 dp wide. Around its grip a finger may also start on either page: 48 dp to drag, and no tap is taken.
        var gripFrom = ratio
        pages.nearGrip = { x, y ->
            val near = divider.isVisible && kotlin.math.abs(x - (divider.left + divider.width / 2 - pages.left)) <= dp(24) &&
                kotlin.math.abs(y - (divider.top + divider.height / 2 - pages.top)) <= dp(24)
            if (near) gripFrom = ratio
            near
        }
        pages.onGripDrag = { dx -> if (pages.width > 0) { ratio = (gripFrom + dx / pages.width).coerceIn(0.3f, 0.7f); layout() } }
        divider.setOnTouchListener { v, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) v.parent.requestDisallowInterceptTouchEvent(true)
            if (ev.actionMasked == MotionEvent.ACTION_MOVE || ev.actionMasked == MotionEvent.ACTION_DOWN) {
                val l = IntArray(2); pages.getLocationOnScreen(l)
                if (pages.width > 0) { ratio = ((ev.rawX - l[0]) / pages.width).coerceIn(0.3f, 0.7f); layout() }
            }
            true
        }
        pages.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> pages.post { layout() } }
        restyle()
    }

    fun restyle() {
        val k = theme.kit
        val line = GradientDrawable().apply { setColor(k.line) }
        val grab = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(k.faint) }
        divider.background = LayerDrawable(arrayOf(android.graphics.drawable.ColorDrawable(k.surfaceCanvas), line, grab)).also { ld ->
            ld.setLayerGravity(1, Gravity.CENTER_HORIZONTAL); ld.setLayerWidth(1, 1)
            ld.setLayerGravity(2, Gravity.CENTER); ld.setLayerWidth(2, dp(4)); ld.setLayerHeight(2, dp(40))
        }
    }

    fun layout() {
        val can = canSplit()
        val split = model.split?.takeIf { can && it !== model.current && !it.isSleeping && !hidden(it) }
        if (split == null && model.split != null && can && model.split === model.current) model.split = null
        val pw = pages.width
        val grip = dp(10)
        val leftW = if (pw > 0) (pw * ratio).toInt() - grip / 2 else ViewGroup.LayoutParams.MATCH_PARENT
        val rightW = if (pw > 0) pw - (pw * ratio).toInt() - grip / 2 else ViewGroup.LayoutParams.MATCH_PARENT
        for (t in model.tabs) {
            if (t.isSleeping) continue
            val v = t.view
            val old = v.layoutParams as? FrameLayout.LayoutParams
            var width = old?.width ?: FrameLayout.LayoutParams.MATCH_PARENT
            var gravity = old?.gravity ?: FrameLayout.LayoutParams.UNSPECIFIED_GRAVITY
            var left = 0
            val locked = hidden(t)
            val live = locked && lockedButLive(t)
            val underneath = (t === sharingTab() || live) && t !== model.current && t !== split
            val small = t === mini() && t !== model.current && t !== split && !locked
            v.translationZ = if (underneath) -1f else if (small) dp(8).toFloat() else 0f
            v.importantForAccessibility = if (underneath) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO // the page under the one in front is not read
            when {
                locked && !live -> v.visibility = View.GONE
                small -> {
                    // In the video's shape, where the user left it.
                    val shape = miniShape()
                    val (w, h) = MiniPlayerPolicy.size(pages.width, pages.height, shape.first, shape.second, v.resources.displayMetrics.density)
                    val at = miniPlace(w, h)
                    v.visibility = View.VISIBLE
                    place(v, at.video.width(), at.video.height(), at.video.left, at.video.top, Gravity.TOP or Gravity.LEFT)
                    miniOverlay?.let { place(it, at.controls.width(), at.controls.height(), at.controls.left, at.controls.top, Gravity.TOP or Gravity.LEFT); it.isVisible = true }
                    continue
                }
                t === model.current || t === split -> {
                    val right = if (t === model.current) model.currentOnRight else !model.currentOnRight
                    gravity = Gravity.LEFT
                    if (split == null) width = FrameLayout.LayoutParams.MATCH_PARENT
                    else { width = if (right) rightW else leftW; left = if (right) leftW + grip else 0 }
                    v.visibility = View.VISIBLE
                }
                underneath -> { width = FrameLayout.LayoutParams.MATCH_PARENT; v.visibility = View.VISIBLE }
                else -> v.visibility = View.GONE
            }
            // A page that was in the miniplayer keeps no top margin from there.
            place(v, width, FrameLayout.LayoutParams.MATCH_PARENT, left, 0, gravity)
        }
        if (mini().let { it == null || it === model.current || it !in model.tabs || it.isSleeping || model.split != null || hidden(it) }) miniOverlay?.isVisible = false
        divider.isVisible = split != null
        marker.isVisible = split != null
        if (split != null) {
            place(divider, grip, (divider.layoutParams as FrameLayout.LayoutParams).height, leftW, 0, Gravity.LEFT)
            val markerWidth = (if (model.currentOnRight) rightW else leftW) - dp(24)
            val markerLeft = (if (model.currentOnRight) leftW + grip else 0) + dp(12)
            place(marker, markerWidth, dp(2), markerLeft, dp(1), Gravity.TOP or Gravity.LEFT)
            if (markerColor != theme.style.accent) {
                markerColor = theme.style.accent
                marker.background = GradientDrawable().apply { cornerRadius = dp(1).toFloat(); setColor(theme.style.accent) }
            }
        }
    }

    /**
     * Gives [v] this place, writing nothing when it already has it: every write asks for another layout pass, and [layout] runs
     * after each pass, so an unchanged write would keep the screen being measured 60 to 120 times a second for as long as Mack is open.
     */
    private fun place(v: View, width: Int, height: Int, left: Int, top: Int, gravity: Int) {
        val old = v.layoutParams as? FrameLayout.LayoutParams
        if (old != null && old.width == width && old.height == height && old.leftMargin == left && old.topMargin == top && old.gravity == gravity) return
        val lp = old ?: FrameLayout.LayoutParams(width, height)
        lp.width = width; lp.height = height; lp.leftMargin = left; lp.topMargin = top; lp.gravity = gravity
        v.layoutParams = lp
    }

    private fun onPaneTouch(x: Float) {
        val sp = model.split ?: return
        if (!canSplit()) return
        val right = x > pages.width * ratio
        if (right != model.currentOnRight) {
            val old = model.current
            model.current = sp; model.split = old; model.currentOnRight = right
            sp.onResume()
            signals.refreshStrip(); signals.refreshToolbar(true); layout()
        }
    }

    /** Opens [url] in a new tab shown beside the current one. */
    /** [private]: a link opened from a private tab stays private in the other pane too. */
    fun openInSplit(url: String, private: Boolean = false) {
        if (!canSplit()) { signals.toast(context.getString(R.string.no_split_room)); tabs.openTab(url, private = private); return }
        val t = tabs.openTab(url, select = false, private = private) ?: return
        tabs.ensureAwake(t)
        model.split = t; model.currentOnRight = false
        t.onResume()
        layout(); signals.refreshStrip()
    }

    /** "Move to Split View": shows [tab] beside the current one (or, if it is the current one, beside another tab). */
    fun showInSplit(tab: EngineTab) {
        if (!canSplit()) { signals.toast(context.getString(R.string.no_split_room)); return }
        val shown = if (tab === model.current) (model.visible().firstOrNull { it !== tab } ?: model.tabs.firstOrNull { it !== tab } ?: return) else tab
        if (shown !== tab) { model.split = shown; model.currentOnRight = false }
        else { model.split = tab; model.currentOnRight = false }
        tabs.ensureAwake(shown); shown.onResume()
        layout(); signals.refreshStrip()
    }

    fun toggle() {
        if (model.split != null) { model.split = null; layout(); signals.refreshStrip(); return }
        if (!canSplit()) { signals.toast(context.getString(R.string.no_split_room)); return }
        val other = model.tabs.firstOrNull { it !== model.current } ?: tabs.openTab(null, select = false) ?: return
        tabs.ensureAwake(other)
        model.split = other; model.currentOnRight = false
        other.onResume()
        layout(); signals.refreshStrip()
    }
}
