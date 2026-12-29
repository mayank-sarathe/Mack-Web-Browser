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
import io.github.mackweb.browser.engine.TabPanelList

/** The horizontal tab strip of the desktop chrome. Chips come from [TabChips]; the strip only lays them out. */
class TabStripView(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel,
    private val chips: TabChips, private val actions: TabActions,
) {
    private val divider = Paint().apply { isAntiAlias = false }
    private val strip = object : LinearLayout(context) {
        override fun dispatchDraw(c: Canvas) {
            super.dispatchDraw(c)
            drawGroupLines(c)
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
                val x = (if (a.left < b.left) a.right + b.left else b.right + a.left) / 2 - w / 2 // right to left, the next tab is on the left
                val cy = (a.top + a.paddingTop + a.bottom - a.paddingBottom) / 2 // the middle of the drawn tab, not of its touch area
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
    private val anchorHost = FrameLayout(context).apply { addView(menuAnchor, FrameLayout.LayoutParams(1, 1, Gravity.BOTTOM or Gravity.LEFT)) }
    /** The Support heart stays put at the start; only the tabs scroll beside it. */
    private val heartHost = FrameLayout(context)
    /** The group switcher, fixed beside the heart. */
    private val groupHost = FrameLayout(context)
    val scroll = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(heartHost, LayoutParams(dp(48), LayoutParams.MATCH_PARENT))
        addView(groupHost, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(anchorHost.apply { addView(tabsScroll, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)) }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
    }
    init {
        tabsScroll.setOnGenericMotionListener { _, e ->
            lastX = e.x
            // The mouse wheel scrolls the strip sideways (Android only does that for a tilt wheel by itself).
            if (e.actionMasked == MotionEvent.ACTION_SCROLL && e.isFromSource(android.view.InputDevice.SOURCE_CLASS_POINTER) && e.getAxisValue(MotionEvent.AXIS_HSCROLL) == 0f) {
                val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (v != 0f && (tabsScroll.canScrollHorizontally(1) || tabsScroll.canScrollHorizontally(-1))) { tabsScroll.scrollBy((-v * dp(64)).toInt(), 0); return@setOnGenericMotionListener true }
            }
            false
        }
    }

    /** Keyboard (F6): puts the focus on the current tab's chip. False when there is none to focus. */
    fun focusCurrent(): Boolean = (0 until strip.childCount).map { strip.getChildAt(it) }.firstOrNull { it.tag === model.current }?.requestFocus() == true
    val hasFocus: Boolean get() = scroll.findFocus() != null
    private fun dp(v: Int) = context.dpPx(v)

    fun clear() { drag.cancel(); strip.removeAllViews(); shown = emptyList(); views = emptyList(); sig = null }

    private val groupLine = Paint()
    /** A group's colour runs from its name to its last tab, through the gaps between them. Not while a tab is being dragged. */
    private fun drawGroupLines(c: Canvas) {
        if (drag.active) return
        var i = 0
        while (i < shown.size) {
            val head = shown[i] as? TabPanelList.Entry.Group
            var end = i + 1
            if (head != null) while ((shown.getOrNull(end) as? TabPanelList.Entry.Tab)?.groupId == head.groupId) end++
            val group = model.groups.get(head?.groupId)
            if (group != null && end > i + 1 && end <= views.size) {
                val run = views.subList(i, end)
                groupLine.color = model.groups.color(group)
                c.drawRect(run.minOf { it.left }.toFloat(), (run[1].bottom - dp(3)).toFloat(), run.maxOf { it.right }.toFloat(), run[1].bottom.toFloat(), groupLine)
            }
            i = end
        }
    }

    // ---- drag to reorder ----
    private var shown: List<TabPanelList.Entry> = emptyList()
    private var views: List<View> = emptyList()
    private var sig: Any? = null
    private var groupChipSig: Any? = null
    private var pending = false
    private var lastWidth = 0
    private var lastCurrent: Int? = null
    private var lastCount = -1
    private val drag = TabDragController(context, model, actions, object : TabDragSurface {
        override val vertical = false
        override val container: android.view.ViewGroup get() = strip
        override val grid: android.view.ViewGroup? = null
        override val scroller: View get() = tabsScroll
        override val bounds: View get() = scroll
        override val rtl: Boolean get() = strip.layoutDirection == View.LAYOUT_DIRECTION_RTL
        override fun entries() = shown
        override fun viewOf(index: Int) = views.getOrNull(index)
        override fun canDrag(tabId: Int) = true
        override fun menu(tabId: Int, anchor: View) {
            val group = TabDragController.groupOfKey(tabId)
            if (group != null) model.groups.get(group)?.let { chips.groupMenu(it, anchor) } else model.byId(tabId)?.let { chips.tabMenu(it, anchor) }
        }
        // The strip rebuilds its chips, so a redraw asked for while a tab is held waits until it is let go.
        override fun dragEnded() { if (pending) { pending = false; render(lastWidth) } }
    }, { theme.kit.accent })

    private var lookGen = 0
    /** The theme or the MackDex look changed: every chip is drawn again on the next [render]. */
    fun restyle() { lookGen++ }

    /** A tab is lifted or being dragged in the strip. */
    val dragging: Boolean get() = drag.active
    /** Esc while dragging: the tab goes back. False when nothing was being dragged. */
    fun cancelDrag(): Boolean = drag.cancel()

    /**
     * Brings the strip in line with the tabs. [fallbackWidth] is used until the strip has been measured. The chips are rebuilt only when
     * something they show really changed (a title, an icon, sound, the tab in use, a pin, a group, the order, the look), so a refresh
     * that changes nothing costs nothing and never disturbs a hover or the scroll position.
     */
    fun render(fallbackWidth: Int) {
        lastWidth = fallbackWidth
        if (drag.active) { pending = true; return }
        val vis = model.visible()
        val pinnedCount = vis.count { model.isPinned(it) }
        val pinnedW = dp(48)
        // The switcher's pill is made again only when what it says or the look changed; its width comes off the tabs' room.
        val groupSig = listOf(chips.switcher.signature(), lookGen)
        val groupChip = groupHost.getChildAt(0)?.takeIf { groupSig == groupChipSig }
            ?: chips.switcher.chip().also { it.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED) }
        groupChipSig = groupSig
        val avail = (scroll.width.takeIf { it > 0 } ?: fallbackWidth) - dp(48) - dp(48) - groupChip.measuredWidth - dp(6) - pinnedCount * pinnedW
        val tabW = (avail / (vis.size - pinnedCount).coerceAtLeast(1)).coerceIn(dp(96), dp(220)) // never narrower than a label chip plus its close target
        val items = chips.arrangeTabs(vis)
        val now = listOf(tabW, lookGen, strip.layoutDirection, model.current?.id, model.split?.id, groupSig) + items.map { it.tabId?.let { id -> model.byId(id) }?.let { t ->
            listOf(t.id, chips.tabLabel(t), System.identityHashCode(t.favicon), t.url == io.github.mackweb.browser.engine.UrlPolicy.BLANK, t.isAudible, t.isMuted, t.isPrivate, model.isPinned(t), model.workspaces[t.id], it.groupId, model.groups.get(it.groupId)?.color)
        } ?: model.groups.get(it.groupId).let { g -> listOf("group", it.groupId, it.count, g?.name, g?.color, g?.collapsed) } }
        if (now == sig && strip.childCount > 0) return
        sig = now
        strip.removeAllViews()
        heartHost.removeAllViews()
        heartHost.addView(chips.supportHeart(48), FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER_VERTICAL or Gravity.START))
        if (groupHost.getChildAt(0) !== groupChip) groupHost.removeAllViews()
        if (groupChip.parent == null) groupHost.addView(groupChip, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = dp(6) })
        val headers = HashMap<Int, View>()
        val entries = ArrayList<TabPanelList.Entry>(); val made = ArrayList<View>()
        for (it in items) {
            val t = it.tabId?.let { id -> model.byId(id) }
            val v = if (t == null) chips.groupHeader(it).also { h -> h.tag = HEADER_TAG; it.groupId?.let { gid -> headers[gid] = h; drag.attachGroup(h, gid) } }
                else chips.tabChip(t, if (model.isPinned(t)) pinnedW else tabW).also { c -> drag.attach(c, t.id); model.groups.get(it.groupId)?.let { g -> androidx.core.view.ViewCompat.setStateDescription(c, context.getString(R.string.in_group, g.name)) } }
            strip.addView(v)
            entries += when {
                t == null -> TabPanelList.Entry.Group(it.groupId ?: -1, it.count, it.groupId?.let(chips::isCollapsed) == true)
                model.isPinned(t) -> TabPanelList.Entry.Pinned(t.id)
                else -> TabPanelList.Entry.Tab(t.id, it.groupId)
            }
            made += v
        }
        shown = entries; views = made
        strip.addView(toolButton(context, theme.kit, R.drawable.ic_add, context.getString(R.string.pill_new_tab)) { actions.open(null) }, LayoutParams(dp(48), dp(48)).apply { gravity = Gravity.CENTER_VERTICAL })
        // The tab in use is brought into view when it changed or a tab came or went; not on every refresh, so scrolling the strip by hand is never fought.
        val cur = model.current
        if (cur != null && (cur.id != lastCurrent || vis.size != lastCount)) {
            tabsScroll.post {
                val tabView = (0 until strip.childCount).map { strip.getChildAt(it) }.firstOrNull { v -> v.tag === cur } ?: return@post
                // A tab in a group: bring the group's name pill into view with it (a new group would otherwise sit hidden off the left edge), as long as both fit.
                val header = model.groups.groupOf(cur.id)?.let { headers[it] }?.takeIf { h -> maxOf(h.right, tabView.right) - minOf(h.left, tabView.left) <= tabsScroll.width - dp(8) }
                val first = header ?: tabView // right to left, "first" is on the right
                tabsScroll.smoothScrollTo(maxOf(0, if (strip.layoutDirection == View.LAYOUT_DIRECTION_RTL) first.right + dp(40) - tabsScroll.width else first.left - dp(40)), 0)
            }
        }
        lastCurrent = cur?.id; lastCount = vis.size
    }
    private companion object { const val HEADER_TAG = "tab-group-header" }
}
