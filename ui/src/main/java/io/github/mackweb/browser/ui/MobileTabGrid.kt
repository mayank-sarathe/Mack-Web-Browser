package io.github.mackweb.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.CardSwipe
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.GridMode
import io.github.mackweb.browser.engine.MapPages
import io.github.mackweb.browser.engine.PhoneTabView
import io.github.mackweb.browser.engine.TabLimit
import io.github.mackweb.browser.engine.TabPanelList
import io.github.mackweb.browser.shields.ShieldsRequestFilter
import kotlin.math.abs

/**
 * Phone tab switcher, in one of two views the user picks and the browser remembers ([LayoutPrefs.phoneTabView]):
 *
 * - **Cards** (below), the default.
 * - **List**: the side panel's own list ([TabPanelView] with `phone = true`, so there is one list in the app, not two): pinned tiles,
 *   collapsible groups, one row per tab with its icon, title, site, sound / sleeping / private marks and a 48 dp close button, a search
 *   field under the list, swipe a row away to close it (with the same Undo), long-press and drag to reorder. It follows every tab change
 *   live without rebuilding, so the scroll position stays.
 *
 * Cards: two-column cards with a favicon, title, pin/mute badge and a 48 dp close button over a live thumbnail
 * (a branded placeholder for the Start Page and `mack://` tabs), a Tabs / Groups / Guest pill strip, swipe a card away to close it
 * with an Undo snackbar, and a thumb-reach bottom bar (Close all, Group, + New tab, Done). Touch chrome only; [TabSwitcher] hosts it.
 *
 * The private area ([PrivateUi]) has a header, its own actions, as many card columns as fit and an empty state. On a phone on its side
 * the header is left out, the state moves into the view row and, in Cards, the actions scroll with the cards.
 */
