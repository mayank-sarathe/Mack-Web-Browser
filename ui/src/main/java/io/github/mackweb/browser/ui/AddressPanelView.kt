package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.AddressPanel
import io.github.mackweb.browser.engine.UrlPolicy

/**
 * The panel by a focused address bar that has not been typed in (see [AddressPanel]). It lives in the page area, so the bars and the
 * keyboard size it, and sits next to the address bar whether that is at the top or the bottom. The focus stays in the address bar:
 * nothing here takes it, and the arrow keys move a highlight as they do in the suggestions.
 */
class AddressPanelView(private val context: Context, private val theme: ChromeTheme, private val actions: Actions) {
    interface Actions {
        fun share(page: AddressPanel.CurrentPage)
        fun copy(page: AddressPanel.CurrentPage)
        fun edit(page: AddressPanel.CurrentPage)
        fun open(site: AddressPanel.Site)
        /** Reads the clipboard: called only when the user taps to see what was copied. */
        fun copiedText(): String?
        fun openCopied(text: String)
        /** A tap beside the panel. */
        fun dismiss()
    }

    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)

    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(6), dp(4), dp(6)) }
    private val card = CappedScroll(context).apply {
        addView(column); isFocusable = false; clipToOutline = true; outlineProvider = ViewOutlineProvider.BACKGROUND; elevation = dp(8).toFloat()
    }
    private val scrim = View(context).apply {
        setBackgroundColor(0x66000000); contentDescription = context.getString(R.string.close_word); setOnClickListener { actions.dismiss() }; isFocusable = false; announceAs()
    }
    val root = FrameLayout(context).apply {
        isVisible = false
        addView(scrim, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
    }

    private var anchor: View? = null
    private var anchorStartInset = 0
    private var content: AddressPanel.Content? = null
    private var favicon: Bitmap? = null
    private var cachedIcons = false
    /** What was copied, once the user asked to see it. Held only while the panel is up. */
    private var revealed: String? = null
    private var items: List<Pair<View, android.graphics.drawable.Drawable?>> = emptyList()
    private var selected = -1

    val showing get() = root.isVisible
    val hasSelection get() = showing && selected >= 0

    init {
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) root.post { place() } }
    }

    /**
     * [cachedIconsOnly]: a private tab or a Guest, where drawing the panel must not fetch a site icon. [pageIcon] is the icon the
     * page in front reported.
     */
    /** [startInset] is the part of [by] before its drawn pill, which a panel narrower than the window leaves clear too. */
    fun show(next: AddressPanel.Content, by: View, pageIcon: Bitmap?, cachedIconsOnly: Boolean, startInset: Int = 0) {
        anchorStartInset = startInset
        if (next.isEmpty) { hide(); return }
        anchor = by
        if (next != content || pageIcon !== favicon || cachedIconsOnly != cachedIcons) {
            if (next.clip == null || next.clipStamp != content?.clipStamp) revealed = null
            content = next; favicon = pageIcon; cachedIcons = cachedIconsOnly
            build()
        }
        place()
        root.isVisible = true
    }

    fun hide() {
        if (content == null && !root.isVisible) return
        root.isVisible = false
        content = null; favicon = null; revealed = null; selected = -1; items = emptyList()
        column.removeAllViews()
    }

    /** After a theme change: drawn again from the new colours the next time it is shown. */
    fun restyle() {
        card.background = kit.popover()
        if (content != null) build()
    }

    /** Arrow keys: the next or previous thing that can be tapped, around the ends. */
    fun move(step: Int) {
        if (items.isEmpty()) return
        selected = if (selected < 0) (if (step > 0) 0 else items.lastIndex) else (selected + step).mod(items.size)
        paintSelection()
        items[selected].first.let {
            it.requestRectangleOnScreen(Rect(0, 0, it.width, it.height), true)
            // Focus stays in the address field, so a screen reader is told what Enter would now press.
            it.contentDescription?.let { name -> root.announceForAccessibility(name) }
        }
    }

    /** Enter with something highlighted taps it. False when nothing is. */
    fun activate(): Boolean {
        val view = items.getOrNull(selected)?.first?.takeIf { showing } ?: return false
        view.performClick(); return true
    }

    private fun paintSelection() {
        items.forEachIndexed { i, (view, plain) ->
            view.isSelected = i == selected
            view.background = if (i == selected) kit.shape(kit.accentSoft, dp(12)) else plain
        }
    }

    private fun build() {
        val c = content ?: return
        column.removeAllViews()
        val taps = ArrayList<View>()
        c.page?.let { column.addView(pageRow(it, taps)) }
        c.clip?.let { column.addView(clipRow(it, taps)) }
        if (c.sites.isNotEmpty()) column.addView(siteRow(c.sites, taps))
        items = taps.map { it to it.background }
        if (selected >= items.size) selected = -1
        paintSelection()
    }

    private fun pageRow(page: AddressPanel.CurrentPage, taps: MutableList<View>): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(dp(12), dp(4), 0, dp(4)); minimumHeight = dp(56)
        val icon = favicon?.let { bmp -> ImageView(context).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_CENTER } } ?: siteIcon(UrlPolicy.hostOf(page.url), 28)
        addView(icon, LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(12) })
        val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        words.addView(kit.text(page.title, 14f, kit.ink, false, 1))
        words.addView(kit.text(page.url, 12f, kit.mute, false, 1))
        addView(words, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        listOf(
            Triple("share", context.getString(R.string.share_this_page)) { actions.share(page) },
            Triple("copy", context.getString(R.string.copy_link)) { actions.copy(page) },
            Triple("pencil", context.getString(R.string.edit_address)) { actions.edit(page) },
        ).forEach { (glyph, label, tap) ->
            val button = ImageView(context).apply {
                setImageDrawable(Icons.get(glyph, kit.ink)); contentDescription = label; tooltipText = label
                setPadding(dp(13), dp(13), dp(13), dp(13)); background = pressFeedback(context)
                setOnClickListener { tap() }; isFocusable = false
            }
            taps += button
            addView(button, LayoutParams(dp(48), dp(48)))
        }
    }

    private fun clipRow(clip: AddressPanel.Clip, taps: MutableList<View>): View {
        val text = revealed
        val words = when { text == null -> context.getString(R.string.tap_to_show); text.isEmpty() -> context.getString(R.string.nothing_to_show); else -> text }
        val open = if (text.isNullOrEmpty()) null else kit.badge(context.getString(R.string.open), kit.accent, kit.accentSoft)
        return kit.row(kit.icon("copy", kit.mute, 20), clip.words(context), words, open) {
            val now = revealed
            if (now == null) {
                revealed = actions.copiedText().orEmpty().take(MAX_CLIP); build()
                root.announceForAccessibility(revealed.orEmpty().ifEmpty { context.getString(R.string.nothing_to_show) })
            }
            else if (now.isNotEmpty()) actions.openCopied(now)
        }.apply { minimumHeight = dp(56); isFocusable = false; contentDescription = "${clip.words(context)}. $words"; taps += this }
    }

    private fun siteRow(sites: List<AddressPanel.Site>, taps: MutableList<View>): View {
        val tiles = LinearLayout(context)
        sites.forEach { site ->
            val tile = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(4), dp(10), dp(4), dp(8)); minimumHeight = dp(76)
                addView(siteIcon(UrlPolicy.hostOf(site.url), 36), LayoutParams(dp(36), dp(36)))
                addView(kit.text(site.title, 11.5f, kit.mute, false, 1).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                contentDescription = context.getString(R.string.open_named, site.title); background = kit.ripple(null)
                setOnClickListener { actions.open(site) }; isFocusable = false
            }
            taps += tile
            tiles.addView(tile, LayoutParams(dp(76), ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; isFocusable = false; addView(tiles) }
    }

    /** The saved or fetched icon of [host]; with cached icons only, what is already saved, else a letter. */
    private fun siteIcon(host: String, sizeDp: Int): View {
        if (!cachedIcons) return kit.siteIcon(host, sizeDp)
        val saved = FaviconStore.shared?.bitmap(host.removePrefix("www.")) ?: return kit.letterBadge(host.removePrefix("www."), sizeDp)
        return ImageView(context).apply { setImageBitmap(saved); scaleType = ImageView.ScaleType.FIT_CENTER }
    }

    /** Under an address bar at the top, over one at the bottom; full width on a phone, along the bar on a wide window. */
    private fun place() {
        val by = anchor ?: return
        val area = root.parent as? View ?: return
        val margin = dp(8)
        if (area.width <= margin * 2) return
        val barAt = IntArray(2).also { by.getLocationInWindow(it) }
        val areaAt = IntArray(2).also { area.getLocationInWindow(it) }
        val wide = area.width >= dp(600)
        val barStart = barAt[0] + if (by.layoutDirection == View.LAYOUT_DIRECTION_RTL) 0 else anchorStartInset
        val width = if (wide) minOf(maxOf(by.width - anchorStartInset, dp(420)), area.width - margin * 2) else area.width - margin * 2
        val left = if (wide) (barStart - areaAt[0]).coerceIn(margin, area.width - width - margin) else margin
        @android.annotation.SuppressLint("RtlHardcoded") // the margin is measured from the left of the window
        val gravity = (if (barAt[1] < areaAt[1] + area.height / 2) Gravity.TOP else Gravity.BOTTOM) or Gravity.LEFT
        val lp = card.layoutParams as FrameLayout.LayoutParams
        if (lp.width == width && lp.leftMargin == left && lp.gravity == gravity && lp.topMargin == margin) return
        lp.width = width; lp.leftMargin = left; lp.topMargin = margin; lp.bottomMargin = margin; lp.gravity = gravity
        card.layoutParams = lp
    }

    private companion object {
        const val MAX_CLIP = 2000
    }
}
