package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import io.github.mackweb.browser.engine.CardSwipe
import io.github.mackweb.browser.engine.TabGroupMoves
import io.github.mackweb.browser.engine.TabPanelList
import io.github.mackweb.browser.engine.TabReorder
import kotlin.math.abs
import kotlin.math.hypot

/** What a set of tab views (the top strip, the side panel, the phone's list) tells [TabDragController] about itself. */
interface TabDragSurface {
    /** Rows in a column (the panel) or chips in a row (the strip). */
    val vertical: Boolean
    /** The rows or chips are children of this view. */
    val container: ViewGroup
    /** The pinned tiles when they have a grid of their own (the panel); null when they sit in [container] with the others (the strip). */
    val grid: ViewGroup?
    /** What scrolls [container]: it is scrolled while a tab is held near one of its ends. */
    val scroller: View
    /** The whole surface. Letting go well outside it cancels the drag. */
    val bounds: View
    val rtl: Boolean
    /** What is shown right now, top to bottom or start to end. */
    fun entries(): List<TabPanelList.Entry>
    /** The view of entry [index] of [entries], when it has one on screen. */
    fun viewOf(index: Int): View?
    /** False while dragging makes no sense (a search filter hides part of the list). A long press then opens the menu at once. */
    fun canDrag(tabId: Int): Boolean
    /** The tab's context menu: a long press that ends without a move. */
    fun menu(tabId: Int, anchor: View)
    /** A drag ended, by a drop or not: a redraw that was held back can run now. */
    fun dragEnded()
    /** A sideways swipe on a row closes its tab (the phone's list). Null: no swipe here. */
    val swipeClose: ((tabId: Int) -> Unit)? get() = null
}

/**
 * Drag to reorder, for the top strip, the side panel and the phone's list. One gesture, the same everywhere:
 *
 * - **Finger**: a long press lifts the tab (Android's own long-press buzz says so). Let go without moving and the tab's menu opens, as it
 *   always did; move and it is a drag. A move before the long press is a scroll, as before.
 * - **Mouse**: press and move past the touch slop to drag at once. A right-click still opens the menu and a middle-click still closes.
 * - While dragging, the tab follows the pointer, an accent line shows where it will land (indented when it joins a group, a ring around
 *   a collapsed group it would join), and the list scrolls when the tab is held near an end.
 * - Letting go commits. Esc ([cancel]), a cancelled touch, or letting go well outside the surface puts everything back.
 *
 * A group's name chip in the top strip is dragged the same way and takes its whole group along, past whole groups and single tabs.
 *
 * What a drop means is decided by [TabReorder] (and [TabGroupMoves] for a group); this class only measures and draws. Nothing is drag-only: the tab menu has Move up /
 * Move down, the keyboard has Alt+Up / Alt+Down and Ctrl+Shift+PageUp / PageDown, and TalkBack has "Move tab" actions on every tab.
 */
