package io.github.mackweb.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.ScrollView
import android.widget.EditText
import android.widget.Switch
import android.widget.ProgressBar
import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.view.inputmethod.EditorInfo
import io.github.mackweb.browser.engine.BookmarkIO
import io.github.mackweb.browser.engine.HistoryLogic
import io.github.mackweb.browser.userscripts.UserscriptStore
import io.github.mackweb.browser.screenshare.MackDexPresence
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.TabGroupLogic
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsRequestFilter


/** One page of the sidebar. The sidebar draws the header, tab row and search field; the panel fills the body. */
interface SidebarPanel {
    val id: String
    val label: String
    val icon: String
    /** Hint for the search field, or null when the panel has none. */
    val searchHint: String?
    fun render(body: LinearLayout, query: String)
}

/** What panels may do to the rest of the browser. */
class PanelEnv(
    val context: Context, val theme: ChromeTheme, val model: TabsModel, val ui: Handler,
    val store: () -> BrowserStore, val host: BrowserHost,
    val toast: (String) -> Unit, val loadInCurrent: (String) -> Unit, val openTab: (String) -> Unit,
    val refreshToolbar: () -> Unit, val sidebar: () -> Sidebar,
)

/** Small building blocks shared by the panels. */
class PanelKit(val env: PanelEnv) {
    val context get() = env.context
    val kit get() = env.theme.kit
    fun dp(v: Int) = context.dpPx(v)

    fun matches(query: String, vararg fields: String) = query.isEmpty() || fields.any { it.contains(query, true) }

    fun emptyState(body: LinearLayout, icon: String, title: String, text: String) = body.addView(kit.empty(icon, title, text))

    fun <T> listCard(body: LinearLayout, items: List<T>, row: (T) -> View) {
        val card = kit.card()
        items.forEachIndexed { i, it -> if (i > 0) card.addView(kit.hairline(52)); card.addView(row(it)) }
        body.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun iconButton(icon: String, desc: String, size: Int = 48, tint: Int = kit.mute, onClick: () -> Unit) = kit.icon(icon, tint, 16).apply {
        contentDescription = desc; ((size - 16) / 2).let { setPadding(dp(it), dp(it), dp(it), dp(it)) }; background = kit.ripple(null, dp(18)); isClickable = true; isFocusable = true; announceAs()
        layoutParams = LayoutParams(dp(size), dp(size)); setOnClickListener { onClick() }
    }

    /** The site icon when a tab of that site has one, else a coloured letter. */
    fun siteBadge(url: String, size: Int = 28): View {
        val h = ShieldsRequestFilter.hostOf(url).orEmpty()
        return kit.siteIcon(h.ifEmpty { url }, size, plate = true)
    }

    fun pageRow(title: String, url: String, removeLabel: String?, onRemove: (() -> Unit)?): View {
        val trailing = if (removeLabel != null) iconButton("close", removeLabel, 48) { onRemove?.invoke() } else null
        return kit.row(siteBadge(url), title.ifBlank { url }, ShieldsRequestFilter.hostOf(url) ?: url, trailing) { env.loadInCurrent(url); env.sidebar().hide() }
    }
}

/**
 * The sidebar: header, a row of page buttons, a search field and a scrolling body. Each page is a [SidebarPanel], so adding one
 * means adding a class and listing it in [BrowserComponent], not editing this one.
 */
class Sidebar(private val context: Context, private val theme: ChromeTheme, private val panels: List<SidebarPanel>, private val pageMode: Boolean = false) {
    private val kit get() = theme.kit
    private companion object { const val TYPING_PAUSE_MS = 200L }
    private fun dp(v: Int) = context.dpPx(v)
    val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; isVisible = pageMode; elevation = if (pageMode) 0f else dp(8).toFloat(); if (!pageMode) accessibilityPaneTitle = context.getString(R.string.sidebar) }
    /** Page mode (an internal tab): the title, search field and list share one centred, scrolling column. */
    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val tabsRow = LinearLayout(context)
    private val searchHost = FrameLayout(context)
    private val scroll = ScrollView(context)
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var current: SidebarPanel = panels.firstOrNull { it.id == "bookmarks" } ?: panels.first()
    private var last: SidebarPanel = current
    private var query = ""
    val isVisible get() = root.isVisible
    val isShowing: (String) -> Boolean get() = { id -> (if (pageMode) root.isShown else root.isVisible) && current.id == id }

    fun hide() { if (!pageMode) root.isVisible = false }

    fun show(id: String) {
        val p = panels.firstOrNull { it.id == id } ?: return
        if (p !== current) query = ""
        current = p; last = p
        root.isVisible = true
        render()
    }

    fun toggle() { if (root.isVisible) hide() else show(last.id) }

