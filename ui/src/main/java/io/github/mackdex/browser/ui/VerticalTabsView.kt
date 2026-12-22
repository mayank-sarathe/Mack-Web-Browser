package io.github.mackdex.browser.ui

import android.animation.ValueAnimator
import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.isVisible

/** The vertical tab rail (desktop chrome, when the user chose vertical tabs). It can collapse to icons. */
class VerticalTabsView(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel,
    private val chips: TabChips, private val actions: TabActions, private val prefs: LayoutPrefs,
) {
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val scroll = ScrollView(context).apply { addView(list); isVisible = false }
    private fun dp(v: Int) = context.dpPx(v)

    fun clear() = list.removeAllViews()

    fun render() {
        val vis = model.visible()
        list.removeAllViews()
        val collapsed = prefs.vtabCollapsed
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(chips.supportHeart(34), LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(6) })
        if (!collapsed) head.addView(chips.groupChip(), LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(4) })
        head.addView(TextView(context).apply {
            text = if (collapsed) "\u203A" else "\u2039"; textSize = 22f; gravity = Gravity.CENTER; contentDescription = "Collapse tabs"
            setTextColor(theme.kit.mute); background = pressFeedback(context)
            setOnClickListener { toggleCollapse() }
        }, LayoutParams(dp(40), dp(36)))
        list.addView(head, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        for (it in chips.arrangeTabs(vis)) list.addView(if (it.isHeader) chips.groupHeader(it, vertical = true) else chips.tabChip(model.byId(it.tabId!!)!!, true, 0, collapsed))
        list.addView(toolButton(context, theme.kit, R.drawable.ic_add, "New tab") { actions.open(null) }, LayoutParams(dp(40), dp(40)))
    }

    /** Width of the rail for this window: 0 when vertical tabs are off or the chrome is the touch one. */
    fun widthPx(st: LayoutState): Int =
        if (!(prefs.verticalTabs && st.mode == ChromeMode.DESKTOP)) 0
        else if (prefs.vtabCollapsed) dp(60) else ((st.widthDp * 0.18f).coerceIn(160f, 260f) * context.resources.displayMetrics.density).toInt()

    fun toggleCollapse() {
        val st = lastState ?: return
        val from = scroll.width
        prefs.vtabCollapsed = !prefs.vtabCollapsed
        val to = widthPx(st)
        actions.refreshStrip()
        ValueAnimator.ofInt(from, to).apply {
            duration = 180
            addUpdateListener { a -> (scroll.layoutParams as LinearLayout.LayoutParams).width = a.animatedValue as Int; scroll.requestLayout() }
            start()
        }
    }

    /** The shell tells the rail about the current window so [toggleCollapse] can animate to the right width. */
    var lastState: LayoutState? = null
}
