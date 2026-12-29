package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.view.ViewCompat
import io.github.mackweb.browser.engine.BookmarksBarBudget
import io.github.mackweb.browser.engine.SavedGroups

/** Where saved tab groups are seen outside the tab strip: chips at the start of the bookmarks bar, and rows for the closed ones. */

/** Every saved group as an outlined chip in its colour, filled lightly while it is open. A tap opens or goes to it; a long press has its menu. */
class BookmarksBarGroups(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val chips: TabChips, private val actions: TabActions,
) {
    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)
    val view = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun groups() = model.groups.all().filter { !it.privateOnly }

    /** Changes whenever a chip would look or read differently. */
    fun signature(): Any = groups().map { listOf(it.id, it.name, it.color, model.groups.count(it.id), it.saved.size) }

    /** Fills the row with the chips that fit in [maxWidth], the rest behind a "+N" chip. Returns the width taken, 0 with no groups. */
    fun fill(maxWidth: Int): Int {
        view.removeAllViews()
        val all = groups()
        view.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        if (all.isEmpty()) return 0
        val gap = dp(4)
        val made = all.map(::chip)
        val widths = made.map { measured(it) }
        val overflowWidth = measured(overflow(all))
        val n = BookmarksBarBudget.visibleCount(widths, maxWidth, overflowWidth, gap)
        var used = 0
        fun add(v: View, w: Int) { view.addView(v, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply { marginEnd = gap }); used += w + gap }
        for (i in 0 until n) add(made[i], widths[i])
        if (n < all.size) add(overflow(all.drop(n)), overflowWidth)
        // A hairline between the groups and the bookmarks.
        view.addView(View(context).apply { setBackgroundColor(kit.line) }, LayoutParams(dp(1), dp(20)).apply { marginEnd = gap * 2 })
        return used + dp(1) + gap * 2
    }

    private fun measured(v: View): Int { v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED); return v.measuredWidth }

    /** A 48 dp target around a 26 dp pill. */
    private fun pill(label: String, stroke: Int, fill: Int) = TextView(context).apply {
        text = label; textSize = 12f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER; setTextColor(kit.ink); maxWidth = dp(128); minWidth = dp(48); isClickable = true; isFocusable = true
        setPaddingRelative(dp(10), 0, dp(10), 0)
        insetBackground(kit.ripple(GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(fill); setStroke(dp(2), stroke) }, dp(8)), dp(11))
        announceAs()
    }

    private fun chip(g: TabGroups.Group): View {
        val col = model.groups.color(g)
        val open = model.groups.count(g.id)
        return pill(g.name, col, if (open > 0) (col and 0x00FFFFFF) or (0x33 shl 24) else 0).apply {
            contentDescription = context.groupWords(g.name, open, g.saved.size); tooltipText = contentDescription
            setOnClickListener { actions.openGroup(g.id) }
            setOnLongClickListener { chips.groupMenu(g, this); true }
            setOnContextClickListener { chips.groupMenu(g, this); true }
        }
    }

    private fun overflow(rest: List<TabGroups.Group>): View = pill("+${rest.size}", kit.line, 0).apply {
        contentDescription = context.resources.getQuantityString(R.plurals.more_groups, rest.size, rest.size)
        setOnClickListener { anchor ->
            PopupMenu(context, anchor).apply {
                rest.forEach { g -> menu.add(0, g.id, 0, g.name) }
                setOnMenuItemClickListener { actions.openGroup(it.itemId); true }
            }.show()
        }
    }
}

/** The closed groups, under the tabs in the side panel and the phone's list: a hollow square in the group's colour, its name and its pages. */
class ClosedGroupRows(private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val chips: TabChips) {
    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)
    private var sig: Any? = null
    private var views: List<View> = emptyList()

    fun closed(): List<TabGroups.Group> = model.groups.all().filter { !it.privateOnly && model.groups.count(it.id) == 0 }

    /** The heading and one row each; the same views until something on them changes, so focus stays put. */
    fun views(compact: Boolean, onOpen: (Int) -> Unit): List<View> {
        val list = closed()
        val now = listOf(compact, kit.ink, kit.dark, list.map { listOf(it.id, it.name, it.color, it.saved.size) })
        if (now == sig) return views
        sig = now
        val heading = if (compact || list.isEmpty()) emptyList<View>() else listOf(kit.text(context.getString(R.string.saved_groups_word), 11f, kit.faint, bold = true).apply {
            setPaddingRelative(dp(6), dp(8), dp(6), dp(4)); ViewCompat.setAccessibilityHeading(this, true)
        })
        views = heading + list.map { row(it, compact, onOpen) }
        return views
    }

    fun row(g: TabGroups.Group, compact: Boolean, onOpen: (Int) -> Unit): View = LinearLayout(context).apply {
        gravity = if (compact) Gravity.CENTER else Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true
        setPaddingRelative(if (compact) 0 else dp(6), 0, if (compact) 0 else dp(6), 0)
        background = kit.ripple(null, dp(10))
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(48))
        addView(View(context).apply { background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setStroke(dp(2), model.groups.color(g)) } }, LayoutParams(dp(12), dp(12)))
        if (!compact) {
            addView(kit.text(g.name, 13f, kit.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(9) })
            addView(kit.text(g.saved.size.toString(), 11.5f, kit.mute, bold = true), LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(5); marginEnd = dp(5) })
        }
        contentDescription = context.getString(R.string.group_then_open, context.groupWords(g.name, 0, g.saved.size))
        tooltipText = if (compact) g.name else null
        announceAs()
        setOnClickListener { onOpen(g.id) }
        setOnLongClickListener { chips.groupMenu(g, this); true }
        setOnContextClickListener { chips.groupMenu(g, this); true }
    }
}

/** The mark of a grouped tab on a card of the tab overview. */
fun groupDot(context: Context, color: Int, name: String): View = View(context).apply {
    background = GradientDrawable().apply { cornerRadius = context.dpPx(3).toFloat(); setColor(color) }
    contentDescription = context.getString(R.string.in_tab_group, name)
}
