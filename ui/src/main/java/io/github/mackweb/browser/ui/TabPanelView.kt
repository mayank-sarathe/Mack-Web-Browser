package io.github.mackweb.browser.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.TabLimit
import io.github.mackweb.browser.engine.TabListFilter
import io.github.mackweb.browser.engine.TabListNav
import io.github.mackweb.browser.engine.TabPanelList
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsRequestFilter

/** What a tab panel needs from whoever places it ([TabBarHost]). */
interface TabPanelHost {
    /** The last input was a finger: rows and buttons grow to 48 dp and every row shows its close button. A mouse gets 40 dp rows. */
    val touchInput: Boolean
    /** Right-to-left layout: arrows and the Left / Right keys mirror. */
    val rtl: Boolean
    /** The rail's handle or search button: the full panel opens over the page. */
    fun openFloating(focusSearch: Boolean = false)
    /** The handle at the panel's foot was pressed ([floating]: on the panel that is open over the page). */
    fun handlePressed(floating: Boolean)
}

/**
 * The side tab panel: group switcher and search on top, pinned tabs as a tile grid, groups as collapsible sections, one row per tab,
 * and a footer that never scrolls away (New tab, Support heart, the tab count, the layout gear, the collapse handle).
 * With [compact] it draws as a 56 dp rail of icons. [TabBarHost] owns two of these: the one beside the page, and a [floating] one
 * that opens over the page from the rail or from hidden.
 *
 * It is state-aware without rebuilding: every tab, tile and group header keeps its view for as long as it exists ([Row], [Tile],
 * [Header]) and [render] only rebinds the ones whose state really changed, then moves views only when the order changed. A new title,
 * a favicon that arrives or a tab that starts playing sound therefore touches one row, keeps the focus and the scroll position, and
 * never makes the list jump (rows have a fixed height).
 */
