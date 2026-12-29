package io.github.mackweb.browser.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab

/** What the toolbar buttons do. Implemented by the chrome. */
interface ToolbarActions {
    fun back()
    fun forward()
    fun reloadOrStop()
    fun home()
    fun shields()
    /** The top-right switch: Portrait Mobile <-> Landscape Desktop. */
    fun toggleOrientation()
    /** Long press on that switch: back to the system's automatic orientation. */
    fun restoreAutomaticOrientation()
    fun toggleSwitcher()
    fun toggleSidebar()
    fun about()
    fun downloads()
    fun profile(anchor: View)
    fun menu(anchor: View)
    /** Long press on the tab-count pill (phone layout): New tab, New Guest tab, Close current tab. */
    fun tabsQuickMenu(anchor: View)
    fun copyCoordinates()
    fun coordinatePopover(anchor: View)
    fun relayout()
}

/** What the toolbar shows about the current tab, gathered by the chrome so this class stays free of stores and shields. */
class ToolbarState(val desktopMode: Boolean, val blocked: Int, val shieldsOff: Boolean, val coordsVisible: Boolean, val coordsExact: Boolean)

/**
 * The toolbar: back, forward, reload, home, the omnibox, then the right-hand buttons. It owns [ToolbarBudget] decisions:
 * which buttons fit the measured width, most important first; the rest move to the overflow menu.
 */
class ToolbarView(private val context: Context, private val theme: ChromeTheme, val omnibox: OmniboxController, private val actions: ToolbarActions) {
    private val kit get() = theme.kit
    private val style get() = theme.style
    private fun dp(v: Int) = context.dpPx(v)
    private val tinted = ArrayList<ImageButton>()
    private var dlIcon: ImageView? = null
    private fun button(icon: Int, desc: Int, onClick: (View) -> Unit) = toolButton(context, kit, icon, "", onClick).localized { contentDescription = context.getString(desc) }.also { tinted += it }

