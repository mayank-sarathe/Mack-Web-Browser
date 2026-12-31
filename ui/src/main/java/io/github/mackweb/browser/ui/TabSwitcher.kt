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
    val root = FrameLayout(context).apply { isVisible = false; accessibilityPaneTitle = context.getString(R.string.tabs); addView(scroll, FrameLayout.LayoutParams(-1, -1)); elevation = dp(6).toFloat() }
    private val pictures = CardPictures(scroll, thumbs::loadThumb)
    private companion object { const val ROWS_AT_ONCE = 3 }
    /** The phone card grid; used instead of the desktop grid while [touchMode] is true. Set once by the composition root. */
    var mobile: MobileTabGrid? = null
        set(v) { field = v; v?.private = private; if (v != null) root.addView(v.view, FrameLayout.LayoutParams(-1, -1)) }
    var touchMode: () -> Boolean = { false }
    /** The private area of both layouts. */
    val private = PrivateView()
    val isVisible get() = root.isVisible

    fun restyle() { root.accessibilityPaneTitle = context.getString(R.string.tabs); root.setBackgroundColor(kit.surfaceCanvas); mobile?.restyle(); if (root.isVisible) render() }

    private var shownMobile = false
    /** What the grid was drawn from, so it is redrawn only when something on it really changed. */
    private var shownSig: Any? = null
    private fun signature(): Any = listOf(model.current?.id, private.shown, private.area?.on, private.area?.locked, chips.switcher.signature()) +
        model.tabs.map { listOf(it.id, chips.tabTitle(it), it.isSleeping, it.isMuted, it.isAudible, model.isPinned(it), model.workspaces[it.id], model.groups.groupOf(it.id)) }

    init {
        // The large-screen grid has its columns worked out from the width: a turned or resized window draws it again.
        root.addOnLayoutChangeListener { v, l, _, r, _, oldL, _, oldR, _ -> if (r - l != oldR - oldL && v.isVisible && !shownMobile) v.post { if (v.isVisible && !shownMobile) render() } }
    }

    /**
     * The tabs changed, or the window did, while the switcher is open. Turning the device swaps the phone switcher and the desktop grid;
     * otherwise the phone's list follows the change row by row.
     */
    fun tabsChanged() {
        if (!root.isVisible) return
        val m = mobile
        if ((m != null && touchMode()) != shownMobile) render() else if (shownMobile) m?.tabsChanged()
        else if (signature() != shownSig) render()
    }
    /** One tab started or finished loading. */
    fun tabChanged(tab: EngineTab) { if (root.isVisible && shownMobile) mobile?.tabChanged(tab) }
    /** Esc or Back: a row being dragged in the phone's list goes back, or its filter is cleared, before the switcher closes. */
    fun onEscape(): Boolean = root.isVisible && shownMobile && mobile?.onEscape() == true
    fun hide() { if (root.isVisible) mobile?.closed(); pictures.clear(); root.isVisible = false }

    /** Opens or closes the grid. [onShow] runs first when opening (the shell hides the sidebar). */
    fun toggle(onShow: () -> Unit) {
        if (root.isVisible) { hide(); return }
        onShow()
        val c = model.current
        // Opened from a private page: the private area, with its Lock now, is what is wanted.
        val show = { if (c?.isPrivate == true && private.opensFor(c)) private.shown = true; root.isVisible = true; render() }
        if (c != null) thumbs.captureThumb(c, show) else show()
    }

    /** Straight to the private area (the caller has been let in). */
    fun openPrivate(onShow: () -> Unit) {
        onShow()
        private.shown = true; root.isVisible = true; render()
    }

    fun refreshPrivate() { if (root.isVisible && private.shown) render() }

    fun render() {
        val m = mobile
        shownMobile = m != null && touchMode()
        pictures.clear()
        if (!shownMobile) m?.releasePictures()
        if (m != null && shownMobile) { scroll.isVisible = false; m.view.isVisible = true; m.render(); return }
        m?.view?.isVisible = false; scroll.isVisible = true
        shownSig = signature()
        val focusedTab = body.findFocus()?.tag // a redraw keeps the keyboard where it was
        body.removeAllViews()
        val ui = PrivateUi(context, kit)
        val rules = io.github.mackweb.browser.engine.PrivateLock
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val buttons = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        fun add(v: View) = buttons.addView(v, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.gap })
        fun chip(label: String, tone: PrivateUi.Tone = PrivateUi.Tone.TONAL, icon: String? = null, onClick: () -> Unit) = ui.button(label, icon, tone, onClick)
        val area = private.area
        if (private.shown) {
            add(chip(context.getString(R.string.all_tabs)) { private.shown = false; render() })
            add(chip(context.getString(R.string.add_private_tab), PrivateUi.Tone.PRIMARY) { actions.open(null, private = true) })
        } else {
            add(chip(context.getString(R.string.add_new_tab), PrivateUi.Tone.PRIMARY) { actions.open(null) })
            add(chip(context.getString(R.string.private_word)) {
                if (area == null || private.guest()) actions.open(null, private = true) else area.enter { private.shown = true; render() }
            }.apply { contentDescription = context.getString(R.string.private_tabs) })
            if (area?.canLockNow == true) add(chip(context.getString(R.string.lock_now), icon = "lock") { area.lockNow() })
        }
        if (!private.shown) add(chips.switcher.chip().apply { minimumHeight = ui.touch })
        bar.addView(android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(buttons) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(chip(context.getString(R.string.done)) { hide() })
        body.addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val shownTabs = if (private.shown) model.tabs.filter { it.isPrivate } else model.visible()
        if (private.shown) {
            val head = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(0, ui.gap, 0, 0) }
            val count = shownTabs.size
            val sub = if (count == 0) context.getString(R.string.no_private_tabs) else context.resources.getQuantityString(R.plurals.private_tab_count, count, count)
            head.addView(ui.header(context.getString(R.string.private_tabs), sub, area?.let { ui.statusOf(it.on, it.locked) }))
            if (area != null) {
                if (!area.on) head.addView(kit.text(context.getString(R.string.private_set_passcode), 13f, kit.mute).apply { setPadding(ui.dp(4), 0, ui.dp(4), ui.gap) })
                head.addView(privateActions(context, kit, area, count) { if (root.isVisible) render() })
            }
            body.addView(ui.column(head, 960), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        if (private.shown && shownTabs.isEmpty()) body.addView(ui.emptyState(context.getString(R.string.no_private_tabs), context.getString(R.string.private_no_history),
            ui.button(context.getString(R.string.add_private_tab), null, PrivateUi.Tone.PRIMARY) { actions.open(null, private = true) }), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val cols = if (private.shown) ui.columns(contentWidth() - dp(20)) else (contentWidth() / dp(170)).coerceIn(2, 6)
        val cardW = (contentWidth() - dp(20) - dp(8) * cols) / cols
        val previewH = if (ui.size == PrivateUi.Size.SHORT) minOf((cardW * 0.62f).toInt(), dp(130)) else (cardW * 0.62f).toInt()
        val grid = GridLayout(context).apply { columnCount = cols; clipChildren = false }
        fun tabCard(tab: EngineTab): View {
            val sel = tab === model.current
            val priv = tab.isPrivate
            val soft = if (priv) ui.onSurfaceMute else kit.faint
            val card = LinearLayout(context).apply {
                tag = tab.id
                orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8))
                background = if (priv) ui.cardBackground(sel)
                    else kit.ripple(GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(kit.surfaceCard); setStroke(if (sel) dp(2) else 1, if (sel) style.accent else kit.line) }, dp(14))
                elevation = dp(if (sel) 3 else 1).toFloat()
                isFocusable = true
                setOnFocusChangeListener { v, has -> v.foreground = if (has) GradientDrawable().apply { cornerRadius = if (priv) ui.cardRadius.toFloat() else dp(14).toFloat(); setStroke(dp(3), if (priv) ui.onSurface else kit.ink) } else null }
                if (priv) contentDescription = listOfNotNull(context.getString(R.string.private_tab_listed, chips.tabTitle(tab)), context.getString(R.string.state_selected).takeIf { sel }, context.getString(R.string.state_sleeping).takeIf { tab.isSleeping }, context.getString(R.string.state_playing_sound).takeIf { tab.isAudible && !tab.isMuted },
                    context.getString(R.string.state_muted).takeIf { tab.isMuted }, context.getString(R.string.state_pinned).takeIf { model.isPinned(tab) }).joinToString(", ")
                setOnClickListener { actions.select(tab) }
                // The tab's menu (move it to a group, pin, close): long press, or a mouse right-click.
                setOnLongClickListener { chips.tabMenu(tab, this); true }
                setOnContextClickListener { chips.tabMenu(tab, this); true }
                announceAs(selected = { sel })
            }
            val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(chips.faviconView(tab, 18), LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            top.addView(TextView(context).apply {
                text = chips.tabTitle(tab); contentDescription = if (!priv && tab.isSleeping) context.getString(R.string.spoken_sleeping_tab_title, chips.tabTitle(tab)) else null; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 13f; setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (priv) ui.onSurface else kit.ink)
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            // Pinned and sound, as icons; the card's description says them.
            listOfNotNull("pin".takeIf { priv && model.isPinned(tab) }, if (!priv) null else if (tab.isMuted) "mute" else "volume".takeIf { tab.isAudible }).forEach { name ->
                top.addView(kit.icon(name, ui.onSurfaceMute, 14).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LayoutParams(dp(14), dp(14)).apply { marginStart = dp(4) })
            }
            model.workspaces[tab.id]?.let { g -> top.addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Workspaces.COLORS[g]?.let { Color.parseColor(it) } ?: kit.ink) } }, LayoutParams(dp(8), dp(8)).apply { marginStart = dp(4) }) }
            model.groups.get(model.groups.groupOf(tab.id))?.let { g -> top.addView(groupDot(context, model.groups.color(g), g.name), LayoutParams(dp(10), dp(10)).apply { marginStart = dp(4) }) }
            top.addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_close); background = pressFeedback(context); contentDescription = context.getString(R.string.close_tab_named, chips.tabTitle(tab)); setPadding(dp(16), dp(16), dp(16), dp(16))
                setColorFilter(if (priv) ui.onSurfaceMute else kit.mute)
                setOnClickListener { actions.close(tab); if (root.isVisible) render() }
            }, LayoutParams(ui.touch, ui.touch))
            card.addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            val pictured = thumbs.hasThumb(tab)
            val tv = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply { setColor(if (priv) ui.surface else kit.surfacePill) } // until the picture is read
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(9).toFloat()) } }
                clipToOutline = true
                if (tab.isSleeping && pictured) alpha = .55f
            }
            if (pictured) pictures.add(tv, tab)
            val holder = FrameLayout(context)
            holder.addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            if (!pictured || tab.isSleeping) holder.addView(TextView(context).apply {
                text = if (tab.isSleeping) context.getString(R.string.sleeping) else (if (chips.hidden(tab)) context.getString(R.string.locked) else ShieldsRequestFilter.hostOf(tab.url) ?: context.getString(R.string.new_tab_title)); gravity = Gravity.CENTER; textSize = 12f
                setTextColor(soft)
                if (tab.isSleeping) {
                    setCompoundDrawables(null, Icons.get("moon", soft).apply { setBounds(0, 0, dp(20), dp(20)) }, null, null)
                    compoundDrawablePadding = dp(4)
                }
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            card.addView(holder, LayoutParams(LayoutParams.MATCH_PARENT, previewH).apply { topMargin = dp(4) })
            card.addView(TextView(context).apply {
                text = if (chips.hidden(tab)) context.getString(R.string.locked) else ShieldsRequestFilter.hostOf(tab.url) ?: context.getString(R.string.new_tab_title); textSize = 11f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTextColor(soft); setPaddingRelative(dp(2), dp(6), 0, 0)
            })
            swipeToClose(card, cardW, model.isPinned(tab), { android.widget.Toast.makeText(context, R.string.pinned_unpin_first, android.widget.Toast.LENGTH_SHORT).show() }) {
                actions.close(tab); if (root.isVisible) render()
            }
            return card
        }
        shownTabs.forEachIndexed { i, tab ->
            // The card with the keyboard focus is needed at once, to give it the focus back.
            grid.addView(pictures.cell(context, cardW, now = i < cols * ROWS_AT_ONCE || tab.id == focusedTab) { tabCard(tab) },
                GridLayout.LayoutParams().apply { width = cardW; height = ViewGroup.LayoutParams.WRAP_CONTENT; setMargins(dp(4), dp(8), dp(4), dp(4)) })
        }
        body.addView(grid)
        focusedTab?.let { body.findViewWithTag<View>(it)?.requestFocus() }
    }
}

