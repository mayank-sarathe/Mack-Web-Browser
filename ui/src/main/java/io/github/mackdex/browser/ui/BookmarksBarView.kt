package io.github.mackdex.browser.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackdex.browser.engine.BookmarksBarBudget
import io.github.mackdex.browser.shields.ShieldsRequestFilter

/** What the bookmarks bar asks of the browser. */
interface BookmarksBarActions {
    fun openHere(url: String)
    fun openInNewTab(url: String)
    /** The finger or button went down on a bookmark (before the click): a chance to warm its connection. */
    fun pressed(url: String) {}
    fun allBookmarks()
    fun rename(url: String, title: String)
    fun remove(url: String)
}

/**
 * The bookmarks bar under the toolbar (desktop chrome): compact chips (icon + shortened title) for the active profile's bookmarks,
 * a `»` chevron with a popover for the ones that do not fit, and an All Bookmarks button on the right. How many chips fit is measured from
 * the real chip widths and the real bar width ([BookmarksBarBudget]); there is no fixed width cut-off.
 */
class BookmarksBarView(
    private val context: Context, private val theme: ChromeTheme, private val store: () -> BrowserStore,
    private val actions: BookmarksBarActions,
) {
    private val kit get() = theme.kit
    private val style get() = theme.style
    private fun dp(v: Int) = context.dpPx(v)

    private val chipRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val allButton = TextView(context)
    private val line = View(context)
    private val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0) }
    val view = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    private var sig = 0
    private var popup: PopupWindow? = null

    init {
        row.addView(chipRow, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        row.addView(allButton, LayoutParams(LayoutParams.WRAP_CONTENT, dp(28)).apply { marginStart = dp(8) })
        view.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, dp(36)))
        view.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, 1))
        view.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) view.post { refresh(true) } }
    }

    private fun skin() {
        view.setBackgroundColor(style.toolbarBg2)
        line.setBackgroundColor(kit.line)
        allButton.apply {
            text = "All Bookmarks"; textSize = 12.5f; setTextColor(kit.ink); gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(10), 0)
            contentDescription = "All Bookmarks"; isClickable = true; isFocusable = true
            setCompoundDrawablesRelativeWithIntrinsicBounds(Icons.get("star", kit.mute).also { it.setBounds(0, 0, dp(16), dp(16)) }, null, null, null); compoundDrawablePadding = dp(6)
            background = kit.ripple(null, dp(8)); setOnClickListener { actions.allBookmarks() }
        }
    }

    /** Rebuilds the chips when the bookmarks, the bar width or the look changed. */
    fun refresh(force: Boolean) {
        val list = store().bookmarks().take(MAX)
        val s = list.hashCode() * 31 + view.width * 7 + kit.accent + (if (kit.dark) 1 else 0)
        if (!force && s == sig) return
        sig = s
        skin()
        chipRow.removeAllViews()
        if (view.width == 0) return
        if (list.isEmpty()) { chipRow.addView(kit.text("Bookmarks you save show up here. Press Ctrl+D on a page.", 12f, kit.faint).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END }); return }
        val chips = list.map { chip(it) }
        val widths = chips.map { c -> c.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED); c.measuredWidth }
        allButton.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val avail = view.width - row.paddingLeft - row.paddingRight - allButton.measuredWidth - dp(8)
        val gap = dp(4)
        val chevron = chevron(list, 0)
        chevron.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val n = BookmarksBarBudget.visibleCount(widths, avail, chevron.measuredWidth, gap)
        for (i in 0 until n) chipRow.addView(chips[i], LayoutParams(LayoutParams.WRAP_CONTENT, dp(28)).apply { if (i > 0) marginStart = gap })
        if (n < list.size) chipRow.addView(chevron(list, n), LayoutParams(LayoutParams.WRAP_CONTENT, dp(28)).apply { if (n > 0) marginStart = gap })
    }

    /** Number of chips shown right now and how many overflowed, for the layout readout and tests on the device. */
    val shownCount: Int get() = (0 until chipRow.childCount).count { chipRow.getChildAt(it).tag is BrowserStore.Entry }
    val hasOverflow: Boolean get() = (0 until chipRow.childCount).any { chipRow.getChildAt(it).tag == OVERFLOW }

    private fun chip(e: BrowserStore.Entry): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(10), 0); tag = e
        val host = ShieldsRequestFilter.hostOf(e.url).orEmpty()
        addView(icon(e.url, host), LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) })
        addView(TextView(context).apply { text = e.title.ifBlank { host.ifEmpty { e.url } }; textSize = 12.5f; setTextColor(kit.ink); setSingleLine(); ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(150) })
        contentDescription = e.title; tooltipText = e.title.ifBlank { e.url } + "\n" + e.url
        background = kit.ripple(null, dp(8)); isClickable = true; isFocusable = true
        setOnClickListener { actions.openHere(e.url) }
        setOnTouchListener { _, ev -> if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) actions.pressed(e.url); false }
        setOnLongClickListener { chipMenu(it, e); true }
        setOnContextClickListener { chipMenu(it, e); true }
        // Hover on a mouse or trackpad: a soft accent fill, like the other toolbar buttons.
        setOnHoverListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER -> v.background = kit.ripple(kit.shape(kit.accentSoft, dp(8)), dp(8))
                MotionEvent.ACTION_HOVER_EXIT -> v.background = kit.ripple(null, dp(8))
            }
            false
        }
    }

    private fun icon(url: String, host: String): View {
        return kit.siteIcon(host.ifEmpty { url }, 16)
    }

    private fun chevron(all: List<BrowserStore.Entry>, from: Int): View = TextView(context).apply {
        text = "\u00BB"; textSize = 16f; setTextColor(kit.ink); gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(10), dp(2)); tag = OVERFLOW
        contentDescription = "More bookmarks"; tooltipText = "More bookmarks"; isClickable = true; isFocusable = true; background = kit.ripple(null, dp(8))
        setOnClickListener { overflowPopover(it, all.drop(from)) }
    }

    private fun overflowPopover(anchor: View, rest: List<BrowserStore.Entry>) {
        popup?.dismiss()
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        lateinit var pw: PopupWindow
        rest.forEach { e ->
            val host = ShieldsRequestFilter.hostOf(e.url).orEmpty()
            col.addView(kit.row(icon(e.url, host).also { it.layoutParams = LayoutParams(dp(20), dp(20)) }, e.title.ifBlank { host.ifEmpty { e.url } }, host) { pw.dismiss(); actions.openHere(e.url) }.apply {
                setOnLongClickListener { chipMenu(this, e); true }; setOnContextClickListener { chipMenu(this, e); true }
            })
        }
        val scroll = ScrollView(context).apply { addView(col) }
        pw = PopupWindow(scroll, dp(320), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(GradientDrawable().apply { setColor(kit.surfacePopover); cornerRadius = kit.popRadius.toFloat(); setStroke(1, kit.line) })
            elevation = dp(10).toFloat(); isOutsideTouchable = true
        }
        val maxH = (view.rootView.height * 0.6f).toInt()
        pw.height = maxH.coerceAtLeast(dp(120))
        col.measure(View.MeasureSpec.makeMeasureSpec(dp(320), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        if (col.measuredHeight + dp(12) < maxH) pw.height = ViewGroup.LayoutParams.WRAP_CONTENT
        popup = pw
        pw.showAsDropDown(anchor, -(dp(320) - anchor.width).coerceAtLeast(0), dp(4))
    }

    private fun chipMenu(anchor: View, e: BrowserStore.Entry) {
        PopupMenu(context, anchor).apply {
            menu.add(0, 1, 0, "Open in new tab"); menu.add(0, 2, 1, "Edit\u2026"); menu.add(0, 3, 2, "Remove")
            setOnMenuItemClickListener { m ->
                when (m.itemId) { 1 -> actions.openInNewTab(e.url); 2 -> actions.rename(e.url, e.title); 3 -> actions.remove(e.url) }
                true
            }
        }.show()
    }

    fun dismiss() { popup?.dismiss() }

    private companion object { const val MAX = 80; const val OVERFLOW = "overflow" }
}
