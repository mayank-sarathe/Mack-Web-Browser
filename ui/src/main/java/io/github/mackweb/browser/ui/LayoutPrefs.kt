package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.mackweb.browser.engine.TabBarPosition
import io.github.mackweb.browser.engine.TabLayoutMigration
import io.github.mackweb.browser.engine.TabLayoutPolicy
import io.github.mackweb.browser.engine.TabPanelMode

/** The layout choices the user makes in Settings (layout style, tab layout, bars). Each setter saves at once. */
class LayoutPrefs(private val prefs: SharedPreferences) {
    /** Called after any setter, so every view of these choices (Settings, the New Tab Customize drawer) can redraw from the one store. */
    var onChange: () -> Unit = {}

    init { if (prefs.contains(PrefKeys.MODE)) prefs.edit { remove(PrefKeys.MODE) } } // the removed Interface (Automatic/Touch/Desktop) choice: a stale value from an older install is dropped, never read

    var styleChoice: LayoutStyle = LayoutStyle.parse(prefs.getString(PrefKeys.STYLE, null))
        set(v) { field = v; prefs.edit { putString(PrefKeys.STYLE, v.name) }; onChange() }

    // The old "Vertical tabs" switch becomes the tab layout, once: whoever had the rail keeps it on the same edge, collapsed or not.
    init {
        val had = prefs.contains(PrefKeys.LEGACY_VTABS) || prefs.contains(PrefKeys.LEGACY_VTAB_COLLAPSED)
        val m = TabLayoutMigration.fromLegacy(prefs.getString(PrefKeys.TAB_LAYOUT, null), had, prefs.getBoolean(PrefKeys.LEGACY_VTABS, false), prefs.getBoolean(PrefKeys.LEGACY_VTAB_COLLAPSED, false))
        if (m != null || had) prefs.edit {
            if (m != null) { putString(PrefKeys.TAB_LAYOUT, m.position.name); putString(PrefKeys.TAB_PANEL_MODE, m.mode.name); putInt(PrefKeys.TAB_PANEL_WIDTH, m.widthDp) }
            remove(PrefKeys.LEGACY_VTABS); remove(PrefKeys.LEGACY_VTAB_COLLAPSED)
        }
    }

