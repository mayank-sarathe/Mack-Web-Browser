package io.github.mackweb.browser.ui

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import androidx.core.view.isVisible
import kotlin.math.abs

/** Touch chrome only: pull the page down to refresh, swipe the toolbar sideways to switch tabs. Watches events; never consumes them. */
class TouchGestures(
    private val context: Context, private val model: TabsModel, private val tabs: TabController,
    private val pages: View, private val toolbar: View, private val omniWrap: View, private val pullHint: TextView,
    /** True while something covers the page (sidebar, tab grid, full-screen video). */
    private val pageCovered: () -> Boolean,
    /** Vertical finger movement that started on the page, in px (the phone address bar hides and shows from it). */
    private val onPageDrag: (Float) -> Unit = {},
) {
    private var dragFromPage = false
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var pullEligible = false
    private var pullReady = false
    private var swipeOnBar = false

    fun onTouch(ev: MotionEvent) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        fun inside(v: View): Boolean { val l = IntArray(2); v.getLocationOnScreen(l); return ev.rawX >= l[0] && ev.rawX <= l[0] + v.width && ev.rawY >= l[1] && ev.rawY <= l[1] + v.height }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX; downY = ev.rawY; lastY = ev.rawY
                dragFromPage = inside(pages) && !pageCovered()
                swipeOnBar = inside(toolbar) && !inside(omniWrap)
                pullEligible = inside(pages) && !pageCovered() && model.current?.let { io.github.mackweb.browser.engine.PullToRefreshPolicy.allows(it.url, !it.view.canScrollVertically(-1)) } == true
                pullReady = false
            }
            MotionEvent.ACTION_MOVE -> { if (dragFromPage) { onPageDrag(ev.rawY - lastY); lastY = ev.rawY }
              if (pullEligible) {
                val dy = ev.rawY - downY; val dx = abs(ev.rawX - downX)
                if (dy > slop * 3 && dy > dx * 2) {
                    pullReady = dy > pages.height / 6f
                    pullHint.text = context.getString(if (pullReady) R.string.release_refresh else R.string.pull_refresh); pullHint.isVisible = true
                } else if (dy <= 0) { pullHint.isVisible = false; pullReady = false }
              }
            }
            MotionEvent.ACTION_UP -> {
                dragFromPage = false
                pullHint.isVisible = false
                if (pullEligible && pullReady) model.current?.reload()
                if (swipeOnBar) { val dx = ev.rawX - downX; val dy = ev.rawY - downY; if (abs(dx) > slop * 8 && abs(dx) > abs(dy) * 2) tabs.cycle(if (dx < 0) 1 else -1) }
                pullEligible = false; swipeOnBar = false; pullReady = false
            }
            MotionEvent.ACTION_CANCEL -> { pullHint.isVisible = false; pullEligible = false; swipeOnBar = false; pullReady = false }
        }
    }
}
