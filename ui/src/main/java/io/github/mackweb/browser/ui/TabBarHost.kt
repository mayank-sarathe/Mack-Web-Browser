package io.github.mackweb.browser.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.view.GestureDetector
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.TabBarPosition
import io.github.mackweb.browser.engine.TabLayoutPolicy
import io.github.mackweb.browser.engine.TabPanelMode

/**
 * Where the tabs are drawn. It owns the top strip and the side panel and is the only thing the shell ([BrowserView]) talks to about
 * either, so a rule such as "no tabs during a full-screen video" lives in one place ([apply]) instead of at every call site.
 *
 * The saved choice ([LayoutPrefs.tabLayout], [LayoutPrefs.tabPanelMode], [LayoutPrefs.tabPanelWidthDp]) goes through
 * [TabLayoutPolicy] on every layout pass; this class only draws the [decision]. Changing the layout moves views: no tab is
 * recreated and no page reloads.
 *
 * Views: [strip] goes above the toolbar. [frame] wraps the shell's body row; the panel beside the page is a child of that row (first or
 * last, so start and end follow the reading direction), and the panel that opens over the page from the rail or from hidden floats in
 * [frame] above it, so the page never moves.
 */
class TabBarHost(
    private val context: Context, private val theme: ChromeTheme, model: TabsModel, chips: TabChips, actions: TabActions,
    private val prefs: LayoutPrefs, private val signals: UiSignals, private val openSettings: () -> Unit,
) : TabPanelHost {
    private fun dp(v: Int) = context.dpPx(v)
    private val ui get() = signals.ui

    val strip = TabStripView(context, theme, model, chips, actions)
    private val docked = TabPanelView(context, theme, model, chips, actions, this, floating = false)
    private val floating = TabPanelView(context, theme, model, chips, actions, this, floating = true)

    /** What the window gets right now. Phone layout until the first [apply]. */
    var decision: TabLayoutPolicy.Decision = TabLayoutPolicy.resolve(TabLayoutPolicy.Request(false, 0, TabBarPosition.TOP))
        private set
    private var request: TabLayoutPolicy.Request? = null
    private var covered = false
    private var hostRow: LinearLayout? = null
    private var windowDp = 0
    private var hintedFor = TabLayoutPolicy.Reason.NONE

    /** Rows are 48 dp after a touch and 40 dp with a mouse. A tablet is mostly touched, so that is where it starts. */
    override var touchInput = true
        private set
    override val rtl: Boolean get() = frame.layoutDirection == View.LAYOUT_DIRECTION_RTL
    /** The panel is on the left edge of the screen, whatever the reading direction. */
    private val onLeft: Boolean get() = (decision.position == TabBarPosition.SIDE_END) == rtl

    /** The shell gives the keyboard focus back to the page (after Esc, or when a floating panel closes with the focus inside). */
    var focusPage: () -> Unit = {}

    // ---- the panel over the page ----
    private var floatOpen = false
    private var floatByHover = false
    private var floatAnim: ValueAnimator? = null
    private val hoverOpen = Runnable { showFloating(byHover = true) }
    private val hoverClose = Runnable { if (floatByHover && !floating.dragging) closeFloating() }
    /** Catches the tap outside a floating panel. Not shown for a panel the pointer opened: that one closes when the pointer leaves. */
    private val scrim = View(context).apply { isVisible = false; contentDescription = context.getString(R.string.close_tab_panel); setOnClickListener { closeFloating() }; announceAs() }
    /** Auto-hide: the pointer resting on the window edge shows the panel. It takes no clicks, so the page under it still works. */
    private val edgeSensor = View(context).apply {
        isVisible = false
        setOnHoverListener { _, e ->
            if (e.isFromSource(InputDevice.SOURCE_MOUSE)) when (e.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER -> { ui.removeCallbacks(hoverOpen); ui.postDelayed(hoverOpen, HOVER_OPEN_MS) }
                MotionEvent.ACTION_HOVER_EXIT -> ui.removeCallbacks(hoverOpen)
            }
            false
        }
    }

    // ---- resizing: only a guide line follows the drag; the page is resized once, on release, so a heavy page does not stutter ----
    private val guide = View(context).apply { isVisible = false }
    private val guideLabel = TextView(context).apply { isVisible = false; textSize = 12f; setPadding(dp(10), dp(5), dp(10), dp(5)); fontFeatureSettings = "tnum" }
    private val grip: View = View(context).apply {
        isVisible = false; isFocusable = true; contentDescription = context.getString(R.string.resize_tab_panel)
        pointerIcon = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW)
        val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean { setWidth(TabLayoutPolicy.DEFAULT_WIDTH_DP, TabPanelMode.EXPANDED); return true }
        })
        setOnTouchListener { v, e ->
            taps.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { v.parent.requestDisallowInterceptTouchEvent(true); v.isPressed = true; drag(e.rawX, done = false) }
                MotionEvent.ACTION_MOVE -> drag(e.rawX, done = false)
                MotionEvent.ACTION_UP -> { v.isPressed = false; drag(e.rawX, done = true) }
                MotionEvent.ACTION_CANCEL -> { v.isPressed = false; endDrag() }
            }
            true
        }
        // Left and Right move the edge 16 dp, so the mouse is not the only way to resize.
        setOnKeyListener { _, code, e ->
            if (e.action != KeyEvent.ACTION_DOWN || (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT)) false
            else { val wider = (code == KeyEvent.KEYCODE_DPAD_RIGHT) == onLeft; setWidth(prefs.tabPanelWidthDp + (if (wider) 1 else -1) * TabLayoutPolicy.KEY_STEP_DP, TabPanelMode.EXPANDED); true }
        }
    }
    private var dragStartX = Float.NaN
    private var gripState = ""

    /** Wraps the shell's body row (added by the shell at index 0) and holds everything that floats over it. */
    val frame: FrameLayout = FrameLayout(context).apply {
        val mp = FrameLayout.LayoutParams.MATCH_PARENT
        addView(edgeSensor, FrameLayout.LayoutParams(dp(4), mp, Gravity.START))
        addView(grip, FrameLayout.LayoutParams(dp(12), mp, Gravity.START))
        addView(scrim, FrameLayout.LayoutParams(mp, mp))
        addView(floating.root, FrameLayout.LayoutParams(dp(TabLayoutPolicy.DEFAULT_WIDTH_DP), mp, Gravity.START))
        addView(guide, FrameLayout.LayoutParams(dp(2), mp, Gravity.LEFT))
        addView(guideLabel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.LEFT or Gravity.TOP).apply { topMargin = dp(12) })
    }

    init {
        for (p in listOf(docked, floating)) p.onInput = { touch -> if (touch != touchInput) { touchInput = touch; ui.post { docked.render(); floating.render() } } }
        // The rail: the pointer resting on it for a moment opens the full panel over the page (when the user left that switched on).
        docked.onPointer = { inside ->
            ui.removeCallbacks(hoverOpen)
            if (inside && prefs.tabPanelHoverOpen && decision.mode == TabPanelMode.COMPACT && !floatOpen) ui.postDelayed(hoverOpen, HOVER_OPEN_MS)
        }
        floating.onPointer = { inside -> ui.removeCallbacks(hoverClose); if (!inside && floatByHover) ui.postDelayed(hoverClose, HOVER_CLOSE_MS) }
        restyle()
    }

    /** The shell calls this once with its body row: the side panel becomes a child of it, on the edge the user chose. */
    fun attach(row: LinearLayout) { hostRow = row; row.addView(docked.root, 0, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT)) }

    /** Every view of the tab bar, for the shell to hide while only a video is left (Picture-in-Picture). */
    val views: List<View> get() = listOf(strip.scroll, docked.root, floating.root, scrim, grip, edgeSensor)

    // ---- layout ----

    private fun requestFor(st: LayoutState, split: Boolean) =
        TabLayoutPolicy.Request(st.mode == ChromeMode.DESKTOP, st.widthDp.toInt(), prefs.tabLayout, prefs.tabPanelMode, prefs.tabPanelWidthDp, libraryOpen = false, split = split, splitPageMinDp = st.splitPageMinDp)

    /** The width the page would have if split view were on. The panel gives way first (to a rail, then hidden), and split view is judged on what that leaves. */
    fun pageWidthDpForSplit(st: LayoutState): Float = TabLayoutPolicy.resolve(requestFor(st, split = true)).pageWidthDp.toFloat()

    /**
     * Applies the saved choice to this window. [cover]: something owns the whole window (a full-screen video, browser full screen), so
     * neither the strip nor the panel is shown. Returns what was decided; the shell reads the page width and the library's edge from it.
     */
    fun apply(st: LayoutState, split: Boolean, cover: Boolean): TabLayoutPolicy.Decision {
        val req = requestFor(st, split)
        // Hysteresis only while the saved choice is the same: a change the user just made applies at once.
        val previous = decision.takeIf { request?.copy(windowWidthDp = req.windowWidthDp) == req }
        val d = TabLayoutPolicy.resolve(req, previous)
        request = req; decision = d; covered = cover; windowDp = req.windowWidthDp
        val atEnd = d.position == TabBarPosition.SIDE_END
        strip.scroll.isVisible = d.strip && !cover
        val showDocked = d.panel && d.panelWidthDp > 0 && !cover
        docked.compact = d.mode == TabPanelMode.COMPACT; docked.atEnd = atEnd; floating.atEnd = atEnd
        // The handle at the foot: collapse a full panel, open a rail; on the floating panel keep it open when there is room, else close it.
        docked.handleOpens = docked.compact; docked.handleLabel = if (docked.compact) context.getString(R.string.expand_tab_panel) else context.getString(R.string.collapse_tab_panel)
        val canKeepOpen = d.mode == TabPanelMode.COMPACT && !d.overridden
        floating.handleOpens = canKeepOpen; floating.handleLabel = if (canKeepOpen) context.getString(R.string.keep_tab_panel_open) else context.getString(R.string.close_tab_panel)
        if (d.panel) place(atEnd)
        (docked.root.layoutParams as? LinearLayout.LayoutParams)?.let { lp -> val w = dp(d.panelWidthDp); if (lp.width != w) { lp.width = w; docked.root.layoutParams = lp } }
        docked.root.isVisible = showDocked
        val side = if (atEnd) Gravity.END else Gravity.START
        (floating.root.layoutParams as FrameLayout.LayoutParams).let { lp -> val w = dp(d.openWidthDp); if (lp.width != w || lp.gravity != side) { lp.width = w; lp.gravity = side; floating.root.layoutParams = lp } }
        if (floatOpen && (!d.canFloat || cover)) closeFloating(animate = false)
        // The 12 dp grab zone sits astride the panel's inner edge: 6 dp on the panel, 6 dp on the page.
        (grip.layoutParams as FrameLayout.LayoutParams).let { lp ->
            val m = (dp(d.panelWidthDp) - dp(6)).coerceAtLeast(0); val ms = if (atEnd) 0 else m; val me = if (atEnd) m else 0
            if (lp.gravity != side || lp.marginStart != ms || lp.marginEnd != me) { lp.gravity = side; lp.marginStart = ms; lp.marginEnd = me; grip.layoutParams = lp }
        }
        grip.isVisible = showDocked && !floatOpen
        val state = if (d.mode == TabPanelMode.COMPACT) context.getString(R.string.panel_compact_state) else context.getString(R.string.panel_width_state, d.panelWidthDp, TabLayoutPolicy.MIN_WIDTH_DP, TabLayoutPolicy.MAX_WIDTH_DP)
        if (state != gripState) { gripState = state; ViewCompat.setStateDescription(grip, state) }
        (edgeSensor.layoutParams as FrameLayout.LayoutParams).let { lp -> if (lp.gravity != side) { lp.gravity = side; edgeSensor.layoutParams = lp } }
        edgeSensor.isVisible = d.panel && d.mode == TabPanelMode.AUTO_HIDE && prefs.tabPanelHoverOpen && !cover
        // A change the browser made by itself is said once, in words, the first time it ever happens.
        if (d.reason != hintedFor) {
            hintedFor = d.reason
            if (d.reason in SELF_MADE && prefs.firstTabLayoutHint(d.reason)) d.reason.words(context)?.let { signals.toast(it) }
        }
        return d
    }

    /** Moves the docked panel to the first or the last place of the body row. Only when the edge really changed, so nothing flickers. */
    private fun place(atEnd: Boolean) {
        val r = hostRow ?: return
        val panel = docked.root
        if (r.indexOfChild(panel) == (if (atEnd) r.childCount - 1 else 0)) return
        (panel.parent as? ViewGroup)?.removeView(panel)
        r.addView(panel, if (atEnd) r.childCount else 0)
    }

    /** Full-screen video starts or ends between two layout passes: the tabs go at once, and come back as they were. */
    fun setCovered(on: Boolean) {
        covered = on
        if (on) { closeFloating(animate = false); strip.scroll.isVisible = false; docked.root.isVisible = false; grip.isVisible = false; edgeSensor.isVisible = false }
    }

    /** Room for the MackDex dock under the panel's footer, so New tab and the handle are never under it. */
    fun setExtraBottom(px: Int) { if (docked.extraBottomPx != px) { docked.extraBottomPx = px; floating.extraBottomPx = px; docked.render(); floating.render() } }

    // ---- drawing ----

    /** The tabs, their order or their state changed. [fallbackWidth] is the strip's width until it has been measured. */
    fun render(fallbackWidth: Int) {
        if (decision.strip) strip.render(fallbackWidth) else strip.clear()
        docked.render(); floating.render()
    }

    /** One tab started or finished loading: its row shows or drops the spinner. The strip has no such mark, so it is left alone. */
    fun renderTab(tab: EngineTab) { docked.renderTab(tab); floating.renderTab(tab) }

    /** Theme or MackDex look changed. */
    fun restyle() {
        val k = theme.kit
        strip.restyle(); docked.restyle(); floating.restyle()
        scrim.contentDescription = context.getString(R.string.close_tab_panel); grip.contentDescription = context.getString(R.string.resize_tab_panel)
        guide.setBackgroundColor(k.accent)
        guideLabel.background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(k.surfacePopover); setStroke(1, k.line) }
        guideLabel.setTextColor(k.ink); guideLabel.elevation = dp(6).toFloat()
        grip.background = gripBackground()
    }

    /** The strip's colour follows the tab in use (a private tab darkens it). The side panel keeps its own tone. */
    fun setStripColour(bg: Int) = strip.scroll.setBackgroundColor(bg)

    /** Nothing normally; a 4 x 40 dp grip when the pointer or the focus is on the edge. */
    private fun gripBackground(): Drawable {
        fun pill(color: Int) = LayerDrawable(arrayOf(GradientDrawable().apply { cornerRadius = dp(2).toFloat(); setColor(color) })).also { it.setLayerGravity(0, Gravity.CENTER); it.setLayerWidth(0, dp(4)); it.setLayerHeight(0, dp(40)) }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pill(theme.kit.accent))
            addState(intArrayOf(android.R.attr.state_focused), pill(theme.kit.accent))
            addState(intArrayOf(android.R.attr.state_hovered), pill(theme.kit.faint))
            addState(intArrayOf(), GradientDrawable())
        }
    }

    // ---- resize ----

    /** [rawX] is the pointer on the screen. The panel's width is its distance from the panel's own screen edge. */
    private fun drag(rawX: Float, done: Boolean) {
        val at = IntArray(2); frame.getLocationOnScreen(at)
        val x = (rawX - at[0]).coerceIn(0f, frame.width.toFloat())
        if (dragStartX.isNaN()) dragStartX = x
        val density = context.resources.displayMetrics.density
        val wanted = ((if (onLeft) x else frame.width - x) / density).toInt()
        val r = TabLayoutPolicy.resize(wanted, windowDp, prefs.tabPanelWidthDp)
        if (done) {
            val moved = Math.abs(x - dragStartX) > dp(4) // a plain click on the edge changes nothing
            endDrag()
            if (moved) setWidth(r.widthDp, r.mode)
            return
        }
        if (Math.abs(x - dragStartX) <= dp(4)) return
        guide.isVisible = true; guideLabel.isVisible = true
        guideLabel.text = if (r.mode == TabPanelMode.COMPACT) context.getString(R.string.panel_compact_state) else context.getString(R.string.width_dp, r.widthDp)
        val shown = dp(if (r.mode == TabPanelMode.COMPACT) TabLayoutPolicy.RAIL_DP else r.widthDp).toFloat()
        val gx = if (onLeft) shown else frame.width - shown
        guide.translationX = gx - dp(1)
        guideLabel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        guideLabel.translationX = if (onLeft) gx + dp(10) else gx - dp(10) - guideLabel.measuredWidth
    }

    private fun endDrag() { dragStartX = Float.NaN; guide.isVisible = false; guideLabel.isVisible = false }

    private fun setWidth(widthDp: Int, mode: TabPanelMode) {
        prefs.tabPanelWidthDp = TabLayoutPolicy.clampWidth(widthDp, windowDp); prefs.tabPanelMode = mode
        signals.applyLayout()
        grip.announceForAccessibility(if (decision.mode == TabPanelMode.COMPACT) context.getString(R.string.tab_panel_compact) else context.getString(R.string.tab_panel_width, decision.panelWidthDp))
    }

    // ---- the floating panel ----

    /** True while the full panel is open over the page (from the rail, or from hidden). */
    val isFloating: Boolean get() = floatOpen
    /** The panel is hidden until asked for: the toolbar shows its tab-count button. */
    val autoHidden: Boolean get() = decision.panel && decision.mode == TabPanelMode.AUTO_HIDE && !covered

    override fun openFloating(focusSearch: Boolean) { showFloating(byHover = false); if (focusSearch) floating.focusSearch() }

    private fun showFloating(byHover: Boolean) {
        if (!decision.canFloat || covered) return
        ui.removeCallbacks(hoverOpen); ui.removeCallbacks(hoverClose)
        if (floatOpen) { if (!byHover && floatByHover) { floatByHover = false; scrim.isVisible = true }; return }
        floatOpen = true; floatByHover = byHover
        scrim.isVisible = !byHover
        grip.isVisible = false
        floating.root.isVisible = true; floating.render()
        slide(opening = true)
        // A panel the pointer opened and then never entered must not stay: it closes by itself.
        if (byHover) ui.postDelayed(hoverClose, HOVER_ABANDON_MS) else if (!touchInput) floating.focusList()
    }

    fun toggleFloating() { if (floatOpen && !floatByHover) closeFloating() else showFloating(byHover = false) }

    /** Closes the panel over the page (a tab was chosen, Esc, a tap outside, the pointer left). The page never moved, so nothing else changes. */
    fun closeFloating(animate: Boolean = true) {
        ui.removeCallbacks(hoverOpen); ui.removeCallbacks(hoverClose)
        if (!floatOpen) return
        val hadFocus = floating.hasFocus
        floatOpen = false; floatByHover = false; scrim.isVisible = false
        grip.isVisible = decision.panel && decision.panelWidthDp > 0 && !covered
        floating.reset()
        if (animate) slide(opening = false) else { floatAnim?.cancel(); floating.root.isVisible = false; floating.root.translationX = 0f; floating.root.alpha = 1f }
        if (hadFocus) focusPage()
    }

    /** In 220 ms, out 160 ms, no spring. With animations switched off in Android: no slide, a 100 ms fade. */
    private fun slide(opening: Boolean) {
        val v = floating.root
        floatAnim?.cancel()
        val reduced = !ValueAnimator.areAnimatorsEnabled()
        val distance = (if (onLeft) -1 else 1) * (v.layoutParams.width.takeIf { it > 0 } ?: dp(TabLayoutPolicy.DEFAULT_WIDTH_DP)).toFloat()
        floatAnim = ValueAnimator.ofFloat(if (opening) 0f else 1f, if (opening) 1f else 0f).apply {
            duration = if (reduced) 100 else if (opening) 220 else 160
            interpolator = if (opening) DecelerateInterpolator() else AccelerateInterpolator()
            addUpdateListener { a -> val f = a.animatedValue as Float; v.alpha = f; v.translationX = if (reduced) 0f else distance * (1f - f) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { if (!floatOpen) v.isVisible = false; v.translationX = 0f; v.alpha = 1f }
            })
            start()
        }
    }

    override fun handlePressed(floating: Boolean) {
        val d = decision
        when {
            // On the open-over-the-page panel: keep it open when the window has room for that, otherwise just close it.
            floating -> if (d.mode == TabPanelMode.COMPACT && !d.overridden) { closeFloating(animate = false); setMode(TabPanelMode.EXPANDED) } else closeFloating()
            d.mode == TabPanelMode.COMPACT -> showFloating(byHover = false)
            else -> setMode(TabPanelMode.COMPACT)
        }
    }

    // ---- the user's commands (menu, shortcuts, Settings, the Start Pages) all end here ----

    fun setPosition(p: TabBarPosition) { prefs.tabLayout = p; signals.applyLayout(); explainIfRefused() }
    fun setMode(m: TabPanelMode) { prefs.tabPanelMode = m; signals.applyLayout() }

    /** Ctrl+Shift+, and the menu row "Tabs on the side": the top strip, or the side used last. */
    fun togglePosition() = setPosition(TabLayoutPolicy.toggledPosition(prefs.tabLayout, prefs.tabLayoutLastSide))

    /** Ctrl+Alt+B: Expanded <-> Compact. When the panel cannot be fully open (no room, or Auto-hide) it shows or hides it over the page instead. */
    fun togglePanel() {
        val d = decision
        when {
            !prefs.tabLayout.isSide -> signals.toast(context.getString(R.string.tabs_on_top_hint))
            !d.panel -> explainIfRefused()
            d.canFloat && (d.overridden || d.mode == TabPanelMode.AUTO_HIDE) -> toggleFloating()
            else -> setMode(TabLayoutPolicy.toggled(prefs.tabPanelMode))
        }
    }

    /** A side was asked for and this window cannot have it (phone layout, or under 600 dp): say why, every time it is asked for. */
    private fun explainIfRefused() { if (prefs.tabLayout.isSide && !decision.panel) decision.reason.words(context)?.let { signals.toast(it) } }

    /** The tab layout menu: right-click or long-press on the empty strip or the panel's background, or the gear in the panel's footer. */
    fun showLayoutMenu(anchor: View) {
        val side = prefs.tabLayout.isSide
        PopupMenu(context, anchor).apply {
            menu.setGroupDividerEnabled(true)
            decision.reason.words(context)?.takeIf { decision.overridden }?.let { menu.add(0, 0, 0, it).isEnabled = false } // why the window differs from the choice
            TabBarPosition.entries.forEachIndexed { i, p -> menu.add(1, 10 + i, 10 + i, p.sentenceWords(context, rtl)).apply { isCheckable = true; isChecked = prefs.tabLayout == p } }
            menu.setGroupCheckable(1, true, true)
            TabPanelMode.entries.forEachIndexed { i, m -> menu.add(2, 20 + i, 20 + i, m.words(context)).apply { isCheckable = true; isChecked = side && prefs.tabPanelMode == m; isEnabled = side } }
            menu.setGroupCheckable(2, true, true)
            menu.add(3, 30, 30, context.getString(R.string.panel_hover)).apply { isCheckable = true; isChecked = prefs.tabPanelHoverOpen; isEnabled = side }
            menu.add(4, 40, 40, context.getString(R.string.reset_width)).isEnabled = side && prefs.tabPanelWidthDp != TabLayoutPolicy.DEFAULT_WIDTH_DP
            menu.add(4, 41, 41, context.getString(R.string.tab_layout_settings))
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    in 10..12 -> setPosition(TabBarPosition.entries[item.itemId - 10])
                    in 20..22 -> setMode(TabPanelMode.entries[item.itemId - 20])
                    30 -> { prefs.tabPanelHoverOpen = !prefs.tabPanelHoverOpen; signals.applyLayout() }
                    40 -> setWidth(TabLayoutPolicy.DEFAULT_WIDTH_DP, prefs.tabPanelMode)
                    41 -> openSettings()
                }
                true
            }
        }.show()
    }

    // ---- keyboard ----

    val hasFocus: Boolean get() = docked.hasFocus || floating.hasFocus || strip.hasFocus || grip.isFocused

    /** F6: the focus goes to the tab list (the tab in use). Opens the panel over the page when it is hidden. */
    fun focusList(): Boolean {
        val d = decision
        if (covered) return false
        if (d.strip) return strip.focusCurrent()
        if (!d.panel) return false
        if (floatOpen) return floating.focusList()
        if (d.mode == TabPanelMode.AUTO_HIDE) { showFloating(byHover = false); return floating.focusList() }
        return docked.focusList()
    }

    /** Ctrl+Shift+A in the side layout: "Search tabs". False in the top layout, where the same keys open the tab grid. */
    fun focusSearch(): Boolean {
        val d = decision
        if (!d.panel || covered) return false
        if (!d.canFloat) return docked.focusSearch()
        showFloating(byHover = false); return floating.focusSearch()
    }

    /** Esc: clear the filter, then close the panel over the page, then give the focus back to the page. */
    fun onEscape(): Boolean {
        if (strip.cancelDrag() || docked.cancelDrag() || floating.cancelDrag()) return true // a tab being dragged goes back to its place first
        if (floatOpen) { if (!floating.onEscape()) closeFloating(); return true }
        if (docked.hasFocus || grip.isFocused) { if (!docked.onEscape()) focusPage(); return true }
        return false
    }

    /** Shift+F10 or the Menu key while a tab or a group in the panel has the focus. */
    fun menuForFocus(): Boolean = (if (floatOpen) floating else docked).menuForFocus()

    private companion object {
        /** The pointer must rest this long before a rail opens, and the panel closes this long after it left. */
        const val HOVER_OPEN_MS = 300L
        const val HOVER_CLOSE_MS = 400L
        const val HOVER_ABANDON_MS = 1500L
        val SELF_MADE = setOf(TabLayoutPolicy.Reason.COMPACTED_FOR_PAGE, TabLayoutPolicy.Reason.HIDDEN_FOR_PAGE, TabLayoutPolicy.Reason.WINDOW_TOO_NARROW)
    }
}
