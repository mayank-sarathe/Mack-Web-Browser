package io.github.mackweb.browser.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.core.content.edit
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.GuideEnv
import io.github.mackweb.browser.engine.GuideLaunch
import io.github.mackweb.browser.engine.GuideSetting
import io.github.mackweb.browser.engine.DefaultBrowserPrompt
import io.github.mackweb.browser.engine.SetupGuide
import io.github.mackweb.browser.engine.UpdateCheck
import io.github.mackweb.browser.engine.GuideToggle
import io.github.mackweb.browser.engine.WhatsNew
import io.github.mackweb.browser.engine.WhatsNewItems
import io.github.mackweb.browser.shields.ShieldsMode
import io.github.mackweb.browser.shields.ShieldsRequestFilter

/** What the full-page tools need from the chrome that holds them. Implemented by [BrowserView]; set once by the composition root. */
interface ShellOps {
    val canSplit: Boolean
    val splitOn: Boolean
    fun toggleSplit()
    /** The saved tab layout is a side panel (the menu row "Tabs on the side" is ticked). */
    val tabsOnSide: Boolean
    /** Top strip <-> the side used last. */
    fun toggleTabLayout()
    fun layoutReadout(): String
    fun applyLayout()
    /** The top-right switch: phone layout <-> desktop layout. */
    fun toggleOrientation()
    fun showPanel(id: String)
    /** Hides the sidebar and the tab grid (a full page is about to cover them). */
    fun hideTransients()
    fun confirmClearData()
    fun focusPage()
    /** Full-screen video from a page: [view] fills the window until [hideCustomView]. */
    fun showCustomView(view: View, onHidden: () -> Unit)
    fun hideCustomView(callEngine: Boolean)
}

/**
 * The full-page and docked tools: Settings, About & Support, Developer tools, device mode, task manager, the setup guide and the
 * coordinates tool. It owns each tool and the host adapters they need, so the chrome only has to add their views and ask them to close.
 */
