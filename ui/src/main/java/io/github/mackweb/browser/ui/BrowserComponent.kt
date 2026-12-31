package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.BookmarkSource
import io.github.mackweb.browser.engine.EngineKeywordSource
import io.github.mackweb.browser.engine.HistorySource
import io.github.mackweb.browser.engine.OmniboxSuggestionProvider
import io.github.mackweb.browser.engine.OpenTab
import io.github.mackweb.browser.engine.OpenTabsSource
import io.github.mackweb.browser.engine.PageEntry
import io.github.mackweb.browser.engine.HomePageTarget
import io.github.mackweb.browser.screenshare.MackDexPresence
import io.github.mackweb.browser.engine.UrlPolicy
import android.content.Context
import android.view.View
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.PageBridge
import io.github.mackweb.browser.screenshare.ScreenShareController
import io.github.mackweb.browser.engine.PrivacyStatsStore
import io.github.mackweb.browser.shields.ShieldsRequestFilter
import io.github.mackweb.browser.userscripts.UserscriptStore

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
    /** Site icons (disk + memory). Registered as the shared store so every [Kit] can draw real icons instead of letters. */
    val favicons = FaviconStore(context, prefs).also { FaviconStore.shared = it }
    val signals = UiSignals(context)
    val theme = ChromeTheme(context, prefs)
    val layoutPrefs = LayoutPrefs(prefs)
    val model: TabsModel = DefaultTabsModel(TabGroups())
    val profiles = ProfileRepository.of(context)
    val sites = SiteStore(context)
    val search = SearchBook(context)
    /** Photos of Google-signed-in profiles; a failed download is retried on the next launch and when the network returns. */
    val avatars = AvatarLoader(profiles, log = { android.util.Log.i("Avatar", it) }).also { context.deleteSharedPreferences("secure_tokens"); it.watchNetwork(context) }
    val defaults = PageDefaults(prefs, model, signals)
    /** The top-right Portrait Mobile / Landscape Desktop switch and the system Auto-rotate setting. */
    val orientation = OrientationController(context, layoutPrefs, defaults, signals)
    /** Real, per-profile counts of what Shields blocked, for the Start Page Privacy card. */
    val privacyStats = PrivacyStatsStore(PrefsStatsStorage(context.getSharedPreferences("privacy_stats", Context.MODE_PRIVATE)))
    /** Every Shields number comes from here: today, 7 days, all-time and the blocked hostnames. */
    val shieldsHistory = io.github.mackweb.browser.engine.ShieldsHistory(PrefsHistoryStorage(context.getSharedPreferences("shields_history", Context.MODE_PRIVATE))).also { h ->
        h.seedOnce(shields.legacyBlockedToday().toLong(), privacyStats.blocked(profiles.activeId))
        shields.todayProvider = { h.today().toInt() }
    }
    val home = HomePage(context, theme) { layoutPrefs.materialYou }

    // ---- tabs ----
    val thumbs = Thumbnails(context, signals.ui) { model.tabs }
    init { engine.dataSaver = prefs.getBoolean(PrefKeys.DATA_SAVER, io.github.mackweb.browser.engine.DataSaver.DEFAULT_ON) }
    init { engine.gpcOnAllRequests = prefs.getBoolean(PrefKeys.GPC_ALL_REQUESTS, false) } // Settings > Privacy & Shields

    /** Filter lists: a background job about every 6 h on unmetered networks, plus one quiet check shortly after launch (only fetches what is due; off when the user turned auto-update off). */
    init {
        io.github.mackweb.browser.shields.FilterManager.schedule(context)
        Thread({ try { Thread.sleep(25_000); io.github.mackweb.browser.shields.FilterManager.of(context).runIfDue() } catch (_: Throwable) {} }, "mdx-filter-boot").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
    }
    val pages = PagesLayout(context)
    /** Back history of normal tabs, kept on this device across restarts. */
    private val tabStates = TabStateStore.keeper(context, profiles)
    val tabs = TabController(engine, model, pages, profiles, defaults, thumbs, home, signals).also { it.states = tabStates }
    /** "Lock private tabs": hides private tabs behind the user's passcode whenever Mack is left. Off until a passcode is set inside the private tabs. */
    val privateLock = PrivateTabLock(context, theme, prefs, model, tabs, profiles, signals).also { l ->
        thumbs.hidden = l::hides; tabs.privateGate = l::gate; tabs.privateHidden = l::hidesPage
    }
    val sessionStore = SessionStore(prefs, model, profiles, tabStates).also { s -> s.alsoSave = privateLock::persist; s.front = privateLock::frontForSession }
    val accounts = AccountSessionManager(context.getSharedPreferences("web_accounts", Context.MODE_PRIVATE), engine, profiles)
    val profileSession = ProfileSession(context, prefs, engine, profiles, sites, shields, tabs, model, sessionStore, signals, theme, accounts, avatars)
    val pageActions = PageActions(model, profileSession, home, signals)
    init { profileSession.restorePrivate = privateLock::restore; profileSession.leavePrivate = privateLock::leaveProfile; profileSession.forgetPrivate = privateLock::forgetProfile }

    // ---- screen sharing ----
    val sharePresenter = SharePresenter(context, theme)
    val share = ScreenShareController(context, sharePresenter)
    init {
        // A private tab in a call or sharing the screen keeps running under the lock screen; the lock follows calls and shares as they begin and end.
        privateLock.inCall = share::keepsRunning; privateLock.sharing = { share.isLive }
        share.onLiveChanged = { signals.ui.post { privateLock.liveChanged() } }
        // "End call" and "Stop sharing" on the lock screen.
        share.isLocked = privateLock::hides; privateLock.onCall = share::inCall; privateLock.endCalls = share::endCalls
        privateLock.sharingTab = { share.sharingTab }; privateLock.stopSharing = share::stop
    }

    // ---- userscripts ----
    val scriptInstaller = UserscriptInstaller(context, theme, scripts, signals)
    init {
        engine.pageScripts = io.github.mackweb.browser.userscripts.ScriptHost(scripts)
        scripts.onChanged = { signals.ui.post { engine.refreshPageScripts() } }
    }
    /** Tabs on the user's other devices, off until set up in Settings. */
    val deviceSync = DeviceSync(context, theme, profileSession, model, tabs, signals) { share.isLive }

    // ---- site decisions and downloads ----
    val policy = SitePolicy(context, host, sites, shields, defaults, signals, theme)
    val mediaSaver = MediaSaver(context)
    val downloadPrefs = DownloadPrefs(prefs)
    val downloads = DownloadController(context, engine, { profileSession.store }, signals, mediaSaver, downloadPrefs)
    init { Thread { mediaSaver.pruneDeadPrimaryTrees((downloadPrefs.target as? io.github.mackweb.browser.engine.SaveTarget.Tree)?.uri) }.apply { isDaemon = true }.start() }

    // ---- full-page tools and the site cards ----
    val overlays = OverlayHost(context, theme, prefs, engine, host, shields, sites, search, model, tabs, thumbs, { share.sharingTab }, profileSession, defaults, layoutPrefs, signals, policy)
    init { overlays.privateLock = privateLock }
    /** The private session is over, locked or not: its downloads leave the lists. The saved files stay. */
    init { val wiped = tabs.privateWiped; tabs.privateWiped = { wiped(); downloads.privateSessionEnded(tabs.privateProfile()) } }
    val sitePanels = SitePanels(context, theme, sites, shields, policy, defaults, model, signals) { overlays.openSettings(it) }
    val findBar = FindBar(context, theme, model, signals::toast)
    init { sitePanels.forgetSite = SiteForgetter(context, theme, engine, model, tabs, profileSession, sites, shields, policy, signals)::ask }
    /** "Clear when Mack closes" (history, open tabs, cookies and site data), off until switched on in Settings. */
    val closeCleaner = CloseCleaner(prefs, profiles, engine::clearProfileData, tabStates::wipe) { BrowserStore(context, it).clearHistory() }
    init { profileSession.clearOnStart = { closeCleaner.onStart { profileSession.store.clearHistory() } } }
    val reader = ReaderBar(context, theme, model, prefs, signals)
    val translate = TranslateBar(context, theme, model, prefs, sites, profiles, signals)
    init { overlays.translateSettings = translate::showSettings }
    val pdf = PdfViewerHost(context, theme, model, tabs, engine, prefs, downloads, signals).also { it.hidden = privateLock::hides }
    init { overlays.pdf = pdf }
    /** Read aloud and "Play in background" after Mack is left, with their media notification. */
    val playback = PlaybackController(context, signals.ui, reader) { prefs.getBoolean(PrefKeys.BACKGROUND_PLAY, false) }.also { p ->
        reader.onSpeech = p::speechChanged
        p.inCall = share::keepsRunning; p.locked = privateLock::hides
        p.lockOn = { privateLock.on }; p.lockWhen = { privateLock.lockWhen }
    }

    // ---- sleeping tabs ----
    /** Pages that keep a WebView at once; more tabs than this sleep until they are chosen. */
    private val awakeLimit: Int = context.getSystemService(android.app.ActivityManager::class.java).let { am ->
        val memory = android.app.ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        io.github.mackweb.browser.engine.AwakeTabs.limit(memory.totalMem, am.isLowRamDevice)
    }
    val sleeper = io.github.mackweb.browser.engine.TabSleeper(object : io.github.mackweb.browser.engine.TabFacts {
        override fun pages() = model.tabs.filter { it !is InternalTab && it !is PdfTab }
        override fun inUse(tab: EngineTab) = tab === model.current || tab === model.split || tab === tabs.keepsPlaying() || tab.isAudible ||
            share.keepsRunning(tab) || playback.uses(tab) || downloads.fetchingFrom(tab) ||
            io.github.mackweb.browser.engine.MeetingSites.needsDesktop(tab.url) || // listening only: no microphone to tell a call by
            tab.progress in 1..99 || tab.id in model.loadingRequested
        override fun pinned(tab: EngineTab) = model.isPinned(tab)
        override fun openedBy(tab: EngineTab) = tabs.windowsOf(tab)
        override fun freeUnseen() { privateLock.sleepHidden() }
        override fun slept() = signals.refreshStrip()
    }, { awakeLimit }, { signals.ui.post(it) }).also { tabs.residency = it }

    // ---- the tab strips ----
    private val tabActions = object : TabActions {
        override fun select(tab: EngineTab) = tabs.select(tab)
        override fun close(tab: EngineTab) = tabs.closeTab(tab)
        override fun open(url: String?, select: Boolean, private: Boolean) = tabs.openTab(url, select, private)
        override fun refreshStrip() = signals.refreshStrip()
        override fun duplicate(tab: EngineTab) { tabs.duplicate(tab) }
        override fun togglePin(tab: EngineTab) = tabs.togglePin(tab)
        override fun toggleMute(tab: EngineTab) = tabs.toggleMute(tab)
        override fun closeOthers(tab: EngineTab) = tabs.closeOthers(tab)
        override fun closeToTheRight(tab: EngineTab) = tabs.closeToTheRight(tab)
        override fun reopenClosed() { tabs.reopenClosed() }
        override fun hasClosed() = !tabs.closed.of(profiles.activeId).isEmpty()
        override fun showInSplit(tab: EngineTab) = split.showInSplit(tab)
        override fun about() = overlays.openAbout()
        override fun move(tab: EngineTab, step: Int) = tabs.move(tab, step)
        override fun showGroup(id: Int?) = tabs.showGroup(id)
        override fun showWorkspace(name: String) = tabs.showWorkspace(name)
        override fun newGroup(name: String) = tabs.newGroup(name)
        override fun newGroupWith(tab: EngineTab, name: String) { tabs.newGroupWith(tab, name) }
        override fun moveToGroup(tab: EngineTab, id: Int?) = tabs.moveToGroup(tab, id)
        override fun deleteGroup(id: Int, closeTabs: Boolean) = tabs.deleteGroup(id, closeTabs)
        override fun toggleGroup(id: Int) = tabs.toggleGroup(id)
        override fun openGroup(id: Int) = tabs.openGroup(id)
        override fun closeGroup(id: Int) = tabs.closeGroup(id)
        override fun newTabInGroup(id: Int) { tabs.newTabInGroup(id) }
        override fun moveGroup(id: Int, step: Int) = tabs.moveGroup(id, step)
        override fun dropGroup(id: Int, anchor: Int, after: Boolean) = tabs.dropGroup(id, anchor, after)
        override fun groupsChanged() = signals.sessionChanged()
        override fun drop(tab: EngineTab, entries: List<io.github.mackweb.browser.engine.TabPanelList.Entry>, over: Int, after: Boolean) = tabs.drop(tab, entries, over, after)
        override fun layoutMenu(anchor: android.view.View) { tabBar.showLayoutMenu(anchor) }
    }
    val chips = TabChips(context, theme, model, tabActions).also { c ->
        c.hidden = privateLock::hides
        c.storedIcon = { t -> if (t.isPrivate) null else favicons.hostOf(t.url)?.let { favicons.bitmap(it) } }
    }
    /** The top strip and the side panel, and the one place that knows which of them this window shows. */
    val tabBar: TabBarHost = TabBarHost(context, theme, model, chips, tabActions, layoutPrefs, signals) { overlays.openSettings(SettingsPage.Section.APPEARANCE) }
    init { overlays.tabLayoutNow = { tabBar.decision } }
    val switcher = TabSwitcher(context, theme, model, chips, thumbs, tabActions) { pages.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels }

    init { switcher.mobile = MobileTabGrid(context, theme, model, chips, thumbs, tabActions, tabs, profileSession, signals, layoutPrefs) { switcher.hide() } }

    // ---- address bar, toolbar, sidebar ----
    val suggestions = OmniboxSuggestionProvider(
        local = listOf(
            OpenTabsSource { model.tabs.filter { !privateLock.hides(it) }.map { OpenTab(it.id, it.title, it.url) }.filter { UrlPolicy.isNavigable(it.url) && it.url != UrlPolicy.BLANK } },
            BookmarkSource { profileSession.store.bookmarks().map { PageEntry(it.title, it.url, it.time) } },
            HistorySource({ q -> profileSession.store.searchHistory(q, io.github.mackweb.browser.engine.HistoryLimits.SHOWN).map { PageEntry(it.title, it.url, it.time) } }),
        ),
        search = SearchSuggestionSource(search), engines = EngineKeywordSource { search.all() },
    )
    val omnibox = OmniboxController(context, theme, search, suggestions, signals, object : OmniboxHost {
        override val currentTab: EngineTab? get() = model.current
        override val guest get() = profiles.isGuest
        override fun newTab() = tabs.openTab(null)
        override fun openSearchSettings() { overlays.openSettings(SettingsPage.Section.SEARCH) }
        override fun showSitePanel() { sitePanels.showSitePanel() }
        override fun showSecurityIssue() { model.current?.let { SslWarning(context, theme, tabs, model).show(it) } }
        override fun toggleBookmark() { pageActions.toggleBookmark() }
        override fun switchToTab(id: Int) { model.byId(id)?.let { tabs.select(it) } }
        override fun openInternal(page: io.github.mackweb.browser.engine.InternalPage, section: String?) { internal.open(page, section) }
        override val voiceSearchOn get() = prefs.getBoolean(PrefKeys.VOICE_SEARCH, io.github.mackweb.browser.engine.VoiceSearch.DEFAULT_ON)
        override fun startVoiceSearch(engine: io.github.mackweb.browser.engine.SearchEngine?) { this@BrowserComponent.voiceSearch.start(engine) }
        override val canScan get() = this@BrowserComponent.qrScanner.available
        override fun scanQr() { this@BrowserComponent.qrScanner.start() }
        override fun bookmarkedPages() = profileSession.store.bookmarks().map { PageEntry(it.title, it.url, it.time) }
        override fun visitedPages() = profileSession.store.history().map { PageEntry(it.title, it.url, it.time) }
    })

    private lateinit var sidebarRef: Sidebar
    private val panelEnv = PanelEnv(
        context, theme, model, signals.ui, { profileSession.store }, host, signals::toast,
        { u -> model.current?.loadUrl(u) }, { u -> tabs.openTab(u) }, { signals.refreshToolbar() }, { sidebarRef },
    )
    val sidebar: Sidebar = Sidebar(context, theme, listOf(
        MeetingsPanel(panelEnv), BookmarksPanel(panelEnv), historyPanel(panelEnv), DownloadsPanel(panelEnv, downloads), ScriptsPanel(panelEnv, scripts, scriptInstaller),
        DevicesPanel(panelEnv, { deviceSync }) { overlays.openSettings(SettingsPage.Section.PROFILES) },
    )).also { sidebarRef = it }
    private fun historyPanel(env: PanelEnv) = HistoryPanel(env, { tabs.closed.of(profiles.activeId).snapshot() }, { tabs.reopenClosed(it) })

    // ---- the browser's own pages, shown in real tabs ----
    private fun pageSidebar(make: (PanelEnv) -> SidebarPanel): Sidebar {
        lateinit var sb: Sidebar
        val env = PanelEnv(context, theme, model, signals.ui, { profileSession.store }, host, signals::toast, { u -> tabs.openTab(u) }, { u -> tabs.openTab(u) }, { signals.refreshToolbar() }, { sb })
        sb = Sidebar(context, theme, listOf(make(env)), pageMode = true)
        return sb
    }
    private fun savedPageStore() = SavedPageStore(context, profiles.suffix())
    val savedPages = SavedPagesPage(PanelEnv(context, theme, model, signals.ui, { profileSession.store }, host, signals::toast,
        { u -> tabs.openTab(u) }, { u -> tabs.openTab(u) }, { signals.refreshToolbar() }, { sidebarRef }), engine, ::savedPageStore)
    val internalViews: InternalPageViews = InternalPageViews(context, theme, overlays, mapOf(
        io.github.mackweb.browser.engine.InternalPage.BOOKMARKS to pageSidebar { BookmarksPanel(it) },
        io.github.mackweb.browser.engine.InternalPage.HISTORY to pageSidebar { historyPanel(it) },
        io.github.mackweb.browser.engine.InternalPage.DOWNLOADS to pageSidebar { DownloadsPanel(it, downloads) },
        io.github.mackweb.browser.engine.InternalPage.SHIELDS to pageSidebar { ShieldsPanel(it, shieldsHistory, { privacyStats.visible(profiles.activeId) }, { internal.open(io.github.mackweb.browser.engine.InternalPage.SETTINGS, "privacy") }, { newTab.pushAll(model.tabs) }) },
    ), savedPages)
    val internal: InternalPagesRouter = InternalPagesRouter(context, theme, model, tabs, internalViews)

    private fun closeAddressEdit() { if (omnibox.hasFocus) omnibox.dismissEdit() }
    init { pageActions.onNavigate = ::closeAddressEdit }

    val bookmarksBar = BookmarksBarView(context, theme, { profileSession.store }, object : BookmarksBarActions {
        override fun openHere(url: String) { closeAddressEdit(); model.current?.loadUrl(url) ?: tabs.openTab(url) }
        override fun openInNewTab(url: String) { tabs.openTab(url) }
        override fun pressed(url: String) { io.github.mackweb.browser.engine.Preconnect.target(io.github.mackweb.browser.engine.Preconnect.Trigger.TILE_DOWN, url, null)?.let { model.current?.preconnect(it) } }
        override fun allBookmarks() { internal.open(io.github.mackweb.browser.engine.InternalPage.BOOKMARKS) }
        override fun rename(url: String, title: String) { kit0().prompt(context.getString(R.string.edit_bookmark), title) { n -> profileSession.store.renameBookmark(url, n.trim()); signals.renderPanel(); signals.refreshToolbar() } }
        override fun remove(url: String) { profileSession.store.removeBookmark(url); signals.renderPanel(); signals.refreshToolbar() }
        override fun changed() { signals.renderPanel(); signals.refreshToolbar() }
    })
    private fun kit0() = theme.kit
    init { bookmarksBar.groups = BookmarksBarGroups(context, theme, model, chips, tabActions) }
    val palettes = ThemePaletteStore(context.getSharedPreferences("newtab", Context.MODE_PRIVATE), theme) { profiles.activeId }
    init { profileSession.newTabData = palettes.data; profileSession.onProfileLeft = { policy.forgetMediaChoices() } }
    /** Clearing history deletes the saved site icons too, except those of what any profile saved or still has in its history. */
    init {
        favicons.saved = {
            val kept = profiles.all().flatMap { p -> BrowserStore(context, profiles.suffix(p.id)).iconUrls() + palettes.data.shortcuts(p.id).map { it.url } }
            val engines = search.all().filter { !it.builtIn }.map { it.template.substringBefore('?').substringBefore("%s") }
            (kept + engines).mapNotNull { favicons.hostOf(it) }
        }
        // Locals only: this is held by a static, which must not keep the whole component.
        val icons = favicons; val app = context.applicationContext; val repo = profiles
        val open = java.lang.ref.WeakReference(tabs)
        BrowserStore.historyCleared = { icons.forgetVisited() }
        // What still waits for Google Drive, and the Back history of the tabs, follow the deletion, in that profile only.
        BrowserStore.historyRemoved = { suffix, removal ->
            repo.all().filter { repo.suffix(it.id) == suffix }.forEach { DeviceSync.followRemoval(app, it.id, removal) }
            open.get()?.historyRemoved(suffix, removal)
        }
    }
    /** Clearing history also drops the tabs closed in that time. Captures no view, as it outlives this activity. */
    init {
        val closed = tabs.closed
        val repo = profiles
        BrowserStore.historyRangeCleared = { suffix, windowMs, now ->
            repo.all().filter { repo.suffix(it.id) == suffix }.forEach { closed.of(it.id).removeSince(windowMs, now) }
        }
    }
    val newTab = NewTabController(context, theme, palettes, host, { profiles.activeId }, signals, favicons, layoutPrefs, privacyStats, shieldsHistory)
    /** True when this window was opened from MackDex Work Mode (set by [BrowserView.setLaunchContext]). */
    @Volatile var fromMackDex = false
    val startChips: ChipsController by lazy {
        ChipsController(context, { theme.kit },
            { io.github.mackweb.browser.engine.HelperState.of(MackDexPresence.isMackDexInstalled(context), MackDexPresence.isMackDexTrusted(context)) },
            { fromMackDex }, { page, section -> internal.open(page, section) }, { tabs.openTab(it) })
    }
    init { newTab.chips = { startChips.stateJson() } }
    init { newTab.tabLayoutNow = { tabBar.decision } }
    init { newTab.openTabs = { model.tabs } }   // a To-Do change reaches every open Start Page
    init { TodoReminderCenter.onChanged = { signals.ui.post { newTab.pushAll(model.tabs) } } }   // "Done" on a reminder
    private val projectsManager = io.github.mackweb.browser.shields.ProjectsManager.of(context)
    init {
        newTab.projects = { projectsManager.current() }
        projectsManager.wanted = layoutPrefs.startProjects                                   // hidden in Customize = never fetched
        projectsManager.onChanged = { signals.ui.post { newTab.pushAll(model.tabs) } }      // a fresher list arrived: redraw open Start Pages
    }
    private val dlPrefs = DownloadPrefs(prefs)
    init { newTab.downloadThreads = { dlPrefs.threads }; newTab.setDownloadThreads = { dlPrefs.threads = it } }
    init { newTab.favorites = StoreBookmarkBackend { profileSession.store } }   // the Classic page's Favorites row: the active profile's real bookmarks
    /** Settings > Downloads, the Start Pages and the Customize toggles all write the same prefs: any change redraws every open Start Page. */
    private val prefWatch = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PrefKeys.START_PROJECTS) projectsManager.wanted = layoutPrefs.startProjects
        if (key == PrefKeys.DL_THREADS || key == PrefKeys.DL_WIFI_ONLY || key == PrefKeys.DL_ASK_WHERE || key == PrefKeys.DL_MAX_CONCURRENT || key == PrefKeys.START_HERO || key == PrefKeys.START_PROJECTS || key == PrefKeys.START_TRIO || key == PrefKeys.START_CLOCK || key == PrefKeys.TODO_REMINDERS) signals.ui.post { newTab.pushAll(model.tabs) }
    }
    init { prefs.registerOnSharedPreferenceChangeListener(prefWatch) }
    init { newTab.protectionOn = { shields.sites.defaultMode != io.github.mackweb.browser.shields.ShieldsMode.OFF } }
    init { layoutPrefs.onChange = { newTab.pushAll(model.tabs) } }
    init {
        var queued = false
        // Shields calls this from WebView's network thread. The tab list and the history belong to the main thread: reading them from
        // here while a tab opens or closes can throw ConcurrentModificationException and take the app down, so the work is posted over.
        shields.onBlocked = { tabId, blockedHost ->
            signals.ui.post {
                val tab = model.byId(tabId)
                if (tab != null && !tab.isPrivate && !profiles.isGuest) {
                    shieldsHistory.record(blockedHost)
                    if (!queued) { queued = true; signals.ui.postDelayed({ queued = false; shieldsHistory.flush(); newTab.pushAll(model.tabs) }, 1500) }
                }
            }
        }
    }
    val downloadBadge = DownloadBadge(downloads, signals) { info, fin -> badgeSink(info, fin) }
    /** The Start Pages' Turbo panel: live downloads and the Downloads settings, sent only to a Start Page that is on screen. */
    val downloadsBridge = DownloadsBridge(downloads, dlPrefs, signals) {
        listOfNotNull(model.current, model.split).filter { it.url == UrlPolicy.BLANK && !it.isSleeping && rootView?.let { v -> v.isShown && v.windowVisibility == android.view.View.VISIBLE } == true }
    }.also { newTab.downloadsBridge = it; it.wording = downloadWording(context) }
    /** Filled in by the chrome: the toolbar's Downloads button. */
    var badgeSink: (DownloadIconInfo, Boolean) -> Unit = { _, _ -> }

    val split = SplitPanes(context, theme, model, pages, tabs, signals)
    init { split.sharingTab = { share.sharingTab }; split.hidden = privateLock::hides; split.lockedButLive = privateLock::keepsRunning }
    init { profileSession.linkBusy = { share.isSharing || overlays.guide.isOpen } }
    /** The chrome's root view, set by [build]; floating bits (the action pill) anchor to it. */
    var rootView: android.view.View? = null
    val capture = CaptureController(context, model, mediaSaver, signals, theme)
    val media = MediaController(model, host, signals)
    init {
        media.sharingScreen = { share.isSharing }; media.sharingOneApp = { share.sharesOneApp }
        sharePresenter.inFront = host::isInFront; sharePresenter.float = media::floatOverSharedApp
    }
    val pill = ActionPill(context, theme, signals.ui) { rootView }
    val dlPrompt = DownloadPrompt(context, theme, host, downloadPrefs, mediaSaver)
    val banners = TopBanners(context, theme, signals.ui, { rootView }, { (rootView as? BrowserView)?.pageTopPx() ?: 0 }, { defaults })
    val dlFlyout = DownloadsFlyout(context, theme, signals.ui, downloads, { rootView }, { (rootView as? BrowserView)?.pageTopPx() ?: 0 }, { (rootView as? BrowserView)?.downloadsAnchor() },
        { overlays.router.open(io.github.mackweb.browser.engine.InternalPage.DOWNLOADS) }, { downloadBadge.markSeen() }, { signals.toast(it) })
    val pageEntry = PageEntryMenu(context, theme, model, profiles, favicons, signals, privateLock::hidesPage,
        SavePageAction(model, profiles, signals, ::savedPageStore) { internal.open(io.github.mackweb.browser.engine.InternalPage.SAVED) })
    val voiceSearch = VoiceSearchStart(context, theme, host, model, search, signals)
    val qrScanner = QrScanner(context, theme, host, model, tabs, signals, { model.tabs.any(share::inCall) }, privateLock::hidesPage)
    init {
        overlays.deviceSync = deviceSync; pageEntry.moreRows = deviceSync::pageRows
        deviceSync.onChanged = { signals.renderPanel(); overlays.settings.refresh() }
        profileSession.onSwitched = deviceSync::onOpen; profileSession.onRemoved = deviceSync::forget; profileSession.onDataWipe = downloads::profileWiped
        profileSession.forgetStored = { id ->
            newTab.forgetImage(id)
            privacyStats.flush() // a count still in memory would write the deleted profile's key again
            context.getSharedPreferences("privacy_stats", Context.MODE_PRIVATE).edit().remove("blocked:$id").remove("visible:$id").apply()
        }
    }
    // ---- files in and out of pages ----
    val fileUpload = FileUpload(context, theme, host, model, signals, privateLock::hides)
    val shareImage = ShareImage(context, engine, model, signals, host::isInFront, privateLock::hides) { tab ->
        !policy.cookiesAllowed(ShieldsRequestFilter.hostOf(tab.url).orEmpty(), tab.isPrivate)
    }
    init { val wiped = tabs.privateWiped; tabs.privateWiped = { wiped(); fileUpload.privateSessionEnded(); shareImage.privateSessionEnded() } }
    init {
        tabs.pageGone = { fileUpload.tabClosed(it); shareImage.tabClosed(it) }
        tabs.cachedFilesCleared = { fileUpload.clear(); shareImage.clear() }
        privateLock.onReleased = fileUpload::privateUnlocked
    }
    val contextMenu = ContextMenuController(context, theme, model, tabs, split, downloads, search, pageActions, overlays, signals, shareImage)

    /** Builds the chrome. Call once, on the main thread. */
    fun build(): BrowserView {
        val view = BrowserView(context, this)
        rootView = view
        overlays.router = internal
        tabs.internal = { p, s -> internal.create(p, s) }
        // The cycles, closed exactly once:
        tabs.listener = BrowserTabListener(context, model, tabs, shields, overlays, profileSession, scripts, thumbs, signals, share, policy, downloads, host, omnibox, search, findBar, contextMenu, newTab, favicons, pages) { view }
            .also { view.tabListener = it }
        (tabs.listener as BrowserTabListener).reader = reader
        (tabs.listener as BrowserTabListener).translate = translate
        (tabs.listener as BrowserTabListener).playback = playback
        (tabs.listener as BrowserTabListener).pdf = pdf
        (tabs.listener as BrowserTabListener).scriptInstaller = scriptInstaller
        (tabs.listener as BrowserTabListener).fileUpload = fileUpload
        (tabs.listener as BrowserTabListener).myBridge = MaterialYouBridge(
            ChromeBookmarksApi(StoreBookmarkBackend { profileSession.store }), search, favicons, { tabs.openTab(it) },
            { io.github.mackweb.browser.engine.HttpsOnly.keepTypedHttp(it, UrlPolicy.resolveInput(it, search.default, search.all())) }, { r -> signals.ui.post(r) }, { signals.refreshToolbar() }, newTab, { internal.open(io.github.mackweb.browser.engine.InternalPage.BOOKMARKS) }, { page, section -> internal.open(page, section) }, startChips, { overlays.openGuide() }, { overlays.showWhatsNew() })
        newTab.tourAvailable = { true }
        newTab.whatsNew = { overlays.whatsNewState() }
        overlays.pushStartPages = { newTab.pushAll(model.tabs) }
        newTab.sharingUrl = { share.sharingTab?.url }; newTab.stopSharing = { share.stop() }
        sharePresenter.onLiveChange = { signals.ui.post { newTab.pushAll(model.tabs); split.layout() } }   // the sharing ring on open Start Pages follows at once
        newTab.myState = {
            val helper = if (!MackDexPresence.isMackDexInstalled(context)) "missing" else if (!MackDexPresence.isMackDexTrusted(context)) "untrusted" else "ready"
            MyState.build(newTab.json(), search.all(), search.defaultId, { BrandIcons.dataUrl(context, it) }, helper)
        }
        layoutPrefs.onStartPageChange = { signals.ui.post { model.tabs.filter { it.url == UrlPolicy.BLANK }.forEach { it.loadHomePage(home.html(it.isPrivate && !profiles.isGuest)) } } }
        tabs.hooks = view
        profileSession.listener = view
        overlays.shell = view
        sharePresenter.onStop = { share.stop() }
        share.onRequested = { signals.desktopHint(true) }
        share.isFront = { it === model.current || it === model.split }
        downloads.prompt = dlPrompt; downloads.flyout = dlFlyout
        sharePresenter.projection = host::requestScreenCapture
        // Panel rows are bound to their icons and update in place: redrawing the panel for each one held up typing in its search.
        favicons.onIcon = { h -> newTab.iconArrived(model.tabs, h); omnibox.refreshEngineUi() }
        view.wire()
        return view
    }

    companion object {
        /** The page bridges the engine must be created with: screen sharing and the Meetings home page. */
        fun bridges(): List<PageBridge> = listOf(
            ScreenShareController.pageBridge(),
            PageBridge(PrefKeys.HOME_BRIDGE, setOf("https://browser.mackdex.invalid", HomePageTarget.ORIGIN), io.github.mackweb.browser.engine.Preconnect.HOME_TILE_SCRIPT) { it == "https://browser.mackdex.invalid" || it == HomePageTarget.ORIGIN },
        )
    }
}