    /** Rebuilds header, tab row and body in the current theme. */
    fun restyle() {
        if (pageMode) { restylePage(); return }
        root.removeAllViews()
        root.accessibilityPaneTitle = context.getString(R.string.sidebar)
        root.setBackgroundColor(kit.canvas)
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(dp(16), dp(10), dp(6), dp(4)); setBackgroundColor(kit.surfaceChrome) }
        header.addView(kit.text(context.getString(R.string.sidebar), 17f, kit.ink, true).apply { isAccessibilityHeading = true }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(kit.icon("close", kit.mute, 16).apply {
            contentDescription = context.getString(R.string.close_sidebar); setPadding(dp(16), dp(16), dp(16), dp(16)); background = kit.ripple(null, dp(18)); isClickable = true; isFocusable = true; announceAs()
            layoutParams = LayoutParams(dp(48), dp(48)); setOnClickListener { hide() }
        })
        root.addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        tabsRow.removeAllViews(); tabsRow.setBackgroundColor(kit.surfaceChrome); tabsRow.setPadding(dp(6), 0, dp(6), dp(6))
        for (p in panels) {
            val name = kit.text(p.label, 11f, kit.mute, false, 1).apply { gravity = Gravity.CENTER; setPadding(0, dp(3), 0, 0) }
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; tag = p; contentDescription = p.label; setPadding(dp(2), dp(7), dp(2), dp(6))
                addView(kit.icon(p.icon, kit.mute, 20)); addView(name)
                setOnClickListener { query = ""; show(p.id) }
                minimumHeight = dp(48)
                announceAs(selected = { p === current })
            }
            // Widths in proportion to the labels: equal cells cut "Bookmarks" while the others had room to spare.
            tabsRow.addView(cell, LayoutParams(0, LayoutParams.WRAP_CONTENT, maxOf(name.paint.measureText(p.label) + dp(8), dp(48).toFloat())))
        }
        root.addView(tabsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        root.addView(kit.hairline(), LayoutParams(LayoutParams.MATCH_PARENT, 1))
        searchHost.removeAllViews(); searchHost.tag = null
        root.addView(searchHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        (body.parent as? ViewGroup)?.removeView(body)
        scroll.removeAllViews(); scroll.addView(body)
        body.setPadding(dp(12), dp(6), dp(12), dp(16))
        root.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        if (root.isVisible) render()
    }

    private fun restylePage() {
        root.removeAllViews(); column.removeAllViews()
        root.setBackgroundColor(kit.canvas)
        column.setPadding(dp(20), dp(24), dp(20), dp(32))
        column.addView(kit.text(current.label, 24f, kit.ink, true).apply { setPaddingRelative(dp(4), 0, 0, dp(8)); isAccessibilityHeading = true })
        searchHost.removeAllViews(); searchHost.tag = null
        column.addView(searchHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        (body.parent as? ViewGroup)?.removeView(body)
        body.setPadding(0, dp(6), 0, 0)
        column.addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        scroll.removeAllViews()
        scroll.addView(column, FrameLayout.LayoutParams(dp(760), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
        (scroll.parent as? ViewGroup)?.removeView(scroll)
        root.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        // The column is as wide as the window allows, up to 760 dp: measured, not a breakpoint.
        root.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
            val w = minOf(dp(760), r - l); val lp = column.layoutParams as? FrameLayout.LayoutParams
            if (lp != null && lp.width != w && w > 0) { lp.width = w; column.layoutParams = lp }
        }
        render()
    }

    /** Re-renders the visible page (after data changed). Cheap when the sidebar is closed. */
    fun render() {
        if (!pageMode && !root.isVisible) return
        if (pageMode) {
            val hint = current.searchHint
            if (hint == null) { searchHost.removeAllViews(); searchHost.tag = null }
            else if (searchHost.childCount == 0 || searchHost.tag !== current) {
                searchHost.removeAllViews(); searchHost.tag = current; searchHost.setPadding(0, dp(6), 0, dp(4))
                searchHost.addView(kit.searchField(hint, ::search).also { sf -> (sf.getChildAt(1) as? EditText)?.setText(query) }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(48)))
            }
            renderBody(); return
        }
        for (i in 0 until tabsRow.childCount) {
            val c = tabsRow.getChildAt(i) as LinearLayout; val on = c.tag === current; val p = c.tag as SidebarPanel
            c.background = kit.ripple(if (on) kit.shape(kit.accentSoft, kit.radius) else null)
            (c.getChildAt(0) as ImageView).setImageDrawable(Icons.get(p.icon, if (on) kit.accent else kit.mute))
            (c.getChildAt(1) as TextView).setTextColor(if (on) kit.accent else kit.mute)
        }
        val hint = current.searchHint
        if (hint == null) { searchHost.removeAllViews(); searchHost.tag = null }
        else if (searchHost.childCount == 0 || searchHost.tag !== current) {
            searchHost.removeAllViews(); searchHost.tag = current
            searchHost.setPadding(dp(12), dp(10), dp(12), dp(4))
            searchHost.addView(kit.searchField(hint, ::search).also { sf -> (sf.getChildAt(1) as? EditText)?.setText(query) }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(48)))
        }
        renderBody()
    }

    fun renderBody() { body.removeCallbacks(redraw); body.removeAllViews(); current.render(body, query) }

    private val redraw = Runnable { renderBody() }

    /** Drawn once the typing pauses: redrawing the rows for every letter held up the keyboard until letters were lost. */
    private fun search(typed: String) {
        if (typed.trim() == query) return
        query = typed.trim()
        body.removeCallbacks(redraw); body.postDelayed(redraw, TYPING_PAUSE_MS)
    }
}