    /** Where the tabs are: the top strip, or a panel on the start or end edge. What the window really gets is decided by [TabLayoutPolicy]. */
    var tabLayout: TabBarPosition = TabBarPosition.parse(prefs.getString(PrefKeys.TAB_LAYOUT, null))
        set(v) {
            if (field == v) return
            field = v; if (v.isSide) tabLayoutLastSide = v
            prefs.edit { putString(PrefKeys.TAB_LAYOUT, v.name); putString(PrefKeys.TAB_LAYOUT_LAST_SIDE, tabLayoutLastSide.name) }; onChange()
        }
    /** The side panel's behaviour. Kept while the tabs are on top, so going back to the side returns to it. */
    var tabPanelMode: TabPanelMode = TabPanelMode.parse(prefs.getString(PrefKeys.TAB_PANEL_MODE, null))
        set(v) { if (field == v) return; field = v; prefs.edit { putString(PrefKeys.TAB_PANEL_MODE, v.name) }; onChange() }
    /** The expanded panel's width in dp, always inside 200..400. */
    var tabPanelWidthDp: Int = prefs.getInt(PrefKeys.TAB_PANEL_WIDTH, TabLayoutPolicy.DEFAULT_WIDTH_DP).coerceIn(TabLayoutPolicy.MIN_WIDTH_DP, TabLayoutPolicy.MAX_WIDTH_DP)
        set(v) { val w = v.coerceIn(TabLayoutPolicy.MIN_WIDTH_DP, TabLayoutPolicy.MAX_WIDTH_DP); if (field == w) return; field = w; prefs.edit { putInt(PrefKeys.TAB_PANEL_WIDTH, w) }; onChange() }
    /** A compact or hidden panel opens over the page when the mouse pointer rests on it. Touch never triggers it. */
    var tabPanelHoverOpen: Boolean = prefs.getBoolean(PrefKeys.TAB_PANEL_HOVER, true)
        set(v) { if (field == v) return; field = v; prefs.edit { putBoolean(PrefKeys.TAB_PANEL_HOVER, v) }; onChange() }
    /** The side used last; the top-or-side shortcut and the menu row go back to it. */
    var tabLayoutLastSide: TabBarPosition = TabBarPosition.parseSide(prefs.getString(PrefKeys.TAB_LAYOUT_LAST_SIDE, null) ?: prefs.getString(PrefKeys.TAB_LAYOUT, null))
        private set
    /** True the first time [reason] is asked about, false ever after: the "Tabs compacted to keep the page wide" hint is said once. */
    fun firstTabLayoutHint(reason: TabLayoutPolicy.Reason): Boolean {
        val shown = prefs.getString(PrefKeys.TAB_LAYOUT_HINTS, "").orEmpty().split(',').filter { it.isNotEmpty() }
        if (reason.name in shown) return false
        prefs.edit { putString(PrefKeys.TAB_LAYOUT_HINTS, (shown + reason.name).joinToString(",")) }; return true
    }
    /** The phone's tab switcher: thumbnails (Cards) or the side panel's list (List). Remembered; it has nothing to do with the landscape tab layout. */
    var phoneTabView: io.github.mackweb.browser.engine.PhoneTabView = io.github.mackweb.browser.engine.PhoneTabView.parse(prefs.getString(PrefKeys.PHONE_TAB_VIEW, null))
        set(v) { if (field == v) return; field = v; prefs.edit { putString(PrefKeys.PHONE_TAB_VIEW, v.name) } }
    /** Top strip, expanded, 240 dp: what "Reset appearance" and "Reset width" go back to. */
    fun resetTabLayout() { tabLayout = TabBarPosition.TOP; tabPanelMode = TabPanelMode.EXPANDED; tabPanelWidthDp = TabLayoutPolicy.DEFAULT_WIDTH_DP }
    var bookmarksBar: io.github.mackweb.browser.engine.BookmarksBarMode = io.github.mackweb.browser.engine.BookmarksBarMode.entries.firstOrNull { it.name == prefs.getString(PrefKeys.BOOKMARKS_BAR, null) } ?: io.github.mackweb.browser.engine.BookmarksBarMode.ALWAYS
        set(v) { field = v; prefs.edit { putString(PrefKeys.BOOKMARKS_BAR, v.name) }; onChange() }
    /** Where the phone (Touch) layout puts the address bar. Desktop chrome ignores it. */
    var addressBar: io.github.mackweb.browser.engine.AddressBarPosition = io.github.mackweb.browser.engine.AddressBarPosition.parse(prefs.getString(PrefKeys.ADDRESS_BAR, null))
        set(v) { field = v; prefs.edit { putString(PrefKeys.ADDRESS_BAR, v.name) }; onChange() }
    /** Phone chrome: lift the bottom bar above the MackDex dock. */
    var dockClearance: io.github.mackweb.browser.engine.DockClearance = io.github.mackweb.browser.engine.DockClearance.parse(prefs.getString(PrefKeys.DOCK_CLEARANCE, null))
        set(v) { field = v; prefs.edit { putString(PrefKeys.DOCK_CLEARANCE, v.name) }; onChange() }
    /** Phone layout: what the bars do on video and meeting sites. */
    var appBars: io.github.mackweb.browser.engine.AppBars = io.github.mackweb.browser.engine.AppBars.parse(prefs.getString(PrefKeys.APP_BARS, null))
        set(v) { field = v; prefs.edit { putString(PrefKeys.APP_BARS, v.name) }; onChange() }
    /** The one-time note on how to get hidden bars back has been shown. */
    /** The Mack button of app mode: at the left for a left hand, otherwise at the right. */
    var appButtonLeft: Boolean
        get() = prefs.getBoolean(PrefKeys.APP_BUTTON_LEFT, false)
        set(v) { prefs.edit().putBoolean(PrefKeys.APP_BUTTON_LEFT, v).apply() }
    /** Whether the small video window comes along to Mack's other tabs, or waits for the page it was opened over. */
    var miniEverywhere: Boolean
        get() = prefs.getBoolean(PrefKeys.MINI_EVERYWHERE, true)
        set(v) { prefs.edit().putBoolean(PrefKeys.MINI_EVERYWHERE, v).apply() }
    /** With [miniEverywhere] off: whether the video's sound goes on while its window is out of sight. */
    var miniSoundAway: Boolean
        get() = prefs.getBoolean(PrefKeys.MINI_SOUND_AWAY, true)
        set(v) { prefs.edit().putBoolean(PrefKeys.MINI_SOUND_AWAY, v).apply() }
    var siteBarLook: String
        get() = prefs.getString(PrefKeys.SITE_BAR_LOOK, null).orEmpty()
        set(v) { prefs.edit { putString(PrefKeys.SITE_BAR_LOOK, v) } }
    var appBarsExplained: Boolean = prefs.getBoolean(PrefKeys.APP_BARS_EXPLAINED, false)
        set(v) { field = v; prefs.edit { putBoolean(PrefKeys.APP_BARS_EXPLAINED, v) } }
    /** Hide Android's own navigation and status bars (swipe from the edge to bring them back for a moment). Off by default. */
    var hideSystemBars: Boolean = prefs.getBoolean(PrefKeys.FULLSCREEN, false)
        set(v) { field = v; prefs.edit { putBoolean(PrefKeys.FULLSCREEN, v) }; onChange() }
    /** Show the privacy + Turbo Downloads hero on both Start Pages (Customize > Hero). On by default. */
    var startHero: Boolean = prefs.getBoolean(PrefKeys.START_HERO, true)
        set(v) { field = v; prefs.edit { putBoolean(PrefKeys.START_HERO, v) } }
    /** Show the "More from Dynamic Mack" project cards (MackDex, VisionPath) under Favorites on the Classic Start Page. On by default; Customize hides it. */
    var startProjects: Boolean = prefs.getBoolean(PrefKeys.START_PROJECTS, true)
        set(v) { field = v; prefs.edit { putBoolean(PrefKeys.START_PROJECTS, v) } }
    /** Material You: the style of the Shields, Turbo and sharing row. `auto` (the page picks by its size) until the user chooses. */
    var startTrio: String = MyState.trio(prefs.getString(PrefKeys.START_TRIO, null))
        set(v) { val t = MyState.trio(v); field = t; prefs.edit { putString(PrefKeys.START_TRIO, t) } }
    /**
     * Material You's clock switch from before the clock became one setting for both Start Pages. Only read now, to carry an earlier "off"
     * over ([io.github.mackweb.browser.engine.NewTabPrefs.adoptClock]); the choice itself is stored per profile there.
     */
    var startClock: Boolean = prefs.getBoolean(PrefKeys.START_CLOCK, true)
        set(v) { field = v; prefs.edit { putBoolean(PrefKeys.START_CLOCK, v) } }
    /** Optional "Material You" Start Page layout (clock, greeting, shortcuts, Google apps). The classic layout is the default. */
    var materialYou: Boolean = prefs.getBoolean(PrefKeys.MATERIAL_YOU_START, false)
        set(v) { if (field == v) return; field = v; prefs.edit { putBoolean(PrefKeys.MATERIAL_YOU_START, v) }; onStartPageChange() }
    /** Called when [materialYou] really changed, so every open Start Page can load the other layout. */
    var onStartPageChange: () -> Unit = {}
}
