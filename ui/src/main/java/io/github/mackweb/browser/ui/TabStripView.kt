package io.github.mackweb.browser.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent

/** The horizontal tab strip of the desktop chrome. Chips come from [TabChips]; the strip only lays them out. */
class TabStripView(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel,
    private val chips: TabChips, private val actions: TabActions,
) {
    private val divider = Paint().apply { isAntiAlias = false }
    private val strip = object : LinearLayout(context) {
        override fun dispatchDraw(c: Canvas) {
            super.dispatchDraw(c)
            val n = childCount
            if (n < 3) return
            val kinds = (0 until n).map { i -> val v = getChildAt(i); when { v.tag is io.github.mackweb.browser.engine.EngineTab -> TabDividers.Kind.TAB; v.tag == HEADER_TAG -> TabDividers.Kind.GROUP_HEADER; else -> TabDividers.Kind.OTHER } }
            val active = (0 until n).firstOrNull { i -> getChildAt(i).tag.let { it != null && (it === model.current || it === model.split) } } ?: -1
            val hot = (0 until n).firstOrNull { i -> getChildAt(i).let { it.isHovered || it.isPressed } } ?: -1
            divider.color = (theme.style.tabTextDim and 0x00FFFFFF) or (0x66 shl 24) // the dim tab-label colour at 40 %: low contrast, yet visible on both Light and Dark strips
            val w = context.dpPx(1).coerceAtLeast(1)
            val h = context.dpPx(16)
            for (i in 0 until n - 1) {
                if (!TabDividers.shouldShowDividerAfter(i, kinds, active, hot)) continue
                val a = getChildAt(i); val b = getChildAt(i + 1)
                val x = (a.right + b.left) / 2 - w / 2
                val cy = (a.top + a.bottom) / 2
                c.drawRect(x.toFloat(), (cy - h / 2).toFloat(), (x + w).toFloat(), (cy + h / 2).toFloat(), divider)
            }
        }
        override fun dispatchHoverEvent(e: MotionEvent): Boolean { val r = super.dispatchHoverEvent(e); invalidate(); return r }
        override fun dispatchTouchEvent(e: MotionEvent): Boolean { val r = super.dispatchTouchEvent(e); invalidate(); return r }
    }.apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setWillNotDraw(false) }
    private val tabsScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(strip, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // The empty part of the strip: a long press or a mouse right-click opens the tab layout menu (a chip takes its own presses first).
        val press = android.view.GestureDetector(context, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: MotionEvent) { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); actions.layoutMenu(layoutAnchor(e.x)) }
        })
        setOnTouchListener { _, e -> press.onTouchEvent(e); false }
        setOnContextClickListener { actions.layoutMenu(layoutAnchor(lastX)); true }
    }
    private var lastX = 0f
    /** A zero-size view under the pointer, so the menu opens where the strip was pressed and not at its far end. */
    private val menuAnchor = View(context)
    private fun layoutAnchor(x: Float): View { menuAnchor.translationX = x.coerceIn(0f, (anchorHost.width - 1).coerceAtLeast(0).toFloat()); return menuAnchor }
    private val anchorHost = FrameLayout(context).apply { addView(menuAnchor, FrameLayout.LayoutParams(1, 1, Gravity.BOTTOM or Gravity.START)) }
    /** The Support heart stays put at the start; only the tabs scroll beside it. */
    private val heartHost = FrameLayout(context)
    val scroll = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(heartHost, LayoutParams(dp(44), LayoutParams.MATCH_PARENT))
        addView(anchorHost.apply { addView(tabsScroll, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)) }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
    }
    init { tabsScroll.setOnGenericMotionListener { _, e -> lastX = e.x; false } }

    /** Keyboard (F6): puts the focus on the current tab's chip. False when there is none to focus. */
    fun focusCurrent(): Boolean = (0 until strip.childCount).map { strip.getChildAt(it) }.firstOrNull { it.tag === model.current }?.requestFocus() == true
    val hasFocus: Boolean get() = scroll.findFocus() != null
    private fun dp(v: Int) = context.dpPx(v)

    fun clear() = strip.removeAllViews()

    /** Rebuilds the strip. [fallbackWidth] is used until the strip has been measured. */
    fun render(fallbackWidth: Int) {
        val vis = model.visible()
        strip.removeAllViews()
        heartHost.removeAllViews()
        heartHost.addView(chips.supportHeart(34), FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = dp(4) })
        val pinnedCount = vis.count { model.isPinned(it) }
        val pinnedW = dp(44)
        val avail = (scroll.width.takeIf { it > 0 } ?: fallbackWidth) - dp(40) - dp(44) - pinnedCount * pinnedW
        val tabW = (avail / (vis.size - pinnedCount).coerceAtLeast(1)).coerceIn(dp(80), dp(220)) // never narrower than a label chip plus its close target
        val headers = HashMap<Int, View>()
        for (it in chips.arrangeTabs(vis)) strip.addView(if (it.isHeader) chips.groupHeader(it).also { h -> h.tag = HEADER_TAG; it.groupId?.let { gid -> headers[gid] = h } } else model.byId(it.tabId!!)!!.let { t -> chips.tabChip(t, if (model.isPinned(t)) pinnedW else tabW) })
        strip.addView(toolButton(context, theme.kit, R.drawable.ic_add, "New tab") { actions.open(null) }, LayoutParams(dp(40), dp(40)).apply { gravity = Gravity.CENTER_VERTICAL })
        model.current?.let { c ->
            tabsScroll.post {
                val tabView = (0 until strip.childCount).map { strip.getChildAt(it) }.firstOrNull { v -> v.tag === c } ?: return@post
                // A tab in a group: bring the group's name pill into view with it (a new group would otherwise sit hidden off the left edge), as long as both fit.
                val header = model.groups.groupOf(c.id)?.let { headers[it] }?.takeIf { h -> tabView.right - h.left <= tabsScroll.width - dp(8) }
                tabsScroll.smoothScrollTo(maxOf(0, (header ?: tabView).left - dp(40)), 0)
            }
        }
    }
    private companion object { const val HEADER_TAG = "tab-group-header" }
}
