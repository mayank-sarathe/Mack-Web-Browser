package io.github.mackweb.browser.ui

import android.graphics.drawable.InsetDrawable
import io.github.mackweb.browser.engine.Contrast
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
    /** Shows one group, or all tabs (null). */
    fun showGroup(id: Int?)
    fun showWorkspace(name: String)
    fun newGroup(name: String)
    fun newGroupWith(tab: EngineTab, name: String)
    /** Null takes the tab out of its group. */
    fun moveToGroup(tab: EngineTab, id: Int?)
    fun deleteGroup(id: Int, closeTabs: Boolean)
    /** Collapses or expands a group. */
    fun toggleGroup(id: Int)
    /** Opens a saved group, or goes to it when it is open. */
    fun openGroup(id: Int)
    /** Closes a group's tabs and keeps the group and their pages. */
    fun closeGroup(id: Int)
    fun newTabInGroup(id: Int)
    /** Moves a whole group: -1 towards the start. */
    fun moveGroup(id: Int, step: Int)
    /** A dragged group was dropped beside the tab [anchor] (after it when [after]). False when that changes nothing. */
    fun dropGroup(id: Int, anchor: Int, after: Boolean): Boolean
    /** A group was renamed or recoloured: saved with the session. */
    fun groupsChanged()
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
    /** The switcher between "All tabs" and the groups, and everything done to a group. */
    val switcher = GroupSwitcher(context, theme, model, actions)
    private val GROUPS = Workspaces.NAMES
    private val GROUP_COLORS = Workspaces.COLORS
    private fun dp(v: Int) = context.dpPx(v)
    private fun pressFeedback() = io.github.mackweb.browser.ui.pressFeedback(context)
    private fun select(tab: EngineTab) = actions.select(tab)
    private fun closeTab(tab: EngineTab) = actions.close(tab)
    private fun refreshStrip() = actions.refreshStrip()
    private fun hostOf(url: String) = ShieldsRequestFilter.hostOf(url)

    fun iconColor(host: String): Int = siteColor(host)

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

    /** [tabLabel] for a screen reader: the two marks in words. */
    fun spokenLabel(tab: EngineTab): String {
        val title = tabTitle(tab)
        return when {
            tab.isPrivate && tab.isSleeping -> context.getString(R.string.spoken_private_sleeping_tab, title)
            tab.isPrivate -> context.getString(R.string.spoken_private_tab, title)
            tab.isSleeping -> context.getString(R.string.spoken_sleeping_tab, title)
            else -> title
        }
    }

    /** The title alone, without the emoji marks of [tabLabel]: the side panel shows private and sleeping as icons. */
    fun tabTitle(tab: EngineTab): String = if (hidden(tab)) context.getString(R.string.private_tab_hidden) else context.shownTitle(tab.title, tab.url)

    /** A mouse middle-click on [v] closes [tab], as in every desktop browser. Pinned tabs are spared: they have no close button either. */
    fun closeOnMiddleClick(v: View, tab: EngineTab) = v.setOnGenericMotionListener { _, e ->
        if (e.actionMasked == android.view.MotionEvent.ACTION_BUTTON_PRESS && e.actionButton == android.view.MotionEvent.BUTTON_TERTIARY && !model.isPinned(tab)) { closeTab(tab); true } else false
    }

    fun tabChip(tab: EngineTab, widthPx: Int): View {
        val selected = tab === current || tab === splitTab
        val label = TextView(context).apply {
            text = tabLabel(tab)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 13f
            contentDescription = spokenLabel(tab)
            setTextColor(if (tab.isPrivate && !selected) style.privateTabText else if (selected) style.tabText else style.tabTextDim)
        }
        val dot = View(context).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(GROUP_COLORS[tabGroup[tab.id]] ?: "#00000000")) }
            isVisible = tabGroup[tab.id] != null
        }
        val close = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close); background = null; imageTintList = ColorStateList.valueOf(kit.mute); contentDescription = context.getString(R.string.close_tab_named, tabTitle(tab))
            setPadding(dp(12), dp(16), dp(12), dp(16)); scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener { closeTab(tab) }
        }
        val pinned = model.isPinned(tab)
        val audio: View? = if (tab.isMuted || tab.isAudible) kit.icon(if (tab.isMuted) "mute" else "volume", if (tab.isMuted) kit.warn else kit.accent, 15).apply {
            contentDescription = if (tab.isMuted) context.getString(R.string.tab_muted) else context.getString(R.string.tab_playing)
            setPadding(if (model.isPinned(tab)) 0 else dp(7), dp(16), if (model.isPinned(tab)) 0 else dp(7), dp(16))
            setOnClickListener { actions.toggleMute(tab) }; announceAs()
        } else null
        val grp = tgroups.get(tgroups.groupOf(tab.id))
        // The chip is 48 dp to touch and drawn as high as the style's tab, at the bottom of the strip.
        val gap = dp(style.tabBottomGapDp); val above = dp(48 - style.tabHeightDp) - gap
        return object : LinearLayout(context) {
            private val bar = Paint().apply { color = grp?.let { tgroups.color(it) } ?: 0 }
            override fun dispatchDraw(c: Canvas) { super.dispatchDraw(c); if (grp != null) c.drawRect(dp(6).toFloat(), height - dp(3).toFloat(), width - dp(6).toFloat(), height.toFloat(), bar) }
        }.apply {
            tag = tab; setWillNotDraw(false)
            gravity = Gravity.CENTER_VERTICAL
            background = InsetDrawable(style.tab(this, tab === current), 0, above, 0, gap)
            setPaddingRelative(dp(12 + style.tabContentInsetDp()), above, dp(2 + style.tabContentInsetDp()), gap)
            if (tab === current) elevation = 0f
            addView(faviconView(tab, 18), LayoutParams(dp(18), dp(18)).apply { marginEnd = if (pinned) 0 else dp(8) })
            if (pinned) {
                // Pinned tabs are a favicon-only pill with no close button; a mute badge sits beside the icon when there is one.
                audio?.let { addView(it, LayoutParams(dp(15), dp(48) - above - gap).apply { marginStart = dp(3) }); it.setPadding(0, 0, 0, 0) }
            } else {
                addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                // The two buttons are touched over the tab's whole 48 dp height and, where it has the room, 48 dp wide. Negative margins
                // and matching padding give them that without moving anything drawn; the close button, added last, is on top.
                val endPad = dp(2 + style.tabContentInsetDp())
                val dotRoom = if (dot.isVisible) dp(6) + dp(7) else 0
                val shows = TabChipTargets.shows(widthPx - paddingStart - (dp(18) + dp(8)) - dp(40) - endPad, if (audio != null) dp(32) else 0, dotRoom)
                val sound = audio?.takeIf { shows.sound }
                dot.isVisible = shows.dot
                val reach = TabChipTargets.of(
                    widthPx, widthPx + minOf(0, dp(style.tabGapDp)), endPad, dp(40),
                    if (sound != null) dp(32) else 0, if (shows.dot) dotRoom else 0, dp(48),
                )
                if (audio != null && sound == null) {
                    // No room for the sound button: muting stays in the tab's menu, and the tab itself says and does it for a screen reader.
                    contentDescription = spokenLabel(tab) + ", " + context.getString(if (tab.isMuted) R.string.state_muted else R.string.state_playing)
                    androidx.core.view.ViewCompat.addAccessibilityAction(this, context.getString(R.string.mute_or_unmute)) { _, _ -> actions.toggleMute(tab); true }
                }
                fun addButton(v: View, width: Int, pad: Int, start: Int, end: Int) {
                    addView(v, LayoutParams(width + start + end, LayoutParams.MATCH_PARENT).apply { gravity = Gravity.TOP; marginStart = -start; marginEnd = -end; topMargin = -above; bottomMargin = -gap })
                    v.setPaddingRelative(pad + start, above, pad + end, gap)
                }
                sound?.let { addButton(it, dp(32), dp(7), reach.audioStart, reach.audioEnd) }
                addView(dot, LayoutParams(dp(7), dp(7)).apply { marginStart = dp(6) })
                addButton(close, dp(40), dp(12), reach.closeStart, reach.closeEnd)
            }
            setOnClickListener { select(tab) }
            setOnLongClickListener { tabMenu(tab, this); true }
            setOnContextClickListener { tabMenu(tab, this); true } // mouse right-click
            closeOnMiddleClick(this, tab)
            // Nothing is drag-only: TalkBack can move a tab too, and hears which tab is the one in use.
            androidx.core.view.ViewCompat.addAccessibilityAction(this, context.getString(R.string.move_tab_start)) { _, _ -> actions.move(tab, -1); true }
            androidx.core.view.ViewCompat.addAccessibilityAction(this, context.getString(R.string.move_tab_end)) { _, _ -> actions.move(tab, 1); true }
            androidx.core.view.ViewCompat.setAccessibilityDelegate(this, object : androidx.core.view.AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(h: View, info: androidx.core.view.accessibility.AccessibilityNodeInfoCompat) { super.onInitializeAccessibilityNodeInfo(h, info); info.isSelected = selected }
            })
            if (pinned) { setPaddingRelative(dp(if (audio != null) 11 else 15), above, dp(if (audio != null) 8 else 15), gap); contentDescription = context.getString(R.string.pinned_tab_named, spokenLabel(tab)) }
            layoutParams = LayoutParams(widthPx, dp(48)).apply { marginEnd = dp(style.tabGapDp) }
        }
    }

    /** A group that is shown on its own is never drawn closed. */
    fun isCollapsed(groupId: Int) = model.activeGroup == null && tgroups.get(groupId)?.collapsed == true

    /** A tap on a group's header: closes or opens it, or its menu when it is the group being shown. */
    fun headerPressed(groupId: Int, anchor: View) {
        val g = tgroups.get(groupId) ?: return
        if (model.activeGroup != null) groupMenu(g, anchor) else actions.toggleGroup(groupId)
    }

    fun arrangeTabs(vis: List<EngineTab>) = TabGroupLogic.arrange(vis.map { it.id }, { tgroups.groupOf(it) }, ::isCollapsed, current?.id)

    /** The coloured name pill that starts a group. Tap collapses or expands; long-press edits. */
    fun groupHeader(item: TabGroupLogic.Item): View {
        val g = tgroups.get(item.groupId) ?: return View(context)
        val col = tgroups.color(g)
        return TextView(context).apply {
            val closed = isCollapsed(g.id)
            text = if (closed) "${g.name} · ${item.count}" else g.name
            textSize = 12f; gravity = Gravity.CENTER_VERTICAL; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTypeface(typeface, Typeface.BOLD)
            setTextColor(Contrast.on(col)); minWidth = dp(48)
            // 48 dp to touch, drawn as a 26 dp pill 4 dp above the bottom of the strip.
            background = InsetDrawable(GradientDrawable().apply { cornerRadius = dp(9).toFloat(); setColor(if (closed) col else (col and 0x00FFFFFF) or (0xDD shl 24)) }, 0, dp(18), 0, dp(4))
            setPaddingRelative(dp(10), dp(18), dp(10), dp(4)); announceAs()
            contentDescription = context.getString(if (closed) R.string.tab_group_collapsed else R.string.tab_group_expanded, g.name)
            setOnClickListener { headerPressed(g.id, this) }
            setOnLongClickListener { groupMenu(g, this); true }
            setOnContextClickListener { groupMenu(g, this); true } // mouse right-click
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)).apply { marginEnd = dp(3) }
        }
    }

    /** [vertical]: opened from the side panel, where the next tabs are below, not to the right. */
    fun tabMenu(tab: EngineTab, anchor: View, vertical: Boolean = false) {
        PopupMenu(context, anchor).apply {
            val cur = tgroups.groupOf(tab.id)
            val shown = model.visible()
            val idx = shown.indexOf(tab)
            val block = shown.filter { model.isPinned(it) == model.isPinned(tab) }
            menu.add(0, 20, 40, if (vertical) context.getString(R.string.move_up) else context.getString(R.string.move_left)).isEnabled = block.firstOrNull() !== tab
            menu.add(0, 21, 41, if (vertical) context.getString(R.string.move_down) else context.getString(R.string.move_right)).isEnabled = block.lastOrNull() !== tab
            menu.add(0, 10, 0, context.getString(R.string.duplicate_tab))
            menu.add(0, 11, 1, if (model.isPinned(tab)) context.getString(R.string.unpin_tab) else context.getString(R.string.pin_tab))
            menu.add(0, 12, 2, if (tab.isMuted) context.getString(R.string.unmute_tab) else context.getString(R.string.mute_tab))
            menu.add(0, 1, 3, context.getString(R.string.new_group_with_tab))
            tgroups.all().filter { it.id != cur }.forEachIndexed { i, g -> menu.add(0, 100 + g.id, 10 + i, context.getString(if (cur == null) R.string.add_to_group else R.string.move_to_group, g.name)) }
            if (cur != null) menu.add(0, 2, 5, context.getString(R.string.remove_from_group))
            menu.add(0, 3, 50, context.getString(R.string.move_to_workspace))
            menu.add(0, 13, 51, context.getString(R.string.move_to_split)).isEnabled = tabs.size > 1
            menu.add(0, 14, 52, context.getString(R.string.close_other_tabs)).isEnabled = shown.any { it !== tab && !model.isPinned(it) }
            menu.add(0, 15, 53, if (vertical) context.getString(R.string.close_tabs_below) else context.getString(R.string.close_tabs_right)).isEnabled = idx >= 0 && shown.drop(idx + 1).any { !model.isPinned(it) }
            menu.add(0, 16, 54, context.getString(R.string.reopen_closed_tab)).isEnabled = actions.hasClosed()
            menu.add(0, 17, 55, context.getString(R.string.close_tab))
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
                    m.itemId == 1 -> switcher.newGroupWith(tab)
                    m.itemId == 2 -> actions.moveToGroup(tab, null)
                    m.itemId == 3 -> chooseGroup(tab)
                    m.itemId >= 100 -> actions.moveToGroup(tab, m.itemId - 100)
                }
                true
            }
        }.show()
    }

    fun groupMenu(g: TabGroups.Group, anchor: View) = switcher.groupMenu(g, anchor)

    fun chooseGroup(tab: EngineTab) {
        val names = listOf(context.getString(R.string.none)) + GROUPS.map(context::workspaceName)
        StyledDialog.choices(context, kit, context.getString(R.string.move_tab_workspace), buttons = names.mapIndexed { i, n ->
            StyledDialog.Btn(n) {
                if (i == 0) tabGroup.remove(tab.id) else tabGroup[tab.id] = GROUPS[i - 1]
                // The tab in front takes the shown workspace with it: it is never left out of sight.
                if (tab === current && model.activeWorkspace != null) model.activeWorkspace = tabGroup[tab.id]
                refreshStrip()
            }
        } + StyledDialog.Btn(context.getString(R.string.cancel), StyledDialog.Btn.Kind.PLAIN))
    }

    /**
     * The Support heart at the start of the tab strip: a solid red heart on a solid white rounded square in Light and in Dark, so it never turns
     * black. A hairline keeps the white square visible on a light strip.
     */
    fun supportHeart(size: Int = 48): View = android.widget.ImageView(context).apply {
        setImageDrawable(BrandIcons.heart())   // transparent button, solid #E53935 heart; 20% padding = the MackDex dock heart (8 dp in a 40 dp button)
        val p = if (size >= 48) dp(14) else (dp(size) * 0.2f).toInt(); setPadding(p, p, p, p) // the heart stays 20 dp in a 48 dp target
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.about_support_spoken); isClickable = true; isFocusable = true
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x33E53935),
            null, GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(10).toFloat() }) // no fill: only the press ripple, clipped to the rounded mask
        setOnClickListener { actions.about() }; announceAs()
    }
}
