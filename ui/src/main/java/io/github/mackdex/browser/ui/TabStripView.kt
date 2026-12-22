package io.github.mackdex.browser.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams

/** The horizontal tab strip of the desktop chrome. Chips come from [TabChips]; the strip only lays them out. */
class TabStripView(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel,
    private val chips: TabChips, private val actions: TabActions,
) {
    private val strip = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
    val scroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(strip, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }
    private fun dp(v: Int) = context.dpPx(v)

    fun clear() = strip.removeAllViews()

    /** Rebuilds the strip. [fallbackWidth] is used until the strip has been measured. */
    fun render(fallbackWidth: Int) {
        val vis = model.visible()
        strip.removeAllViews()
        strip.addView(chips.supportHeart(34), LayoutParams(dp(34), dp(34)).apply { marginStart = dp(4); marginEnd = dp(6); gravity = Gravity.CENTER_VERTICAL })
        val pinnedCount = vis.count { model.isPinned(it) }
        val pinnedW = dp(44)
        val avail = (scroll.width.takeIf { it > 0 } ?: fallbackWidth) - dp(40) - dp(70) - pinnedCount * pinnedW
        val tabW = (avail / (vis.size - pinnedCount).coerceAtLeast(1)).coerceIn(dp(80), dp(220)) // never narrower than a label chip plus its close target
        for (it in chips.arrangeTabs(vis)) strip.addView(if (it.isHeader) chips.groupHeader(it, vertical = false) else model.byId(it.tabId!!)!!.let { t -> chips.tabChip(t, false, if (model.isPinned(t)) pinnedW else tabW) })
        strip.addView(toolButton(context, theme.kit, R.drawable.ic_add, "New tab") { actions.open(null) }, LayoutParams(dp(40), dp(40)).apply { gravity = Gravity.CENTER_VERTICAL })
        model.current?.let { c -> scroll.post { (0 until strip.childCount).map { strip.getChildAt(it) }.firstOrNull { v -> v.tag === c }?.let { v -> scroll.smoothScrollTo(maxOf(0, v.left - dp(40)), 0) } } }
    }
}