class OverlayHost(
    private val context: Context, private val theme: ChromeTheme, private val prefs: SharedPreferences,
    private val engine: BrowserEngine, private val host: BrowserHost, private val shields: ShieldsRequestFilter, private val sites: SiteStore,
    private val search: SearchBook, private val model: TabsModel, private val tabs: TabController, private val thumbs: Thumbnails,
    private val sharingTab: () -> EngineTab?, private val session: ProfileSession, private val defaults: PageDefaults,
    private val layoutPrefs: LayoutPrefs, private val signals: UiSignals, private val policy: SitePolicy,
) {
    /** The usage counts' switch and viewer. Guest sessions and private tabs never count (see [usageMoment]). */
    val usage = UsageDetails(context, { theme.kit }, ::usageState, ::tourDone)
    /** "Open in another app?" for tel:, upi:, intent: ... links (see [ExternalLinkPrompt]). */
    val externalLinks = ExternalLinkPrompt(context, { theme.kit }, { signals.toast(it) })
    val httpAuth = HttpAuthPrompt(context) { theme.kit }
    /** Set once in the composition root, after the chrome exists. */
    lateinit var shell: ShellOps
    /** Opens the browser's own pages as tabs. Set once in the composition root. */
    lateinit var router: InternalPagesRouter
    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)
    private val current get() = model.current
    var dockInset = 0
        private set
    var dockSide = 0
        private set

    private fun appVersion() = try { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }

    val coordTool = CoordTool(context, kit, object : CoordHost {
        override val currentTab: EngineTab? get() = current
        override fun hasLocationPermission() = host.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        override fun requestLocationPermission(done: (Boolean) -> Unit) = host.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), done)
        override fun openUrl(url: String) { tabs.openTab(url) }
    })

    val devTools: DevTools = DevTools(context, kit, object : DevHost {
        override val currentTab: EngineTab? get() = current
        override var remoteDebugging: Boolean
            get() = engine.remoteDebugging
            set(v) { engine.remoteDebugging = v }
        override fun close() { model.tabs.forEach { it.setRequestLogging(false) }; current?.view?.requestFocus() }
        override fun tabCounts() = Triple(model.size, model.tabs.count { !it.isSleeping }, thumbs.sizeBytes.toLong())
        override fun sleepInactive(): Int {
            var n = 0
            model.tabs.toList().forEach { t -> if (t !== current && t !== model.split && t !== sharingTab() && !t.isSleeping) { t.sleep(); n++ } }
            signals.refreshStrip(); return n
        }
        override fun trimCache() { thumbs.evictAll(); System.gc() }
        override fun shieldsLabel(host: String) = shields.sites.modeFor(host, current?.isPrivate == true).words(context)
        override fun permissionsLabel(host: String): String {
            val p = listOf(R.string.camera to SiteStore.CAMERA to Perm.ASK, R.string.microphone to SiteStore.MIC to Perm.ASK, R.string.location to SiteStore.LOCATION to Perm.BLOCK, R.string.popups_row to SiteStore.POPUPS to Perm.BLOCK)
            return p.joinToString(" · ") { (a, d) -> "${context.getString(a.first)} ${sites.perm(host, a.second, d, current?.isPrivate == true).words(context).lowercase()}" }
        }
        override fun docked(inset: Int, side: Int) { if (inset >= 0) { dockInset = inset; dockSide = side }; signals.applyPagesFrame() }
        override fun toggleDeviceMode() { deviceMode.toggle() }
    })

    val deviceMode: DeviceMode = DeviceMode(context, kit, { devTools.ctx }, { current }, { signals.applyPagesFrame() })

    // ---- the setup guide and the "New in this update" card ----
    /** Set by the chrome: the window's width, the room it keeps free beside the guide's panel, the focus block and the real shield button. */
    var windowWidthDp: () -> Int = { 0 }
    var reserveForGuide: (Int) -> Unit = {}
    var blockBrowser: (Boolean) -> Unit = {}
    var peekShield: (Boolean) -> Boolean = { false }
    /** Redraws the open Start Pages, so a choice made in the guide shows on them at once. Set by the composition root. */
    var pushStartPages: () -> Unit = {}
    private val downloadPrefs = DownloadPrefs(prefs)
    private val importer = BookmarkImporter(context, host, signals.ui) { session.store }
    private fun versionCode() = try { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt() } catch (_: Exception) { 0 }
    private fun markGuideSeen() = prefs.edit { putBoolean(PrefKeys.ONBOARDED_V2, true); putInt(PrefKeys.WHATS_NEW_SEEN, versionCode()) }

    /** The setup guide. Every setting it shows is read from, and written to, the store Settings uses; nothing is fetched or sent. */
    val guide: SetupGuideView = SetupGuideView(context, kit, object : GuideHost {
        override fun read(setting: GuideSetting): String = when (setting) {
            GuideSetting.START_PAGE -> if (layoutPrefs.materialYou) SetupGuide.START_MY else SetupGuide.START_CLASSIC
            GuideSetting.THEME -> theme.choice.name
            GuideSetting.TAB_LAYOUT -> layoutPrefs.tabLayout.name
            GuideSetting.ADDRESS_BAR -> layoutPrefs.addressBar.name
            GuideSetting.SHIELDS -> shields.sites.defaultMode.name
            GuideSetting.TURBO -> downloadPrefs.threads.toString()
        }
        override fun write(setting: GuideSetting, value: String) {
            when (setting) {
                GuideSetting.START_PAGE -> layoutPrefs.materialYou = value == SetupGuide.START_MY
                GuideSetting.THEME -> ThemeChoice.entries.firstOrNull { it.name == value }?.let { theme.setChoice(it) }
                GuideSetting.TAB_LAYOUT -> { layoutPrefs.tabLayout = io.github.mackweb.browser.engine.TabBarPosition.parse(value); shell.applyLayout() }
                GuideSetting.ADDRESS_BAR -> { layoutPrefs.addressBar = io.github.mackweb.browser.engine.AddressBarPosition.parse(value); shell.applyLayout() }
                GuideSetting.SHIELDS -> shields.sites.defaultMode = ShieldsMode.parse(value)
                GuideSetting.TURBO -> value.toIntOrNull()?.let { downloadPrefs.threads = io.github.mackweb.browser.engine.TurboDownloads.normalize(it) }
            }
            settings.refresh(); pushStartPages() // an open Settings page and the Start Pages show the same value
        }
        override fun env(): GuideEnv {
            val touch = touchProbe(); val (available, held) = host.browserRole()
            return GuideEnv(touch, SetupGuide.sideTabsAvailable(!touch, windowWidthDp()), if (layoutPrefs.tabLayout.isSide) layoutPrefs.tabLayout else layoutPrefs.tabLayoutLastSide,
                context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL,
                // the real MackDex state, the same reading the Start Pages' chip uses
                io.github.mackweb.browser.engine.HelperState.of(io.github.mackweb.browser.screenshare.MackDexPresence.isMackDexInstalled(context), io.github.mackweb.browser.screenshare.MackDexPresence.isMackDexTrusted(context)),
                available, held,
                askLocation = !host.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) && !host.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION),
                askNotifications = android.os.Build.VERSION.SDK_INT >= 33 && !host.hasPermission(Manifest.permission.POST_NOTIFICATIONS))
        }
        override var usageOn: Boolean
            get() = usage.on
            set(v) { usage.on = v; settings.refresh() }
        override fun showUsageCounts() = usage.show()
        override fun requestSetupPermissions(wanted: List<GuideToggle>) {
            val permissions = wanted.flatMap {
                when (it) {
                    GuideToggle.LOCATION -> listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
                    GuideToggle.NOTIFICATIONS -> listOf(Manifest.permission.POST_NOTIFICATIONS)
                    GuideToggle.USAGE -> emptyList()
                }
            }
            if (permissions.isEmpty()) return
            // asked here, so the first download and the first to-do deadline do not ask again
            if (GuideToggle.NOTIFICATIONS in wanted) prefs.edit { putBoolean(PrefKeys.DL_NOTIF_ASKED, true); putBoolean(PrefKeys.TODO_NOTIF_ASKED, true) }
            host.requestPermissions(permissions.toTypedArray()) { TodoReminderCenter.sync(context); pushStartPages() }
        }
        override var savedStep: String?
            get() = prefs.getString(PrefKeys.SETUP_STEP, null)
            set(v) { if (v != savedStep) prefs.edit { if (v == null) remove(PrefKeys.SETUP_STEP) else putString(PrefKeys.SETUP_STEP, v) } }
        override fun reachedEnd() = markGuideSeen()
        override fun closed() { markGuideSeen(); prefs.edit { putLong(PrefKeys.GUIDE_DAY, today()) }; pushStartPages(); shell.focusPage(); signals.ui.post { usageMoment() } }
        override fun reserve(px: Int) = reserveForGuide(px)
        override fun blockBrowser(on: Boolean) = this@OverlayHost.blockBrowser(on)
        override fun peekShield(on: Boolean) = this@OverlayHost.peekShield(on)
        override fun requestBrowserRole(done: (Boolean) -> Unit) = host.requestBrowserRole(done)
        override fun importBookmarks(done: (BookmarkImporter.Result) -> Unit) = importer.pick { r -> if (r is BookmarkImporter.Result.Done) { signals.renderPanel(); signals.refreshToolbar() }; done(r) }
        override fun openAbout() = this@OverlayHost.openAbout()
    })

    /** The "New in this update" card. Dismissing it, by any way, marks this version's notes as seen. */
    val whatsNew = WhatsNewCard(context, kit, onShowMe = { openGuide() }, onDismissed = { prefs.edit { putInt(PrefKeys.WHATS_NEW_SEEN, versionCode()) }; pushStartPages() })

    /**
     * The layer above the whole chrome, added to the window beside the browser view: the guide (full screen, or a panel on the end edge)
     * and the card. It takes no touches itself, so with nothing open the browser under it is untouched.
     */
    val topLayer = FrameLayout(context).apply {
        addView(whatsNew.root, FrameLayout.LayoutParams(dp(360), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END))
        addView(guide.root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }
    private val layerInsets = android.graphics.Rect()
    /** Room kept under the card for the phone's bottom bar and the MackDex dock. Set by the chrome. */
    var cardExtraBottomPx = 0
        set(v) { if (field != v) { field = v; placeCard() } }
    private fun placeCard() {
        val lp = whatsNew.root.layoutParams as FrameLayout.LayoutParams
        val w = topLayer.width
        val width = if (w > 0) minOf(dp(360), w - layerInsets.left - layerInsets.right - dp(24)) else dp(336)
        val bottom = layerInsets.bottom + dp(16) + cardExtraBottomPx
        if (lp.width == width && lp.bottomMargin == bottom && lp.leftMargin == layerInsets.left + dp(12) && lp.rightMargin == layerInsets.right + dp(12)) return
        lp.width = width; lp.bottomMargin = bottom; lp.leftMargin = layerInsets.left + dp(12); lp.rightMargin = layerInsets.right + dp(12)
        whatsNew.root.layoutParams = lp
    }
    init {
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(topLayer) { v, insets ->
            val b = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout() or androidx.core.view.WindowInsetsCompat.Type.ime())
            val rtl = v.layoutDirection == View.LAYOUT_DIRECTION_RTL
            guide.setInsets(if (rtl) b.right else b.left, b.top, if (rtl) b.left else b.right, b.bottom)
            layerInsets.set(b.left, b.top, b.right, b.bottom); placeCard()
            insets
        }
        topLayer.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) topLayer.post { placeCard() } }
    }

    /**
     * What a launch does about the guide ([GuideLaunch]): the whole guide for a new install, the saved step for a run the system
     * interrupted, and for whoever finished the old tour only the flag and the card. [launchHasLink]: the launch opened a link, which comes first.
     */
    fun launch(launchHasLink: Boolean) {
        val v1 = prefs.getBoolean(PrefKeys.ONBOARDED, false); val v2 = prefs.getBoolean(PrefKeys.ONBOARDED_V2, false)
        when (val a = GuideLaunch.decide(v1, v2, prefs.getString(PrefKeys.SETUP_STEP, null), launchHasLink, session.profiles.isGuest)) {
            is GuideLaunch.Action.Guide -> guide.open(a.welcome, a.resumeId)
            GuideLaunch.Action.MarkUpgraded -> prefs.edit { putBoolean(PrefKeys.ONBOARDED_V2, true) }
            GuideLaunch.Action.None -> Unit
        }
        offerWhatsNew()
        launched = true
        usageMoment()
        offerDefaultBrowser(launchHasLink)
    }

    // ---- usage counts ----
    /** The setup guide was finished or skipped, and is not waiting to be resumed: the user has had the switch in front of them. */
    private fun tourDone() = (prefs.getBoolean(PrefKeys.ONBOARDED, false) || prefs.getBoolean(PrefKeys.ONBOARDED_V2, false)) &&
        prefs.getString(PrefKeys.SETUP_STEP, null) == null

    /** Mack is being used in a normal tab: count, unless the guide is not behind the user, in a Guest session or with a private tab in front. */
    fun usageMoment() {
        val tab = current ?: return
        if (!launched || !host.isInFront() || !tourDone() || guide.isOpen || session.profiles.isGuest || tab.isPrivate) return
        UsageReporter.of(context).used(usageState())
        updates.moment()
    }

    // ---- new versions ----
    /** Set by the chrome: the tab list, the private lock or a full-screen video is in front of the page. */
    var pageCovered: () -> Boolean = { false }
    /** "Mack X is available" and its check. It only runs from [usageMoment], so it keeps to the same rules as the counts. */
    val updates = UpdateNotice(context, signals.ui, ActionPill(context, theme, signals.ui) { topLayer }, ::updateScreen) { url ->
        shell.hideTransients(); taskManager.close(); tabs.openTab(url)
    }

    private fun updateScreen(): UpdateCheck.Screen {
        val tab = current
        return UpdateCheck.Screen(
            inFront = launched && host.isInFront(),
            privateTab = tab == null || tab.isPrivate,
            guest = session.profiles.isGuest,
            setupPending = !tourDone() || guide.isOpen,
            covered = pageCovered(),
            // every dialog and menu takes the window's focus; the card and a screen share do not
            otherOnTop = !topLayer.hasWindowFocus() || whatsNew.isOpen || usage.isOpen || sharingTab() != null,
        )
    }

    private fun usageState() = io.github.mackweb.browser.engine.UsageState(
        io.github.mackweb.browser.engine.UsageLayout.valueOf(layoutPrefs.styleChoice.name),
        io.github.mackweb.browser.engine.UsageShields.valueOf(shields.sites.defaultMode.name),
        privateLock = prefs.contains(PrefKeys.PRIVATE_LOCK_HASH),
        driveSync = prefs.all.keys.any { it.startsWith("drive_sync_") }, // some profile has synced
        sponsorBlock = SponsorBlockController.of(context).enabled,
    )

    // ---- the default browser ----
    private val defaultSheet = DefaultBrowserSheet(context, { theme.kit }, onAccept = { setAsDefaultBrowser() }, onReadMore = { shell.hideTransients(); tabs.openTab(DefaultBrowserPrompt.READ_MORE_URL) })
    /** Space kept free under the phone sheet (the MackDex dock). Set by the chrome. */
    var sheetExtraBottomPx: Int by defaultSheet::extraBottomPx
    private var launched = false
    fun dismissDefaultPrompt() = defaultSheet.dismiss()
    private fun today() = java.time.LocalDate.now().toEpochDay()
    private fun savedDay(key: String) = if (prefs.contains(key)) prefs.getLong(key, 0L) else null

    /** True when this device has the role and Mack does not hold it: the menus offer it then. */
    fun canBecomeDefault(): Boolean { val (available, held) = host.browserRole(); return available && !held }

    /** Asking from the menu counts as today's question. */
    fun setAsDefaultBrowser() { prefs.edit { putLong(PrefKeys.DEFAULT_ASKED_DAY, today()) }; host.requestBrowserRole {} }

    /** The once-a-day question ([DefaultBrowserPrompt]). Does nothing until [launch] has decided about the guide. */
    fun offerDefaultBrowser(launchHasLink: Boolean) {
        if (!launched || !host.isInFront() || sharingTab() != null || whatsNew.isOpen || usage.isOpen) return
        val (available, held) = host.browserRole()
        val today = today()
        if (!DefaultBrowserPrompt.shouldAsk(today, savedDay(PrefKeys.DEFAULT_ASKED_DAY), savedDay(PrefKeys.GUIDE_DAY), available, held,
                guide.isOpen || !prefs.getBoolean(PrefKeys.ONBOARDED_V2, false), session.profiles.isGuest, launchHasLink)) return
        prefs.edit { putLong(PrefKeys.DEFAULT_ASKED_DAY, today) }
        defaultSheet.show()
    }

    /** Help, Settings > About and both Start Pages: the guide again, from its first choice, showing what is set now. */
    fun openGuide() { whatsNew.dismiss(); shell.hideTransients(); taskManager.close(); guide.open(welcome = false) }

    private fun unseenNews(): List<String>? {
        val current = versionCode(); val seen = prefs.getInt(PrefKeys.WHATS_NEW_SEEN, 0)
        return WhatsNew.cardFor(seen, current, prefs.getBoolean(PrefKeys.ONBOARDED, false), prefs.getBoolean(PrefKeys.ONBOARDED_V2, false), WhatsNewItems.since(seen, current))
    }

    /** Shows the card when there are unseen notes: on a Start Page only, never over the guide, never in Guest or on a private tab. */
    fun offerWhatsNew() {
        val onStartPage = current?.let { it.url == io.github.mackweb.browser.engine.UrlPolicy.BLANK && !it.isPrivate } == true
        if (guide.isOpen || whatsNew.isOpen || session.profiles.isGuest || !onStartPage) return
        unseenNews()?.let { whatsNew.show(it, offerGuide = true) }
    }

    /** "What is new" in Help and on the Material You page: this version's notes, whenever asked. */
    fun showWhatsNew() { if (!guide.isOpen) whatsNew.show(unseenNews() ?: WhatsNewItems.latest(versionCode()), offerGuide = true) }

    /** For the Start Pages' `whatsNew` field: true while there are unseen notes, false once they were seen, null when this version has none. */
    fun whatsNewState(): Boolean? = if (unseenNews() != null) true else if (WhatsNewItems.latest(versionCode()).isNotEmpty()) false else null

    val taskManager: TaskManager = TaskManager(context, kit, object : TaskHost {
        override fun tabs() = model.tabs.toList()
        override val currentTab: EngineTab? get() = current
        override fun blocked(tab: EngineTab) = shields.blockedCount(tab.id)
        override fun hidden(tab: EngineTab) = privateLock?.hides(tab) == true
        override fun sleep(tab: EngineTab) {
            if (tab === current || tab === model.split || tab === sharingTab()) { signals.toast(context.getString(R.string.tab_in_use)); return }
            tab.sleep(); signals.refreshStrip()
        }
        override fun end(tab: EngineTab) = tabs.closeTab(tab)
        override fun select(tab: EngineTab) = tabs.select(tab)
        override fun thumbnailBytes() = thumbs.sizeBytes
        override fun profileName(tab: EngineTab) = session.profiles.all().firstOrNull { session.profiles.engineProfile(it.id) == tab.profile }?.name ?: context.getString(R.string.profile_word)
        override fun close() { current?.view?.requestFocus() }
    })

    val about: AboutPage = AboutPage(context, kit, object : AboutHost {
        override fun appVersion() = this@OverlayHost.appVersion()
        override fun engineName() = engine.name
        override fun filterEngineName() = context.said(shields.engineName)
        override fun projects() = io.github.mackweb.browser.shields.ProjectsManager.of(context).current()
        override fun blockedToday() = shields.blockedToday()
        override fun close() { router.close(io.github.mackweb.browser.engine.InternalPage.ABOUT) }
    })

    /** "Lock private tabs", set by the composition root: the task manager hides what it locks. */
    var privateLock: PrivateTabLock? = null
    var pdf: PdfViewerHost? = null
    /** Set by the composition root. */
    var deviceSync: DeviceSync? = null
    /** Set by the shell: opens the private area (Settings has only a button for it). */
    var openPrivateTabs: (() -> Unit)? = null
    /** Set by the shell: true while the phone (Touch) chrome is applied. */
    var touchProbe: () -> Boolean = { false }
    /** What this window gets from the saved tab layout right now ([TabBarHost.decision]); set by the composition root. */
    var tabLayoutNow: () -> io.github.mackweb.browser.engine.TabLayoutPolicy.Decision = { io.github.mackweb.browser.engine.TabLayoutPolicy.resolve(io.github.mackweb.browser.engine.TabLayoutPolicy.Request(false, 0, io.github.mackweb.browser.engine.TabBarPosition.TOP)) }

    private fun refreshSettings() { settings.refresh() } // the page's own host cannot name it

    val settings: SettingsPage = SettingsPage(context, kit, object : SettingsHost {
        override val touchChrome get() = touchProbe()
        override val openPrivateTabs: (() -> Unit)? get() = this@OverlayHost.openPrivateTabs.takeUnless { session.profiles.isGuest } // a Guest has no private area
        override fun toggleLayout() { shell.toggleOrientation() }
        override fun sectionShown(fragment: String?) { if (router.setFragment(io.github.mackweb.browser.engine.InternalPage.SETTINGS, fragment)) signals.refreshToolbar(true) }
        override val profiles get() = session.profiles
        override val sites get() = this@OverlayHost.sites
        override val search get() = this@OverlayHost.search
        override var shieldsDefault: ShieldsMode
            get() = shields.sites.defaultMode
            set(v) { shields.sites.defaultMode = v }
        override var cookieBanners: Boolean
            get() = shields.sites.cookieBanners
            set(v) { shields.sites.cookieBanners = v }
        override var fingerprintProtection: Boolean
            get() = shields.sites.fingerprint
            set(v) { shields.sites.fingerprint = v }
        override val webAuthnStatus: String get() = context.said(engine.webAuthenticationStatus)
        override val autofillStatus: String get() = context.getSystemService(android.view.autofill.AutofillManager::class.java)?.let {
            if (it.isAutofillSupported && it.hasEnabledAutofillServices()) context.getString(R.string.autofill_on) else if (it.isAutofillSupported) context.getString(R.string.autofill_none) else context.getString(R.string.not_supported)
        } ?: context.getString(R.string.not_supported)
        override var autoUpdateLists: Boolean
            get() = io.github.mackweb.browser.shields.FilterManager.of(context).autoUpdate
            set(v) { io.github.mackweb.browser.shields.FilterManager.of(context).autoUpdate = v }
        override fun filterListRows(): List<FilterRow> = shields.adblock?.breakdown()?.map { FilterRow(it.list.title, context.said(it.source), it.rules, it.list.license, it.active, it.list.note) }.orEmpty()
        override fun filterLastUpdated(): String {
            val m = io.github.mackweb.browser.shields.FilterManager.of(context)
            val fmt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
            val updated = if (m.lastUpdated > 0) context.getString(R.string.last_updated, fmt.format(java.util.Date(m.lastUpdated))) else context.getString(R.string.last_updated_never)
            return if (m.lastCheck > 0) context.getString(R.string.checked_at, updated, fmt.format(java.util.Date(m.lastCheck)), if (m.lastSummary.isNotEmpty()) " (${context.filterSummary(m.lastSummary)})" else "") else updated
        }
        override fun checkFilterUpdates(done: (String) -> Unit) {
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            Thread({
                val r = try { io.github.mackweb.browser.shields.FilterManager.of(context).checkNow() } catch (e: Throwable) { null }
                val failed = r?.count { it.outcome == io.github.mackweb.browser.engine.UpdateOutcome.FAILED || it.outcome == io.github.mackweb.browser.engine.UpdateOutcome.REJECTED } ?: -1
                val changed = r?.count { it.outcome == io.github.mackweb.browser.engine.UpdateOutcome.UPDATED } ?: 0
                h.post { done(if (r == null) context.getString(R.string.update_check_failed) else if (failed > 0 && changed == 0) context.getString(R.string.filters_unreachable, failed) else if (changed > 0) context.getString(R.string.filters_updated, changed) else context.getString(R.string.up_to_date)) }
            }, "mdx-filter-check").start()
        }
        override var usageCounts: Boolean
            get() = usage.on
            set(v) { usage.on = v }
        override fun showUsageCounts() = usage.show()
        override var updateCheck: Boolean
            get() = updates.on
            set(v) { updates.on = v }
        override val updateAvailable: String? get() = updates.available
        override fun updateStatus() = updates.status()
        override fun checkForUpdate(done: (String) -> Unit) = updates.checkNow(done)
        override fun openUpdate() = updates.open()
        override var sponsorBlock: Boolean
            get() = SponsorBlockController.of(context).enabled
            set(v) { SponsorBlockController.of(context).enabled = v }
        override var sponsorCategories: Set<String>
            get() = SponsorBlockController.of(context).categories
            set(v) { SponsorBlockController.of(context).categories = v }
        override var ssoProtection: Boolean
            get() = shields.sites.ssoProtection
            set(v) { shields.sites.ssoProtection = v }
        override var ssoCookies: Boolean
            get() = shields.sites.ssoCookies
            set(v) { shields.sites.ssoCookies = v; applyCookiePolicy() }
        override var blockThirdPartyCookies: Boolean
            get() = shields.sites.blockThirdPartyCookies
            set(v) { shields.sites.blockThirdPartyCookies = v; applyCookiePolicy() }
        /** Open pages follow the switch at once, for what they load next. */
        private fun applyCookiePolicy() = model.tabs.forEach { t -> ShieldsRequestFilter.hostOf(t.url)?.let { t.setThirdPartyCookies(policy.cookiesAllowed(it, t.isPrivate)) } }
        override var blockPrivateScreenshots: Boolean
            get() = prefs.getBoolean(PrefKeys.PRIVATE_BLOCK_SHOTS, true)
            set(v) { prefs.edit().putBoolean(PrefKeys.PRIVATE_BLOCK_SHOTS, v).apply(); privateLock?.sync() }
        override val proxySummary get() = ProxyStore.summary(context)
        override fun openProxySettings() = ProxyStore.show(context, kit, engine, { url -> shell.hideTransients(); taskManager.close(); tabs.openTab(url) }) { refreshSettings() }
        override var deadlineReminders: Boolean
            get() = TodoReminderCenter.enabled(context)
            set(v) { TodoReminderCenter.setEnabled(context, v) }
        override val exactReminders: Boolean get() = TodoReminderCenter.exactAllowed(context)
        override fun openExactReminderSettings() = TodoReminderCenter.openExactSettings(context)
        override val autostartHint: Boolean get() = io.github.mackweb.browser.engine.TodoReminders.needsAutostartHint(android.os.Build.MANUFACTURER, android.os.Build.BRAND)
        override fun openAppDetails() = TodoReminderCenter.openAppDetails(context)
        override var backgroundPlay: Boolean
            get() = prefs.getBoolean(PrefKeys.BACKGROUND_PLAY, false)
            set(v) { prefs.edit().putBoolean(PrefKeys.BACKGROUND_PLAY, v).apply() }
        override var dataSaver: Boolean
            get() = prefs.getBoolean(PrefKeys.DATA_SAVER, io.github.mackweb.browser.engine.DataSaver.DEFAULT_ON)
            set(v) { prefs.edit().putBoolean(PrefKeys.DATA_SAVER, v).apply(); engine.dataSaver = v }
        override val gpcEverywhereSupported: Boolean get() = engine.canAddGpcToAllRequests
        override var gpcEverywhere: Boolean
            get() = prefs.getBoolean(PrefKeys.GPC_ALL_REQUESTS, false)
            // Only "on" reaches the running engine: turned off under it, tabs already open would lose Sec-GPC on their own page loads.
            set(v) { prefs.edit().putBoolean(PrefKeys.GPC_ALL_REQUESTS, v).apply(); if (v) engine.gpcOnAllRequests = true }
        override var voiceSearch: Boolean
            get() = prefs.getBoolean(PrefKeys.VOICE_SEARCH, io.github.mackweb.browser.engine.VoiceSearch.DEFAULT_ON)
            set(v) { prefs.edit().putBoolean(PrefKeys.VOICE_SEARCH, v).apply() }
        override var iconService: Boolean
            get() = prefs.getBoolean(PrefKeys.FAVICON_SERVICE, true)
            set(v) { prefs.edit().putBoolean(PrefKeys.FAVICON_SERVICE, v).apply() }
        override var themeChoice: ThemeChoice
            get() = theme.choice
            set(v) { theme.setChoice(v) }
        override var language: AppLanguage
            get() = AppLanguage.current()
            set(v) { v.apply() }
        override var styleChoice: LayoutStyle
            get() = layoutPrefs.styleChoice
            set(v) { layoutPrefs.styleChoice = v; shell.applyLayout() }
        override var appBars: io.github.mackweb.browser.engine.AppBars
            get() = layoutPrefs.appBars
            set(v) { layoutPrefs.appBars = v; shell.applyLayout() }
        override var miniEverywhere: Boolean
            get() = layoutPrefs.miniEverywhere
            set(v) { layoutPrefs.miniEverywhere = v; shell.applyLayout() }
        override var miniSoundAway: Boolean
            get() = layoutPrefs.miniSoundAway
            set(v) { layoutPrefs.miniSoundAway = v }
        override var appButtonLeft: Boolean
            get() = layoutPrefs.appButtonLeft
            set(v) { layoutPrefs.appButtonLeft = v; shell.applyLayout() }
        override var hideSystemBars: Boolean
            get() = layoutPrefs.hideSystemBars
            set(v) { layoutPrefs.hideSystemBars = v; shell.applyLayout() }
        override var dockClearance: io.github.mackweb.browser.engine.DockClearance
            get() = layoutPrefs.dockClearance
            set(v) { layoutPrefs.dockClearance = v; shell.applyLayout() }
        override var bookmarksBar: io.github.mackweb.browser.engine.BookmarksBarMode
            get() = layoutPrefs.bookmarksBar
            set(v) { layoutPrefs.bookmarksBar = v; shell.applyLayout() }
        override var materialYou: Boolean
            get() = layoutPrefs.materialYou
            set(v) { layoutPrefs.materialYou = v }
        override var addressBar: io.github.mackweb.browser.engine.AddressBarPosition
            get() = layoutPrefs.addressBar
            set(v) { layoutPrefs.addressBar = v; shell.applyLayout() }
        override var tabLayout: io.github.mackweb.browser.engine.TabBarPosition
            get() = layoutPrefs.tabLayout
            set(v) { layoutPrefs.tabLayout = v; shell.applyLayout() }
        override var tabPanelMode: io.github.mackweb.browser.engine.TabPanelMode
            get() = layoutPrefs.tabPanelMode
            set(v) { layoutPrefs.tabPanelMode = v; shell.applyLayout() }
        override var tabPanelHoverOpen: Boolean
            get() = layoutPrefs.tabPanelHoverOpen
            set(v) { layoutPrefs.tabPanelHoverOpen = v; shell.applyLayout() }
        override val tabPanelWidthDp get() = layoutPrefs.tabPanelWidthDp
        override fun resetTabPanelWidth() { layoutPrefs.tabPanelWidthDp = io.github.mackweb.browser.engine.TabLayoutPolicy.DEFAULT_WIDTH_DP; shell.applyLayout() }
        override val tabLayoutNote get() = tabLayoutNow().reason.words(context)
        override val rtl get() = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        override var desktopByDefault: Boolean
            get() = defaults.desktopMode
            set(v) { defaults.setDesktopMode(v) }
        override var forceZoom: Boolean
            get() = defaults.forceZoom
            set(v) { defaults.setForceZoom(v) }
        override val canSplit get() = shell.canSplit
        override val splitOn get() = shell.splitOn
        override fun setSplit(on: Boolean) { if (on != shell.splitOn) shell.toggleSplit() }
        override fun layoutReadout() = shell.layoutReadout()
        override fun blockedToday() = shields.blockedToday()
        override fun filterEngineName() = context.said(shields.engineName)
        override fun engineName() = engine.name
        override fun appVersion() = this@OverlayHost.appVersion()
        private val dlPrefs = DownloadPrefs(prefs)
        override var downloadThreads: Int
            get() = dlPrefs.threads
            set(v) { dlPrefs.threads = v }
        override var downloadMax: Int
            get() = dlPrefs.maxConcurrent
            set(v) { dlPrefs.maxConcurrent = v }
        override var downloadWifiOnly: Boolean
            get() = dlPrefs.wifiOnly
            set(v) { dlPrefs.wifiOnly = v }
        override var openPdfs: Boolean
            get() = pdf?.enabled ?: true
            set(v) { pdf?.enabled = v }
        override var downloadAskWhere: Boolean
            get() = dlPrefs.askWhere
            set(v) { dlPrefs.askWhere = v }
        override fun downloadFolderLabel() = context.said(io.github.mackweb.browser.engine.SavePaths.label(dlPrefs.target))
        override fun downloadCount() = session.store.downloads().size
        // Switching closes the old profile's tabs, Settings included: bring Settings back so the page does not vanish under the tap.
        override fun switchProfile(id: String) { session.switchProfile(id); openSettings(SettingsPage.Section.PROFILES) }
        override fun showAddProfile() = session.showAddProfile()
        override fun editProfile(id: String) = session.editProfile(id)
        override fun setProfileColor(id: String, color: Int) { session.profiles.setColor(id, color); session.listener.profileChanged() }
        override fun removeProfile(id: String) = session.removeProfile(id)
        override fun clearProfileData(id: String) = session.clearProfileData(id)
        override val googleAvailable get() = session.googleAvailable
        override fun signInProfile(id: String) = session.signIn(id)
        override fun signOutProfile(id: String) { session.signOutProfile(id); signals.toast(context.getString(R.string.signed_out_local)) }
        override fun googleWebActive(id: String) = session.accounts.hasSession(id, WebProvider.GOOGLE)
        override fun connectGoogleWeb(id: String) = session.connectWebFor(id)
        override fun disconnectGoogleWeb(id: String) = session.disconnectWeb(id)
        override val canSyncBookmarks get() = session.canSync()
        override fun syncStatus(id: String) = session.syncStatus(id)
        override var autoSync: Boolean get() = session.autoSync; set(v) { session.autoSync = v }
        override fun syncBookmarks(done: (String) -> Unit) = session.syncBookmarks(done)
        override fun browseAsGuest() { session.browseAsGuest() }
        override fun deviceSyncView() = this@OverlayHost.deviceSync?.settingsView()
        override fun openDownloads() { router.open(io.github.mackweb.browser.engine.InternalPage.DOWNLOADS) }
        override fun openAutofillSettings() {
            try { context.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:${context.packageName}"))) }
            catch (_: Exception) { try { context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } catch (_: Exception) { signals.toast(context.getString(R.string.open_autofill_settings)) } }
        }
        override fun confirmClearData() = shell.confirmClearData()
        override fun clearHistory() { session.store.clearHistory(); signals.toast(context.getString(R.string.history_cleared)) }
        // Not a [CloseCleaner] of its own: only the activity's one may be made.
        private fun closeChoice() = CloseCleaner.choiceOf(prefs, session.profiles.suffix())
        private fun setCloseChoice(c: io.github.mackweb.browser.engine.ClearOnClose.Choice) = CloseCleaner.setChoice(prefs, session.profiles.suffix(), c)
        override var clearHistoryOnClose: Boolean get() = closeChoice().history; set(v) { setCloseChoice(closeChoice().copy(history = v)) }
        override var clearTabsOnClose: Boolean get() = closeChoice().tabs; set(v) { setCloseChoice(closeChoice().copy(tabs = v)) }
        override var clearCookiesOnClose: Boolean get() = closeChoice().cookies; set(v) { setCloseChoice(closeChoice().copy(cookies = v)) }
        override fun resetAppearance() {
            theme.setChoice(ThemeChoice.SYSTEM)
            layoutPrefs.styleChoice = LayoutStyle.AUTO; layoutPrefs.addressBar = io.github.mackweb.browser.engine.AddressBarPosition.BOTTOM; layoutPrefs.resetTabLayout() // top strip, expanded, 240 dp
            shell.applyLayout(); signals.toast(context.getString(R.string.appearance_reset))
        }
        override fun resetSitePermissions() { sites.clearAll(); policy.forgetMediaChoices(); signals.toast(context.getString(R.string.permissions_reset)) }
        override fun prompt(title: String, initial: String, ok: (String) -> Unit) = kit.prompt(title, initial, ok)
        override fun openAbout() { router.open(io.github.mackweb.browser.engine.InternalPage.ABOUT) }
        override fun openTranslateSettings() { translateSettings() }
        override fun openSetupGuide() = openGuide()
        override fun browserRole() = host.browserRole()
        override fun requestBrowserRole(done: (Boolean) -> Unit) = host.requestBrowserRole(done)
        override fun close() { router.close(io.github.mackweb.browser.engine.InternalPage.SETTINGS) }
    })

    /** Every overlay view, added on top of the page area in this order. */
    val views: List<Pair<View, FrameLayout.LayoutParams>> get() = listOf(
        deviceMode.bar to FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(52), Gravity.TOP),
        devTools.root to FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(260), Gravity.BOTTOM),
        taskManager.root to full(),
        coordTool.pill to FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(14) },
    )
    private fun full() = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)

    /** Re-skins every tool after a theme or layout change. */
    fun restyle() {
        val k = kit
        settings.restyle(k); about.restyle(k); coordTool.restyle(k); devTools.restyle(k); deviceMode.restyle(k); guide.restyle(k); whatsNew.restyle(k); taskManager.restyle(k)
    }

    fun openSettings(section: SettingsPage.Section?) { shell.hideTransients(); taskManager.close(); router.open(io.github.mackweb.browser.engine.InternalPage.SETTINGS, section?.name?.lowercase()) }
    fun openAbout() { shell.hideTransients(); taskManager.close(); router.open(io.github.mackweb.browser.engine.InternalPage.ABOUT) }

    fun toggleDevTools() {
        if (devTools.isOpen) { devTools.close(); return }
        model.tabs.forEach { if (!it.isPrivate || it === model.current) it.setRequestLogging(true) }
        devTools.open()
        signals.applyPagesFrame()
    }

    fun toggleTaskManager() { if (taskManager.isOpen) taskManager.close() else { shell.hideTransients(); taskManager.open() } }

    /** A tool is open over the page. */
    val covering get() = guide.isOpen || whatsNew.isOpen || taskManager.isOpen || devTools.isOpen || deviceMode.isOn

    /** Closes the topmost tool. Returns true if one was open. */
    fun closeTop(): Boolean {
        if (guide.isOpen) { guide.back(); return true } // Back is the guide's Back: the previous step, and out from the first
        if (whatsNew.isOpen) { whatsNew.dismiss(); return true }
        if (taskManager.isOpen) { taskManager.close(); return true }
        if (devTools.isOpen) { devTools.close(); signals.applyPagesFrame(); return true }
        if (deviceMode.isOn) { deviceMode.off(); return true }
        return false
    }

    /** Closes the tools that point at tabs (profile switch). */
    /** Settings > Translate pages, set by the chrome. */
    var translateSettings: () -> Unit = {}

    fun closeAll() { devTools.close(); taskManager.close() }

    /** Insets the page area for a docked DevTools panel and applies the device-mode viewport (scaled to fit). */
    fun applyPagesFrame(pages: View) {
        val lp = pages.layoutParams as? FrameLayout.LayoutParams ?: return
        val bodyV = pages.parent as? View ?: return
        val bw = bodyV.width; val bh = bodyV.height
        if (bw <= 0 || bh <= 0) return
        val sideInset = if (devTools.isOpen && dockSide == 1) dockInset else 0 // DevTools docked at the end: the left edge right to left
        val leftInset = if (bodyV.layoutDirection == View.LAYOUT_DIRECTION_RTL) sideInset else 0
        val bottomInset = if (devTools.isOpen && dockSide == 0) dockInset else 0
        val topInset = if (deviceMode.isOn) dp(52) else 0
        val availW = bw - sideInset; val availH = bh - bottomInset - topInset
        if (deviceMode.isOn) {
            val w = dp(deviceMode.effW); val h = dp(deviceMode.effH)
            val sc = minOf(1f, availW.toFloat() / w, availH.toFloat() / h)
            lp.width = w; lp.height = h; lp.gravity = Gravity.TOP or Gravity.LEFT // placed by leftMargin, in both directions
            lp.leftMargin = leftInset + ((availW - w * sc) / 2f - w * (1 - sc) / 2f).toInt(); lp.topMargin = topInset + ((availH - h * sc) / 2f - h * (1 - sc) / 2f).toInt(); lp.rightMargin = 0; lp.bottomMargin = 0
            pages.pivotX = w / 2f; pages.pivotY = h / 2f; pages.scaleX = sc; pages.scaleY = sc
            pages.elevation = dp(6).toFloat()
        } else {
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT; lp.height = FrameLayout.LayoutParams.MATCH_PARENT; lp.gravity = Gravity.NO_GRAVITY
            lp.leftMargin = leftInset; lp.topMargin = 0; lp.rightMargin = sideInset - leftInset; lp.bottomMargin = bottomInset
            pages.scaleX = 1f; pages.scaleY = 1f; pages.elevation = 0f
        }
        pages.layoutParams = lp
    }
}
