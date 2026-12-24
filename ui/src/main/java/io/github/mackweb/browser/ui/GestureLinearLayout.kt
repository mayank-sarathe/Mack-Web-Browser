package io.github.mackweb.browser.ui

import android.content.Context
import android.view.MotionEvent
import android.widget.LinearLayout

/** A LinearLayout that lets a controller take over a drag that starts on its children (the address bar's text field) without stealing taps. */
class GestureLinearLayout(context: Context) : LinearLayout(context) {
    var intercept: ((MotionEvent) -> Boolean)? = null
    var handle: ((MotionEvent) -> Boolean)? = null
    override fun onInterceptTouchEvent(ev: MotionEvent) = intercept?.invoke(ev) == true || super.onInterceptTouchEvent(ev)
    override fun onTouchEvent(ev: MotionEvent) = handle?.invoke(ev) == true || super.onTouchEvent(ev)
}