    val back = button(R.drawable.ic_back, R.string.back) { actions.back() }
    val forward = button(R.drawable.ic_forward, R.string.forward) { actions.forward() }
    val reload = button(R.drawable.ic_refresh, R.string.reload) { actions.reloadOrStop() }
    val homeButton = button(R.drawable.ic_home, R.string.home) { actions.home() }
    val shieldButton = button(R.drawable.ic_shield, R.string.shields) { actions.shields() }
    private val shieldBadge = TextView(context).apply { textSize = 9f; setTextColor(Color.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(dp(4), 0, dp(4), 0); minWidth = dp(16); gravity = Gravity.CENTER; isVisible = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val shieldWrap = FrameLayout(context).apply {
        addView(shieldButton, FrameLayout.LayoutParams(dp(48), dp(48)))
        addView(shieldBadge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.TOP).apply { topMargin = dp(5); marginEnd = dp(5) })
        layoutParams = LayoutParams(dp(48), dp(48))
    }
    /** The top-right Portrait Mobile / Landscape Desktop switch (a phone icon while the desktop chrome shows, a monitor icon on the phone chrome). */
    val modeSwitch = button(R.drawable.ic_desktop, R.string.switch_to_desktop_mode) { actions.toggleOrientation() }.also { it.setOnLongClickListener { actions.restoreAutomaticOrientation(); true } }
    private val desktopChip get() = modeSwitch
    /** Downloads (Ctrl+J). A thin accent ring fills while something downloads; it pulses once when a download finishes. */
    val downloadRing = DownloadRingView(context)
    val downloadsButton = FrameLayout(context).apply {
        localized { contentDescription = context.getString(R.string.downloads) }; isClickable = true; isFocusable = true; background = pressFeedback(context)
        addView(ImageView(context).also { dlIcon = it }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        addView(downloadRing, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
        layoutParams = LayoutParams(dp(48), dp(48)); setOnClickListener { actions.downloads() }; announceAs()
    }
    val tabsButton = TextView(context).apply {
        gravity = Gravity.CENTER; textSize = 12f; setTypeface(typeface, android.graphics.Typeface.BOLD); localized { contentDescription = context.getString(R.string.tabs) }
        layoutParams = LayoutParams(dp(48), dp(48)); setOnClickListener { actions.toggleSwitcher() }
        setOnLongClickListener { actions.tabsQuickMenu(it); true }
        announceAs()
    }
    val sidebarButton = button(R.drawable.ic_sidebar, R.string.sidebar) { actions.toggleSidebar() }
    private val profileAvatar = TextView(context).apply { gravity = Gravity.CENTER; textSize = 13f; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(Color.WHITE) }
    val profileSlot = FrameLayout(context).apply {
        localized { contentDescription = context.getString(R.string.profile) }; isClickable = true; isFocusable = true
        addView(profileAvatar, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        layoutParams = LayoutParams(dp(48), dp(48)); background = pressFeedback(context); setOnClickListener { actions.profile(it) }; announceAs()
    }
    val menu = button(R.drawable.ic_more, R.string.menu) { actions.menu(it) }
    private val coordIcon = ImageView(context)
    private val coordDot = View(context).apply { visibility = View.GONE }
    val coordButton = FrameLayout(context).apply {
        layoutParams = LayoutParams(dp(48), dp(48)); localized { contentDescription = context.getString(R.string.copy_coords_desc) }; localized { tooltipText = context.getString(R.string.copy_coords_tooltip) }; isFocusable = true; background = pressFeedback(context)
        addView(coordIcon, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        addView(coordDot, FrameLayout.LayoutParams(dp(8), dp(8), Gravity.TOP or Gravity.END).apply { topMargin = dp(11); marginEnd = dp(12) })
        setOnClickListener { actions.copyCoordinates() }
        setOnLongClickListener { actions.coordinatePopover(it); true }
        setOnContextClickListener { actions.coordinatePopover(it); true }
        announceAs()
    }

    /** One toolbar button that can be moved to the overflow menu. [wanted] says whether the current chrome shows it at all. */
    private class Slot(val id: String, val view: View, val wanted: () -> Boolean)
    private var slots: List<Slot> = emptyList()
    /** Ids of the buttons that did not fit and live in the overflow menu now. */
    val hiddenSlots = HashSet<String>()
    private var touchChrome = false
    /** Phone chrome with the split layout: only the pill, profile and the mode switch live on this bar; tabs and menu are in the bottom bar. */
    var split = false
        private set
    /** Phone layout with the address bar on top: the hairline then goes under the bar, not over it. */
    var barOnTop = false
        set(v) { field = v; bar.background = style.toolbar(bar, hairlineOnTop = touchChrome && !v) }
    private var lastWidth = -1
    /**
     * Desktop chrome with the side tab panel on Auto-hide: the tab-count button is shown, at the start of the bar, and opens the panel
     * over the page. It goes back to its usual place (and to the phone layout's rule) when the panel is no longer hidden.
     */
    var tabPanelHidden = false
        set(v) {
            if (field == v) return
            field = v
            (tabsButton.parent as? ViewGroup)?.removeView(tabsButton)
            bar.addView(tabsButton, if (v) 0 else bar.indexOfChild(sidebarButton))
            describeTabs()
            lastWidth = -1
        }
    /** The location pin belongs to map pages only; when this flips the toolbar budget is recomputed. */
    private var coordsVisible = false
    /** The address bar has the focus: on the phone the pill's own buttons make room for the address, the mic and the QR button. */
    private var editing = false

    /** Space kept free under the bar when it sits at the bottom (the MackDex dock). */
    var extraBottom = 0; private set
    fun setExtraBottom(px: Int) {
        extraBottom = px; padBar()
        bar.layoutParams?.let { if (it.height > 0) { it.height = dp(52) + px; bar.layoutParams = it } }
    }

    /** On the phone the space at the start is inside the address pill's row, where it widens the search engine's touch area. */
    private fun padBar() = bar.setPaddingRelative(dp(if (docked == true) 0 else 8), dp(2), dp(8), dp(2) + extraBottom)

    val bar: LinearLayout = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(2), dp(8), dp(2))
        addView(back); addView(forward); addView(reload); addView(homeButton)
        addView(omnibox.omniWrap, LayoutParams(0, dp(48), 1f).apply { marginStart = dp(6); marginEnd = dp(6) })
        addView(coordButton)
        addView(shieldWrap)
        addView(desktopChip); addView(downloadsButton); addView(tabsButton); addView(sidebarButton); addView(profileSlot); addView(menu)
    }

    init {
        slots = listOf(
            Slot("desktop", modeSwitch) { true }, // first: the top-right switch must stay reachable at any width
            Slot("tabs", tabsButton) { (touchChrome && !split) || tabPanelHidden },
            Slot("reload", reload) { !touchChrome }, Slot("back", back) { !touchChrome },
            Slot("shield", shieldWrap) { !touchChrome }, Slot("star", omnibox.star) { !touchChrome }, Slot("coords", coordButton) { coordsVisible && !touchChrome },
            Slot("downloads", downloadsButton) { !touchChrome }, // ahead of the sidebar button: visible in desktop chrome and kept on narrow windows
            Slot("sidebar", sidebarButton) { !touchChrome },
            // The split phone layout has Home in its bottom bar; Top and Bottom have no such bar, so this one stays there.
            Slot("forward", forward) { !touchChrome }, Slot("home", homeButton) { !split },
            Slot("profile", profileSlot) { true },
        )
        bar.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ -> if (r - l != lastWidth) { lastWidth = r - l; bar.post { actions.relayout() } } }
        bar.clipToPadding = false // the focused address pill is a little taller than the padded row
        omnibox.onEditingChanged = { editing = it; showPillButtons() }
        restyle()
    }

    fun restyle() {
        tinted.forEach { tintToolButton(it, kit) }
        homeButton.imageTintList = null; homeButton.setImageDrawable(Icons.get("home", kit.ink)) // the outlined house of the bottom bar
        dlIcon?.setImageDrawable(Icons.get("download", kit.ink)); downloadRing.setColor(kit.accent)
        coordIcon.setImageDrawable(Icons.get("pin", kit.ink))
        tabsButton.setTextColor(kit.ink)
        coordDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(kit.accent) }
        shieldBadge.background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(style.accent) }
        shieldBadge.setTextColor(style.onAccent); shieldBadge.setPadding(dp(4), dp(1), dp(4), dp(1))
        bar.background = style.toolbar(bar, hairlineOnTop = touchChrome && !barOnTop)
        bar.elevation = dp(style.elevationDp.toInt()).toFloat()
        omnibox.restyle()
        setTabCount(lastCount)
    }