class MobileTabGrid(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val chips: TabChips, private val thumbs: Thumbnails,
    private val actions: TabActions, private val tabs: TabController, private val session: ProfileSession, private val signals: UiSignals,
    private val prefs: LayoutPrefs, private val done: () -> Unit,
) {
    private val kit get() = theme.kit
    private val style get() = theme.style
    private fun dp(v: Int) = context.dpPx(v)

    private var mode = GridMode.TABS
    /** Shared with the large-screen grid ([TabSwitcher]). */
    var private = PrivateView()
    /** The private area: only the private tabs, with their own actions. */
    private var privateOnly: Boolean get() = private.shown; set(v) { private.shown = v }
    /** Above the view row: the private area's header and actions (upright windows). */
    private val privateHead = cappedScroll()
    /** Under the view row: the actions of the list on a phone on its side, where there is no room for the header. */
    private val privateBar = cappedScroll()
    private val chipSlot = FrameLayout(context)
    /** The group switcher, in the view row. */
    private val groupSlot = FrameLayout(context)
    /** The group and tabs the grid was last drawn with: choosing or changing a group redraws it. */
    private var shownGroups: Any? = null
    /** How many private tabs the private area was last drawn with. */
    private var shownPrivate = 0
    private val listView: Boolean get() = prefs.phoneTabView == PhoneTabView.LIST
    /** The same list the side panel shows. A phone is always touched: 48 dp targets and a close button on every row. */
    private val tabList = TabPanelView(context, theme, model, chips, actions, object : TabPanelHost {
        override val touchInput = true
        override val rtl: Boolean get() = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
        override fun openFloating(focusSearch: Boolean) {}
        override fun handlePressed(floating: Boolean) {}
    }, floating = false, phone = true, toast = { signals.toast(it) }).also { it.closeTab = { tab -> closeWithUndo(tab) } }
    private val countLabel = TextView(context).apply { textSize = 13f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; fontFeatureSettings = "tnum"; gravity = Gravity.CENTER_VERTICAL; minHeight = dp(48) }
    private val viewSwitch = LinearLayout(context)
    private val viewRow = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(dp(18), 0, dp(12), dp(4))
        addView(groupSlot, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(countLabel, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(chipSlot, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(viewSwitch, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }
    private val pills = LinearLayout(context).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(10), dp(12), dp(6)) }
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(4), dp(10), dp(12)) }
    private val scroll = ScrollView(context).apply { addView(body); isVerticalScrollBarEnabled = false }
    private val pictures = CardPictures(scroll, thumbs::loadThumb)
    private val actionBar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)) }
    private val snack = TextView(context)
    private val snackRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; isVisible = false }
    private var hideSnack: Runnable? = null

    val view: FrameLayout = FrameLayout(context).apply {
        isVisible = false
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(pills, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        col.addView(privateHead, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        col.addView(viewRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        col.addView(privateBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        col.addView(FrameLayout(context).apply {
            addView(scroll, FrameLayout.LayoutParams(-1, -1))
            // On a tablet held upright the list does not stretch across 800 dp: it is a centred column (see [fitList]).
            addView(tabList.root, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL))
        }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(snackRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { setMargins(dp(16), dp(4), dp(16), dp(4)) })
        col.addView(actionBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(col, FrameLayout.LayoutParams(-1, -1))
                // the column width follows the window (rotation, split screen, phone vs tablet)
        addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (isVisible && ((r - l) != (or - ol) || (b - t) != (ob - ot))) post { if ((r - l) != builtFor) render() else fit() } }
        // keep the bottom bar clear of the navigation bar / gesture area
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            sysBottom = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()).bottom
            padActionBar(); if (isVisible) post { fit() }; insets
        }
    }
    private var sysBottom = 0
    /** Space kept free under the Close all / Group / New tab bar for the MackDex dock (same value as the bottom navigation bar). */
    var extraBottomPx = 0
        set(v) { if (field != v) { field = v; padActionBar() } }
    private fun padActionBar() = actionBar.setPadding(dp(8), dp(8), dp(8), dp(8) + sysBottom + extraBottomPx)

    /** The width the cards were last built for. Getting that width on screen is no reason to build them all again. */
    private var builtFor = 0
    private fun gridWidth() = view.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels

    fun restyle() { view.setBackgroundColor(kit.surfaceCanvas); tabList.restyle(); if (view.isVisible) render() }

    fun render() {
        // The Guest pill follows the real session state.
        if (session.profiles.isGuest) mode = GridMode.GUEST else if (mode == GridMode.GUEST) mode = GridMode.TABS
        // The list shows groups as sections of its own, so the Groups pill has nothing to add there.
        if (listView && mode == GridMode.GROUPS) mode = GridMode.TABS
        tabList.only = if (privateOnly) ({ t: EngineTab -> t.isPrivate }) else null
        view.setBackgroundColor(kit.surfaceCanvas)
        renderPills(); pills.isVisible = !privateOnly; renderViewRow()
        shownPrivate = model.tabs.count { it.isPrivate }
        shownGroups = groupsSignature()
        // An empty private area says so in both views, in place of a blank list.
        val list = listView && !(privateOnly && shownPrivate == 0)
        pictures.clear()
        builtFor = gridWidth()
        scroll.isVisible = !list; tabList.root.isVisible = list
        if (list) { body.removeAllViews(); tabList.render() } else renderBody()
        renderPrivate()
        renderBottom(); fit()
    }

    private fun short(ui: PrivateUi) = ui.size == PrivateUi.Size.SHORT

    /** The header and actions that stay in sight; see [renderBody] for a phone on its side in Cards. */
    private fun renderPrivate() {
        privateHead.removeAllViews(); privateBar.removeAllViews(); chipSlot.removeAllViews()
        if (!privateOnly) return
        val ui = PrivateUi(context, theme.kit)
        if (!short(ui)) {
            val block = privateBlock(ui, header = true)
            privateHead.addView(if (ui.size == PrivateUi.Size.COMPACT) block.apply { setPadding(ui.gap, ui.gap, ui.gap, 0) } else ui.column(block, LIST_MAX_DP))
            return
        }
        private.area?.let { chipSlot.addView(ui.statusChip(ui.statusOf(it.on, it.locked)), FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.gap }) }
        // In Cards (and the empty state) the actions are part of the scrolling body, so the cards keep the height.
        if (tabList.root.isVisible) privateBar.addView(privateBlock(ui, header = false))
    }

    private fun privateBlock(ui: PrivateUi, header: Boolean) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val area = private.area
        val n = model.tabs.count { it.isPrivate }
        if (header) addView(ui.header(context.getString(R.string.private_tabs), if (n == 0) context.getString(R.string.no_private_tabs) else privateCount(n), area?.let { ui.statusOf(it.on, it.locked) }))
        if (area == null) return@apply
        if (!area.on) addView(kit.text(context.getString(R.string.private_set_passcode), 12.5f, kit.mute).apply { setPadding(ui.gap, 0, ui.gap, ui.dp(2)) })
        addView(privateActions(context, kit, area, n) { if (view.isVisible) render() })
    }

    private fun privateCount(n: Int) = context.resources.getQuantityString(R.plurals.private_tab_count, n, n)

    /** Scrolls instead of pushing the tabs off the screen when the text is large. */
    private fun cappedScroll(): ScrollView = object : ScrollView(context) {
        override fun onMeasure(w: Int, h: Int) =
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(dp(resources.configuration.screenHeightDp * 2 / 5), MeasureSpec.AT_MOST))
    }.apply { isVerticalScrollBarEnabled = false }

    /**
     * The tabs changed while the switcher is open (a title, an icon, sound, a tab opened or closed by a page). The list follows at once,
     * row by row, keeping its scroll position; the cards are thumbnails and are redrawn when the switcher opens or a card is acted on.
     */
    fun tabsChanged() {
        if (!view.isVisible) return
        // The header's count, "Close all" and the empty state follow the number of private tabs.
        if (privateOnly && model.tabs.count { it.isPrivate } != shownPrivate) { render(); return }
        if (groupsSignature() != shownGroups) { render(); return }
        setCount()
        if (listView) tabList.render()
    }

    private fun groupsSignature(): Any = listOf(chips.switcher.signature(), model.visible().map { listOf(it.id, model.groups.groupOf(it.id)) })

    /** The switcher closed: a filter or a half-finished drag must not be waiting the next time it opens. */
    fun closed() { pictures.clear(); privateOnly = false; tabList.only = null; tabList.cancelDrag(); tabList.reset() }

    /** The cards are out of sight: their pictures are let go. */
    fun releasePictures() = pictures.clear()

    /** One tab started or finished loading. */
    fun tabChanged(tab: EngineTab) { if (view.isVisible && listView) tabList.renderTab(tab) }

    /** Esc or Back while a row is being dragged, or while the list's filter is in use: that goes first. */
    fun onEscape(): Boolean = view.isVisible && listView && (tabList.cancelDrag() || tabList.onEscape())

    private fun setCount() {
        val n = model.tabs.count { it.isPrivate }
        val s = if (privateOnly) privateCount(n) else context.tabCountLabel(model.size, PrefKeys.MAX_TABS)
        if (countLabel.text.toString() != s) countLabel.text = s
        countLabel.setTextColor(if (TabLimit.allows(null, model.size)) kit.mute else kit.warn)
        // The private area's header already says how many: the count stays only where there is no header, and an empty area has no view to choose.
        countLabel.visibility = if (privateOnly && (n == 0 || !short(PrivateUi(context, theme.kit)))) View.INVISIBLE else View.VISIBLE
        viewSwitch.visibility = if (privateOnly && n == 0) View.INVISIBLE else View.VISIBLE
        // Outside the private area the group switcher stands where the count is, and carries the count.
        if (!privateOnly) countLabel.visibility = View.GONE
        groupSlot.isVisible = !privateOnly
        if (privateOnly) return
        val full = !TabLimit.allows(null, model.size)
        // At the limit, with every tab shown, the count alone says it: with the name before it, it would not fit a phone.
        val all = model.activeGroup == null && model.activeWorkspace == null
        val label = if (full && all) s else chips.switcher.name() + " \u00B7 " + model.visible().size
        // Made again only when what it shows changed, so a screen reader is not thrown off it by every title that arrives.
        val key = listOf(label, chips.switcher.signature(), kit.ink, kit.surfacePill)
        if (groupSlot.tag != key) {
            groupSlot.tag = key; groupSlot.removeAllViews()
            groupSlot.addView(chips.switcher.chip(label, if (full) kit.warn else kit.ink), FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
    }

    /** The count ("7 of 12 tabs") and the Cards | List choice. */
    private fun renderViewRow() {
        setCount()
        viewSwitch.removeAllViews()
        viewSwitch.background = GradientDrawable().apply { cornerRadius = dp(27).toFloat(); setColor(kit.surfacePill) }
        viewSwitch.setPadding(dp(3), dp(3), dp(3), dp(3))
        PhoneTabView.entries.forEach { v ->
            val sel = v == prefs.phoneTabView
            viewSwitch.addView(TextView(context).apply {
                text = v.words(context); gravity = Gravity.CENTER; textSize = 13f; maxLines = 1; setPadding(dp(16), 0, dp(16), 0)
                setTextColor(if (sel) kit.ink else kit.mute); if (sel) setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = if (sel) GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(kit.surfaceCard); setStroke(dp(1), kit.line) } else null
                contentDescription = context.getString(if (v == PhoneTabView.LIST) R.string.show_tabs_as_list else R.string.show_tabs_as_cards); isSelected = sel; isClickable = true; isFocusable = true
                minHeight = dp(48); minimumHeight = dp(48); minWidth = dp(48)
                setOnClickListener { if (prefs.phoneTabView != v) { prefs.phoneTabView = v; render() } }
                announceAs()
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
    }

    /**
     * Sizes that follow the window. The list is at most 640 dp wide and centred (a tablet held upright). When the keyboard is up the
     * window is short: the pills and the bottom bar step aside so the search field and its matches keep the room.
     */
    private fun fit() {
        val w = view.width; val h = view.height
        if (w <= 0 || h <= 0) return
        (tabList.root.layoutParams as FrameLayout.LayoutParams).let { lp -> val want = if (w > dp(LIST_MAX_DP)) dp(LIST_MAX_DP) else FrameLayout.LayoutParams.MATCH_PARENT; if (lp.width != want) { lp.width = want; tabList.root.layoutParams = lp } }
        val tight = listView && h < dp(TIGHT_DP)
        val showPills = !tight && !privateOnly
        if (pills.isVisible != showPills) pills.isVisible = showPills
        // A phone on its side is short without any keyboard: the private area keeps "All tabs" and "Done" until one is really up.
        val keyboard = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        val hideBar = tight && (!privateOnly || keyboard)
        if (actionBar.isVisible == hideBar) actionBar.isVisible = !hideBar
        val showPrivate = !(tight && keyboard)
        if (privateHead.isVisible != showPrivate) { privateHead.isVisible = showPrivate; privateBar.isVisible = showPrivate }
    }

    private fun renderPills() {
        pills.removeAllViews()
        val track = LinearLayout(context).apply { background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(kit.surfacePill) }; setPadding(dp(3), dp(3), dp(3), dp(3)) }
        GridMode.entries.filter { !(listView && it == GridMode.GROUPS) }.forEach { m ->
            val sel = m == mode
            val label = if (m == GridMode.TABS) context.getString(R.string.tabs_with_count, model.visible().size) else m.words(context)
            track.addView(TextView(context).apply {
                text = label; gravity = Gravity.CENTER; textSize = 13f; maxLines = 1; contentDescription = label; minHeight = dp(48); isFocusable = true
                setTextColor(if (sel) kit.ink else kit.mute); if (sel) setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = if (sel) GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(kit.surfaceCard); setStroke(dp(1), kit.line) } else null
                setOnClickListener { pick(m) }; announceAs(selected = { sel })
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        pills.addView(track, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun pick(m: GridMode) {
        if (m == mode) return
        when (m) {
            GridMode.GUEST -> StyledDialog.show(context, theme.kit, context.getString(R.string.start_guest_title),
                context.getString(R.string.start_guest_body), positive = context.getString(R.string.start_guest)) { if (session.browseAsGuest()) { mode = GridMode.GUEST; render() } }
            else -> {
                if (session.profiles.isGuest) session.switchProfile(session.profiles.leaveGuestTarget())
                mode = m; render()
            }
        }
    }

    private fun renderBody() {
        pictures.clear()
        body.removeAllViews()
        if (privateOnly) {
            val ui = PrivateUi(context, theme.kit)
            val mine = model.tabs.filter { it.isPrivate }
            if (short(ui)) body.addView(privateBlock(ui, header = false))
            body.addView(
                if (mine.isEmpty()) ui.emptyState(context.getString(R.string.no_private_tabs), context.getString(R.string.private_no_history),
                    ui.button(context.getString(R.string.add_private_tab), null, PrivateUi.Tone.PRIMARY) { if (actions.open(null, private = true) != null) done() })
                else grid(mine))
            return
        }
        val list = model.visible()
        if (mode == GridMode.GROUPS) {
            val groups = model.groups.all()
            if (groups.isEmpty()) body.addView(empty(context.getString(R.string.no_groups_yet), context.getString(R.string.no_groups_hint)))
            groups.forEach { g ->
                val members = list.filter { model.groups.groupOf(it.id) == g.id }
                if (members.isEmpty()) {
                    // A closed group is one row: a tap brings its tabs back.
                    if (model.groups.count(g.id) == 0 && !g.privateOnly) body.addView(ClosedGroupRows(context, theme, model, chips).row(g, compact = false) { actions.openGroup(it); done() })
                    return@forEach
                }
                body.addView(header(g.name, members.size, model.groups.color(g)).apply { minimumHeight = dp(48); setOnLongClickListener { chips.groupMenu(g, it); true } })
                body.addView(grid(members))
            }
            val rest = list.filter { model.groups.groupOf(it.id) == null }
            if (rest.isNotEmpty() && groups.isNotEmpty()) { body.addView(header(context.getString(R.string.ungrouped), rest.size, kit.faint)); body.addView(grid(rest)) }
        } else {
            if (mode == GridMode.GUEST) body.addView(banner(context.getString(R.string.guest_banner)))
            body.addView(grid(list))
        }
    }

    private fun header(name: String, n: Int, color: Int) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(12), dp(6), dp(2))
        addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) } }, LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(8) })
        addView(kit.text("$name \u00B7 $n", 13f, kit.ink, bold = true).apply { isAccessibilityHeading = true })
    }
    private fun banner(t: String) = kit.text(t, 12.5f, kit.mute).apply { setPadding(dp(6), dp(4), dp(6), dp(6)) }
    private fun empty(a: String, b: String) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(16), dp(48), dp(16), dp(48))
        addView(kit.text(a, 16f, kit.ink, bold = true).apply { gravity = Gravity.CENTER }); addView(kit.text(b, 13f, kit.mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) })
    }

    private fun grid(list: List<EngineTab>): View {
        val avail = gridWidth() - dp(20)
        val cols = if (privateOnly) PrivateUi(context, theme.kit).columns(avail) else COLS
        val cardW = (avail - dp(8) * 2 * cols) / cols
        val g = GridLayout(context).apply { columnCount = cols; clipChildren = false }
        list.forEachIndexed { i, tab ->
            g.addView(pictures.cell(context, cardW, now = i < cols * ROWS_AT_ONCE) { card(tab, cardW) },
                GridLayout.LayoutParams().apply { width = cardW; height = ViewGroup.LayoutParams.WRAP_CONTENT; setMargins(dp(8), dp(8), dp(8), dp(4)) })
        }
        return g
    }

    private fun card(tab: EngineTab, cardW: Int): View {
        val sel = tab === model.current; val priv = tab.isPrivate; val pinned = model.isPinned(tab)
        val ui = PrivateUi(context, theme.kit)
        val muteInk = if (priv) ui.onSurfaceMute else kit.mute
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(2), dp(6), dp(8))
            if (priv) {
                background = ui.cardBackground(sel)
                contentDescription = listOfNotNull(context.getString(R.string.private_tab_listed, chips.tabTitle(tab)), context.getString(R.string.state_selected).takeIf { sel }, context.getString(R.string.state_sleeping).takeIf { tab.isSleeping },
                    if (tab.isMuted) context.getString(R.string.state_muted) else context.getString(R.string.state_playing_sound).takeIf { tab.isAudible }, context.getString(R.string.state_pinned).takeIf { pinned }).joinToString(", ")
                isSelected = sel
            } else {
                background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(kit.surfaceCard); setStroke(if (sel) dp(2) else 1, if (sel) kit.accent else kit.line) }
                elevation = dp(if (sel) 3 else 1).toFloat()
            }
            isFocusable = true
            setOnClickListener { actions.select(tab); done() }
            announceAs(selected = { sel })
        }
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(dp(4), 0, 0, 0); minimumHeight = dp(48) }
        head.addView(chips.faviconView(tab, 18), LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) })
        head.addView(TextView(context).apply { text = if (priv) chips.tabTitle(tab) else chips.tabLabel(tab); contentDescription = if (priv) null else chips.spokenLabel(tab); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 12.5f; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(if (priv) ui.onSurface else kit.ink) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        fun badge(icon: String, label: String) = head.addView(kit.icon(icon, muteInk, 14).apply { contentDescription = label }, LayoutParams(dp(18), dp(18)))
        if (pinned) badge("pin", context.getString(R.string.pinned))
        if (tab.isMuted) badge("mute", context.getString(R.string.muted)) else if (priv && tab.isAudible) badge("volume", context.getString(R.string.playing_sound))
        if (priv && tab.isSleeping) badge("moon", context.getString(R.string.sleeping))
        model.groups.get(model.groups.groupOf(tab.id))?.let { g -> head.addView(groupDot(context, model.groups.color(g), g.name), LayoutParams(dp(10), dp(10)).apply { marginStart = dp(4) }) }
        head.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_close); background = pressFeedback(context); contentDescription = context.getString(R.string.close_tab_named, chips.tabTitle(tab)); setPadding(dp(16), dp(16), dp(16), dp(16)); setColorFilter(muteInk)
            setOnClickListener { closeWithUndo(tab) }; announceAs()
        }, LayoutParams(dp(48), dp(48)))
        card.addView(head, LayoutParams(-1, LayoutParams.WRAP_CONTENT))
        // A phone on its side: the private cards are wider than tall, so more than one row can be seen.
        val previewH = if (privateOnly && short(ui)) (cardW * .62f).toInt().coerceAtMost(dp(130)) else cardW.coerceAtMost(dp(230))
        card.addView(preview(tab, priv), LayoutParams(-1, previewH))
        // The tab's menu (move it to a group, pin, close) on a long press, as a row of the list has it.
        card.setOnLongClickListener { chips.tabMenu(tab, it); true }
        swipeToClose(card, cardW, pinned, { signals.toast(context.getString(R.string.pinned_unpin_first)) }) { closeWithUndo(tab) }
        return card
    }

    /** The same emblem the card header shows for the page (its favicon), so the preview and the header never disagree. */
    private fun internalEmblem(tab: EngineTab, color: Int): View {
        tab.favicon?.let { bmp -> return ImageView(context).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_CENTER } }
        val name = when (io.github.mackweb.browser.engine.InternalPage.parse(tab.url)) {
            io.github.mackweb.browser.engine.InternalPage.ABOUT -> "heart"; io.github.mackweb.browser.engine.InternalPage.SETTINGS -> "settings"
            io.github.mackweb.browser.engine.InternalPage.DOWNLOADS -> "download"; io.github.mackweb.browser.engine.InternalPage.HISTORY -> "history"
            else -> "star"
        }
        return kit.icon(name, color, 40)
    }

    private fun preview(tab: EngineTab, priv: Boolean): View {
        // A locked tab shows nothing of its page: no picture, icon, title or site.
        val locked = chips.hidden(tab)
        val pictured = !locked && thumbs.hasThumb(tab)
        val holder = FrameLayout(context).apply {
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(10).toFloat()) } }; clipToOutline = true
        }
        if (pictured) {
            val picture = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(kit.surfacePill); if (tab.isSleeping) alpha = .55f }
            holder.addView(picture, FrameLayout.LayoutParams(-1, -1))
            pictures.add(picture, tab)
        } else {
            val internal = !locked && MapPages.isInternal(tab.url)
            val ui = PrivateUi(context, theme.kit)
            val accent = if (priv) ui.surfaceAccent else kit.accent
            holder.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf((kit.accent and 0x00FFFFFF) or 0x55000000, if (priv) style.privateStripBg else kit.surfacePill))
            holder.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                if (internal) addView(internalEmblem(tab, accent), LayoutParams(dp(52), dp(52)))
                else if (locked) addView(kit.icon("lock", accent, 34), LayoutParams(dp(34), dp(34)))
                else addView(TextView(context).apply { text = ShieldsRequestFilter.hostOf(tab.url)?.removePrefix("www.")?.take(1)?.uppercase() ?: "?"; textSize = 34f; setTextColor(accent); gravity = Gravity.CENTER })
                addView(kit.text(if (tab.isSleeping) context.getString(R.string.sleeping) else if (locked) context.getString(R.string.locked) else if (internal) tab.title.ifBlank { "Mack" } else (ShieldsRequestFilter.hostOf(tab.url) ?: ""), 12f, if (priv) ui.onSurfaceMute else kit.mute).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(8), dp(4), dp(8), 0) })
            }, FrameLayout.LayoutParams(-1, -1))
        }
        return holder
    }

    private fun closeWithUndo(tab: EngineTab) {
        val restorable = !tab.isPrivate && !session.profiles.isGuest && !MapPages.isInternal(tab.url)
        actions.close(tab)
        if (listView) tabsChanged() else render() // the list drops one row and keeps its place; the cards are laid out again
        showSnack(context.getString(R.string.tab_closed), if (restorable) context.getString(R.string.undo) else null) { actions.reopenClosed(); if (listView) tabsChanged() else render() }
    }

    private fun showSnack(text: String, action: String?, onAction: () -> Unit) {
        hideSnack?.let { signals.ui.removeCallbacks(it) }
        snackRow.removeAllViews()
        snackRow.background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0xF2202733.toInt()) }
        snackRow.setPaddingRelative(dp(16), 0, dp(6), 0)
        snackRow.addView(TextView(context).apply { this.text = if (action != null) "$text \u00B7" else text; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER_VERTICAL }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
        if (action != null) snackRow.addView(TextView(context).apply {
            this.text = action; setTextColor(0xFF8AB4FF.toInt()); textSize = 14f; setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0)
            background = pressFeedback(context); contentDescription = action; isFocusable = true
            setOnClickListener { snackRow.isVisible = false; onAction() }; announceAs()
        }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
        snackRow.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        snackRow.isVisible = true
        hideSnack = Runnable { snackRow.isVisible = false }.also { signals.ui.postDelayed(it, 6000) }
    }

    private fun renderBottom() {
        actionBar.removeAllViews()
        fun text(label: String, onClick: () -> Unit) = TextView(context).apply {
            text = label; textSize = 13.5f; setTextColor(kit.ink); gravity = Gravity.CENTER; maxLines = 1; setPadding(dp(10), 0, dp(10), 0); minHeight = dp(48); minWidth = dp(48)
            background = pressFeedback(context); isClickable = true; isFocusable = true; setOnClickListener { onClick() }; announceAs()
        }
        fun private() = LinearLayout(context).apply {
            gravity = Gravity.CENTER; setPaddingRelative(dp(14), 0, dp(16), 0); isClickable = true; isFocusable = true; minimumHeight = dp(48)
            contentDescription = context.getString(R.string.new_private_tab)
            if (private.area != null) contentDescription = context.getString(R.string.private_tabs)
            background = kit.ripple(GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(kit.surfacePill) }, dp(24))
            addView(kit.icon("private", kit.ink, 18), LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            addView(kit.text(context.getString(R.string.private_word), 13.5f, kit.ink, bold = true))
            setOnClickListener { privatePressed() }; announceAs()
        }
        fun newTab(private: Boolean) = TextView(context).apply {
            text = context.getString(R.string.add_new_tab); if (privateOnly) { text = context.getString(R.string.add_private_tab) }
            textSize = 14f; setTextColor(style.onAccent); setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER; setPadding(dp(18), 0, dp(18), 0); minHeight = dp(48)
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(kit.accent) }; isClickable = true; isFocusable = true; announceAs()
            setOnClickListener { if (actions.open(null, private = private) != null || !private) done() }
        }
        // Cards on a narrow screen: five controls do not fit one line, so Close all and Group get their own above.
        // In the private area the same happens to "All tabs" when large text would squeeze "Done" off the line.
        val large = context.resources.configuration.fontScale >= 1.3f
        val stacked = (if (privateOnly) large else !listView) && gridWidth() < dp(480) // not view.width: it is 0 on the first build
        actionBar.orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        val upper = if (stacked) LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }.also { actionBar.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) } else actionBar
        val row = if (stacked) LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }.also { actionBar.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) } else actionBar
        if (privateOnly) {
            upper.addView(text(context.getString(R.string.all_tabs)) { privateOnly = false; render() }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        else {
            // The list: groups are made from a row's own menu there, and "Close all" joins in when there is room for it.
            if (!listView || gridWidth() >= dp(480)) upper.addView(text(context.getString(R.string.close_all)) { confirmCloseAll() }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            if (!listView) upper.addView(text(context.getString(R.string.group)) { groupCurrent() }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            row.addView(private(), LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        row.addView(View(context), LayoutParams(0, 1, 1f))
        row.addView(
            newTab(privateOnly || session.profiles.isGuest),
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(4); marginEnd = dp(4) })
        row.addView(text(context.getString(R.string.done)) { done() }.apply { setTypeface(typeface, android.graphics.Typeface.BOLD) }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    /** Into the private area, after the passcode when there is one and it is needed. A Guest just gets a new private tab. */
    private fun privatePressed() {
        val area = private.area
        if (area == null || session.profiles.isGuest) { if (actions.open(null, private = true) != null) done(); return }
        area.enter { privateOnly = true; render() }
    }

    private fun confirmCloseAll() {
        val group = model.groups.get(model.activeGroup)
        val inGroup = group != null
        val n = if (inGroup) model.visible().size else model.size
        val title = if (group != null) context.resources.getQuantityString(R.plurals.close_group_tabs_title, n, n, group.name) else context.resources.getQuantityString(R.plurals.close_all_tabs_title, n, n)
        StyledDialog.show(context, theme.kit, title, context.getString(R.string.close_all_body), positive = context.getString(R.string.close_all), danger = true) {
            // With one group shown only its tabs close; "All tabs" closes every tab and keeps the groups.
            if (inGroup) tabs.closeShown() else { tabs.closeAll(keepHidden = true, keepGroups = true); actions.open(null, private = session.profiles.isGuest) }
            done()
        }
    }

    private fun groupCurrent() {
        val cur = model.current ?: return
        mode = GridMode.GROUPS
        if (model.groups.groupOf(cur.id) == null) chips.switcher.newGroupWith(cur) // the grid redraws once the group is made
        else render()
    }

    private companion object { const val COLS = 2; const val ROWS_AT_ONCE = 3; const val LIST_MAX_DP = 640; const val TIGHT_DP = 430 }
}

/**
 * A card of either tab grid: swiped sideways it slides away, and far enough closes its tab. A pinned one springs back, and [refused]
 * says why.
 */
internal fun swipeToClose(card: View, cardW: Int, pinned: Boolean, refused: () -> Unit, close: () -> Unit) {
    var downX = 0f; var downY = 0f; var dragging = false
    val slop = android.view.ViewConfiguration.get(card.context).scaledTouchSlop
    card.setOnTouchListener { v, ev ->
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downX; val dy = ev.rawY - downY
                if (!dragging && abs(dx) > slop * 2 && abs(dx) > abs(dy) * 1.5f) { dragging = true; v.cancelLongPress(); v.isPressed = false; v.parent?.requestDisallowInterceptTouchEvent(true) }
                if (dragging) { v.translationX = if (pinned) dx * .25f else dx; v.alpha = 1f - (abs(v.translationX) / (cardW * 1.2f)).coerceAtMost(.7f) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                val dx = ev.rawX - downX
                if (ev.actionMasked == MotionEvent.ACTION_UP && CardSwipe.shouldClose(dx, cardW.toFloat(), pinned)) {
                    v.animate().translationX(if (dx > 0) cardW * 1.3f else -cardW * 1.3f).alpha(0f).setDuration(140).withEndAction { close() }.start()
                } else {
                    v.animate().translationX(0f).alpha(1f).setDuration(160).start()
                    if (pinned && abs(dx) > cardW * CardSwipe.DISMISS_FRACTION) refused()
                }
                dragging = false; return@setOnTouchListener true
            }
        }
        dragging
    }
}
