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
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.TabGroupLogic
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsRequestFilter


/** The full-screen tab grid (touch chrome, and Ctrl+Shift+A on desktop): live thumbnails, close buttons, new tab. */
class TabSwitcher(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val chips: TabChips,
    private val thumbs: Thumbnails, private val actions: TabActions, private val contentWidth: () -> Int,
) {
    private val kit get() = theme.kit
    private val style get() = theme.style
    private fun dp(v: Int) = context.dpPx(v)
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(10), dp(10), dp(10)) }
    private val scroll = android.widget.ScrollView(context).apply { addView(body) }
    val root = FrameLayout(context).apply { isVisible = false; addView(scroll, FrameLayout.LayoutParams(-1, -1)); elevation = dp(6).toFloat() }
    /** The phone card grid; used instead of the desktop grid while [touchMode] is true. Set once by the composition root. */
    var mobile: MobileTabGrid? = null
        set(v) { field = v; if (v != null) root.addView(v.view, FrameLayout.LayoutParams(-1, -1)) }
    var touchMode: () -> Boolean = { false }
    val isVisible get() = root.isVisible

    fun restyle() { root.setBackgroundColor(kit.surfaceCanvas); mobile?.restyle(); if (root.isVisible) render() }

    private var shownMobile = false
    /**
     * The tabs changed, or the window did, while the switcher is open. Turning the device swaps the phone switcher and the desktop grid;
     * otherwise the phone's list follows the change row by row.
     */
    fun tabsChanged() {
        if (!root.isVisible) return
        val m = mobile
        if ((m != null && touchMode()) != shownMobile) render() else if (shownMobile) m?.tabsChanged()
    }
    /** One tab started or finished loading. */
    fun tabChanged(tab: EngineTab) { if (root.isVisible && shownMobile) mobile?.tabChanged(tab) }
    /** Esc or Back: a row being dragged in the phone's list goes back, or its filter is cleared, before the switcher closes. */
    fun onEscape(): Boolean = root.isVisible && shownMobile && mobile?.onEscape() == true
    fun hide() { if (root.isVisible) mobile?.closed(); root.isVisible = false }

    /** Opens or closes the grid. [onShow] runs first when opening (the shell hides the sidebar). */
    fun toggle(onShow: () -> Unit) {
        if (root.isVisible) { hide(); return }
        onShow()
        val c = model.current
        val show = { root.isVisible = true; render() }
        if (c != null) thumbs.captureThumb(c, show) else show()
    }

    fun render() {
        val m = mobile
        shownMobile = m != null && touchMode()
        if (m != null && shownMobile) { scroll.isVisible = false; m.view.isVisible = true; m.render(); return }
        m?.view?.isVisible = false; scroll.isVisible = true
        body.removeAllViews()
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        fun chip(label: String, onClick: () -> Unit) = Button(context).apply {
            text = label; isAllCaps = false; textSize = 13f; setOnClickListener { onClick() }
        }
        bar.addView(chip("+ New tab") { actions.open(null) }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(6) })
        bar.addView(chip("+ Private") { actions.open(null, private = true) }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(6) })
        bar.addView(chips.groupChip(), LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)))
        bar.addView(View(context), LayoutParams(0, 1, 1f))
        bar.addView(chip("Done") { hide() }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)))
        body.addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val cols = (contentWidth() / dp(170)).coerceIn(2, 6)
        val cardW = (contentWidth() - dp(20) - dp(8) * cols) / cols
        val grid = GridLayout(context).apply { columnCount = cols }
        for (tab in model.visible()) {
            val sel = tab === model.current
            val priv = tab.isPrivate
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(if (priv) style.privateStripBg else kit.surfaceCard); setStroke(if (sel) dp(2) else 1, if (sel) style.accent else kit.line) }
                elevation = dp(if (sel) 3 else 1).toFloat()
                setOnClickListener { actions.select(tab) }
            }
            val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(chips.faviconView(tab, 18), LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            top.addView(TextView(context).apply {
                text = chips.tabLabel(tab); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 13f; setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (priv) style.privateTabText else kit.ink)
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            model.workspaces[tab.id]?.let { g -> top.addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Workspaces.COLORS[g]?.let { Color.parseColor(it) } ?: kit.ink) } }, LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(4) }) }
            top.addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_close); background = pressFeedback(context); contentDescription = "Close tab"; setPadding(dp(7), dp(7), dp(7), dp(7))
                setColorFilter(if (priv) style.privateTabText else kit.mute)
                setOnClickListener { actions.close(tab); if (root.isVisible) render() }
            }, LayoutParams(dp(30), dp(30)))
            card.addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            val thumb = thumbs.thumbFor(tab)
            val tv = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                if (thumb != null) setImageBitmap(thumb)
                else setImageDrawable(GradientDrawable().apply { setColor(if (priv) style.privateStripBg else kit.surfacePill) })
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(9).toFloat()) } }
                clipToOutline = true
                if (tab.isSleeping && thumb != null) alpha = .55f
            }
            val holder = FrameLayout(context)
            holder.addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            if (thumb == null || tab.isSleeping) holder.addView(TextView(context).apply {
                text = if (tab.isSleeping) "\uD83D\uDCA4 Sleeping" else (if (chips.hidden(tab)) "Locked" else ShieldsRequestFilter.hostOf(tab.url) ?: io.github.mackweb.browser.engine.HomePageTarget.TITLE); gravity = Gravity.CENTER; textSize = 12f
                setTextColor(if (priv) style.privateTabText else kit.faint)
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            card.addView(holder, LayoutParams(LayoutParams.MATCH_PARENT, (cardW * 0.62f).toInt()).apply { topMargin = dp(8) })
            card.addView(TextView(context).apply {
                text = if (chips.hidden(tab)) "Locked" else ShieldsRequestFilter.hostOf(tab.url) ?: io.github.mackweb.browser.engine.HomePageTarget.TITLE; textSize = 11f; maxLines = 1; setTextColor(if (priv) style.privateTabText else kit.faint); setPadding(dp(2), dp(6), 0, 0)
            })
            grid.addView(card, GridLayout.LayoutParams().apply { width = cardW; height = ViewGroup.LayoutParams.WRAP_CONTENT; setMargins(dp(4), dp(8), dp(4), dp(4)) })
        }
        body.addView(grid)
    }
}