class TabDragController(
    private val context: Context, private val model: TabsModel, private val actions: TabActions,
    private val surface: TabDragSurface, private val accent: () -> Int, private val toast: (String) -> Unit = {},
) {
    private enum class Phase { IDLE, PRESSING, LIFTED, DRAGGING, SWIPING, SWALLOW }
    private var phase = Phase.IDLE
    private var view: View? = null
    private var tabId = -1
    private var mouse = false
    private var downX = 0f; private var downY = 0f
    private var lastX = 0f; private var lastY = 0f
    private var grabX = 0f; private var grabY = 0f
    private var hit: TabReorder.Hit? = null
    private var placement: TabReorder.Placement? = null
    private var shown: List<TabPanelList.Entry> = emptyList()
    private var outside = false
    /** What moves with the pointer: the lifted view, or a group's name chip and its tab chips. */
    private var moving: List<View> = emptyList()
    /** Where a dragged group would go: beside this tab, after it when true. */
    private var groupTarget: Pair<Int, Boolean>? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private fun dp(v: Int) = context.dpPx(v)

    private val line = GradientDrawable().apply { cornerRadius = dp(2).toFloat() }
    private val ring = GradientDrawable().apply { cornerRadius = dp(8).toFloat() }
    private var markerHost: ViewGroup? = null
    private var marker: GradientDrawable? = null

    /** A tab is lifted or being dragged: the surface holds back anything that would rebuild its views. */
    val active: Boolean get() = phase == Phase.LIFTED || phase == Phase.DRAGGING

    private val tick = object : Runnable {
        override fun run() {
            if (phase != Phase.DRAGGING) return
            val sc = surface.scroller
            val at = IntArray(2); sc.getLocationOnScreen(at)
            val pos = (if (surface.vertical) lastY - at[1] else lastX - at[0]).toInt()
            val step = TabReorder.edgeScroll(pos, 0, if (surface.vertical) sc.height else sc.width, dp(48), dp(14))
            if (step != 0 && (if (surface.vertical) sc.canScrollVertically(step) else sc.canScrollHorizontally(step))) {
                if (surface.vertical) sc.scrollBy(0, step) else sc.scrollBy(step, 0)
                follow()
            }
            sc.postOnAnimation(this)
        }
    }

    /** Makes [v] (a row, a tile or a chip of tab [id]) draggable. It takes over the view's long press, which is how a finger lifts a tab. */
    fun attach(v: View, id: Int) {
        v.setOnTouchListener { _, e -> onTouch(v, id, e) }
        v.setOnLongClickListener {
            if (phase == Phase.PRESSING && view === v && surface.canDrag(id)) lift(v) else surface.menu(id, v) // TalkBack's and the keyboard's long press: the menu
            true
        }
    }

    /** Makes the name chip of group [id] draggable. [TabDragSurface.canDrag] and [TabDragSurface.menu] are asked with [groupKey]. */
    fun attachGroup(v: View, id: Int) = attach(v, groupKey(id))

    private fun stillThere(): Boolean = groupOfKey(tabId)?.let { model.groups.get(it) != null } ?: (model.byId(tabId) != null)

    private fun groupIdOf(e: TabPanelList.Entry): Int? = when (e) { is TabPanelList.Entry.Group -> e.groupId; is TabPanelList.Entry.Tab -> e.groupId; is TabPanelList.Entry.Pinned -> null }

    private fun onTouch(v: View, id: Int, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (phase != Phase.IDLE) finish(commit = false)
                mouse = e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE
                // A right or middle button is the menu or "close": never the start of a drag.
                if (mouse && e.buttonState != 0 && (e.buttonState and MotionEvent.BUTTON_PRIMARY) == 0) return false
                phase = Phase.PRESSING; view = v; tabId = id
                downX = e.rawX; downY = e.rawY; lastX = downX; lastY = downY
                // A mouse drags the tab, never the list (the wheel scrolls it): the scroller must not take the press back as a scroll.
                if (mouse && surface.canDrag(id)) v.parent?.requestDisallowInterceptTouchEvent(true)
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (view !== v) return false
                lastX = e.rawX; lastY = e.rawY
                val dx = lastX - downX; val dy = lastY - downY
                return when (phase) {
                    Phase.PRESSING -> when {
                        mouse && hypot(dx, dy) > slop && surface.canDrag(id) -> { v.cancelLongPress(); lift(v); startDrag(); true }
                        !mouse && surface.swipeClose != null && abs(dx) > slop * 2 && abs(dx) > abs(dy) * 1.5f -> {
                            v.cancelLongPress(); v.isPressed = false; v.parent?.requestDisallowInterceptTouchEvent(true)
                            phase = Phase.SWIPING; swipe(v, dx); true
                        }
                        else -> false
                    }
                    Phase.LIFTED -> { if (hypot(dx, dy) > slop) startDrag(); true }
                    Phase.DRAGGING -> { follow(); true }
                    Phase.SWIPING -> { swipe(v, dx); true }
                    Phase.SWALLOW -> true
                    Phase.IDLE -> false
                }
            }
            MotionEvent.ACTION_UP -> {
                if (view !== v) return false
                return when (phase) {
                    Phase.PRESSING, Phase.IDLE -> { phase = Phase.IDLE; view = null; false } // an ordinary tap: the view's own click
                    Phase.LIFTED -> { finish(commit = false); surface.menu(id, v); true }     // held, not moved: the menu
                    Phase.DRAGGING -> { finish(commit = true); true }
                    Phase.SWIPING -> { endSwipe(v, id, e.rawX - downX, released = true); true }
                    Phase.SWALLOW -> { phase = Phase.IDLE; view = null; true }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (view !== v) return false
                when (phase) {
                    Phase.LIFTED, Phase.DRAGGING -> finish(commit = false)
                    Phase.SWIPING -> endSwipe(v, id, 0f, released = false)
                    else -> { phase = Phase.IDLE; view = null }
                }
                return false
            }
        }
        return false
    }

    // ---- lifting and dragging ----

    private fun lift(v: View) {
        v.parent?.requestDisallowInterceptTouchEvent(true) // the list must not take the finger back as a scroll
        v.isPressed = false
        val parent = v.parent as? ViewGroup ?: return
        val at = IntArray(2); parent.getLocationOnScreen(at)
        grabX = lastX - at[0] - v.left; grabY = lastY - at[1] - v.top
        val group = groupOfKey(tabId)
        moving = if (group == null) listOf(v) else surface.entries().let { entries -> entries.indices.filter { groupIdOf(entries[it]) == group }.mapNotNull(surface::viewOf) }
        // A group's chips are lifted together and keep their size: grown, they would lie over each other.
        val scale = if (group == null) 1.03f else 1f
        moving.forEach { it.animate().scaleX(scale).scaleY(scale).alpha(.94f).translationZ(dp(10).toFloat()).setDuration(120).start() }
        phase = Phase.LIFTED
    }

    private fun startDrag() {
        val v = view ?: return
        phase = Phase.DRAGGING
        follow()
        v.removeCallbacks(tick); surface.scroller.postOnAnimation(tick)
    }

    /** Moves the lifted tab under the pointer and works out where it would land. Runs on every move and on every scroll step. */
    private fun follow() {
        val v = view ?: return
        val parent = v.parent as? ViewGroup
        if (parent == null || !v.isAttachedToWindow || !stillThere()) { finish(commit = false); return } // the tab was closed under the finger
        groupOfKey(tabId)?.let { followGroup(v, parent, it); return }
        val at = IntArray(2); parent.getLocationOnScreen(at)
        val inGrid = parent === surface.grid
        val wantLeft = lastX - at[0] - grabX; val wantTop = lastY - at[1] - grabY
        if (inGrid || !surface.vertical) v.translationX = (wantLeft - v.left).coerceIn(-v.left.toFloat(), (parent.width - v.right).toFloat().coerceAtLeast(-v.left.toFloat()))
        if (inGrid || surface.vertical) v.translationY = (wantTop - v.top).coerceIn(-v.top.toFloat(), (parent.height - v.bottom).toFloat().coerceAtLeast(-v.top.toFloat()))

        outside = isOutside()

        val entries = surface.entries(); shown = entries
        val host = if (inGrid) parent else surface.container
        val hl = IntArray(2); host.getLocationOnScreen(hl)
        val px = (lastX - hl[0]).toInt(); val py = (lastY - hl[1]).toInt()
        val mirror = !surface.vertical && surface.rtl
        val boxes = TabReorder.eligible(entries, tabId).mapNotNull { i ->
            surface.viewOf(i)?.takeIf { it.parent === host }?.let { c -> if (mirror) TabReorder.Box(i, host.width - c.right, c.top, host.width - c.left, c.bottom) else TabReorder.Box(i, c.left, c.top, c.right, c.bottom) }
        }
        hit = when {
            outside -> null
            inGrid -> TabReorder.hitGrid(boxes, px, py, surface.rtl)
            else -> TabReorder.hitLinear(boxes, if (surface.vertical) py else if (mirror) host.width - px else px, surface.vertical, entries.size)
        }
        val groupOf: (Int) -> Int? = { model.groups.groupOf(it) }
        val p = hit?.let { TabReorder.place(entries, tabId, it.over, it.after, groupOf) }
        // A place that would leave everything as it is gets no line: the line always means "something moves here".
        placement = p?.takeIf { TabReorder.plan(model.tabs.map { t -> t.id }, model.pinned, groupOf, tabId, it) != null }
        drawMarker()
    }

    /** Well outside the surface (across its short side): letting go there cancels, and the line goes away to say so. */
    private fun isOutside(): Boolean {
        val b = surface.bounds; val bl = IntArray(2); b.getLocationOnScreen(bl)
        val margin = dp(64)
        return if (surface.vertical) lastX < bl[0] - margin || lastX > bl[0] + b.width + margin else lastY < bl[1] - margin || lastY > bl[1] + b.height + margin
    }

    /** A group in the strip: its chips follow the pointer together, and every other group and every lone tab is one place to drop beside. */
    private fun followGroup(v: View, parent: ViewGroup, group: Int) {
        val at = IntArray(2); parent.getLocationOnScreen(at)
        val first = moving.minOfOrNull { it.left } ?: v.left; val last = moving.maxOfOrNull { it.right } ?: v.right
        val dx = (lastX - at[0] - grabX - v.left).coerceIn(-first.toFloat(), (parent.width - last).toFloat().coerceAtLeast(-first.toFloat()))
        moving.forEach { it.translationX = dx }
        outside = isOutside()

        val entries = surface.entries(); shown = entries
        val host = surface.container
        val hl = IntArray(2); host.getLocationOnScreen(hl)
        val px = (lastX - hl[0]).toInt()
        val mirror = surface.rtl
        val others = entries.indices.filter { entries[it] !is TabPanelList.Entry.Pinned && groupIdOf(entries[it]) != group }
        val boxes = others.groupBy { i -> groupIdOf(entries[i])?.let { "group $it" } ?: "entry $i" }.values.mapNotNull { run ->
            val chips = run.mapNotNull(surface::viewOf).filter { it.parent === host }
            if (chips.isEmpty()) return@mapNotNull null
            val left = chips.minOf { it.left }; val right = chips.maxOf { it.right }
            TabReorder.Box(run.first(), if (mirror) host.width - right else left, chips.maxOf { it.top }, if (mirror) host.width - left else right, chips.minOf { it.bottom })
        }
        val at2 = if (outside) null else TabReorder.hitLinear(boxes, if (mirror) host.width - px else px, false, entries.size)
        val box = at2?.let { h -> boxes.firstOrNull { it.index == h.over } ?: boxes.lastOrNull() }
        val anchor = box?.let { b ->
            when (val e = entries[b.index]) {
                is TabPanelList.Entry.Tab -> e.tabId
                is TabPanelList.Entry.Group -> model.tabs.firstOrNull { it.id !in model.pinned && model.groups.groupOf(it.id) == e.groupId }?.id
                is TabPanelList.Entry.Pinned -> null
            }
        }
        // A place that would leave everything as it is gets no line.
        groupTarget = anchor?.takeIf { TabGroupMoves.moveNextTo(model.tabs.map { it.id }, model.pinned, { model.groups.groupOf(it) }, group, it, at2!!.after) != null }?.let { it to at2!!.after }
        if (groupTarget == null || box == null) { clearMarker(); return }
        if (markerHost !== host || marker !== line) { clearMarker(); host.overlay.add(line); markerHost = host; marker = line }
        val left = if (mirror) host.width - box.right else box.left; val right = if (mirror) host.width - box.left else box.right
        val x = if (at2!!.after != mirror) right + dp(1) else left - dp(1)
        val t = dp(3)
        line.setColor(accent())
        line.setBounds(x - t / 2, box.top + dp(4), x - t / 2 + t, box.bottom - dp(4))
        host.invalidate()
    }

    private fun drawMarker() {
        val p = placement
        val target = p?.let { surface.viewOf(it.markerIndex) }
        val host = target?.parent as? ViewGroup
        if (p == null || target == null || host == null) { clearMarker(); return }
        val joinsCollapsed = p.kind == TabReorder.Kind.GROUP_END
        val d = if (joinsCollapsed) ring else line
        if (markerHost !== host || marker !== d) { clearMarker(); host.overlay.add(d); markerHost = host; marker = d }
        val t = dp(3)
        if (joinsCollapsed) {
            ring.setColor(0); ring.setStroke(dp(2), accent())
            ring.setBounds(target.left, target.top, target.right, target.bottom)
        } else {
            line.setColor(accent())
            // Tiles side by side and chips in a row get an upright line; rows, and tiles under each other in the rail, a level one.
            if (!surface.vertical || (host === surface.grid && target.width * 2 <= host.width)) {
                // An upright line at the side of the tile or chip the tab lands beside. "After" is the right edge, the left one right-to-left.
                val x = if (p.markerAfter != surface.rtl) target.right + dp(1) else target.left - dp(1)
                line.setBounds(x - t / 2, target.top + dp(4), x - t / 2 + t, target.bottom - dp(4))
            } else {
                val y = if (p.markerAfter) target.bottom + dp(1) else target.top - dp(1)
                val indent = if (p.joinsGroup) dp(14) else 0 // under the group's rows, where its colour bar runs
                line.setBounds(target.left + (if (surface.rtl) 0 else indent), y - t / 2, target.right - (if (surface.rtl) indent else 0), y - t / 2 + t)
            }
        }
        host.invalidate()
    }

    private fun clearMarker() { marker?.let { markerHost?.overlay?.remove(it) }; markerHost?.invalidate(); markerHost = null; marker = null }

    /** Ends a lift or a drag. With [commit] and a real place under the pointer the tab moves there; otherwise it settles back. */
    private fun finish(commit: Boolean) {
        val v = view; val id = tabId; val h = hit; val p = placement; val entries = shown
        val group = groupOfKey(id); val target = groupTarget; val lifted = moving
        val was = phase
        surface.scroller.removeCallbacks(tick)
        clearMarker()
        phase = Phase.IDLE; view = null; hit = null; placement = null; shown = emptyList(); groupTarget = null; moving = emptyList()
        if (was != Phase.LIFTED && was != Phase.DRAGGING) return
        v?.isPressed = false
        v?.parent?.requestDisallowInterceptTouchEvent(false)
        val wanted = commit && was == Phase.DRAGGING && !outside && (if (group != null) target != null else h != null && p != null)
        val settle = {
            // The controller is already idle here, so the redraw the drop causes is not held back.
            val tab = model.byId(id)
            val moved = wanted && if (group != null) target != null && actions.dropGroup(group, target.first, target.second)
                else tab != null && h != null && actions.drop(tab, entries, h.over, h.after)
            lifted.forEach { c ->
                c.animate().cancel()
                if (moved) { c.translationX = 0f; c.translationY = 0f; c.scaleX = 1f; c.scaleY = 1f; c.alpha = 1f; c.translationZ = 0f }
                else c.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f).translationZ(0f).setDuration(140).start()
            }
            surface.dragEnded()
            if (moved && group == null) surface.bounds.announceForAccessibility(context.getString(R.string.tab_moved))
        }
        // A drop moves or rebuilds the very view this touch is being delivered to, so it runs right after the touch, not inside it.
        if (wanted) surface.bounds.post { settle() } else settle()
    }

    /** Esc: puts a lifted or dragged tab back where it was. The rest of that touch is ignored. False when nothing was being dragged. */
    fun cancel(): Boolean {
        if (!active) return false
        val v = view
        finish(commit = false)
        phase = Phase.SWALLOW; view = v
        return true
    }

    // ---- swipe a row away (the phone's list) ----

    private fun swipe(v: View, dx: Float) {
        val pinned = tabId in model.pinned
        v.translationX = if (pinned) dx * .25f else dx
        v.alpha = 1f - (abs(v.translationX) / (v.width * 1.2f).coerceAtLeast(1f)).coerceAtMost(.7f)
    }

    private fun endSwipe(v: View, id: Int, dx: Float, released: Boolean) {
        phase = Phase.IDLE; view = null
        v.parent?.requestDisallowInterceptTouchEvent(false)
        val w = v.width.toFloat(); val pinned = id in model.pinned
        val close = surface.swipeClose
        if (released && close != null && CardSwipe.shouldClose(dx, w, pinned)) {
            v.animate().translationX(if (dx > 0) w * 1.1f else -w * 1.1f).alpha(0f).setDuration(140).withEndAction { v.translationX = 0f; v.alpha = 1f; close(id) }.start()
        } else {
            v.animate().translationX(0f).alpha(1f).setDuration(160).start()
            if (released && pinned && abs(dx) > w * CardSwipe.DISMISS_FRACTION) toast(context.getString(R.string.pinned_close_hint))
        }
    }

    companion object {
        /** What a group's name chip is known by where a tab's id is expected. */
        fun groupKey(groupId: Int): Int = Int.MIN_VALUE + groupId
        /** The group of a [groupKey]; null for a tab's id. */
        fun groupOfKey(key: Int): Int? = if (key < -1) key - Int.MIN_VALUE else null
    }
}