    private var lastCount = 0
    private fun describeTabs() {
        tabsButton.contentDescription = context.resources.getQuantityString(if (tabPanelHidden) R.plurals.show_tabs_open else R.plurals.tabs_open, lastCount, lastCount)
        tabsButton.tooltipText = if (tabPanelHidden) context.getString(R.string.show_tabs_tooltip) else null
    }
    private var hideIdleReload = false
    private var loading = false
    fun setTabCount(n: Int) {
        lastCount = n
        tabsButton.text = n.toString()
        describeTabs()
        tabsButton.background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setStroke(dp(2), kit.ink); setColor(Color.TRANSPARENT) }.let { g -> InsetDrawable(g, dp(13)) }
    }

    fun setTouchChrome(on: Boolean) { touchChrome = on; bar.background = style.toolbar(bar, hairlineOnTop = on && !barOnTop) }

    fun setProfile(name: String, color: Int, photo: android.graphics.Bitmap?, resources: android.content.res.Resources) {
        if (photo != null) {
            profileAvatar.text = ""
            profileAvatar.background = androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(resources, photo).apply { isCircular = true }
        } else {
            profileAvatar.text = name.trim().take(1).uppercase().ifEmpty { "?" }
            profileAvatar.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(monogramFill(color)) }
        }
        profileSlot.contentDescription = context.getString(R.string.profile_named, name)
    }

    /** Fits the buttons into [totalWidth], most important first; what does not fit goes to [hiddenSlots]. */
    fun budget(totalWidth: Int, touch: Boolean, splitLayout: Boolean = false) {
        touchChrome = touch
        setSplit(touch && splitLayout)
        // Narrow phone bars give up the idle Reload button first (pull-to-refresh and the menu still reload; Stop shows while loading).
        hideIdleReload = ToolbarBudget.hideIdleReload(touch, (totalWidth / context.resources.displayMetrics.density).toInt())
        omnibox.pillButtonsDp = if (hideIdleReload) 48 else 96
        omnibox.engineLeading = true
        omnibox.compactUnfocused = touch // before minWidthPx: the icons before the address are narrower on the phone
        fun lpw(v: View) = ((v.layoutParams?.width ?: dp(48)).takeIf { it > 0 } ?: dp(48))
        // 16 dp of side space in both chromes: the phone keeps the start half of it inside the pill's row.
        val room = totalWidth - dp(16) - (if (touch && splitLayout) 0 else lpw(menu))
        val avail = room - omnibox.minWidthPx()
        // Phone bars keep Home right after the mode switch; the desktop bar keeps its own order.
        val wanted = slots.filter { it.wanted() }.let { l -> if (touch) l.sortedBy { ToolbarBudget.phonePriority(it.id) } else l }
        val fit = ToolbarBudget.fit(avail, wanted.map { lpw(it.view) })
        hiddenSlots.clear()
        for (sl in slots) if (!sl.wanted()) sl.view.isVisible = false
        wanted.forEachIndexed { i, sl -> sl.view.isVisible = fit[i]; if (!fit[i]) hiddenSlots += sl.id }
        dock(touch)
        // What is left for the pill: the room less the buttons that stay and the pill's own margins, then less what is docked in it.
        val inPill = omnibox.pillButtonsDp + if (coordsVisible) 48 else 0
        val onBar = wanted.indices.filter { fit[it] }.sumOf { lpw(wanted[it].view) }
        omnibox.micYields = touch && !omnibox.micFits(room - onBar - dp(8 + inPill))
        menu.isVisible = !split
        if (touch) { showPillButtons(); omnibox.star.isVisible = false }
    }

    private fun showPillButtons() {
        if (!touchChrome) return
        shieldWrap.isVisible = !editing
        reload.isVisible = !editing && (!hideIdleReload || loading)
        coordButton.isVisible = !editing && coordsVisible
    }

    /** Split layout order: pill, profile, then the mode switch in the top-right corner; the classic order otherwise. */
    private fun setSplit(on: Boolean) {
        if (on == split) return
        split = on
        bar.removeView(profileSlot)
        if (on) bar.addView(profileSlot, bar.indexOfChild(modeSwitch)) else bar.addView(profileSlot, bar.indexOfChild(menu))
        bar.background = style.toolbar(bar, hairlineOnTop = touchChrome && !barOnTop)
    }

    /** Phone chrome puts Shields, the map pin and Reload/Stop inside the address-bar pill; desktop keeps them on the bar. */
    private var docked: Boolean? = null
    private fun dock(on: Boolean) {
        if (on == docked) return
        docked = on
        padBar()
        val wrap = omnibox.omniWrap
        listOf(shieldWrap, coordButton, reload).forEach { (it.parent as? ViewGroup)?.removeView(it) }
        if (on) {
            // Same order in Split, Top and Bottom: engine logo, lock, address, then pin, Reload and Shields at the right end.
            wrap.addView(coordButton, LayoutParams(dp(48), dp(48)))
            wrap.addView(reload, LayoutParams(dp(48), dp(48)))
            wrap.addView(shieldWrap, LayoutParams(dp(48), dp(48)))
        } else {
            // Desktop: the pin, the star and Shields all sit inside the right end of the pill, in that order.
            bar.addView(reload, bar.indexOfChild(forward) + 1) // after Forward wherever that is: the tab-count button may sit at the start of the bar
            wrap.addView(coordButton, wrap.indexOfChild(omnibox.star), LayoutParams(dp(48), dp(48)))
            wrap.addView(shieldWrap, LayoutParams(dp(48), dp(48)))
            omnibox.star.isVisible = true
        }
        omnibox.pill = on
        (wrap.layoutParams as LayoutParams).let { it.marginStart = dp(if (on) 0 else 6); it.marginEnd = dp(if (on) 4 else 6) }
        wrap.requestLayout()
    }

    fun refresh(tab: EngineTab, state: ToolbarState, bookmarked: Boolean, force: Boolean) {
        back.isEnabled = tab.canGoBack; back.alpha = if (tab.canGoBack) 1f else .35f
        forward.isEnabled = tab.canGoForward; forward.alpha = if (tab.canGoForward) 1f else .35f
        loading = tab.progress in 1..99
        reload.setImageResource(if (loading) R.drawable.ic_close else R.drawable.ic_refresh)
        if (touchChrome) { val show = !editing && (!hideIdleReload || loading); if (reload.isVisible != show) reload.isVisible = show }
        coordDot.isVisible = state.coordsVisible && state.coordsExact
        if (state.coordsVisible != coordsVisible) {
            coordsVisible = state.coordsVisible
            coordButton.alpha = if (coordsVisible) 0f else 1f
            actions.relayout()
            if (coordsVisible) coordButton.animate().alpha(1f).setDuration(180).start()
        }
        omnibox.render(tab, bookmarked, force)
        modeSwitch.alpha = 1f; modeSwitch.background = pressFeedback(context)
        modeSwitch.setImageDrawable(Icons.get(if (touchChrome) "monitor" else "phone", kit.ink))
        modeSwitch.contentDescription = if (touchChrome) context.getString(R.string.switch_to_desktop_mode) else context.getString(R.string.switch_to_mobile_mode)
        val badge = if (tab.isErrorPage) null else io.github.mackweb.browser.engine.ShieldsPopupText.badge(state.blocked, state.shieldsOff)
        shieldBadge.isVisible = badge != null
        shieldBadge.text = badge ?: ""
        shieldButton.alpha = if (state.shieldsOff) .35f else 1f
        shieldButton.contentDescription = if (state.shieldsOff) context.getString(R.string.shields_off_site) else if (badge != null) context.getString(R.string.shields_blocked, badge) else context.getString(R.string.shields)
    }

    /** The Download icon for [info]'s stage; [finished] fires the completion pulse. */
    fun setDownloads(info: DownloadIconInfo, finished: Boolean) {
        downloadRing.set(info.state, info.fraction, info.count); if (finished) downloadRing.pulse()
        downloadsButton.contentDescription = when (info.state) {
            io.github.mackweb.browser.engine.DownloadIconState.IDLE -> context.getString(R.string.downloads)
            io.github.mackweb.browser.engine.DownloadIconState.DOWNLOADING -> context.getString(R.string.dl_state_downloading) + (info.fraction?.takeIf { it >= 0f }?.let { " ${(it * 100).toInt()}%" } ?: "")
            io.github.mackweb.browser.engine.DownloadIconState.PROBING -> context.getString(R.string.dl_state_connecting)
            io.github.mackweb.browser.engine.DownloadIconState.SAVING -> context.getString(R.string.dl_state_saving)
            io.github.mackweb.browser.engine.DownloadIconState.PAUSED -> context.getString(R.string.dl_state_paused)
            io.github.mackweb.browser.engine.DownloadIconState.COMPLETED -> context.getString(R.string.dl_state_finished)
            io.github.mackweb.browser.engine.DownloadIconState.FAILED -> context.getString(R.string.dl_state_failed)
        }
    }

    val badgeText: String get() = shieldBadge.text.toString()
    val badgeVisible: Boolean get() = shieldBadge.isVisible
}
