package io.github.mackweb.browser.ui

import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import io.github.mackweb.browser.engine.OverlayCover

/**
 * What a screen reader is told about a view built in code. [role] is the class it is announced as; [selected] and [checked] are
 * read each time TalkBack asks, so they are never stale.
 */
fun View.announceAs(role: Class<out View>? = android.widget.Button::class.java, selected: (() -> Boolean)? = null, checked: (() -> Boolean)? = null) {
    accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            if (role != null) info.className = role.name
            selected?.let { info.isSelected = it() }
            checked?.let { info.isCheckable = true; info.isChecked = it() }
        }
    }
}

/**
 * [d] drawn [vertical] and [horizontal] pixels inside the view, so the view can be a 48 dp touch target and still look as small as
 * before. The padding stays: a background with insets would otherwise replace it.
 */
fun View.insetBackground(d: Drawable?, vertical: Int, horizontal: Int = 0, startExtra: Int = 0) {
    val s = paddingStart; val t = paddingTop; val e = paddingEnd; val b = paddingBottom
    val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    background = d?.let { InsetDrawable(it, horizontal + if (rtl) 0 else startExtra, vertical, horizontal + if (rtl) startExtra else 0, vertical) }
    setPaddingRelative(s, t, e, b)
}

/**
 * Hides from screen readers the layers of a container that another layer has taken over, and gives them back what they had when it
 * goes. [takesOver] names the layers that can; one does when it is visible and as large as the container.
 */
class CoveredViews {
    private val hidden = HashMap<View, Int>()

    fun sync(container: ViewGroup, takesOver: (View) -> Boolean) {
        val layers = (0 until container.childCount).map { container.getChildAt(it) }
        val below = OverlayCover.coveredBelow(layers.map {
            it.visibility == View.VISIBLE && takesOver(it) && container.width > 0 && it.width >= container.width && it.height >= container.height
        })
        layers.forEachIndexed { i, v -> set(v, i < below) }
    }

    fun set(v: View, cover: Boolean) {
        if (cover) {
            if (v !in hidden) hidden[v] = v.importantForAccessibility
            if (v.importantForAccessibility != View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS) v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else hidden.remove(v)?.let { v.importantForAccessibility = it }
    }
}
