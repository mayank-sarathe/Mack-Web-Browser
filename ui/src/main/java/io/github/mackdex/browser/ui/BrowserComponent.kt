package io.github.mackdex.browser.ui

import android.content.Context
import android.view.View
import io.github.mackdex.browser.engine.BrowserEngine
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.PageBridge
import io.github.mackdex.browser.screenshare.ScreenShareController
import io.github.mackdex.browser.shields.ShieldsRequestFilter
import io.github.mackdex.browser.userscripts.UserscriptStore

/**
 * The composition root. It creates every collaborator of the browser chrome in one place, in dependency order, through constructors.
 * Nothing is built lazily or by a field initializer that reads another object, so a new feature cannot reintroduce an
 * initialization-order bug: if a collaborator needs another one it must be declared after it, and the compiler says so.
 *
 * The few real cycles (a tab listener needs the controller that creates the tabs; the tools need the chrome that holds them) are cut with one
 * explicit assignment each, all in [build].
 */
class BrowserComponent(
    val context: Context,
    val engine: BrowserEngine,
    val host: BrowserHost,
    val shields: ShieldsRequestFilter,
    val scripts: UserscriptStore,
) {
    // ---- state and settings, no dependencies on views ----
    val prefs = context.getSharedPreferences("browser", Context.MODE_PRIVATE)
    val signals = UiSignals(context)
    val theme = ChromeTheme(context, prefs)
    val layoutPrefs = LayoutPrefs(prefs)
    val model: TabsModel = DefaultTabsModel(TabGroups())
    val profiles = ProfileBook(context)
    val sites = SiteStore(context)
    val search = SearchBook(context)
    val secure = SecureStore(context)
    val defaults = PageDefaults(prefs, model, signals)
    val home = HomePage(context, theme)

    // ---- tabs ----
    val thumbs = Thumbnails(context, signals.ui) { model.tabs }
    val pages = PagesLayout(context)
    val tabs = TabController(engine, model, pages, profiles, defaults, thumbs, home, signals)
    val sessionStore = SessionStore(prefs, model, profiles)
    val accounts = AccountSessionManager(context.getSharedPreferences("web_accounts", Context.MODE_PRIVATE), engine, profiles)
    val profileSession = ProfileSession(context, prefs, engine, profiles, sites, shields, tabs, model, sessionStore, signals, theme, accounts)
    val pageActions = PageActions(model, profileSession, home, signals)

    // ---- screen sharing ----
    val sharePresenter = SharePresenter(context, theme)
    val share = ScreenShareController(context, sharePresenter)

    // ---- site decisions and downloads ----
    val policy = SitePolicy(context, host, sites, shields, defaults, signals)
    val downloads = DownloadController(context, engine, { profileSession.store }, signals)

    // ---- full-page tools and the site cards ----
    val overlays = OverlayHost(context, theme, prefs, engine, host, shields, sites, search, model, tabs, thumbs, { share.sharingTab }, profileSession, defaults, layoutPrefs, signals, policy)
    val sitePanels = SitePanels(context, theme, sites, shields, policy, defaults, model, signals) { overlays.openSettings(it) }
    val findBar = FindBar(context, theme, model)

    // ---- the tab strips ----
    private val tabActions = object : TabActions {
        override fun select(tab: EngineTab) = tabs.select(tab)
        override fun close(tab: EngineTab) = tabs.closeTab(tab)
        override fun open(url: String?, select: Boolean, private: Boolean) = tabs.openTab(url, select, private)
        override fun refreshStrip() = signals.refreshStrip()
    }
    val chips = TabChips(context, theme, model, tabActions)
    val strip = TabStripView(context, theme, model, chips, tabActions)
    val verticalTabs = VerticalTabsView(context, theme, model, chips, tabActions, layoutPrefs)
    val switcher = TabSwitcher(context, theme, model, chips, thumbs, tabActions) { pages.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels }

    // ---- address bar, toolbar, sidebar ----
    val omnibox = OmniboxController(context, theme, search, listOf(SearchSuggestionSource(search)), signals, object : OmniboxHost {
        override val currentTab: EngineTab? get() = model.current
        override fun newTab() = tabs.openTab(null)
        override fun openSearchSettings() { overlays.openSettings(SettingsPage.Section.SEARCH) }
        override fun showSitePanel() { sitePanels.showSitePanel() }
        override fun toggleBookmark() { pageActions.toggleBookmark() }
    })

    private lateinit var sidebarRef: Sidebar
    private val panelEnv = PanelEnv(
        context, theme, model, signals.ui, { profileSession.store }, host, signals::toast,
        { u -> model.current?.loadUrl(u) }, { u -> tabs.openTab(u) }, { signals.refreshToolbar() }, { sidebarRef },
    )
    val sidebar: Sidebar = Sidebar(context, theme, listOf(
        MeetingsPanel(panelEnv), BookmarksPanel(panelEnv), HistoryPanel(panelEnv), DownloadsPanel(panelEnv, downloads), ScriptsPanel(panelEnv, scripts),
    )).also { sidebarRef = it }

    val split = SplitPanes(context, theme, model, pages, tabs, signals)

    /** Builds the chrome. Call once, on the main thread. */
    fun build(): BrowserView {
        val view = BrowserView(context, this)
        // The cycles, closed exactly once:
        tabs.listener = BrowserTabListener(context, model, tabs, shields, overlays, profileSession, scripts, thumbs, signals, share, policy, downloads, host, omnibox, search, findBar, pages) { view }
            .also { view.tabListener = it }
        tabs.hooks = view
        profileSession.listener = view
        overlays.shell = view
        sharePresenter.onStop = { share.stop() }
        view.wire()
        return view
    }

    companion object {
        /** The page bridges the engine must be created with: screen sharing and the Meetings home page. */
        fun bridges(): List<PageBridge> = listOf(
            ScreenShareController.pageBridge(),
            PageBridge(PrefKeys.HOME_BRIDGE, setOf("https://browser.mackdex.invalid")) { it == "https://browser.mackdex.invalid" },
        )
    }
}
