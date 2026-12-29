package io.github.mackweb.browser.ui

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import io.github.mackweb.browser.engine.OmniboxGesture
import io.github.mackweb.browser.engine.OmniboxSwipe
import kotlin.math.abs

/**
 * Phone chrome: drag the address bar sideways to move to the previous or next tab, and swipe it toward the page (up for a bottom bar,
 * down for a top bar) to open the tab grid. Taps and a focused (typing) bar are left alone. What a drag means is decided by [OmniboxSwipe].
 */
class OmniboxSwipeController(
    private val context: Context, private val bar: GestureLinearLayout,
    private val enabled: () -> Boolean, private val typing: () -> Boolean, private val barOnTop: () -> Boolean,
    private val switchTab: (step: Int) -> Unit, private val openGrid: () -> Unit,
) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var tracking = false
    private var velocity: VelocityTracker? = null

    init { bar.intercept = ::onIntercept; bar.handle = ::onTouch }

    private fun onIntercept(ev: MotionEvent): Boolean {
        if (!enabled() || typing()) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; tracking = false; velocity?.recycle(); velocity = VelocityTracker.obtain().also { it.addMovement(ev) } }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(ev)
                if (OmniboxSwipe.isDrag(ev.rawX - downX, ev.rawY - downY, slop)) { tracking = true; bar.parent?.requestDisallowInterceptTouchEvent(true); return true }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
        }
        return false
    }

    private fun onTouch(ev: MotionEvent): Boolean {
        if (!tracking) return false
        velocity?.addMovement(ev)
        val dx = ev.rawX - downX; val dy = ev.rawY - downY
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (abs(dx) >= abs(dy)) { bar.translationX = dx * .45f; bar.translationY = 0f } else { bar.translationX = 0f; bar.translationY = (dy * .35f).coerceIn(-bar.height.toFloat(), bar.height.toFloat()) }
            MotionEvent.ACTION_UP -> {
                velocity?.computeCurrentVelocity(1000)
                val along = if (bar.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL) -1f else 1f // the next tab is on the left, right to left
                val g = OmniboxSwipe.classify(dx * along, dy, (velocity?.xVelocity ?: 0f) * along, velocity?.yVelocity ?: 0f, slop, barOnTop(), bar.width.toFloat())
                snapBack()
                when (g) {
                    OmniboxGesture.NEXT_TAB -> switchTab(1)
                    OmniboxGesture.PREVIOUS_TAB -> switchTab(-1)
                    OmniboxGesture.OPEN_GRID -> openGrid()
                    else -> Unit
                }
                release()
            }
            MotionEvent.ACTION_CANCEL -> { snapBack(); release() }
        }
        return true
    }

    private fun snapBack() { bar.animate().translationX(0f).translationY(0f).setDuration(140).start() }
    private fun release() { tracking = false; velocity?.recycle(); velocity = null }
}
