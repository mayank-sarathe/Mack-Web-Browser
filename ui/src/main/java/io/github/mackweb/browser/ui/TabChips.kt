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
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.TabGroupLogic
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsRequestFilter

/** What the tab chips ask the chrome to do. */
interface TabActions {
    fun select(tab: EngineTab)
    fun close(tab: EngineTab)
    fun open(url: String?, select: Boolean = true, private: Boolean = false): EngineTab?
    fun refreshStrip()
    fun duplicate(tab: EngineTab)
    fun togglePin(tab: EngineTab)
    fun toggleMute(tab: EngineTab)
    fun closeOthers(tab: EngineTab)
    fun closeToTheRight(tab: EngineTab)
    fun reopenClosed()
    fun hasClosed(): Boolean
    fun showInSplit(tab: EngineTab)
    /** Opens About & Support (the heart at the start of the tab strip). */
    fun about()
    /** Moves a tab one place: -1 is up in the side panel and towards the start in the strip. */
    fun move(tab: EngineTab, step: Int)
    /** A dragged tab was dropped on entry [over] of [entries] (its later half when [after]). False when that changes nothing. */
    fun drop(tab: EngineTab, entries: List<io.github.mackweb.browser.engine.TabPanelList.Entry>, over: Int, after: Boolean): Boolean
    /** The tab layout menu (top, left, right; expanded, compact, auto-hide), opened from the empty strip, the panel background or its gear. */
    fun layoutMenu(anchor: View)
}

/** Draws the pieces the top tab strip is made of (tab chips, group headers, the workspace picker) and the tab and group menus, which the side panel ([TabPanelView]) shares. */
class TabChips(private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val actions: TabActions) {
    private val kit get() = theme.kit
    private val style get() = theme.style
    private val tabs get() = model.tabs
    private val current get() = model.current
    private val splitTab get() = model.split
    private val tgroups get() = model.groups
    private val tabGroup get() = model.workspaces
    private var activeGroup: String?
        get() = model.activeWorkspace
        set(v) { model.activeWorkspace = v }
    private val GROUPS = Workspaces.NAMES
    private val GROUP_COLORS = Workspaces.COLORS
    private fun dp(v: Int) = context.dpPx(v)
    private fun pressFeedback() = io.github.mackweb.browser.ui.pressFeedback(context)
    private fun select(tab: EngineTab) = actions.select(tab)
    private fun closeTab(tab: EngineTab) = actions.close(tab)
    private fun refreshStrip() = actions.refreshStrip()
    private fun visibleTabs() = model.visible()
    private fun tabById(id: Int) = model.byId(id)
    private fun hostOf(url: String) = ShieldsRequestFilter.hostOf(url)

    fun iconColor(host: String): Int = intArrayOf(0xFF2F6BFF.toInt(), 0xFF8B5CF6.toInt(), 0xFFE0561F.toInt(), 0xFF0E9AA7.toInt(), 0xFFC2417A.toInt(), 0xFF5B8A1D.toInt())[(host.hashCode() and 0x7fffffff) % 6]

    /** Set by the composition root: true while this private tab is locked ([PrivateTabLock]). Its title, address, icon and picture are then not shown anywhere. */
    var hidden: (EngineTab) -> Boolean = { false }
    /** The tab's address, or nothing while it is locked. Every list that draws or searches a tab's site reads it through here. */
    fun shownUrl(tab: EngineTab): String = if (hidden(tab)) "" else tab.url
    /** The saved icon of a tab's site; set by the composition root. A sleeping tab that has not loaded since the start has no icon of its own. */
    var storedIcon: (EngineTab) -> android.graphics.Bitmap? = { null }
    private fun iconOf(tab: EngineTab) = tab.favicon ?: if (tab.isSleeping) storedIcon(tab) else null
    fun shownFavicon(tab: EngineTab): android.graphics.Bitmap? = if (hidden(tab)) null else iconOf(tab)