/** What the tab switcher's private area can do; [PrivateTabLock] does it. */
interface PrivateArea {
    /** A passcode is set. */
    val on: Boolean
    val locked: Boolean
    val canLockNow: Boolean
    fun lockNow()
    /** Runs [show] once the user may see the private tabs, after the passcode when it is needed. */
    fun enter(show: () -> Unit)
    fun left()
    fun openSettings()
    fun turnOn(done: () -> Unit)
    fun closeAll(then: () -> Unit)
}

/** Whether the switcher shows the private area; the phone's and the large screen's layouts share it, so turning the device keeps it. */
class PrivateView {
    var area: PrivateArea? = null
    var guest: () -> Boolean = { false }
    var shown = false
        set(v) { val was = field; field = v; if (was && !v) area?.left() }
    fun opensFor(tab: EngineTab) = tab.isPrivate && !guest() && area?.locked == false
}

/** The private area's own actions, always in sight above its tabs. [count] private tabs are open. */
fun privateActions(context: Context, kit: Kit, area: PrivateArea, count: Int, changed: () -> Unit): View {
    val rules = io.github.mackweb.browser.engine.PrivateLock
    val ui = PrivateUi(context, kit)
    return ui.actionFlow().apply {
        setPadding(ui.gap, ui.gap, ui.gap, ui.gap)
        if (area.on) {
            if (area.canLockNow) addView(ui.button(rules.LOCK_NOW, "lock", PrivateUi.Tone.PRIMARY) { area.lockNow() })
            addView(ui.button(rules.SETTINGS_TITLE, "gear", PrivateUi.Tone.TONAL) { area.openSettings() })
        } else addView(ui.button(rules.SETTING, "lock", PrivateUi.Tone.PRIMARY) { area.turnOn(changed) })
        if (count > 0) addView(ui.button(rules.CLOSE_ALL_AREA, "trash", PrivateUi.Tone.DANGER) { area.closeAll(changed) })
    }
}
