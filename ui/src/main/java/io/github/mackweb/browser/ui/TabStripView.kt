package io.github.mackweb.browser.ui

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
    private val tabsScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(strip, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }
    /** The Support heart stays put at the start; only the tabs scroll beside it. */
    private val heartHost = FrameLayout(context)
    val scroll = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(heartHost, LayoutParams(dp(44), LayoutParams.MATCH_PARENT))
        addView(tabsScroll, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
    }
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
        for (it in chips.arrangeTabs(vis)) strip.addView(if (it.isHeader) chips.groupHeader(it, vertical = false).also { h -> it.groupId?.let { gid -> headers[gid] = h } } else model.byId(it.tabId!!)!!.let { t -> chips.tabChip(t, false, if (model.isPinned(t)) pinnedW else tabW) })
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
}