    /** The page's icon, or a coloured letter badge until it reports one. */
    fun faviconView(tab: EngineTab, sizeDp: Int): View {
        val size = dp(sizeDp)
        if (hidden(tab)) return kit.icon("lock", kit.mute, sizeDp).apply { layoutParams = LayoutParams(size, size) }
        val icon = iconOf(tab)
        if (icon != null) return ImageView(context).apply {
            setImageBitmap(icon); scaleType = ImageView.ScaleType.FIT_CENTER
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, v.width * 0.22f) } }
            clipToOutline = true
            layoutParams = LayoutParams(size, size)
        }
        // The Start Page is Mack's own page: its tab carries the real Mack logo (transparent background), never a drawn mark or a letter.
        if (tab.url == UrlPolicy.BLANK) return ImageView(context).apply {
            setImageResource(R.drawable.brand_logo_clear); scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LayoutParams(size, size)
        }
        val host = hostOf(tab.url) ?: ""
        return TextView(context).apply {
            text = host.removePrefix("www.").take(1).uppercase().ifEmpty { "?" }
            gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = sizeDp * 0.45f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = GradientDrawable().apply { cornerRadius = size * 0.28f; setColor(iconColor(host)) }
            layoutParams = LayoutParams(size, size)
        }
    }

    fun tabLabel(tab: EngineTab): String =
        (if (tab.isPrivate) "\uD83D\uDD76 " else "") + (if (tab.isSleeping) "\uD83D\uDCA4 " else "") +
            tabTitle(tab)

    /** The title alone, without the emoji marks of [tabLabel]: the side panel shows private and sleeping as icons. */
    fun tabTitle(tab: EngineTab): String = if (hidden(tab)) io.github.mackweb.browser.engine.PrivateLock.HIDDEN_TITLE else tab.title.ifBlank { if (tab.url == UrlPolicy.BLANK) io.github.mackweb.browser.engine.HomePageTarget.TITLE else tab.url }

    /** A mouse middle-click on [v] closes [tab], as in every desktop browser. Pinned tabs are spared: they have no close button either. */
    fun closeOnMiddleClick(v: View, tab: EngineTab) = v.setOnGenericMotionListener { _, e ->
        if (e.actionMasked == android.view.MotionEvent.ACTION_BUTTON_PRESS && e.actionButton == android.view.MotionEvent.BUTTON_TERTIARY && !model.isPinned(tab)) { closeTab(tab); true } else false
    }

    fun tabChip(tab: EngineTab, widthPx: Int): View {
        val selected = tab === current || tab === splitTab
        val label = TextView(context).apply {
            text = tabLabel(tab)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 13f
            setTextColor(if (tab.isPrivate && !selected) style.privateTabText else if (selected) style.tabText else style.tabTextDim)
        }
        val dot = View(context).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(GROUP_COLORS[tabGroup[tab.id]] ?: "#00000000")) }
            isVisible = tabGroup[tab.id] != null
        }
        val close = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close); background = null; imageTintList = ColorStateList.valueOf(kit.mute); contentDescription = "Close tab"
            setPadding(dp(6), dp(6), dp(6), dp(6)); scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener { closeTab(tab) }
        }
        val pinned = model.isPinned(tab)
        val audio: View? = if (tab.isMuted || tab.isAudible) kit.icon(if (tab.isMuted) "mute" else "volume", if (tab.isMuted) kit.warn else kit.accent, 15).apply {
            contentDescription = if (tab.isMuted) "Tab is muted. Tap to unmute" else "Tab is playing sound. Tap to mute"
            setOnClickListener { actions.toggleMute(tab) }
        } else null
        val grp = tgroups.get(tgroups.groupOf(tab.id))
        return object : LinearLayout(context) {
            private val bar = Paint().apply { color = grp?.let { tgroups.color(it) } ?: 0 }
            override fun dispatchDraw(c: Canvas) { super.dispatchDraw(c); if (grp != null) c.drawRect(dp(6).toFloat(), height - dp(3).toFloat(), width - dp(6).toFloat(), height.toFloat(), bar) }
        }.apply {
            tag = tab; setWillNotDraw(false)
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12 + style.tabContentInsetDp()), 0, dp(2 + style.tabContentInsetDp()), 0)
            background = style.tab(this, tab === current)
            if (tab === current) elevation = 0f
            addView(faviconView(tab, 18), LayoutParams(dp(18), dp(18)).apply { marginEnd = if (pinned) 0 else dp(8) })
            if (pinned) {
                // Pinned tabs are a favicon-only pill with no close button; a mute badge sits beside the icon when there is one.
                audio?.let { addView(it, LayoutParams(dp(15), dp(15)).apply { marginStart = dp(3) }) }
            } else {
                addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                audio?.let { addView(it, LayoutParams(dp(18), dp(18)).apply { marginStart = dp(4) }) }
                addView(dot, LayoutParams(dp(7), dp(7)).apply { marginStart = dp(6) })
                addView(close, LayoutParams(dp(28), dp(28)).apply { marginStart = dp(4) })
            }
            setOnClickListener { select(tab) }
            setOnLongClickListener { tabMenu(tab, this); true }
            setOnContextClickListener { tabMenu(tab, this); true } // mouse right-click
            closeOnMiddleClick(this, tab)
            // Nothing is drag-only: TalkBack can move a tab too, and hears which tab is the one in use.
            androidx.core.view.ViewCompat.addAccessibilityAction(this, "Move tab towards the start") { _, _ -> actions.move(tab, -1); true }
            androidx.core.view.ViewCompat.addAccessibilityAction(this, "Move tab towards the end") { _, _ -> actions.move(tab, 1); true }
            androidx.core.view.ViewCompat.setAccessibilityDelegate(this, object : androidx.core.view.AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(h: View, info: androidx.core.view.accessibility.AccessibilityNodeInfoCompat) { super.onInitializeAccessibilityNodeInfo(h, info); info.isSelected = selected }
            })
            if (pinned) { setPadding(dp(11), 0, dp(if (audio != null) 8 else 11), 0); contentDescription = "Pinned tab: ${tabLabel(tab)}" }
            layoutParams = LayoutParams(widthPx, dp(style.tabHeightDp)).apply { marginEnd = dp(style.tabGapDp); bottomMargin = dp(style.tabBottomGapDp) }
        }
    }

    fun arrangeTabs(vis: List<EngineTab>) = TabGroupLogic.arrange(vis.map { it.id }, { tgroups.groupOf(it) }, { tgroups.get(it)?.collapsed == true }, current?.id)

    /** The coloured name pill that starts a group. Tap collapses or expands; long-press edits. */
    fun groupHeader(item: TabGroupLogic.Item): View {
        val g = tgroups.get(item.groupId) ?: return View(context)
        val col = tgroups.color(g)
        return TextView(context).apply {
            text = if (g.collapsed) "${g.name} · ${item.count}" else g.name
            textSize = 12f; gravity = Gravity.CENTER_VERTICAL; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE); setPadding(dp(10), 0, dp(10), 0)
            background = GradientDrawable().apply { cornerRadius = dp(9).toFloat(); setColor(if (g.collapsed) col else (col and 0x00FFFFFF) or (0xDD shl 24)) }
            contentDescription = "Tab group ${g.name}, ${if (g.collapsed) "collapsed" else "expanded"}"
            setOnClickListener { tgroups.toggle(g.id); if (g.collapsed && current?.let { tgroups.groupOf(it.id) } == g.id) { /* the tab in use stays visible */ }; refreshStrip() }
            setOnLongClickListener { groupMenu(g, this); true }
            setOnContextClickListener { groupMenu(g, this); true } // mouse right-click
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, dp(26)).apply { marginEnd = dp(3); gravity = Gravity.CENTER_VERTICAL; bottomMargin = dp(4) }
        }
    }

    /** [vertical]: opened from the side panel, where the next tabs are below, not to the right. */
    fun tabMenu(tab: EngineTab, anchor: View, vertical: Boolean = false) {
        PopupMenu(context, anchor).apply {
            val cur = tgroups.groupOf(tab.id)
            val idx = tabs.indexOf(tab)
            val block = tabs.filter { model.isPinned(it) == model.isPinned(tab) }
            menu.add(0, 20, 40, if (vertical) "Move up" else "Move left").isEnabled = block.firstOrNull() !== tab
            menu.add(0, 21, 41, if (vertical) "Move down" else "Move right").isEnabled = block.lastOrNull() !== tab
            menu.add(0, 10, 0, "Duplicate tab")
            menu.add(0, 11, 1, if (model.isPinned(tab)) "Unpin tab" else "Pin tab")
            menu.add(0, 12, 2, if (tab.isMuted) "Unmute tab" else "Mute tab")
            menu.add(0, 1, 3, "Add to new group")
            tgroups.all().filter { it.id != cur }.forEachIndexed { i, g -> menu.add(0, 100 + g.id, 10 + i, "Add to ${g.name}") }
            if (cur != null) menu.add(0, 2, 5, "Remove from group")
            menu.add(0, 3, 50, "Move to workspace…")
            menu.add(0, 13, 51, "Move to Split View").isEnabled = tabs.size > 1
            menu.add(0, 14, 52, "Close other tabs").isEnabled = tabs.any { it !== tab && !model.isPinned(it) }
            menu.add(0, 15, 53, if (vertical) "Close tabs below" else "Close tabs to the right").isEnabled = tabs.drop(idx + 1).any { !model.isPinned(it) }
            menu.add(0, 16, 54, "Reopen closed tab").isEnabled = actions.hasClosed()
            menu.add(0, 17, 55, "Close tab")
            setOnMenuItemClickListener { m ->
                when {
                    m.itemId == 10 -> actions.duplicate(tab)
                    m.itemId == 11 -> actions.togglePin(tab)
                    m.itemId == 12 -> actions.toggleMute(tab)
                    m.itemId == 13 -> actions.showInSplit(tab)
                    m.itemId == 14 -> actions.closeOthers(tab)
                    m.itemId == 15 -> actions.closeToTheRight(tab)
                    m.itemId == 16 -> actions.reopenClosed()
                    m.itemId == 17 -> actions.close(tab)
                    m.itemId == 20 -> actions.move(tab, -1)
                    m.itemId == 21 -> actions.move(tab, 1)
                    m.itemId == 1 -> { val g = tgroups.create(tab.id); refreshStrip(); renameGroup(g) }
                    m.itemId == 2 -> { tgroups.ungroup(tab.id); refreshStrip() }
                    m.itemId == 3 -> chooseGroup(tab)
                    m.itemId >= 100 -> { tgroups.assign(tab.id, m.itemId - 100); refreshStrip() }
                }
                true
            }
        }.show()
    }

    fun groupMenu(g: TabGroups.Group, anchor: View) {
        PopupMenu(context, anchor).apply {
            menu.add(0, 1, 1, "Rename group…"); menu.add(0, 2, 2, "Change colour…"); menu.add(0, 3, 3, "Ungroup"); menu.add(0, 4, 4, "Close group")
            setOnMenuItemClickListener { m ->
                when (m.itemId) {
                    1 -> renameGroup(g)
                    2 -> colourGroup(g)
                    3 -> { tgroups.disband(g.id); refreshStrip() }
                    4 -> { val ids = tgroups.membersOf(g.id); tgroups.disband(g.id); tabs.filter { it.id in ids }.forEach { closeTab(it) }; if (tabs.isEmpty()) actions.open(null) else refreshStrip() }
                }
                true
            }
        }.show()
    }

    private fun renameGroup(g: TabGroups.Group) {
        val (box, edit) = kit.field("Group name", g.name, "Name")
        kit.sheet("Rename group", box, "Save") { tgroups.rename(g.id, edit.text.toString()); refreshStrip(); true }.show()
    }

    private fun colourGroup(g: TabGroups.Group) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(6)) }
        lateinit var dlg: android.app.Dialog
        TabGroupLogic.PALETTE.forEachIndexed { i, hex ->
            row.addView(View(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#FF" + hex.removePrefix("#"))); if (i == g.color) setStroke(dp(3), kit.ink) }
                contentDescription = "Colour ${i + 1}"; setOnClickListener { tgroups.recolor(g.id, i); refreshStrip(); dlg.dismiss() }
            }, LayoutParams(dp(30), dp(30)).apply { marginStart = dp(4); marginEnd = dp(4) })
        }
        dlg = kit.sheet("Group colour", row, "Close", null) { true }; dlg.show()
    }

    fun chooseGroup(tab: EngineTab) {
        val names = listOf("None") + GROUPS
        StyledDialog.choices(context, kit, "Move tab to workspace", buttons = names.mapIndexed { i, n ->
            StyledDialog.Btn(n) { if (i == 0) tabGroup.remove(tab.id) else tabGroup[tab.id] = n; refreshStrip() }
        } + StyledDialog.Btn("Cancel", StyledDialog.Btn.Kind.PLAIN))
    }

    /**
     * The Support heart at the start of the tab strip: a solid red heart on a solid white rounded square in Light and in Dark, so it never turns
     * black. A hairline keeps the white square visible on a light strip.
     */
    fun supportHeart(size: Int = 34): View = android.widget.ImageView(context).apply {
        setImageDrawable(BrandIcons.heart())   // transparent button, solid #E53935 heart; 20% padding = the MackDex dock heart (8 dp in a 40 dp button)
        val p = (dp(size) * 0.2f).toInt(); setPadding(p, p, p, p); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        contentDescription = "About and Support"; isClickable = true; isFocusable = true
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x33E53935),
            null, GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(10).toFloat() }) // no fill: only the press ripple, clipped to the rounded mask
        setOnClickListener { actions.about() }
    }

    fun groupChip(): View = TextView(context).apply {
        text = (activeGroup ?: "All tabs") + " \u25BE"; textSize = 12f; gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(10), 0)
        setTextColor(GROUP_COLORS[activeGroup]?.let { Color.parseColor(it) } ?: kit.ink); contentDescription = "Tab group"
        background = style.omnibox(this)
        setOnClickListener { v -> workspaceMenu(v) }
    }

    /** The workspace picker: All tabs, Work, Meetings, Personal. Choosing one filters the strip or the side panel to it. */
    fun workspaceMenu(anchor: View) {
        PopupMenu(context, anchor).apply {
            menu.add(0, 0, 0, "All tabs"); GROUPS.forEachIndexed { i, g -> menu.add(0, i + 1, i + 1, g) }
            setOnMenuItemClickListener { m ->
                activeGroup = if (m.itemId == 0) null else GROUPS[m.itemId - 1]
                val vis = visibleTabs()
                if (current != null && current !in vis && vis.isNotEmpty()) select(vis.first()) else refreshStrip()
                true
            }
        }.show()
    }
    fun workspaceColor(name: String?): Int? = GROUP_COLORS[name]?.let { Color.parseColor(it) }

}