class TabPanelView(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel,
    private val chips: TabChips, private val actions: TabActions, private val host: TabPanelHost, val floating: Boolean,
    /**
     * The phone's tab switcher shows this same list ([MobileTabGrid], "List"): no header and no footer (the switcher has its own), the
     * search field under the list where the thumb is, rows with the site under the title, and a sideways swipe that closes a tab.
     */
    private val phone: Boolean = false,
    private val toast: (String) -> Unit = {},
) {
    private val kit get() = theme.kit
    private val style get() = theme.style
    private fun dp(v: Int) = context.dpPx(v)

    /** Draw as a rail of icons. Set by the host from the layout decision, before [render]. */
    var compact = false
    /** The panel is on the end edge, so its inner line and its arrows face the other way. */
    var atEnd = false
    /** Room kept free under the footer for the MackDex dock. */
    var extraBottomPx = 0
    /** What the handle at the foot does here, for TalkBack and the tooltip: "Collapse tab panel", "Expand tab panel", "Keep tab panel open" ... */
    var handleLabel = context.getString(R.string.collapse_tab_panel)
    /** The handle's arrows point away from the panel's own edge (it opens further) instead of towards it (it closes). */
    var handleOpens = false
    /** The mouse pointer entered or left the panel (hover-open and the delayed close are the host's). */
    var onPointer: (inside: Boolean) -> Unit = {}
    /** A finger or a mouse was just used on the panel. */
    var onInput: (touch: Boolean) -> Unit = {}
    /** How a tab is closed from here (the close button, a swipe, Delete, middle-click, TalkBack). The phone's list closes with an Undo. */
    var closeTab: (EngineTab) -> Unit = { actions.close(it) }

    private var query = ""
    private var searchAsked = false
    private var styleGen = 0
    private var chromeSig: Any? = null
    private var lastCurrent: Int? = null
    private var entries: List<TabPanelList.Entry> = emptyList()
    private val rows = HashMap<Int, Row>()
    private val tiles = HashMap<Int, Tile>()
    private val headers = HashMap<Int, Header>()
    private var pressX = 0f
    private var pressY = 0f

    // ---- the fixed parts, built once ----
    private val wsDot = View(context)
    private val wsText = TextView(context).apply { textSize = 12.5f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTypeface(typeface, Typeface.BOLD) }
    private val wsChevron = ImageView(context)
    private val workspace = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true; setPaddingRelative(dp(10), 0, dp(8), 0)
        addView(wsDot, LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) })
        addView(wsText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(wsChevron, LayoutParams(dp(14), dp(14)))
        setOnClickListener { chips.switcher.show() }; announceAs()
    }
    private val searchBtn = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE; isClickable = true; isFocusable = true; contentDescription = context.getString(R.string.search_tabs); tooltipText = context.getString(R.string.search_tabs)
        setOnClickListener { if (compact) host.openFloating(focusSearch = true) else if (searchBox.isVisible && query.isEmpty()) hideSearch() else focusSearch() }; announceAs()
    }
    private val header = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(workspace, LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(4) })
        addView(searchBtn, LayoutParams(dp(40), dp(40)))
    }
    private val searchIcon = ImageView(context)
    private val searchEdit = EditText(context).apply {
        hint = context.getString(R.string.search_tabs); textSize = 13.5f; setSingleLine(); background = null; setPadding(0, 0, 0, 0)
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { val q = s?.toString().orEmpty(); if (q != query) { query = q; render() } }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        setOnEditorActionListener { _, _, _ -> openFirstMatch(); true }
        setOnKeyListener { _, code, e ->
            if (e.action != KeyEvent.ACTION_DOWN) false
            else when (code) {
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> { openFirstMatch(); true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { stops().firstOrNull()?.requestFocus(); true }
                else -> false
            }
        }
    }
    private val searchClear = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE; isClickable = true; isFocusable = true; contentDescription = context.getString(R.string.clear_search)
        setOnClickListener { searchEdit.setText(""); searchEdit.requestFocus() }; announceAs()
    }
    private val searchBox = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; isVisible = false; setPaddingRelative(dp(10), 0, dp(2), 0)
        addView(searchIcon, LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) })
        addView(searchEdit, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(searchClear, LayoutParams(dp(32), LayoutParams.MATCH_PARENT))
    }
    private val pinnedLabel = sectionLabel(context.getString(R.string.pinned))
    private val tabsLabel = sectionLabel(context.getString(R.string.tabs_word))
    private val grid = TileGrid(context)
    private val emptyNote = TextView(context).apply { text = context.getString(R.string.no_tabs_match); textSize = 13f; gravity = Gravity.CENTER; setPadding(dp(8), dp(20), dp(8), dp(20)) }
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; clipToPadding = false } // a lifted row is a little larger than its slot and must not be cut at the padding
    private val pressAnchor = View(context)
    private val scroll = ScrollView(context).apply {
        isFillViewport = true; isVerticalScrollBarEnabled = false
        addView(list, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        // The panel's background: a long press or a right-click opens the tab layout menu; a mouse double-click opens a new tab.
        val press = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { pressX = e.x; pressY = e.y; return false }
            override fun onLongPress(e: MotionEvent) { if (!phone) { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); actions.layoutMenu(anchorAtPress()) } }
            override fun onDoubleTap(e: MotionEvent): Boolean { if (e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) actions.open(null); return true }
        })
        setOnTouchListener { _, e -> press.onTouchEvent(e); false }
    }
    private val newTabIcon = ImageView(context)
    private val newTabText = TextView(context).apply { text = context.getString(R.string.new_tab); textSize = 13f; maxLines = 1; setTypeface(typeface, Typeface.BOLD) }
    private val newTab = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true
        addView(newTabIcon, LayoutParams(dp(18), dp(18)))
        addView(newTabText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
        setOnClickListener { actions.open(null) }; announceAs()
    }
    private val heart = chips.supportHeart(48)
    private val count = TextView(context).apply { textSize = 11.5f; gravity = Gravity.CENTER; maxLines = 1; fontFeatureSettings = "tnum" }
    private val gear = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE; isClickable = true; isFocusable = true; contentDescription = context.getString(R.string.tab_layout); tooltipText = context.getString(R.string.tab_layout)
        setOnClickListener { actions.layoutMenu(it) }; announceAs()
    }
    private val handle = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE; isClickable = true; isFocusable = true
        setOnClickListener { host.handlePressed(floating) }; announceAs()
    }
    private val footer = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        addView(heart, LayoutParams(dp(48), dp(48)))
        addView(count, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(gear, LayoutParams(dp(40), dp(40)))
        addView(handle, LayoutParams(dp(40), dp(40)))
    }
    private val footLine = View(context)
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        if (!phone) {
            addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
            addView(searchBox, LayoutParams(LayoutParams.MATCH_PARENT, dp(36)))
            addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            addView(footLine, LayoutParams(LayoutParams.MATCH_PARENT, 1))
            addView(newTab, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))
            addView(footer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            // The phone's list: the rows first and the search field under them, within reach of the thumb and right above the keyboard when it is up.
            addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            addView(searchBox, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
        }
    }
    /** The line between panel and page (none in ChromeOS, where the tone change is the edge). */
    private val edge = View(context)

    val root: FrameLayout = object : FrameLayout(context) {
        override fun dispatchHoverEvent(e: MotionEvent): Boolean {
            if (e.isFromSource(InputDevice.SOURCE_MOUSE)) when (e.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER -> { onInput(false); onPointer(true) }
                MotionEvent.ACTION_HOVER_EXIT -> onPointer(false)
            }
            return super.dispatchHoverEvent(e)
        }
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    onInput(e.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE)
                    // A mouse button going down ends the hover, which used to start the "pointer left" countdown: a panel the pointer had
                    // opened then closed under a long press or a drag. A press is the pointer being here.
                    if (floating) onPointer(true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (floating && e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE && (e.x < 0 || e.y < 0 || e.x > width || e.y > height)) onPointer(false) // let go outside: it has left
            }
            return super.dispatchTouchEvent(e)
        }
        override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean { pressX = e.x - scroll.left; pressY = e.y - scroll.top; return super.dispatchGenericMotionEvent(e) }
    }.apply {
        isVisible = false; isClickable = true // a press on the panel never falls through to the page under a floating panel
        addView(column, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(edge, FrameLayout.LayoutParams(1, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END))
        addView(pressAnchor, FrameLayout.LayoutParams(1, 1, Gravity.TOP or Gravity.LEFT)) // moved by translationX, from the left
        if (!phone) setOnContextClickListener { actions.layoutMenu(anchorAtPress()); true } // right-click on the background (a row takes its own first)
        ViewCompat.setAccessibilityPaneTitle(this, context.getString(R.string.tabs_word))
        if (floating) elevation = dp(8).toFloat()
    }

    init {
        ViewCompat.setAccessibilityDelegate(list, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(v: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(v, info)
                info.setCollectionInfo(AccessibilityNodeInfoCompat.CollectionInfoCompat.obtain(TabPanelList.tabIds(entries).size, 1, false))
            }
        })
        restyle()
    }

    // ---- drag to reorder (and, on the phone, swipe a row away) ----
    private val drag = TabDragController(context, model, actions, object : TabDragSurface {
        override val vertical = true
        override val container: ViewGroup get() = list
        override val grid: ViewGroup get() = this@TabPanelView.grid
        override val scroller: View get() = scroll
        override val bounds: View get() = root
        override val rtl: Boolean get() = host.rtl
        override fun entries() = entries
        override fun viewOf(index: Int): View? = when (val e = entries.getOrNull(index)) {
            is TabPanelList.Entry.Pinned -> tiles[e.tabId]?.view
            is TabPanelList.Entry.Group -> headers[e.groupId]?.view
            is TabPanelList.Entry.Tab -> rows[e.tabId]?.view
            null -> null
        }
        // A filter hides tabs, so "between these two rows" would not say where the tab really goes: no dragging while one is on.
        override fun canDrag(tabId: Int) = query.isEmpty()
        override fun menu(tabId: Int, anchor: View) { model.byId(tabId)?.let { chips.tabMenu(it, anchor, vertical = true) } }
        override fun dragEnded() {}
        override val swipeClose: ((Int) -> Unit)? get() = if (phone) ({ id: Int -> model.byId(id)?.let { closeTab(it) }; Unit }) else null
    }, { kit.accent }, toast)

    private val closedGroups = ClosedGroupRows(context, theme, model, chips)

    /** A tab is lifted or being dragged here. */
    val dragging: Boolean get() = drag.active
    /** Esc while dragging: the tab goes back. False when nothing was being dragged. */
    fun cancelDrag(): Boolean = drag.cancel()

    private fun sectionLabel(label: String) = TextView(context).apply { text = label; textSize = 11f; letterSpacing = .04f; setTypeface(typeface, Typeface.BOLD); setPadding(dp(6), dp(8), dp(6), dp(4)); ViewCompat.setAccessibilityHeading(this, true) }
    private fun anchorAtPress(): View { pressAnchor.translationX = pressX + scroll.left; pressAnchor.translationY = pressY + scroll.top; return pressAnchor }
    private fun setTextIfChanged(t: TextView, s: String) { if (t.text.toString() != s) t.text = s }

    // ---- theme, look and mode ----

    /** The theme or the MackDex look changed: recolours the fixed parts and makes every row, tile and header rebind on the next [render]. */
    /** The words set once on views this panel keeps, said again: a language change does not make the panel anew. */
    private fun reword() {
        pinnedLabel.text = context.getString(R.string.pinned); tabsLabel.text = context.getString(R.string.tabs_word)
        emptyNote.text = context.getString(R.string.no_tabs_match); newTabText.text = context.getString(R.string.new_tab)
        searchBtn.contentDescription = context.getString(R.string.search_tabs); searchBtn.tooltipText = searchBtn.contentDescription
        searchEdit.hint = context.getString(R.string.search_tabs); searchClear.contentDescription = context.getString(R.string.clear_search)
        gear.contentDescription = context.getString(R.string.tab_layout); gear.tooltipText = gear.contentDescription
    }

    fun restyle() {
        styleGen++; chromeSig = null
        reword()
        val k = kit; val s = style
        if (phone) root.background = GradientDrawable().apply { val r = dp(18).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f); setColor(s.sidePanelBg) }
        else root.setBackgroundColor(s.sidePanelBg)
        edge.setBackgroundColor(s.hairline); footLine.setBackgroundColor(k.line)
        workspace.background = kit.ripple(GradientDrawable().apply { cornerRadius = dp(s.sideRowRadiusDp.toInt().coerceAtMost(17)).toFloat(); setColor(s.pill) }, dp(s.sideRowRadiusDp.toInt().coerceAtMost(17)))
        wsText.setTextColor(k.ink); wsChevron.setImageDrawable(Icons.get("chevronDown", k.mute))
        searchBtn.setImageDrawable(Icons.get("search", k.ink)); searchBtn.background = s.sideControl(searchBtn, 20f)
        searchIcon.setImageDrawable(Icons.get("search", k.mute)); searchClear.setImageDrawable(Icons.get("close", k.mute)); searchClear.background = s.sideControl(searchClear, 16f)
        searchEdit.setTextColor(k.ink); searchEdit.setHintTextColor(k.faint)
        searchBox.background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(s.pill) }
        pinnedLabel.setTextColor(k.faint); tabsLabel.setTextColor(k.faint); emptyNote.setTextColor(k.mute)
        newTabIcon.setImageDrawable(Icons.get("plus", k.ink)); newTabText.setTextColor(k.ink); newTab.background = s.sideControl(newTab)
        gear.setImageDrawable(Icons.get("settings", k.mute)); gear.background = s.sideControl(gear, 20f)
        handle.background = s.sideControl(handle, 20f)
        if (root.isVisible) render()
    }

    /** Sizes, visibility and wording that depend on the mode (rail or full), the input (finger or mouse) and the edge. Runs only when one of them changed. */
    private fun applyChrome(touch: Boolean) {
        if (phone) {
            val sig = listOf(styleGen, host.rtl)
            if (sig == chromeSig) return
            chromeSig = sig
            edge.isVisible = false; searchBox.isVisible = true
            (searchBox.layoutParams as LayoutParams).let { it.height = dp(48); it.setMargins(dp(12), dp(6), dp(12), dp(8)); searchBox.layoutParams = it }
            (searchClear.layoutParams as LayoutParams).let { it.width = dp(48); searchClear.layoutParams = it }
            list.setPadding(dp(8), dp(8), dp(8), dp(8))
            grid.cell = dp(48); grid.gap = dp(8); grid.requestLayout()
            return
        }
        val showSearch = !compact && TabPanelList.showsSearch(model.size, searchAsked, query)
        val sig = listOf(compact, touch, atEnd, styleGen, showSearch, extraBottomPx, host.rtl, handleLabel, handleOpens)
        if (sig == chromeSig) return
        chromeSig = sig
        val pad = dp(8); val target = dp(if (touch) 48 else 40)
        edge.isVisible = style.sidePanelLine && !floating
        (edge.layoutParams as FrameLayout.LayoutParams).let { it.gravity = if (atEnd) Gravity.START else Gravity.END; edge.layoutParams = it }
        header.setPaddingRelative(if (compact) 0 else pad, 0, if (compact) 0 else dp(4), 0); header.gravity = if (compact) Gravity.CENTER else Gravity.CENTER_VERTICAL
        // In the rail the group switcher is its colour alone, above the search button.
        header.orientation = if (compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        (header.layoutParams as LayoutParams).let { it.height = if (compact) LayoutParams.WRAP_CONTENT else dp(if (touch) 56 else 48); header.layoutParams = it }
        wsText.isVisible = !compact; wsChevron.isVisible = !compact
        workspace.gravity = if (compact) Gravity.CENTER else Gravity.CENTER_VERTICAL
        workspace.setPaddingRelative(if (compact) 0 else dp(10), 0, if (compact) 0 else dp(8), 0)
        (wsDot.layoutParams as LayoutParams).let { it.marginEnd = if (compact) 0 else dp(8); it.width = dp(if (compact) 14 else 8); it.height = it.width; wsDot.layoutParams = it }
        (workspace.layoutParams as LayoutParams).let {
            it.width = if (compact) target else 0; it.weight = if (compact) 0f else 1f
            it.height = dp(if (touch) 48 else if (compact) 40 else 34); it.marginEnd = if (compact) 0 else dp(4); workspace.layoutParams = it
        }
        (searchBtn.layoutParams as LayoutParams).let { it.width = target; it.height = target; searchBtn.layoutParams = it }
        searchBox.isVisible = showSearch
        (searchBox.layoutParams as LayoutParams).let { it.height = dp(if (touch) 48 else 36); it.setMargins(pad, 0, pad, dp(4)); searchBox.layoutParams = it }
        (searchClear.layoutParams as LayoutParams).let { it.width = dp(if (touch) 48 else 32); searchClear.layoutParams = it }
        list.setPadding(if (compact) dp(4) else pad, dp(2), if (compact) dp(4) else pad, pad)
        grid.cell = dp(if (touch) 48 else 44); grid.gap = dp(6); grid.requestLayout()
        // New tab: a full-width row that never scrolls away; in the rail just its plus.
        newTabText.isVisible = !compact
        newTab.gravity = if (compact) Gravity.CENTER else Gravity.CENTER_VERTICAL
        newTab.setPadding(if (compact) 0 else dp(12), 0, if (compact) 0 else dp(12), 0)
        (newTab.layoutParams as LayoutParams).let { it.height = target; it.setMargins(if (compact) dp(4) else pad, dp(4), if (compact) dp(4) else pad, 0); newTab.layoutParams = it }
        // Footer: heart, count, gear and handle in one quiet line; stacked in the rail, where the count and the gear have no room.
        footer.orientation = if (compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        footer.setPaddingRelative(if (compact) 0 else pad, dp(4), if (compact) 0 else dp(4), dp(6) + extraBottomPx)
        count.isVisible = !compact; gear.isVisible = !compact
        (gear.layoutParams as LayoutParams).let { it.width = target; it.height = target; gear.layoutParams = it }
        (handle.layoutParams as LayoutParams).let { it.width = target; it.height = target; it.topMargin = if (compact) dp(2) else 0; handle.layoutParams = it }
        // The arrows point at the panel's own edge when the handle closes it and away from it when it opens it; both mirror with the edge.
        val towardsLeft = ((atEnd != host.rtl) == handleOpens)
        handle.setImageDrawable(Icons.get(if (towardsLeft) "chevronsLeft" else "chevronsRight", kit.mute))
        handle.contentDescription = handleLabel; handle.tooltipText = handleLabel
    }

    // ---- drawing the live state ----

    /** When set, only these tabs are listed (the phone grid's private view), whatever the workspace. */
    var only: ((EngineTab) -> Boolean)? = null

    /** Brings the panel in line with the tabs model. Cheap when little changed; skipped while the panel is not shown. */
    fun render() {
        if (!root.isVisible) return
        val touch = host.touchInput
        if (compact && (query.isNotEmpty() || searchAsked)) { searchAsked = false; query = ""; searchEdit.setText("") } // the rail has no field: a filter must not hide tabs there
        val vis = only?.let { model.tabs.filter(it) } ?: model.visible()
        val cur = model.current
        entries = TabPanelList.build(vis.map { it.id }, model.pinned, { model.groups.groupOf(it) }, chips::isCollapsed, cur?.id, query) { id ->
            model.byId(id)?.let { TabListFilter.matches(chips.tabTitle(it), chips.shownUrl(it), query) } == true
        }
        applyChrome(touch)
        setTextIfChanged(wsText, chips.switcher.name())
        workspace.contentDescription = chips.switcher.description(); workspace.tooltipText = context.getString(R.string.tab_groups)
        wsDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(chips.switcher.color()) }
        val full = !TabLimit.allows(null, model.size)
        setTextIfChanged(count, context.tabCountLabel(model.size, PrefKeys.MAX_TABS)); count.setTextColor(if (full) kit.warn else kit.mute)
        newTab.alpha = if (full) .5f else 1f
        newTab.contentDescription = if (full) context.getString(R.string.new_tab_limit, PrefKeys.MAX_TABS) else context.getString(R.string.new_tab)
        newTab.tooltipText = if (compact) newTab.contentDescription else null
        searchClear.visibility = if (query.isEmpty()) View.INVISIBLE else View.VISIBLE

        val total = TabPanelList.tabIds(entries).size
        var index = 0
        val tileViews = ArrayList<View>(); val listViews = ArrayList<View>()
        val liveRows = HashSet<Int>(); val liveTiles = HashSet<Int>(); val liveHeaders = HashSet<Int>()
        for (e in entries) when (e) {
            is TabPanelList.Entry.Pinned -> { val t = model.byId(e.tabId) ?: continue; val h = tiles.getOrPut(e.tabId) { Tile(e.tabId) }; h.bind(t, index++, total, touch); tileViews += h.view; liveTiles += e.tabId }
            is TabPanelList.Entry.Group -> { val g = model.groups.get(e.groupId) ?: continue; val h = headers.getOrPut(e.groupId) { Header(e.groupId) }; h.bind(g, e, touch); listViews += h.view; liveHeaders += e.groupId }
            is TabPanelList.Entry.Tab -> { val t = model.byId(e.tabId) ?: continue; val h = rows.getOrPut(e.tabId) { Row(e.tabId) }; h.bind(t, e.groupId, index++, total, touch); listViews += h.view; liveRows += e.tabId }
        }
        val want = ArrayList<View>()
        if (tileViews.isNotEmpty()) { if (!compact) want += pinnedLabel; want += grid; if (!compact && listViews.isNotEmpty()) want += tabsLabel }
        want += listViews
        if (query.isEmpty() && only == null) want += closedGroups.views(compact) { actions.openGroup(it) }
        if (entries.isEmpty() && query.isNotEmpty()) want += emptyNote
        sync(grid, tileViews); sync(list, want)
        rows.keys.retainAll(liveRows); tiles.keys.retainAll(liveTiles); headers.keys.retainAll(liveHeaders)
        // The tab in use is always in view (the top strip does the same); only when it changed, so scrolling by hand is never fought.
        if (cur?.id != lastCurrent) { lastCurrent = cur?.id; cur?.let { (rows[it.id]?.view ?: tiles[it.id]?.view) }?.let { reveal(it) } }
    }

    /** One tab's own state changed (it started or finished loading): only its row or tile is looked at. */
    fun renderTab(tab: EngineTab) { if (root.isVisible && (tab.id in rows || tab.id in tiles)) render() }

    /** Makes [parent]'s children exactly [want], in order, moving only what is out of place. */
    private fun sync(parent: ViewGroup, want: List<View>) {
        for (i in want.indices) {
            val child = want[i]
            if (parent.getChildAt(i) === child) continue
            (child.parent as? ViewGroup)?.removeView(child)
            parent.addView(child, i)
        }
        while (parent.childCount > want.size) parent.removeViewAt(parent.childCount - 1)
    }

    private fun reveal(target: View) = scroll.post {
        if (target.parent == null || scroll.height == 0) return@post
        val r = Rect(0, 0, target.width, target.height)
        scroll.offsetDescendantRectToMyCoords(target, r)
        if (r.top < scroll.scrollY) scroll.smoothScrollTo(0, r.top - dp(8)) else if (r.bottom > scroll.scrollY + scroll.height) scroll.smoothScrollTo(0, r.bottom - scroll.height + dp(8))
    }

    // ---- search ----

    /** Shows the search field and puts the cursor in it (the search button, Ctrl+Shift+A, or a letter typed on the list). */
    fun focusSearch(seed: String? = null): Boolean {
        if (compact || !root.isVisible) return false
        searchAsked = true; chromeSig = null; render()
        if (seed != null) { searchEdit.setText(seed); searchEdit.setSelection(seed.length) }
        searchEdit.requestFocus()
        if (context.resources.configuration.keyboard == android.content.res.Configuration.KEYBOARD_NOKEYS) searchEdit.post { (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(searchEdit, 0) }
        return true
    }

    private fun hideSearch() { searchAsked = false; chromeSig = null; (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(searchEdit.windowToken, 0); render() }

    private fun openFirstMatch() { TabPanelList.tabIds(entries).firstOrNull()?.let { model.byId(it) }?.let { clearSearch(); actions.select(it) } }

    private fun clearSearch() { if (query.isNotEmpty()) searchEdit.setText("") }

    /** Esc: first clears the filter, then closes the search field. False when there was nothing of the panel's to dismiss. */
    fun onEscape(): Boolean {
        if (query.isNotEmpty()) { clearSearch(); return true }
        if (searchEdit.hasFocus()) { hideSearch(); focusList(); return true }
        return false
    }

    /** A floating panel was closed: its filter must not be waiting there the next time it opens. */
    fun reset() {
        if (searchEdit.hasFocus()) (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(searchEdit.windowToken, 0)
        if (query.isNotEmpty() || searchAsked) { searchAsked = false; query = ""; searchEdit.setText(""); chromeSig = null }
    }

    // ---- keyboard ----

    val hasFocus: Boolean get() = root.findFocus() != null

    /** Tiles, group headers and rows, top to bottom: what Up, Down, Home and End walk. */
    private fun stops(): List<View> = (0 until grid.childCount).map { grid.getChildAt(it) } + (0 until list.childCount).map { list.getChildAt(it) }.filter { it.isFocusable && it !== grid }

    /** F6: the focus goes to the tab in use (or the first stop). False when the panel cannot take it. */
    fun focusList(): Boolean {
        if (!root.isVisible) return false
        val cur = model.current?.id
        val target = cur?.let { rows[it]?.view ?: tiles[it]?.view }?.takeIf { it.parent != null } ?: stops().firstOrNull() ?: newTab
        return target.requestFocus()
    }

    /** Shift+F10 or the Menu key: the menu of the focused tab or group. False when the focus is not on one. */
    fun menuForFocus(): Boolean {
        val f = root.findFocus() ?: return false
        rows.values.firstOrNull { it.view === f }?.let { h -> model.byId(h.tabId)?.let { chips.tabMenu(it, f, vertical = true) }; return true }
        tiles.values.firstOrNull { it.view === f }?.let { h -> model.byId(h.tabId)?.let { chips.tabMenu(it, f, vertical = true) }; return true }
        headers.values.firstOrNull { it.view === f }?.let { h -> model.groups.get(h.groupId)?.let { chips.groupMenu(it, f) }; return true }
        return false
    }

    /** Shared by every stop. [tabId] is the tab of a row or tile, [groupId] the group of a header. */
    private fun navKeys(tabId: Int?, groupId: Int?) = View.OnKeyListener { v, code, e ->
        if (e.action != KeyEvent.ACTION_DOWN) return@OnKeyListener false
        val all = stops(); val i = all.indexOf(v)
        fun go(k: TabListNav.Key): Boolean {
            if (k == TabListNav.Key.UP && i == 0 && searchBox.isVisible) return searchEdit.requestFocus()
            val n = TabListNav.next(all.size, i, k)
            if (n in all.indices && n != i) { all[n].requestFocus(); reveal(all[n]) }
            return true // at an end the focus stays where it is instead of wandering off into the page
        }
        val tab = tabId?.let { model.byId(it) }
        when {
            e.isAltPressed && tab != null && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) -> { actions.move(tab, if (code == KeyEvent.KEYCODE_DPAD_UP) -1 else 1); v.requestFocus(); reveal(v); true }
            e.isAltPressed || e.isCtrlPressed || e.isMetaPressed -> false
            code == KeyEvent.KEYCODE_DPAD_DOWN -> go(TabListNav.Key.DOWN)
            code == KeyEvent.KEYCODE_DPAD_UP -> go(TabListNav.Key.UP)
            code == KeyEvent.KEYCODE_MOVE_HOME -> go(TabListNav.Key.HOME)
            code == KeyEvent.KEYCODE_MOVE_END -> go(TabListNav.Key.END)
            groupId != null && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) -> {
                val g = model.groups.get(groupId)
                if (g != null && TabListNav.collapseFor(code == KeyEvent.KEYCODE_DPAD_LEFT, host.rtl, g.collapsed) != null) actions.toggleGroup(groupId)
                true
            }
            tab != null && (code == KeyEvent.KEYCODE_FORWARD_DEL || code == KeyEvent.KEYCODE_DEL) -> {
                if (!model.isPinned(tab)) { val next = all.getOrNull(i + 1) ?: all.getOrNull(i - 1); closeTab(tab); next?.takeIf { it.parent != null }?.requestFocus() }
                true
            }
            // Any letter or digit starts filtering: the focus jumps to the field with that character already in it.
            !compact && e.unicodeChar != 0 && Character.isLetterOrDigit(e.unicodeChar) -> focusSearch(String(Character.toChars(e.unicodeChar)))
            else -> false
        }
    }

    // ---- the pieces that live as long as their tab or group ----

    /** The page's icon, a letter badge until it has one, the Mack logo for the Start Page, a spinner while it loads, and a sound mark for the rail. */
    private inner class IconBox(sizeDp: Int) {
        private val size = dp(sizeDp)
        private val icon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, v.width * 0.22f) } }
        }
        private val letter = TextView(context).apply { gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = sizeDp * 0.45f; setTypeface(typeface, Typeface.BOLD); includeFontPadding = false }
        private val spinner = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply { isIndeterminate = true; isVisible = false }
        private val mark = View(context).apply { isVisible = false }
        val view = FrameLayout(context).apply {
            clipChildren = false; clipToPadding = false
            addView(icon, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            addView(letter, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            addView(spinner, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            addView(mark, FrameLayout.LayoutParams(dp(8), dp(8), Gravity.TOP or Gravity.END))
        }

        /** [soundMark]: show playing or muted as a dot on the icon's corner (rail rows and tiles, which have no room for the speaker). */
        fun bind(tab: EngineTab, loading: Boolean, soundMark: Boolean) {
            val bmp = chips.shownFavicon(tab)
            val start = chips.shownUrl(tab) == UrlPolicy.BLANK
            spinner.isVisible = loading
            if (loading) spinner.indeterminateTintList = ColorStateList.valueOf(kit.accent)
            icon.isVisible = !loading && (bmp != null || start); letter.isVisible = !loading && bmp == null && !start
            when {
                bmp != null -> { icon.setImageBitmap(bmp); icon.clipToOutline = true }
                // The Start Page is Mack's own page: it carries the real Mack logo (transparent background), never a drawn letter.
                start -> { icon.setImageResource(R.drawable.brand_logo_clear); icon.clipToOutline = false }
                else -> {
                    val h = ShieldsRequestFilter.hostOf(chips.shownUrl(tab)) ?: ""
                    letter.text = h.removePrefix("www.").take(1).uppercase().ifEmpty { "?" }
                    letter.background = GradientDrawable().apply { cornerRadius = size * 0.28f; setColor(chips.iconColor(h)) }
                }
            }
            val sound = soundMark && (tab.isMuted || tab.isAudible)
            mark.isVisible = sound
            if (sound) mark.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (tab.isMuted) kit.warn else kit.accent); setStroke(dp(1), style.sidePanelBg) }
            view.alpha = if (tab.isSleeping) .55f else 1f
        }
    }

    /** Everything a row or tile says about its tab, for TalkBack: "Title, site, selected, playing sound, sleeping, in group Research". */
    private fun describe(tab: EngineTab, selected: Boolean, pinned: Boolean, groupName: String?): String = buildList {
        add(chips.tabTitle(tab).let { if (pinned) context.getString(R.string.pinned_tab_named, it) else it })
        ShieldsRequestFilter.hostOf(chips.shownUrl(tab))?.removePrefix("www.")?.takeIf { it.isNotEmpty() && !chips.tabTitle(tab).contains(it, true) }?.let { add(it) }
        if (selected) add(context.getString(R.string.state_selected))
        if (tab.progress in 1..99) add(context.getString(R.string.state_loading))
        if (tab.isMuted) add(context.getString(R.string.state_muted)) else if (tab.isAudible) add(context.getString(R.string.state_playing))
        if (tab.isSleeping) add(context.getString(R.string.state_sleeping))
        if (tab.isPrivate) add(context.getString(R.string.state_private))
        if (groupName != null) add(context.getString(R.string.state_in_group, groupName))
    }.joinToString(", ")

    private fun isLoading(tab: EngineTab) = !tab.isSleeping && (tab.progress in 1..99 || tab.id in model.loadingRequested)

    /** The behaviour a row and a tile share: select, the tab menu, middle-click close, keys, TalkBack actions and the item position. */
    private fun wireTab(v: View, tabId: Int, position: () -> Int, selected: () -> Boolean) {
        fun tab() = model.byId(tabId)
        v.isClickable = true; v.isFocusable = true
        v.setOnClickListener { tab()?.let { clearSearch(); actions.select(it) } }
        drag.attach(v, tabId) // a long press lifts the tab: let go and its menu opens, move and it is dragged to a new place
        v.setOnContextClickListener { tab()?.let { t -> chips.tabMenu(t, v, vertical = true) }; true } // mouse right-click
        v.setOnGenericMotionListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_BUTTON_PRESS && e.actionButton == MotionEvent.BUTTON_TERTIARY) { tab()?.takeIf { !model.isPinned(it) }?.let { closeTab(it) }; true } else false }
        v.setOnKeyListener(navKeys(tabId, null))
        ViewCompat.setAccessibilityDelegate(v, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(h: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(h, info)
                info.setCollectionItemInfo(AccessibilityNodeInfoCompat.CollectionItemInfoCompat.obtain(position(), 1, 0, 1, false, selected()))
                info.isSelected = selected()
            }
        })
    }

    /** The TalkBack actions of a row or tile, named again whenever it is drawn again: the row is kept, and the language may have changed. */
    private fun sayActions(v: View, tabId: Int, ids: MutableList<Int>) {
        fun tab() = model.byId(tabId)
        ids.forEach { ViewCompat.removeAccessibilityAction(v, it) }; ids.clear()
        ids += ViewCompat.addAccessibilityAction(v, context.getString(R.string.close_tab)) { _, _ -> tab()?.let { closeTab(it) }; true }
        ids += ViewCompat.addAccessibilityAction(v, context.getString(R.string.pin_or_unpin)) { _, _ -> tab()?.let { actions.togglePin(it) }; true }
        ids += ViewCompat.addAccessibilityAction(v, context.getString(R.string.mute_or_unmute)) { _, _ -> tab()?.let { actions.toggleMute(it) }; true }
        ids += ViewCompat.addAccessibilityAction(v, context.getString(R.string.move_tab_up)) { _, _ -> tab()?.let { actions.move(it, -1) }; true }
        ids += ViewCompat.addAccessibilityAction(v, context.getString(R.string.move_tab_down)) { _, _ -> tab()?.let { actions.move(it, 1) }; true }
    }

    /** One tab in the list. Full: icon, title, sound / sleeping / private marks, close. Rail: the icon alone, with the title as its tooltip. */
    private inner class Row(val tabId: Int) {
        private var sig: Any? = null
        private var index = 0
        private var selected = false
        private val actionIds = mutableListOf<Int>()
        private var hovered = false
        private var closable = false
        private val barPaint = Paint()
        private var barOn = false
        private val box = IconBox(18)
        private val title = TextView(context).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = if (phone) 14f else 13f }
        /** The site, under the title: only in the phone's list, where a row has the height for two lines. */
        private val site = TextView(context).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 11.5f; isVisible = false }
        private val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(title); addView(site) }
        private val audio = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_INSIDE; isClickable = true; isFocusable = true; setOnClickListener { model.byId(tabId)?.let { actions.toggleMute(it) } }; announceAs() }
        private val moon = ImageView(context).apply { contentDescription = context.getString(R.string.sleeping) }
        private val glasses = ImageView(context).apply { contentDescription = context.getString(R.string.private_tab) }
        private val close = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE; isClickable = true; isFocusable = false; contentDescription = context.getString(R.string.close_tab)
            setOnClickListener { model.byId(tabId)?.let { closeTab(it) } }
        }
        val view: LinearLayout = object : LinearLayout(context) {
            // The group's colour runs down the start edge of its rows.
            override fun dispatchDraw(c: Canvas) {
                super.dispatchDraw(c)
                if (!barOn) return
                val w = dp(3).toFloat(); val inset = dp(5).toFloat()
                // In the Windows looks the selected row has its accent bar on this same edge: the group's colour sits just inside it, so both are seen.
                val x = if (selected && style.sideAccentBar) dp(5).toFloat() else 0f
                if (layoutDirection == View.LAYOUT_DIRECTION_RTL) c.drawRoundRect(width - x - w, inset, width - x, height - inset, w / 2, w / 2, barPaint) else c.drawRoundRect(x, inset, x + w, height - inset, w / 2, w / 2, barPaint)
            }
            // Hover is watched for the whole row, close button included, so the button does not blink when the pointer moves onto it.
            override fun dispatchHoverEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) { MotionEvent.ACTION_HOVER_ENTER -> { hovered = true; showClose() }; MotionEvent.ACTION_HOVER_EXIT -> { hovered = false; showClose() } }
                return super.dispatchHoverEvent(e)
            }
        }.apply {
            setWillNotDraw(false); gravity = Gravity.CENTER_VERTICAL
            addView(box.view, LayoutParams(dp(18), dp(18)))
            addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
            addView(audio, LayoutParams(dp(28), LayoutParams.MATCH_PARENT))
            addView(moon, LayoutParams(dp(15), dp(15)).apply { marginStart = dp(4) })
            addView(glasses, LayoutParams(dp(16), dp(16)).apply { marginStart = dp(4) })
            addView(close, LayoutParams(dp(32), LayoutParams.MATCH_PARENT))
            setOnFocusChangeListener { _, _ -> showClose() }
        }

        init { wireTab(view, tabId, { index }, { selected }) }

        /** With a mouse the close button shows on the tab in use and on the row under the pointer or the focus; with a finger on every row. Hidden, it keeps its place, so titles never shift. */
        private fun showClose() { close.visibility = if (compact || !closable) View.GONE else if (host.touchInput || selected || hovered || view.isFocused) View.VISIBLE else View.INVISIBLE }

        fun bind(tab: EngineTab, groupId: Int?, position: Int, total: Int, touch: Boolean) {
            index = position
            val sel = tab === model.current || tab === model.split
            val g = model.groups.get(groupId)
            val loading = isLoading(tab)
            val now = listOf(chips.tabTitle(tab), System.identityHashCode(tab.favicon), tab.url == UrlPolicy.BLANK, sel, tab === model.current, tab.isAudible, tab.isMuted, tab.isSleeping, tab.isPrivate, loading,
                g?.name, g?.let { model.groups.color(it) }, compact, touch, styleGen, total, ShieldsRequestFilter.hostOf(chips.shownUrl(tab)), only == null)
            if (now == sig) return
            sig = now; selected = sel; closable = !model.isPinned(tab)
            sayActions(view, tabId, actionIds)
            moon.contentDescription = context.getString(R.string.sleeping); glasses.contentDescription = context.getString(R.string.private_tab); close.contentDescription = context.getString(R.string.close_tab)
            val k = kit; val s = style
            (view.layoutParams as? LayoutParams ?: LayoutParams(LayoutParams.MATCH_PARENT, 0)).let { lp -> lp.height = dp(if (touch) 48 else 40) + (if (phone) dp(8) else 0); lp.bottomMargin = dp(s.sideGapDp); view.layoutParams = lp }
            view.gravity = if (compact) Gravity.CENTER else Gravity.CENTER_VERTICAL
            view.setPaddingRelative(if (compact) 0 else dp(if (g != null) 14 else 10), 0, 0, 0)
            view.background = s.sideTab(view, sel); view.isSelected = sel
            barOn = g != null; if (g != null) barPaint.color = model.groups.color(g)
            box.bind(tab, loading, soundMark = compact)
            setTextIfChanged(title, chips.tabTitle(tab)); texts.isVisible = !compact
            title.setTextColor(if (sel) s.tabText else s.tabTextDim); title.alpha = if (tab.isSleeping) .55f else 1f
            val siteName = if (!phone) null else if (chips.shownUrl(tab) == UrlPolicy.BLANK) context.getString(R.string.start_page_name) else ShieldsRequestFilter.hostOf(chips.shownUrl(tab))?.removePrefix("www.")?.takeIf { it.isNotEmpty() }
            site.isVisible = siteName != null
            if (siteName != null) { setTextIfChanged(site, siteName); site.setTextColor(k.faint); site.alpha = title.alpha }
            val sound = !compact && (tab.isMuted || tab.isAudible)
            audio.isVisible = sound
            if (sound) {
                audio.setImageDrawable(Icons.get(if (tab.isMuted) "mute" else "volume", if (tab.isMuted) k.warn else k.accent))
                audio.contentDescription = if (tab.isMuted) context.getString(R.string.tab_muted_tap) else context.getString(R.string.tab_playing_tap)
                audio.background = s.sideControl(audio, 14f); val p = dp(if (touch) 16 else 6); audio.setPadding(p, 0, p, 0)
                (audio.layoutParams as LayoutParams).let { lp -> lp.width = dp(if (touch) 48 else 28); audio.layoutParams = lp }
            }
            moon.isVisible = !compact && tab.isSleeping; if (moon.isVisible) moon.setImageDrawable(Icons.get("moon", k.mute))
            glasses.isVisible = !compact && tab.isPrivate && only == null; if (glasses.isVisible) glasses.setImageDrawable(Icons.get("private", k.accent)) // in the private-only list every row is one
            close.setImageDrawable(Icons.get("close", k.mute)); close.background = s.sideControl(close, 14f)
            (close.layoutParams as LayoutParams).let { lp -> lp.width = dp(if (touch) 48 else 32); close.layoutParams = lp }
            val pad = dp(if (touch) 16 else 9); close.setPadding(pad, 0, pad, 0)
            showClose()
            (texts.layoutParams as LayoutParams).let { lp -> val m = if (close.visibility == View.GONE) dp(8) else 0; if (lp.marginEnd != m) { lp.marginEnd = m; texts.layoutParams = lp } }
            view.contentDescription = describe(tab, sel, false, g?.name)
            view.tooltipText = if (compact) chips.tabTitle(tab) else null // in the rail the icon is all there is: the title is one hover away
            view.invalidate()
        }
    }

    /** A pinned tab: a tile in the grid at the top, favicon only, ringed in the accent when it is the tab in use. */
    private inner class Tile(val tabId: Int) {
        private var sig: Any? = null
        private var index = 0
        private var selected = false
        private val actionIds = mutableListOf<Int>()
        private val box = IconBox(20)
        val view = FrameLayout(context).apply { addView(box.view, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)) }

        init { wireTab(view, tabId, { index }, { selected }) }

        fun bind(tab: EngineTab, position: Int, total: Int, touch: Boolean) {
            index = position
            val sel = tab === model.current || tab === model.split
            val loading = isLoading(tab)
            val now = listOf(chips.tabTitle(tab), System.identityHashCode(tab.favicon), tab.url == UrlPolicy.BLANK, sel, tab.isAudible, tab.isMuted, tab.isSleeping, tab.isPrivate, loading, compact, touch, styleGen, total, ShieldsRequestFilter.hostOf(chips.shownUrl(tab)))
            if (now == sig) return
            sig = now; selected = sel
            sayActions(view, tabId, actionIds)
            view.background = style.sideTile(view, sel); view.isSelected = sel
            box.bind(tab, loading, soundMark = true)
            view.contentDescription = describe(tab, sel, true, null)
            view.tooltipText = chips.tabTitle(tab)
        }
    }

    /** A group's header: colour, name, count and a chevron. Tap or Enter collapses or expands; long-press or right-click edits. In the rail: the colour and the count. */
    private inner class Header(val groupId: Int) {
        private var sig: Any? = null
        private val square = View(context)
        private val name = TextView(context).apply { textSize = 13f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTypeface(typeface, Typeface.BOLD) }
        private val num = TextView(context).apply { textSize = 11.5f; maxLines = 1; fontFeatureSettings = "tnum"; setTypeface(typeface, Typeface.BOLD) }
        private val chevron = ImageView(context)
        val view = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true
            addView(square, LayoutParams(dp(10), dp(10)))
            addView(name, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
            addView(num, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(5) })
            addView(chevron, LayoutParams(dp(14), dp(14)).apply { marginStart = dp(6) })
            setOnClickListener { chips.headerPressed(groupId, this) }
            setOnLongClickListener { model.groups.get(groupId)?.let { g -> chips.groupMenu(g, this) }; true }
            setOnContextClickListener { model.groups.get(groupId)?.let { g -> chips.groupMenu(g, this) }; true } // mouse right-click
            setOnKeyListener(navKeys(null, groupId))
            ViewCompat.setAccessibilityHeading(this, true)
        }

        fun bind(g: TabGroups.Group, e: TabPanelList.Entry.Group, touch: Boolean) {
            val col = model.groups.color(g)
            val now = listOf(g.name, col, e.count, e.collapsed, compact, touch, styleGen, host.rtl)
            if (now == sig) return
            sig = now
            val k = kit; val s = style
            (view.layoutParams as? LayoutParams ?: LayoutParams(LayoutParams.MATCH_PARENT, 0)).let { lp -> lp.height = dp(if (touch) 48 else 36); lp.topMargin = dp(2); lp.bottomMargin = dp(s.sideGapDp); view.layoutParams = lp }
            view.gravity = if (compact) Gravity.CENTER else Gravity.CENTER_VERTICAL
            view.setPaddingRelative(if (compact) 0 else dp(6), 0, if (compact) 0 else dp(8), 0)
            view.background = s.sideControl(view)
            square.background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(col) }
            setTextIfChanged(name, g.name); name.setTextColor(k.ink); name.isVisible = !compact
            setTextIfChanged(num, e.count.toString()); num.setTextColor(k.mute)
            chevron.isVisible = !compact; chevron.setImageDrawable(Icons.get(if (e.collapsed) "chevron" else "chevronDown", k.mute)) // down when open; along the reading direction when closed
            val tabsWord = context.resources.getQuantityString(R.plurals.n_tabs, e.count, e.count)
            view.contentDescription = context.getString(R.string.tab_group_named, g.name, tabsWord)
            ViewCompat.setStateDescription(view, context.getString(if (e.collapsed) R.string.state_collapsed else R.string.state_expanded))
            view.tooltipText = if (compact) "${g.name}, $tabsWord" else null
        }
    }
}

/** The pinned tiles: as many square cells per row as fit (four in a 240 dp panel), one centred column in the rail. Follows the reading direction. */
private class TileGrid(context: Context) : ViewGroup(context) {
    var cell = 0
    var gap = 0
    private fun columns(width: Int) = ((width + gap) / (cell + gap).coerceAtLeast(1)).coerceAtLeast(1)

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val spec = MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(spec, spec)
        val lines = if (childCount == 0) 0 else (childCount + columns(w) - 1) / columns(w)
        setMeasuredDimension(w, lines * cell + (lines - 1).coerceAtLeast(0) * gap + (if (lines > 0) gap else 0))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val cols = columns(w)
        val lead = if (cols == 1) (w - cell) / 2 else 0
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        for (i in 0 until childCount) {
            val x = lead + (i % cols) * (cell + gap); val y = (i / cols) * (cell + gap)
            val left = if (rtl) w - x - cell else x
            getChildAt(i).layout(left, y, left + cell, y + cell)
        }
    }
}
