package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.AppModePolicy
import io.github.mackweb.browser.engine.ConfigRedraw
import android.util.DisplayMetrics
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.input.InputManager
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.IncomingIntent
import io.github.mackweb.browser.engine.InternalPage
import io.github.mackweb.browser.engine.LaunchAction
import io.github.mackweb.browser.engine.PageBridge
import io.github.mackweb.browser.engine.TabListener
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsMode
import io.github.mackweb.browser.shields.ShieldsRequestFilter
import io.github.mackweb.browser.userscripts.UserscriptStore

/**
 * Desktop-style browser chrome, as a thin layout shell: it places the tab strip, toolbar, find bar, sharing banner and page area,
 * lays them out for the window (see [LayoutResolver]), and routes keys and the back button. Everything else lives in the
 * collaborators that [BrowserComponent] builds; this class only holds the views and the glue between them.
 */
class BrowserView internal constructor(context: Context, private val c: BrowserComponent) : LinearLayout(context),
    ShellOps, FullScreenToggle, ToolbarActions, MenuAnchor, MainMenu.MenuActions, TabHooks, ProfileListener {

    private val theme = c.theme
    private val model = c.model
    private val signals = c.signals
    private val ui = signals.ui
    private val overlays = c.overlays
    private val tabs = c.tabs
    private val host = c.host
    private val layoutPrefs = c.layoutPrefs
    private val kit get() = theme.kit
    private val style get() = theme.style
    private fun dp(v: Int) = context.dpPx(v)

    internal lateinit var tabListener: TabListener

    // ---- views the shell owns ----
    private val toolbar = ToolbarView(context, theme, c.omnibox, this)
    private val menu = MainMenu(context, theme, c.engine, model, tabs, c.profileSession, c.defaults, overlays, c.sitePanels, c.findBar, signals, { this }, { this }, this, c.capture, c.media)
    init {
        menu.onDataCleared = { c.shieldsHistory.clear(); c.newTab.pushAll(model.tabs) }
        menu.onSiteDataCleared = { c.privateLock.onDataCleared() }
        menu.clearDownloads = { windowMs ->
            val now = System.currentTimeMillis()
            // A download's id starts with the time it was asked for, in milliseconds times a thousand.
            c.downloads.clear(all = false, deleteFiles = false) { io.github.mackweb.browser.engine.HistoryLogic.inRange(it.id / 1000, now, windowMs) }
        }
        menu.clearNote = { c.privateLock.clearNote() }
        // A page that is replaced while it has the keyboard focus would hand it to the address bar, which would open its panel
        // as if tapped. This view takes that stray focus instead.
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
    }
    private val bodyRow = LinearLayout(context).apply { orientation = HORIZONTAL }
    private val body = FrameLayout(context)
    private val customHost = FrameLayout(context).apply { setBackgroundColor(Color.BLACK); isVisible = false } // video letterbox: black in both themes
    private val pullHint = TextView(context).apply { localized { text = context.getString(R.string.release_to_refresh) }; gravity = Gravity.CENTER; textSize = 12f; setTextColor(Color.WHITE); setBackgroundColor(0xCC1F2430.toInt()); isVisible = false }
    private val exitFullscreen = TextView(context).apply {
        localized { text = context.getString(R.string.exit_full_screen) }; textSize = 12.5f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(0xCC1F2430.toInt()) }; isVisible = false
        minHeight = dp(48); setOnClickListener { setChromeFullscreen(false) }; announceAs()
    }
    /** Phone chrome: the address bar slides away while a page is read, and the bottom-sheet ⋮ menu (both Touch layout only). */
    private val navBar = MobileBottomNavBar(context, theme, object : MobileNavActions {
        override fun home() { c.pageActions.goHome() }
        override fun bookmarks() { c.internal.open(io.github.mackweb.browser.engine.InternalPage.BOOKMARKS) }
        override fun bookmarkPage() { c.pageActions.toggleBookmark() }
        override fun search() { focusOmnibox() }
        override fun tabs() { toggleSwitcher() }
        override fun tabsQuickMenu(anchor: View) { this@BrowserView.tabsQuickMenu(anchor) }
        override fun menu(anchor: View) { this@BrowserView.menu(anchor) }
    })
    /** Split phone layout: top pill bar plus the bottom navigation bar. */
    private var splitLayout = false
    private val mobile = MobileChrome(model, { if (splitLayout) listOf(MobileChrome.Bar(toolbar.bar, true), MobileChrome.Bar(navBar.bar, false)) else listOf(MobileChrome.Bar(toolbar.bar, toolbar.barOnTop)) }, signals, { c.findBar.isVisible || c.reader.isVisible || c.translate.isVisible || c.omnibox.omniWrap.findFocus() != null },
        appBars = { model.current?.takeIf { io.github.mackweb.browser.engine.AppModePolicy.isAppSite(it.url) }?.let {
            // With a screen reader on, bars that leave by themselves would be lost: they stay.
            if (context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled == true) io.github.mackweb.browser.engine.AppBars.VISIBLE else layoutPrefs.appBars
        } },
        covered = { appModeCovered() },
        tookAway = { sayHowToGetBarsBack() },
        active = { model.current?.let { it.isAudible || c.share.keepsRunning(it) } == true },
        handle = { shown, hidden -> appSwitch.state(shown, hidden) })
    private fun appModeCovered() = customView != null || chromeFs || c.media.state.inPip || c.switcher.isVisible || c.sidebar.isVisible ||
        mobileMenu.isShowing || overlays.covering || ViewCompat.getRootWindowInsets(this)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    private fun sayHowToGetBarsBack() {
        if (layoutPrefs.appBarsExplained) return
        layoutPrefs.appBarsExplained = true
        android.widget.Toast.makeText(context, R.string.app_bars_hint, android.widget.Toast.LENGTH_LONG).show()
    }
    /** App mode: how Mack's bars are called back without covering the site. */
    private val appSwitch: AppBarSwitch by lazy {
        AppBarSwitch(context, { model.current }, { layoutPrefs.appButtonLeft }, { mobile.toggleAppBars() }, { layoutPrefs.siteBarLook }, { layoutPrefs.siteBarLook = it }).also { s ->
            (c.tabs.listener as? BrowserTabListener)?.pageSignal = s::heard
        }
    }
    private fun keepPlayerButtonTrue() {
        val tab = model.current ?: return
        if (appliedMode == ChromeMode.TOUCH && io.github.mackweb.browser.engine.AppModePolicy.isAppSite(tab.url)) tab.runScript(MediaScript.HONEST)
        if (appliedMode == ChromeMode.TOUCH && io.github.mackweb.browser.engine.SiteBarPolicy.isYouTube(tab.url)) tab.runScript(MediaScript.SWIPE_UP_FULL)
        if (appliedMode == ChromeMode.TOUCH && io.github.mackweb.browser.engine.SiteBarPolicy.hasOwnBar(tab.url)) tab.runScript(MediaScript.SHORTS_SEEK)
    }
    private fun updateAppSwitch() {
        val url = model.current?.url.orEmpty()
        appSwitch.update(appliedMode == ChromeMode.TOUCH && !appModeCovered() && io.github.mackweb.browser.engine.SiteBarPolicy.hasOwnBar(url))
        if (appliedMode == ChromeMode.TOUCH) placeAppButton()
    }
    /** Bottom corner of the chosen side, above the site's own controls and above the miniplayer when that is there. */
    private fun placeAppButton() {
        val lp = appSwitch.button.layoutParams as? FrameLayout.LayoutParams ?: return
        val side = if (layoutPrefs.appButtonLeft) Gravity.START else Gravity.END
        // Above the small video when that sits where the button comes.
        val small = mini.overlay.takeIf { it.isVisible && it.height > 0 && if (layoutPrefs.appButtonLeft) it.left < dp(80) else it.right > c.pages.width - dp(80) }
        val bottom = if (small != null && small.bottom > c.pages.height - dp(144)) c.pages.height - small.top + dp(8) else dp(80)
        if (lp.gravity == side or Gravity.BOTTOM && lp.bottomMargin == bottom) return
        lp.gravity = side or Gravity.BOTTOM; lp.bottomMargin = bottom; appSwitch.button.layoutParams = lp
    }
    private val mobileMenu = MobileMenuSheet(context, theme, model, tabs, c.profileSession, c.defaults, overlays, c.sitePanels, c.findBar, c.capture, { this }, this) { c.downloads.rows().count { it.state == io.github.mackweb.browser.engine.DownloadState.RUNNING || it.state == io.github.mackweb.browser.engine.DownloadState.QUEUED } }
    init { mobileMenu.openDownloads = { c.dlFlyout.toggle() }; mobileMenu.openHelp = { menu.showHelp() } }
    private val omniSwipe = OmniboxSwipeController(context, c.omnibox.omniWrap, { appliedMode == ChromeMode.TOUCH && !c.switcher.isVisible && customView == null }, { c.omnibox.hasFocus }, { toolbar.barOnTop }, { tabs.cycle(it) }, { c.omnibox.dismissEdit(); c.switcher.toggle { c.sidebar.hide() } })
    private val mini by lazy {
        MiniPlayer(context, model, tabs, c.pages, c.media, signals, { appliedMode == ChromeMode.TOUCH },
            { customView != null || c.switcher.isVisible || c.sidebar.isVisible || mobileMenu.isShowing || overlays.covering }).also { p ->
            p.everywhere = { layoutPrefs.miniEverywhere }
            p.soundAway = { layoutPrefs.miniSoundAway }
            c.split.mini = { p.tab }; c.split.miniPlace = p::place; c.split.miniShape = { p.shape }; c.split.miniOverlay = p.overlay; tabs.keepsPlaying = { p.tab }; c.playback.onScreen = { p.tab }
            val crashed = tabs.hiddenCrashed; tabs.hiddenCrashed = { p.lost(it); crashed(it) }
        }
    }
    private val gestures = TouchGestures(context, model, tabs, c.pages, toolbar.bar, c.omnibox.omniWrap, pullHint, { c.sidebar.isVisible || c.switcher.isVisible || c.omnibox.panel.showing || customView != null }, { dy -> mobile.onPageDrag(dy); appSwitch.onDrag(dy) })

    // ---- layout state, decided from live window geometry and input devices, never from a fixed width ----
    private var layout: LayoutState? = null
    private var appliedMode: ChromeMode? = null
    private var fromMackDex = false
    private var mackdexStyle = LayoutStyle.AUTO
    private var chromeFs = false
    private var customView: View? = null
    private var fullscreenDone: (() -> Unit)? = null

    init {
        orientation = VERTICAL
        viewTreeObserver.addOnGlobalLayoutListener { syncBottomNavVisibility(); c.privateLock.sync(); syncScreenReaderCover() }
        c.omnibox.attach(this, c.pages)
        c.switcher.touchMode = { appliedMode == ChromeMode.TOUCH }
        c.newTab.touchChrome = { appliedMode == ChromeMode.TOUCH }
        c.newTab.bigScreen = { layout?.bigScreen == true }
        overlays.touchProbe = { appliedMode == ChromeMode.TOUCH }
        overlays.windowWidthDp = { (width / resources.displayMetrics.density).toInt() }
        overlays.reserveForGuide = { setGuideReserve(it) }
        overlays.blockBrowser = { blockForGuide(it) }
        overlays.peekShield = { markShield(it) }
        overlays.pageCovered = { c.switcher.isVisible || c.omnibox.panel.showing || c.privateLock.coverShown || customView != null }
        c.thumbs.pageCovered = overlays.pageCovered
        c.privateLock.chromeRoot = { this }
        c.reader.covered = { customView != null || c.media.state.inPip }
        c.translate.covered = c.reader.covered
        c.privateLock.onHidden = { overlays.devTools.forget(it) }
        c.switcher.private.area = c.privateLock; c.switcher.private.guest = { c.profiles.isGuest }
        menu.privateRows = c.privateLock::menuRows; mobileMenu.privateRows = c.privateLock::menuRows
        c.privateLock.areaChanged = { c.switcher.refreshPrivate() }
        val pageRows = { c.pageEntry.rows() + c.translate.rows() }
        menu.pageRows = pageRows; mobileMenu.pageRows = pageRows
        overlays.openPrivateTabs = { c.privateLock.enter { closeOverlays(); c.switcher.openPrivate { c.sidebar.hide() } } }
        c.privateLock.gridOpen = { c.switcher.isVisible }
        c.privateLock.closeOverlays = {
            overlays.httpAuth.dismissPrivate()
            // Whatever could be showing a private tab goes; with a private tab in front, everything that sits over the page goes too.
            c.pageEntry.dismiss(); c.contextMenu.dismiss(); c.omnibox.dismissIfShowing(); c.switcher.hide(); c.tabBar.closeFloating()
            c.translate.dismiss(); c.dlFlyout.dismiss(); c.dlPrompt.dismiss()
            c.qrScanner.dismiss()
            c.voiceSearch.dismiss()
            c.fileUpload.dismissSheet() // "Add a file" must not be left above the lock screen
            c.playback.onPrivateLock()
            if (model.current?.isPrivate == true) { overlays.closeAll(); var n = 0; while (closeOverlays() && n++ < 12) Unit }
        }
        c.orientation.start()
    }

    /** Second half of construction, after the composition root has closed its cycles. */
    internal fun wire() {
        signals.refreshStrip = { refreshStrip() }
        signals.tabChanged = { c.tabBar.renderTab(it); c.switcher.tabChanged(it) }
        signals.sessionChanged = { sessionSaver.touch() }
        signals.refreshToolbar = { force -> refreshToolbar(force) }
        c.badgeSink = { info, fin -> toolbar.setDownloads(info, fin); navBar.setDownloads(info, fin) }
        signals.renderPanel = { c.sidebar.render(); c.internal.renderOpen(); c.downloadBadge.kick(); c.downloadsBridge.kick() }
        signals.showPill = { t, a -> c.pill.show(t, a) }
        signals.showPillFor = { t, a, ms -> c.pill.show(t, a, ms) }
        signals.desktopHint = { sharing ->
            val tab = model.current
            val real = tab != null && !io.github.mackweb.browser.engine.InternalPage.isInternal(tab.url)
            val reason = if ((sharing || real) && !io.github.mackweb.browser.engine.MeetingSites.needsDesktop(tab?.url.orEmpty())) io.github.mackweb.browser.engine.DesktopBannerPolicy.reasonFor(sharing, fromMackDex, appliedMode == ChromeMode.DESKTOP) else null
            c.banners.maybeShowDesktop(reason, c.defaults.desktopMode)
        }
        signals.applyLayout = { applyLayout() }
        signals.applyPagesFrame = { overlays.applyPagesFrame(c.pages) }
        signals.layoutPanes = { c.split.layout() }
        c.profiles.avatarChanged = { refreshProfileButton() }
        c.media.onChromeVisible = { setPipChrome(it) }
        c.split.canSplit = { canSplit }
        c.search.onChange = { c.omnibox.refreshEngineUi() }
        theme.onChange { restyleAll() }

        body.addView(c.pages, fill())
        body.addView(c.split.divider, FrameLayout.LayoutParams(dp(2), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
        body.addView(c.split.marker, FrameLayout.LayoutParams(0, dp(3), Gravity.TOP))
        body.addView(pullHint, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(28), Gravity.TOP))
        body.addView(c.omnibox.panel.root, fill()) // the panel of a focused address bar: over the page, under everything opened over it
        body.addView(c.switcher.root, fill())
        body.addView(c.sidebar.root, FrameLayout.LayoutParams(dp(360), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END))
        overlays.views.forEach { (v, lp) -> body.addView(v, lp) }
        body.addView(appSwitch.button, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.BOTTOM).apply { marginStart = dp(16); marginEnd = dp(16); bottomMargin = dp(80) })
        body.addView(exitFullscreen, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(12) })
        body.addView(customHost, fill())
        body.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (b - t != ob - ot || r - l != or - ol) post { overlays.devTools.onResize(); signals.applyPagesFrame() } }
        bodyRow.addView(body, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        // The tab bar puts its side panel into the body row (first or last, by the chosen edge) and floats the open-over-the-page panel above it.
        c.tabBar.attach(bodyRow)
        c.tabBar.frame.addView(bodyRow, 0, fill())
        c.tabBar.focusPage = { focusPage() }

        c.palettes.apply()
        c.omnibox.restyle(); restyleAll(); refreshProfileButton(); c.downloadBadge.kick()
    }

    private fun fill() = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)

    private val coveredBody = CoveredViews()
    private val coveredFrame = CoveredViews()
    private val coveredLayer = CoveredViews()
    /**
     * A screen reader must not read what a full-size layer has been drawn over: the page under the tab grid, the sidebar, a
     * full-screen tool or video, or the chrome under the open side panel. Run after every layout, so a new overlay needs nothing here.
     */
    private fun syncScreenReaderCover() {
        coveredBody.sync(body) { true }
        coveredFrame.sync(c.tabBar.frame) { true }
        coveredLayer.set(overlays.topLayer, c.privateLock.coverShown)
    }

    // ---- public API (used by MainActivity) ----

    /** The Google web client ID (from oauth.properties at build time) turns on "Sign in with Google" through Android's account sheet. */
    fun setGoogleWebClientId(googleWebClientId: String) {
        c.profileSession.auth = GoogleProfileAuth({ GoogleProfileAuth.activityOf(context) }, googleWebClientId, c.profiles, c.avatars) { android.util.Log.i("GoogleAuth", it) }
    }

    /** Tells the view how it was started: from MackDex (pins desktop chrome) and the optional MackDex layout name. */
    fun setLaunchContext(fromMackDex: Boolean, layoutKey: String?) {
        this.fromMackDex = fromMackDex
        c.fromMackDex = fromMackDex
        if (fromMackDex) c.prefs.edit().putLong(PrefKeys.LAST_MACKDEX_LAUNCH_MS, System.currentTimeMillis()).apply()
        mackdexStyle = LayoutStyle.parse(layoutKey)
        post { applyLayout() }
    }

    /** Restore the last session, or open a home tab. Call once. [launch] is what a widget or shortcut that started Mack asked for. */
    fun start(launchIntent: Intent?, launch: LaunchAction? = null) {
        c.profileSession.start { handleIntent(launchIntent) }
        TodoReminderCenter.sync(context)   // the alarm is set again at every start, and anything missed is said now
        launch?.let(::openLaunchAction)
        // The first page is opened first and loads on its own; the guide comes after it and never in its place. A launch that carries a link shows the link.
        val link = launch != null || launchIntent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString?.let { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK } == true ||
            launchIntent?.action == IncomingIntent.ACTION_OPEN_TEXT // text shared into Mack shows its page too
        ui.postDelayed({ overlays.launch(launchHasLink = link) }, 700)
        ui.postDelayed({ c.thumbs.pruneThumbs() }, 3000)
    }

    /** Set by [handleIntent] and read by the next [onResume]: coming forward to show a link is not the moment for a question. */
    private var openedByLink = false

    /** A link, or text shared into Mack or searched with it, opens in a normal tab. Anything else is ignored. */
    fun handleIntent(intent: Intent?): Boolean {
        // Opened from the launcher: the user is here to browse, and no tab leads back to another app any more.
        if (intent?.action == Intent.ACTION_MAIN) fromApps.clear()
        val link = linkOf(intent) ?: return false
        val tab = tabs.openTab(link)
        if (tab == null) offerInPlace(link)
        else if (intent?.getBooleanExtra(EXTRA_OWN_LINK, false) != true) fromApps += tab.id
        if (io.github.mackweb.browser.engine.ShoppingSites.shopOf(link) != null) io.github.mackweb.browser.engine.ShoppingApp.open(context, link)
        openedByLink = true
        return true
    }

    private var limitDialog: android.app.Dialog? = null

    /** Tabs another app's link opened: Back from the first page of one returns to that app, not to Mack's other tabs. */
    private val fromApps = mutableSetOf<Int>()

    /** A link from another app at the tab limit is not thrown away: the user says whether it takes the place of a page. */
    private fun offerInPlace(link: String) {
        val tab = model.current?.takeIf { !it.isPrivate } ?: model.tabs.lastOrNull { !it.isPrivate && !model.isPinned(it) } ?: return
        limitDialog?.dismiss()
        limitDialog = StyledDialog.show(context, c.theme.kit, context.getString(R.string.tab_limit_reached),
            context.getString(R.string.tab_limit_body, PrefKeys.MAX_TABS, UrlPolicy.webHostOf(link) ?: context.getString(R.string.this_link), tab.title.take(60)),
            positive = context.getString(R.string.open_there), guardMs = 500, consent = true) {
            if (tab in model.tabs) { tabs.select(tab); tab.loadUrl(link) }
        }
    }

    /** The http(s) address [intent] asks for: an ACTION_VIEW link, or the page or search for text from the entry activity. */
    private fun linkOf(intent: Intent?): String? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.dataString?.takeIf { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK }
        IncomingIntent.ACTION_OPEN_TEXT -> IncomingIntent.target(intent.getStringExtra(IncomingIntent.EXTRA_SOURCE), intent.getStringExtra(IncomingIntent.EXTRA_TEXT), c.search.default, c.search.all())
        else -> null
    }

    /** A To-Do reminder was tapped: the Start Page of the task's profile, with the To-Do panel open. */
    fun openTodo(profile: String) {
        if (c.profiles.isGuest) { signals.toast(context.getString(R.string.leave_guest_for_todo)); return }   // never end a Guest session by itself
        closeOverlays()
        if (profile != c.profiles.activeId && c.profiles.get(profile) != null) c.profileSession.switchProfile(profile)
        if (showStartTab()) model.current?.let { c.newTab.openTodo(it) }
    }

    /** Brings an empty tab of the normal (or Guest) kind to the front, opening one if there is none; false when no tab could be opened. */
    private fun showStartTab(): Boolean {
        fun empty(t: EngineTab) = t.url == UrlPolicy.BLANK && (c.profiles.isGuest || !t.isPrivate)
        val open = model.current?.takeIf(::empty) ?: model.tabs.firstOrNull(::empty) ?: return tabs.openTab(null) != null
        tabs.select(open)
        return true
    }

    // ---- the search widget and launcher shortcuts ----

    /** What needs the window to have the focus (the keyboard, the camera, the speech screen). Dropped when Mack is left first. */
    private var whenFocused: (() -> Unit)? = null

    /**
     * A tap on the search widget or a launcher shortcut; only Mack's non-exported entry passes these on (see MainActivity).
     * It runs after [onResume], when "Lock private tabs" has had its say.
     */
    fun openLaunchAction(action: LaunchAction) {
        openedByLink = true // what was asked for comes first: no question on top of it
        post { runLaunchAction(action) }
    }

    /**
     * Nothing happens over the setup guide. Everything but a new private tab goes to a normal tab, so a locked private tab stays
     * locked and unseen, as with a link from another app; a private tab asks for the passcode as it always does.
     */
    private fun runLaunchAction(action: LaunchAction) {
        if (overlays.guide.isOpen) return
        closeForLaunch()
        if (action == LaunchAction.NEW_PRIVATE) { tabs.openTab(null, private = true); return }
        if (!showStartTab() || action == LaunchAction.NEW_TAB) return
        whenFocused = {
            if (!c.privateLock.coverShown && !overlays.guide.isOpen) when (action) {
                LaunchAction.SEARCH -> focusOmnibox()
                // As in the address bar: no voice search in a private or Guest tab.
                LaunchAction.VOICE -> if (model.current?.isPrivate == true) signals.toast(context.getString(R.string.voice_off_guest)) else c.voiceSearch.start(null)
                LaunchAction.SCAN -> if (c.qrScanner.available) c.qrScanner.start() else signals.toast(context.getString(R.string.no_camera))
                LaunchAction.NEW_TAB, LaunchAction.NEW_PRIVATE -> Unit
            }
        }
        if (hasWindowFocus()) post { runWhenFocused() }
    }

    private fun runWhenFocused() { val run = whenFocused ?: return; whenFocused = null; run() }

    /** Menus, panels, dialogs of the last visit and full screen all give way to what was asked for. */
    private fun closeForLaunch() {
        mobileMenu.dismiss(); c.pageEntry.dismiss(); c.qrScanner.dismiss(); c.dlFlyout.dismiss(); overlays.closeAll()
        var n = 0; while (closeOverlays() && n++ < 12) Unit
    }

    /** Returns true if the back press was consumed (overlay, panel, find bar, page history or tab close). */
    fun handleBack(): Boolean {
        if (overlays.guide.isOpen) return overlays.closeTop() // the guide's own Back, before anything of the browser beside it
        if (c.privateLock.coverShown) return c.privateLock.onBack() // the lock screen: Back never reaches the page behind it
        if (closeOverlays()) return true
        // Only for a real Back: clean-up elsewhere calls closeOverlays() too.
        // As in the site's own app, Back on a playing video shrinks it and keeps it playing, before it means anything else.
        if (model.current?.isAudible == true && mini.minimise()) return true
        if (model.current?.canGoBack != true && mobile.revealAppBars()) return true
        if (c.newTab.closePanel(model.current)) return true   // a Start Page side panel (Customize, Mack today, projects) closes first
        if (tabs.consumeCapToast()) return true
        val tab = model.current ?: return false
        if (c.newTab.consumeBack(tab)) return true // a panel or sheet of the Material You Start Page closes first
        if (c.savedPages.consumeBack(tab)) return true // a saved copy closes back to the list first
        if (tab.canGoBack) { c.pageActions.navigate { it.goBack() }; return true }
        if (fromApps.remove(tab.id)) { if (model.size > 1) tabs.closeTab(tab); return false }
        if (mini.tab != null && mini.restore()) return true
        if (model.size > 1) { tabs.closeTab(tab); return true }
        return false
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (c.privateLock.coverShown) { // the lock screen has the keyboard: no browser shortcut acts on the tab behind it
            if (event.keyCode == KeyEvent.KEYCODE_ESCAPE && event.repeatCount == 0) { c.privateLock.onBack(); return true } // Escape: to the other tabs, like Back
            return false
        }
        // While the setup guide is open the keyboard belongs to it (Escape, Alt+Left, Enter); Tab and the arrows move its focus, and no browser shortcut fires behind it.
        if (overlays.guide.isOpen) return overlays.guide.onKey(event)
        val tab = model.current
        return when (ShortcutMap.resolve(event.keyCode, event.isCtrlPressed, event.isShiftPressed, event.isAltPressed) ?: return false) {
            Command.ESCAPE -> closeOverlays()
            Command.TASK_MANAGER -> { overlays.toggleTaskManager(); true }
            Command.RELOAD -> { tab?.reload(); true }
            Command.NEW_TAB -> { tabs.openTab(null); true }
            Command.PRINT -> { c.capture.print(); true }
            Command.SCREENSHOT -> { c.capture.screenshot(); true }
            Command.PICTURE_IN_PICTURE -> { c.media.enterPip(); true }
            Command.REOPEN_TAB -> { tabs.reopenClosed(); true }
            Command.DUPLICATE_TAB -> { tab?.let { tabs.duplicate(it) }; true }
            Command.PIN_TAB -> { tab?.let { tabs.togglePin(it) }; true }
            Command.MOVE_TAB_BACK -> { tab?.let { tabs.move(it, -1) }; true }
            Command.MOVE_TAB_FORWARD -> { tab?.let { tabs.move(it, 1) }; true }
            Command.MUTE_TAB -> { tab?.let { tabs.toggleMute(it) }; true }
            Command.CONTEXT_MENU -> { if (!c.tabBar.menuForFocus()) tab?.requestContextMenuAtLastPoint(); true }
            Command.NEW_PRIVATE_TAB -> { tabs.openTab(null, private = true); true }
            Command.SHIELDS -> { c.sitePanels.showShields(); true }
            Command.TAB_SWITCHER -> { if (!c.tabBar.focusSearch()) toggleSwitcher(); true } // side tabs: "Search tabs"; top strip and phone: the tab grid
            Command.TAB_LAYOUT -> { toggleTabLayout(); true }
            Command.TAB_PANEL -> { c.tabBar.togglePanel(); true }
            Command.FOCUS_NEXT_REGION -> { focusRegion(1); true }
            Command.FOCUS_PREVIOUS_REGION -> { focusRegion(-1); true }
            Command.SIDEBAR -> { toggleSidebar(); true }
            Command.SPLIT_VIEW -> { toggleSplit(); true }
            Command.CLOSE_TAB -> { tab?.let { tabs.closeTab(it) }; true }
            Command.FIND -> { c.findBar.open(); true }
            Command.BOOKMARK -> { c.pageActions.toggleBookmark(); true }
            Command.BOOKMARKS_BAR -> { toggleBookmarksBar(); true }
            Command.HISTORY -> { showPanel("history"); true }
            Command.DOWNLOADS -> { showPanel("downloads"); true }
            Command.FOCUS_OMNIBOX -> { c.omnibox.focus(); true }
            Command.COPY_COORDINATES -> { overlays.coordTool.quickCopy(); true }
            Command.DEVTOOLS -> { overlays.toggleDevTools(); true }
            Command.ELEMENT_PICKER -> { model.tabs.forEach { if (!it.isPrivate || it === model.current) it.setRequestLogging(true) }; overlays.devTools.startPicker(); true }
            Command.DEVICE_MODE -> { overlays.deviceMode.toggle(); true }
            Command.SETTINGS -> { overlays.openSettings(null); true }
            Command.CLEAR_DATA -> { confirmClearData(); true }
            Command.ZOOM_IN -> { c.defaults.stepZoom(+1); true }
            Command.ZOOM_OUT -> { c.defaults.stepZoom(-1); true }
            Command.ZOOM_RESET -> { c.defaults.setZoom(100); true }
            Command.NEXT_TAB -> { tabs.cycle(1); true }
            Command.PREVIOUS_TAB -> { tabs.cycle(-1); true }
            Command.BACK -> { c.pageActions.navigate { it.goBack() }; true }
            Command.FORWARD -> { c.pageActions.navigate { it.goForward() }; true }
            Command.HOME -> { c.pageActions.goHome(); true }
        }
    }

    /** [inPip]: the window shrank to Picture-in-Picture. The page keeps running there (a paused WebView would freeze the video). */
    fun onPause(inPip: Boolean = false) {
        c.qrScanner.closeCamera() // the camera is on only while the scanner can be seen
        if (!inPip) { ui.removeCallbacks(ticker); model.current?.let { c.thumbs.captureThumb(it) }; c.playback.onLeaving(mini.tab?.takeIf { it.isAudible } ?: model.current); model.current?.onPause()
            // The small video stops with the app unless playing in the background has taken it.
            mini.onPause()
            mini.tab?.takeIf { !c.playback.uses(it) }?.let { it.runScript(MediaScript.PAUSE); it.onPause() } }
        c.engine.flushCookies()
        c.sessionStore.save()
    }

    /** Called from Activity.onStop: the process may be killed any time after this. */
    fun onStop() {
        c.translate.dismiss()
        c.playback.onStop()
        if (c.media.state.inPip) model.current?.let(::leftFloating)
        model.current?.onPause()
        model.current?.keepStateForReclaim(); model.split?.keepStateForReclaim() // while the views are alive: Android may take their process later
        c.voiceSearch.dismiss() // the microphone is not used from the background
        c.pageEntry.dismiss() // a QR code must not be left above the lock screen
        c.omnibox.panel.hide() // nor copied text the panel was showing
        c.qrScanner.dismiss()
        c.deviceSync.onLeave()
        whenFocused = null // a widget tap that never got the focus must not act on a later visit
        // A screen Mack opened itself (file chooser, print, Android's capture question, Google sign-in) stops the window too: that one stop does not lock.
        if (io.github.mackweb.browser.engine.PrivateLock.away.locksOnStop(android.os.SystemClock.elapsedRealtime())) c.privateLock.onStop()
        model.tabs.forEach(tabs.states::save) // Back history, for a process that Android ends
        c.engine.flushCookies(); sessionSaver.flush()
    }

    /** A screen Mack opened itself reported back (see [io.github.mackweb.browser.engine.PrivateLock.Away]). */
    fun onOwnScreenResult() { if (io.github.mackweb.browser.engine.PrivateLock.away.locksOnResult(android.os.SystemClock.elapsedRealtime())) c.privateLock.onLeftLate() }

    /** The screen went dark: whoever picks the device up next is not known, whatever screen was open. */
    fun onScreenOff() { io.github.mackweb.browser.engine.PrivateLock.away.left(); c.privateLock.onScreenOff() }

    private val sessionSaver by lazy { SaveCoalescer(400, { r, d -> ui.postDelayed(r, d) }, { r -> ui.removeCallbacks(r) }) { c.sessionStore.save() } }

    private fun hasHardwareKeyboard() = context.resources.configuration.keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS

    /** What Android allows reminders to do, as last seen: the user may have changed it in Android's settings. */
    private var reminderAccess: Pair<Boolean, Boolean>? = null
    private fun resumeReminders() {
        TodoReminderCenter.sync(context)
        val now = TodoReminderCenter.blocked(context) to TodoReminderCenter.exactAllowed(context)
        if (reminderAccess != null && reminderAccess != now) { overlays.settings.refresh(); c.newTab.pushAll(model.tabs) }
        reminderAccess = now
    }

    /** A page's process can be lost while this view is still being attached, after [onResume] has looked for lost pages. */
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) post { (tabListener as? BrowserTabListener)?.wakeReclaimed() }
    }

    /**
     * What was kept sounding is let go only once Mack is on the screen. Activity.onResume comes before the window is visible:
     * letting go there told the page it was hidden, and YouTube paused on unlock. Over a floating video nobody has come back.
     */
    private fun cameBack() { if (!c.media.state.inPip) c.playback.onReturn(model.current) }

    fun onResume() {
        c.privateLock.onReturn()
        mini.tab?.onResume(); mini.onResume()
        if (hasWindowFocus()) cameBack() // not yet on screen, or behind the lock screen: the focus brings it
        if (io.github.mackweb.browser.engine.PrivateLock.away.locksOnResume(android.os.SystemClock.elapsedRealtime())) c.privateLock.onLeftLate()
        post { resumeReminders() }
        val link = openedByLink; openedByLink = false
        post { overlays.usageMoment(); overlays.offerDefaultBrowser(link) } // the app may stay in memory for days: coming back to it is an open too
        post { c.profileSession.autoSync(io.github.mackweb.browser.engine.AutoSyncPolicy.Reason.OPEN) }
        post { c.deviceSync.onOpen() }
        post { applyLayout(); syncBottomNavVisibility(); if (!hasHardwareKeyboard() && model.current?.url == UrlPolicy.BLANK && c.omnibox.hasFocus) c.omnibox.dismissEdit() }
        (tabListener as? BrowserTabListener)?.wakeReclaimed() // a page Android took while Mack was away loads again now
        model.current?.takeUnless { c.privateLock.hidesPage(it) }?.onResume(); ui.removeCallbacks(ticker); ui.postDelayed(ticker, 1500) }

    /** Keeps the shield badge live while requests (not page loads) are blocked. */
    private var lastAudioSig = 0
    private var ticks = 0
    private fun memoryIsLow(): Boolean {
        val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return false
        return android.app.ActivityManager.MemoryInfo().also(am::getMemoryInfo).lowMemory
    }
    /** The tab and blocked count the toolbar last showed: the ticker redraws it only when one of them changes. */
    private var lastBlocked: Pair<Int, Int>? = null
    private val ticker = object : Runnable {
        override fun run() {
            run { var sig = 0; model.tabs.forEach { t -> t.refreshAudio(); if (t.isAudible) sig = sig * 31 + t.id + 1 }; if (sig != lastAudioSig) { lastAudioSig = sig; refreshStrip() } }
            c.media.tick(); c.downloadBadge.kick(); mobile.updateAppMode(); keepPlayerButtonTrue(); mini.validate(); updateAppSwitch()
            model.current?.let { if (appliedMode == ChromeMode.TOUCH && AppModePolicy.isAppSite(it.url)) it.runScript(MediaScript.HOME_REFRESH) }
            if (++ticks % MEMORY_CHECK_TICKS == 0 && memoryIsLow()) sleepBackgroundTabs(spare = { false })
            model.current?.let { t -> val seen = t.id to c.shields.blockedCount(t.id); if (seen != lastBlocked) { lastBlocked = seen; refreshToolbar(false) } }
            ui.postDelayed(this, 1500)
        }
    }

    private var graphicsDialog: android.app.Dialog? = null

    /**
     * The graphics driver failed and no page can be drawn again in this process (see [io.github.mackweb.browser.engine.GpuFaultDetector]).
     * Says so and, if the user agrees, saves the tabs and calls [restart]. Never restarts by itself: a restart loses what was typed into pages.
     */
    fun offerGraphicsRestart(restart: () -> Unit) {
        if (graphicsDialog?.isShowing == true) return
        graphicsDialog = StyledDialog.show(context, c.theme.kit, context.getString(R.string.pages_stopped_title),
            context.getString(R.string.pages_stopped_body),
            positive = context.getString(R.string.restart_mack), negative = context.getString(R.string.not_now)) { onStop(); tabs.states.flush(); c.closeCleaner.keepForRestart(); restart() }
    }

    fun destroy() {
        c.playback.close(); c.translate.close(); c.qrScanner.dismiss(); c.voiceSearch.dismiss(); c.share.close(); c.avatars.close(); c.privateLock.destroy(); mini.dropSpare(); model.tabs.toList().forEach { it.destroy() }; model.clear()
        sessionSaver.drop() // nothing may write the tabs back after this
        c.closeCleaner.onDestroy(GoogleProfileAuth.activityOf(context)?.isFinishing != false) { c.profileSession.store.clearHistory() }
    }

    fun onTrimMemory(level: Int) {
        // Short of memory, the page kept ready behind the miniplayer goes first.
        if (level != android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) mini.dropSpare()
        c.engine.onTrimMemory(level); c.thumbs.onTrim(level) { sleepBackgroundTabs() } }

    /**
     * Frees the WebView of every background tab that can spare it (called on low memory). They wake when selected. A tab in use,
     * or with typed input, stays ([io.github.mackweb.browser.engine.TabSleeper]); on Android's own call a pinned one does too.
     */
    fun sleepBackgroundTabs(spare: (EngineTab) -> Boolean = model::isPinned) { c.sleeper.release(spare); c.privateLock.sleepHidden() }

    // ---- the setup guide beside the live browser ----

    private var guideReserve = 0
    private val basePadding: IntArray? = IntArray(4)
    /** The window insets set the padding; the guide's panel adds its width at the end edge, so the tabs, the toolbar and the page all sit beside it. */
    override fun setPadding(left: Int, top: Int, right: Int, bottom: Int) {
        val base = basePadding ?: return super.setPadding(left, top, right, bottom) // a call from the superclass constructor, before this class has its fields
        base[0] = left; base[1] = top; base[2] = right; base[3] = bottom
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        super.setPadding(left + (if (rtl) guideReserve else 0), top, right + (if (rtl) 0 else guideReserve), bottom)
    }
    /** The layout itself (phone or desktop, side tabs or not) is still decided from the whole window, so nothing flips while the guide is open. */
    private fun setGuideReserve(px: Int) {
        if (px == guideReserve) return
        guideReserve = px; basePadding?.let { setPaddingRelative(it[0], it[1], it[2], it[3]) }
        post { applyLayout() }
    }
    /** While the guide is open the browser takes no keyboard focus and the screen reader does not wander into it. */
    private fun blockForGuide(on: Boolean) {
        descendantFocusability = if (on) FOCUS_BLOCK_DESCENDANTS else FOCUS_BEFORE_DESCENDANTS
        importantForAccessibility = if (on) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        if (on) { c.omnibox.dismissEdit(); hideTransients(); clearFocus() }
    }
    /** "Show me the shield": a ring on the real button. False when the button is not on screen (phone layout, a toolbar with no room for it). */
    private fun markShield(on: Boolean): Boolean {
        val b = toolbar.shieldButton
        if (!on || appliedMode != ChromeMode.DESKTOP || !b.isShown || "shield" in toolbar.hiddenSlots) { b.foreground = null; return false }
        b.foreground = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke(dp(2), style.accent) }
        return true
    }

    // ---- overlays and back ----

    private fun closeOverlays(): Boolean {
        if (c.contextMenu.isShowing()) { c.contextMenu.dismiss(); return true }
        if (c.omnibox.dismissIfShowing()) return true
        if (c.fileUpload.dismissSheet()) return true
        if (customView != null) { hideCustomView(callEngine = true); return true }
        if (chromeFs) { setChromeFullscreen(false); return true }
        if (c.tabBar.onEscape()) return true // clears the tab filter, then closes the panel over the page, then hands the focus back to the page
        if (overlays.closeTop()) return true
        if (overlays.settings.onBack()) return true
        if (c.switcher.onEscape()) return true // a row being dragged in the phone's tab list goes back first
        if (c.switcher.isVisible) { c.switcher.hide(); return true }
        if (c.sidebar.isVisible) { c.sidebar.hide(); return true }
        if (c.findBar.isVisible) { c.findBar.close(); return true }
        return false
    }


    // ---- ShellOps ----
    /** Judged on the page area, not the window: a side tab panel takes its width first (and gives way to keep 800 dp while split view is on). */
    override val canSplit get() = layout?.let { it.canSplitAt(c.tabBar.pageWidthDpForSplit(it)) } == true
    override val tabsOnSide get() = layoutPrefs.tabLayout.isSide
    override fun toggleTabLayout() { c.tabBar.togglePosition(); overlays.settings.refresh() }

    /** F6 and Shift+F6: the keyboard focus moves between the address bar, the tab list and the page. */
    private fun focusRegion(step: Int) {
        val at = when { c.omnibox.hasFocus -> 0; c.tabBar.hasFocus -> 1; else -> 2 }
        for (i in 1..3) when ((at + step * i + 6) % 3) {
            0 -> { c.omnibox.focus(); return }
            1 -> if (c.tabBar.focusList()) { c.omnibox.blur(); return }
            else -> if (model.current != null) { c.omnibox.blur(); c.tabBar.closeFloating(); focusPage(); return }
        }
    }
    override val splitOn get() = model.split != null
    override fun toggleSplit() = c.split.toggle()
    override fun layoutReadout(): String {
        val st = layout ?: return "No layout yet"
        val hidden = toolbar.hiddenSlots
        val t = c.tabBar.decision
        val tabsNow = if (t.panel) "${t.position.label(layoutDirection == View.LAYOUT_DIRECTION_RTL).lowercase()} side, ${t.mode.label.lowercase()}, ${t.panelWidthDp} dp" else if (t.strip) "top strip" else "phone switcher"
        return "window  %.0f x %.0f dp  aspect %.2f  %s\nmulti-window %s  external display %s\npointer %s  keyboard %s  from MackDex %s\nchrome %s  style %s  theme %s  split %s\ntabs %s  page %d dp%s\ntoolbar overflow: %s".format(
            st.widthDp, st.heightDp, st.aspect, if (st.isPortrait) "portrait" else "landscape", st.multiWindow, st.externalDisplay,
            st.hasPointer, st.hasKeyboard, st.fromMackDex, st.mode, theme.layout.name, if (theme.dark) "dark" else "light",
            if (canSplit) "possible" else "no room", tabsNow, t.pageWidthDp, if (t.overridden) "  (saved choice: ${layoutPrefs.tabLayout.label().lowercase()}, ${layoutPrefs.tabPanelMode.label.lowercase()})" else "",
            if (hidden.isEmpty()) "none" else hidden.joinToString())
    }
    override fun showPanel(id: String) {
        c.switcher.hide()
        val page = when (id) { "bookmarks" -> InternalPage.BOOKMARKS; "history" -> InternalPage.HISTORY; "downloads" -> InternalPage.DOWNLOADS; else -> null }
        if (page != null) { c.sidebar.hide(); c.internal.open(page) } else c.sidebar.show(id)
    }
    override fun hideTransients() { c.sidebar.hide(); c.switcher.hide() }
    override fun confirmClearData() = menu.confirmClearData()
    override fun focusPage() { model.current?.view?.requestFocus() }

    override fun showCustomView(view: View, onHidden: () -> Unit) {
        customView?.let { customHost.removeView(it) }
        customView = view
        customHost.addView(view, fill())
        customHost.addView(pipButton, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply { topMargin = dp(56); marginEnd = dp(16) })
        customHost.isVisible = true
        c.media.setFullscreenVideo(true)
        turnForVideo(view, 5)
        c.tabBar.setCovered(true) // the strip and the side panel: a video owns the whole window, not just the page area beside a panel
        toolbar.bar.isVisible = false; c.findBar.view.isVisible = false; c.reader.view.isVisible = false; c.translate.view.isVisible = false
        updateBookmarksBar(false) // full-screen video owns the whole window: no bookmarks bar either
        host.setFullscreen(true)
        fullscreenDone = onHidden
    }

    /** The page records what went full screen a moment after it hands the view over: asked until it has, [tries] times. */
    private fun turnForVideo(view: View, tries: Int) {
        if (customView !== view || tries == 0) return
        model.current?.evaluate(MediaScript.FULLSCREEN_SHAPE) { r ->
            if (customView !== view) return@evaluate
            val size = runCatching { org.json.JSONArray(r).let { it.getInt(0) to it.getInt(1) } }.getOrNull()
                ?: c.media.shape.takeIf { r == "\"frame\"" }
            if (size != null) c.orientation.videoShown(size.first, size.second) else view.postDelayed({ turnForVideo(view, tries - 1) }, 250)
        }
    }

    override fun hideCustomView(callEngine: Boolean) {
        customView?.let { customHost.removeView(it) }
        customHost.removeView(pipButton)
        customView = null
        c.media.setFullscreenVideo(false)
        c.orientation.videoHidden()
        pinched = 1f
        customHost.isVisible = false
        toolbar.bar.isVisible = !chromeFs
        layout?.let { applyTabBar(it) }; refreshStrip() // the tabs come back exactly as they were
        host.setFullscreen(false)
        refreshToolbar(false)
        val done = fullscreenDone; fullscreenDone = null
        if (callEngine) done?.invoke()
    }

    /** Hides the tab strip and toolbar and the system bars. Esc or the pill brings them back. */
    override fun setChromeFullscreen(on: Boolean) {
        chromeFs = on
        toolbar.bar.isVisible = !on; navBar.bar.isVisible = !on && splitLayout; exitFullscreen.isVisible = on
        host.setFullscreen(on)
        applyLayout()
    }

    /** The one call that shows or hides the tabs: nothing else in this class touches the strip's or the panel's visibility. */
    private fun applyTabBar(st: LayoutState) = c.tabBar.apply(st, split = model.split != null, cover = chromeFs || customView != null)

    // ---- ToolbarActions ----
    override fun back() { c.pageActions.navigate { it.goBack() } }
    override fun forward() { c.pageActions.navigate { it.goForward() } }
    override fun reloadOrStop() { model.current?.let { if (it.progress in 1..99) it.stop() else it.reload() } }
    override fun home() { c.pageActions.goHome() }
    override fun shields() { c.sitePanels.showShields() }
    override fun toggleOrientation() { c.orientation.switchMode(mobileNow = appliedMode == ChromeMode.TOUCH) }
    override fun restoreAutomaticOrientation() { c.orientation.restoreAutomatic() }

    /** Bottom bar Search button: the address bar takes focus and the keyboard opens. */
    private fun focusOmnibox() {
        val e = c.omnibox.omnibox
        mobile.resetBars()
        if (c.switcher.isVisible) c.switcher.hide()
        c.omnibox.focus()
        post { (context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(e, 0) }
    }
    override fun toggleSwitcher() {
        // Auto-hide: the toolbar's tab-count button shows the side panel over the page instead of the tab grid.
        if (appliedMode == ChromeMode.DESKTOP && c.tabBar.autoHidden) { c.omnibox.dismissEdit(); c.tabBar.toggleFloating(); return }
        c.omnibox.dismissEdit(); c.switcher.toggle { c.sidebar.hide() }
    }
    override fun toggleSidebar() { c.switcher.hide(); c.sidebar.toggle() }
    override fun about() { overlays.openAbout() }
    override fun downloads() { c.dlFlyout.toggle() }
    fun downloadsAnchor(): View? = toolbar.downloadsButton
    override fun profile(anchor: View) { c.profileSession.showCard(this, anchor, appliedMode == ChromeMode.TOUCH, toolbar.bar.top) }
    override fun menu(anchor: View) { if (appliedMode == ChromeMode.TOUCH) { c.omnibox.dismissEdit(); mobileMenu.show() } else menu.show(anchor) }
    override fun tabsQuickMenu(anchor: View) {
        val pm = android.widget.PopupMenu(context, anchor)
        io.github.mackweb.browser.engine.TabPillAction.entries.forEach { pm.menu.add(0, it.ordinal, it.ordinal, it.words(context)) }
        pm.setOnMenuItemClickListener { item ->
            when (io.github.mackweb.browser.engine.TabPillAction.entries[item.itemId]) {
                io.github.mackweb.browser.engine.TabPillAction.NEW_TAB -> tabs.openTab(null)
                io.github.mackweb.browser.engine.TabPillAction.NEW_GUEST_TAB -> c.profileSession.browseAsGuest()
                io.github.mackweb.browser.engine.TabPillAction.CLOSE_TAB -> model.current?.let { tabs.closeTab(it) }
            }
            true
        }
        pm.show()
    }
    override fun copyCoordinates() { overlays.coordTool.quickCopy() }
    override fun coordinatePopover(anchor: View) { overlays.coordTool.showPopover(this, anchor) }
    override fun relayout() { applyLayout() }

    // ---- MenuAnchor ----
    override val chromeRoot: View get() = this
    override val isTouchChrome get() = appliedMode == ChromeMode.TOUCH
    override val toolbarTop get() = toolbar.bar.top
    override val hiddenToolbarSlots: Set<String> get() = toolbar.hiddenSlots

    // ---- MainMenu.MenuActions ----
    override fun navigate(go: (EngineTab) -> Unit) = c.pageActions.navigate(go)
    override fun goHome() = c.pageActions.goHome()
    override fun toggleBookmark() = c.pageActions.toggleBookmark()
    override fun chooseWorkspace(tab: EngineTab) = c.chips.chooseGroup(tab)
    override fun readerMode() = c.reader.toggle()
    override fun openProfileCard(anchor: View) = profile(anchor)

    // ---- TabHooks ----
    override fun created(tab: EngineTab) { tab.setDarkTheme(theme.dark); if (overlays.devTools.isOpen && !tab.isPrivate) tab.setRequestLogging(true) }
    override fun closing(tab: EngineTab) {
        c.share.onTabGone(tab); overlays.devTools.forget(tab)
        (tabListener as? BrowserTabListener)?.forget(tab)
        c.reader.forget(tab)
        c.translate.forget(tab)
        c.playback.drop(tab)
        mini.forget(tab)
    }
    override fun closingAll() { mini.dropSpare(); overlays.closeAll(); closeOverlays() }
    override fun selected(tab: EngineTab) {
        if (c.findBar.isVisible) c.findBar.close()
        c.reader.sync(); c.translate.sync()
        if (!c.tabs.switchingScope) { c.switcher.hide(); c.tabBar.closeFloating() } // choosing a tab closes the panel that was open over the page
        refreshStrip(); refreshToolbar(true)
        if (c.tabs.switchingScope && c.switcher.isVisible) return // another group was chosen in the overview: it stays open, and the keyboard stays there
        // An empty tab that is not loading anything gets the address bar; otherwise the page gets the keyboard.
        // Without a physical keyboard focusing the bar would raise the soft keyboard (notably when the app comes back to the front): it opens only when the user taps the bar.
        if (overlays.guide.isOpen) c.omnibox.blur() // the guide keeps the keyboard until it closes
        else if (tab.url == UrlPolicy.BLANK && tab.progress == 0 && !model.loadingRequested.contains(tab.id) && hasHardwareKeyboard()) c.omnibox.focusQuietly()
        else { c.omnibox.blur(); tab.view.requestFocus() }
        if (tab.url == UrlPolicy.BLANK) post { overlays.offerWhatsNew() } // unseen "New in this update" notes wait for a Start Page
        if (!tab.isPrivate) post { overlays.usageMoment() }
    }

    // ---- ProfileListener ----
    override fun profileChanged() { c.palettes.apply(); refreshProfileButton(); refreshStrip(); refreshToolbar(true) }
    override fun refreshSettings() { overlays.settings.refresh() }
    override fun openSettings(section: SettingsPage.Section?) { overlays.openSettings(section) }

    private fun refreshProfileButton() {
        val a = c.profiles.active
        toolbar.setProfile(a.name, a.color, c.profileSession.activePhoto(), resources)
    }

    // ---- redraw ----

    private var lastImeVisible = false
    /**
     * The one place that decides whether the phone bottom bar is shown ([io.github.mackweb.browser.engine.NavBarPolicy.state]); called from layout
     * changes, tab and page changes, resume and the keyboard. Also tells the Start Page whether the keyboard is up.
     */
    fun syncBottomNavVisibility() {
        val ime = ViewCompat.getRootWindowInsets(this)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        val touch = appliedMode == ChromeMode.TOUCH
        val st = io.github.mackweb.browser.engine.NavBarPolicy.state(splitLayout, touch, ime, c.switcher.isVisible && touch, chromeFs || customView != null, mobile.pageForcesBars())
        navBar.setSuppressed(!st.visible && splitLayout)
        if (st.resetScroll && (navBar.bar.visibility != View.VISIBLE || navBar.bar.translationY != 0f || navBar.bar.alpha != 1f)) mobile.resetBars()
        if (ime != lastImeVisible) {
            lastImeVisible = ime
            // Native keyboard signal for the Material You page (it also watches visualViewport and focus as a fallback).
            model.current?.takeIf { InternalPage.isInternal(it.url) || it.url == io.github.mackweb.browser.engine.UrlPolicy.BLANK }?.runScript("window.mdxIme&&window.mdxIme($ime)")
        }
    }

    private fun refreshToolbar(force: Boolean) {
        c.reader.sync(); c.translate.sync()
        val tab = model.current ?: return
        val h = ShieldsRequestFilter.hostOf(tab.url)
        val state = ToolbarState(c.defaults.desktopMode, c.shields.blockedCount(tab.id), h != null && c.shields.sites.modeFor(h, tab.isPrivate) == ShieldsMode.OFF, overlays.coordTool.visibleFor(tab.url), overlays.coordTool.hasExactPin(tab.url))
        val marked = c.profileSession.store.isBookmarked(tab.url)
        toolbar.refresh(tab, state, marked, force); navBar.setBookmarked(marked)
        mobile.onTabShown(tab.id, tab.url)
        mini.onShown(tab)
        syncBottomNavVisibility()
        updateBookmarksBar(force)
        applyStripColour(tab.isPrivate)
    }

    /** The bookmarks bar belongs to the desktop chrome; Settings decides when it shows. */
    private fun updateBookmarksBar(force: Boolean) {
        val onNewTab = model.current?.url == UrlPolicy.BLANK
        val show = appliedMode == ChromeMode.DESKTOP && !chromeFs && customView == null && !c.media.state.inPip && layoutPrefs.bookmarksBar.showsOn(onNewTab)
        c.bookmarksBar.view.isVisible = show
        if (show) c.bookmarksBar.refresh(force) else c.bookmarksBar.dismiss()
    }

    private fun toggleBookmarksBar() {
        if (appliedMode != ChromeMode.DESKTOP) { signals.toast(context.getString(R.string.bmbar_desktop_only)); return }
        val next = layoutPrefs.bookmarksBar.toggled(c.bookmarksBar.view.isVisible)
        layoutPrefs.bookmarksBar = next
        signals.toast(if (next == io.github.mackweb.browser.engine.BookmarksBarMode.HIDE) context.getString(R.string.bmbar_hidden) else context.getString(R.string.bmbar_shown))
        applyLayout(); overlays.settings.refresh()
    }

    private fun refreshStrip() {
        sessionSaver.touch()
        toolbar.setTabCount(model.size); navBar.setTabCount(model.size)
        c.privateLock.sync() // before the strips are drawn: a last private tab that closed ends the lock
        c.tabBar.render(width); c.switcher.tabsChanged() // the phone's tab list is open: it follows the change too
        c.bookmarksBar.groupsChanged() // the saved tab groups at its start
        // Split view opened or closed: the page now has to keep 800 dp instead of 600 (or the reverse), so the tab panel is laid out again.
        if ((model.split != null) != appliedSplit && layout != null) post { applyLayout() }
    }

    /** Re-skins every piece after a theme or layout change. */
    /** [arrange] false keeps the bars where they are: taking the one with the focus out would end what is being typed in it. */
    private fun restyleAll(arrange: Boolean = true) {
        val k = kit
        c.pages.setBackgroundColor(style.pageBg); body.setBackgroundColor(style.pageBg)
        toolbar.restyle(); navBar.restyle(); c.findBar.restyle(); c.reader.restyle(); c.translate.restyle(); c.sharePresenter.restyle(); c.sidebar.restyle(); c.internal.restyle(); c.switcher.restyle(); c.split.restyle(); overlays.restyle(); c.tabBar.restyle()
        model.tabs.forEach { it.setDarkTheme(theme.dark) }
        // The start page picks Light or Dark when it loads, so a light/dark switch redraws the ones that are open (a palette change does not: its drawer stays open).
        if (lastDark != null && lastDark != theme.dark) reloadStartTabs()
        lastDark = theme.dark
        applyStyleViews()
        refreshStrip(); refreshToolbar(true)
        if (arrange && layout != null) arrangeChromeNow()
    }

    private var lastDark: Boolean? = null
    /** The open Start Pages are written again, for a new theme or language; a sleeping one is written when it wakes. */
    private fun reloadStartTabs() = model.tabs.filter { it.url == UrlPolicy.BLANK && !it.isSleeping }.forEach { it.loadHomePage(c.home.html(it.isPrivate && !c.profiles.isGuest)) }
    private var lastTabs: io.github.mackweb.browser.engine.TabLayoutPolicy.Decision? = null
    private var appliedSplit = false

    private fun applyStyleViews() {
        c.omnibox.applyBackground()
        toolbar.bar.background = style.toolbar(toolbar.bar, hairlineOnTop = appliedMode == ChromeMode.TOUCH && !toolbar.barOnTop)
        toolbar.bar.elevation = dp(style.elevationDp.toInt()).toFloat()
        applyStripColour(model.current?.isPrivate == true)
    }

    private fun applyStripColour(priv: Boolean) {
        val bg = if (priv) style.privateStripBg else style.stripBg
        setBackgroundColor(bg); c.tabBar.setStripColour(bg)
    }

    // ---- responsive layout ----

    /** Coming back from another app: what was copied there is offered by the panel of a bar that is still focused. */
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) { cameBack(); c.omnibox.refreshPanel(); post { runWhenFocused() } }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); post { applyLayout() } }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val typed = redrawFor(newConfig) // first: it reads the sizes on screen, which a theme change would already have made again
        theme.onSystemUiModeChanged()
        post {
            applyLayout()
            if (typed != null) { overlays.devTools.onResize(); signals.applyPagesFrame(); typed.restore() }
        }
    }

    /** Android 12 and older: a language chosen in Settings reaches the activity alone, so its views are told here. */
    fun onLanguageApplied() {
        if (lookOf(resources.configuration).languages != look.languages) onConfigurationChanged(resources.configuration)
    }

    private var look = lookOf(resources.configuration)
    private val metrics = DisplayMetrics().apply { setTo(resources.displayMetrics) }

    /** Everything of the chrome that may hold a view: on screen, and kept aside until it is shown again. */
    private fun redrawRoots(): List<View> = listOf(this, parent as? View ?: this, overlays.topLayer, toolbar.bar, navBar.bar, c.bookmarksBar.view, c.findBar.view, c.reader.view,
        c.translate.view, c.sharePresenter.banner, c.sidebar.root, c.switcher.root, c.tabBar.strip.scroll, overlays.settings.root, overlays.about.root) +
        model.tabs.filter { it is InternalTab || it is PdfTab }.map { it.view }

    /**
     * The activity is not rebuilt for a new display size, font size or app language (the manifest's configChanges), so the tabs,
     * what has been typed and playing media stay. What is on screen is given its new sizes, then drawn again in its new look.
     */
    private fun redrawFor(config: Configuration): TypedInput? {
        val now = lookOf(config)
        val change = ConfigRedraw.change(look, now)
        if (!change.any) return null
        val old = DisplayMetrics().apply { setTo(metrics) }
        look = now
        metrics.setTo(resources.displayMetrics)
        val typed = TypedInput(::redrawRoots)
        val rescale = Rescale(old, metrics)
        redrawRoots().forEachIndexed { i, v -> rescale.walk(v, keepPadding = i < 2) } // this view and its parent are padded by the insets
        requestApplyInsets()
        c.omnibox.dismissSuggestions()
        if (change.language) (redrawRoots() + pipButton).forEach(::relocalize) // words set once on views that are kept
        restyleAll(arrange = false)
        if (change.language) { refreshProfileButton(); toolbar.setDownloads(c.downloadBadge.last, false); reloadStartTabs() }
        model.tabs.forEach { it.setZoomPercent(c.defaults.zoom) } // a page's text size includes the system's font size
        return typed
    }

    private val inputListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) { post { applyLayout() } }
        override fun onInputDeviceRemoved(deviceId: Int) { post { applyLayout() } }
        override fun onInputDeviceChanged(deviceId: Int) { post { applyLayout() } }
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // The guide and the "New in this update" card live in a layer of their own, above the whole chrome, in the same window.
        val top = overlays.topLayer
        if (top.parent == null) (parent as? android.view.ViewGroup)?.let { p -> post { if (top.parent == null) { p.addView(top, android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)); top.requestApplyInsets() } } }
        attachInput()
    }
    private fun attachInput() { (context.getSystemService(Context.INPUT_SERVICE) as InputManager).registerInputDeviceListener(inputListener, ui) }
    override fun onDetachedFromWindow() { c.orientation.stop(); (context.getSystemService(Context.INPUT_SERVICE) as InputManager).unregisterInputDeviceListener(inputListener); super.onDetachedFromWindow() }

    override fun applyLayout() {
        if (width == 0 || height == 0) return
        val st = LayoutResolver.resolve(this, fromMackDex, c.orientation.lock)
        val movedScreens = layout != null && layout?.bigScreen != st.bigScreen
        layout = st
        if (movedScreens) post { c.newTab.pushAll(model.tabs) } // onto or off MackDex's TV or monitor: the open Start Pages change form
        theme.setLayout(if (layoutPrefs.styleChoice != LayoutStyle.AUTO) layoutPrefs.styleChoice else mackdexStyle)
        val phoneBars = io.github.mackweb.browser.engine.AddressBarPosition.bars(layoutPrefs.addressBar, st.mode == ChromeMode.TOUCH)
        val split = phoneBars.split
        val barTop = phoneBars.barOnTop
        if (st.mode != appliedMode || barTop != toolbar.barOnTop || split != splitLayout) {
            val first = appliedMode == null
            val flipped = !first && st.mode != appliedMode
            appliedMode = st.mode; splitLayout = split; toolbar.barOnTop = barTop
            mobile.resetBars(); arrangeChromeNow(); c.newTab.pushAll(model.tabs)
            // Turning the device (Automatic): the site flavour follows the chrome, without reloading the page you are reading.
            if ((flipped || first)) {
                val want = io.github.mackweb.browser.engine.OrientationModePolicy.desktopSiteFor(st.mode == ChromeMode.TOUCH)
                if (c.defaults.desktopMode != want) c.defaults.setDesktopMode(want, reload = false)
            }
        }
        run {
            val last = c.prefs.getLong(PrefKeys.LAST_MACKDEX_LAUNCH_MS, 0L)
            val installed = runCatching { context.packageManager.getPackageInfo("io.github.mackdex", 0); true }.getOrDefault(false)
            val px = context.dpPx(layoutPrefs.dockClearance.dp(fromMackDex, st.mode == ChromeMode.TOUCH, installed, if (last > 0) System.currentTimeMillis() - last else Long.MAX_VALUE))
            // The dock floats over the bottom edge in the desktop layout too (seen on a tablet: it covered the guide's Back button and the
            // "New in this update" card's buttons), so the guide and the card get the same clearance the side tab panel's footer gets.
            val floatPx = if (st.mode == ChromeMode.DESKTOP) context.dpPx(layoutPrefs.dockClearance.dp(fromMackDex, true, installed, if (last > 0) System.currentTimeMillis() - last else Long.MAX_VALUE)) else px
            overlays.guide.extraBottomPx = floatPx; overlays.cardExtraBottomPx = floatPx + if (st.mode == ChromeMode.TOUCH) dp(64) else 0 // the guide's buttons and the card clear the dock (and the phone's bottom bar)
            navBar.setExtraBottom(if (split) px else 0); mobileMenu.extraBottomPx = px; overlays.sheetExtraBottomPx = px; c.switcher.mobile?.extraBottomPx = if (st.mode == ChromeMode.TOUCH) px else 0
            // The side tab panel's footer (New tab, the handle) gets the same clearance in the desktop layout, where the dock floats over the same edge.
            c.tabBar.setExtraBottom(if (st.mode == ChromeMode.DESKTOP) context.dpPx(layoutPrefs.dockClearance.dp(fromMackDex, true, installed, if (last > 0) System.currentTimeMillis() - last else Long.MAX_VALUE)) else 0)
            toolbar.setExtraBottom(if (st.mode == ChromeMode.TOUCH && !barTop) px else 0)
        }
        (context as? android.app.Activity)?.window?.let { w ->
            val ctl = androidx.core.view.WindowCompat.getInsetsController(w, w.decorView)
            // A full-screen video or page keeps the bars away through a re-layout, which turning the screen causes.
            if (layoutPrefs.hideSystemBars || chromeFs || customView != null) { ctl.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; ctl.hide(WindowInsetsCompat.Type.systemBars()) }
            else ctl.show(WindowInsetsCompat.Type.systemBars())
        }
        if (model.split != null && !st.canSplitAt(c.tabBar.pageWidthDpForSplit(st))) model.split = null
        val tabsNow = applyTabBar(st); appliedSplit = model.split != null
        // The window's answer to the saved tab layout changed (resized, split, rotated): Settings and the Start Pages' Customize panels say what is shown now.
        if (tabsNow != lastTabs) { val first = lastTabs == null; lastTabs = tabsNow; if (!first) { overlays.settings.refresh(); c.newTab.pushAll(model.tabs) } }
        toolbar.tabPanelHidden = c.tabBar.autoHidden
        toolbar.budget(toolbar.bar.width.takeIf { it > 0 } ?: (width - paddingLeft - paddingRight), st.mode == ChromeMode.TOUCH, split)
        applyStyleViews()
        // The library sidebar (Bookmarks, History, Downloads) opens on the edge opposite the tabs, so the two never stack on one edge.
        (c.sidebar.root.layoutParams as FrameLayout.LayoutParams).let { lp -> lp.width = if (st.widthDp < 360f * 1.5f) FrameLayout.LayoutParams.MATCH_PARENT else dp(360); lp.gravity = if (tabsNow.libraryAtStart) Gravity.START else Gravity.END }
        bodyRow.requestLayout(); c.sidebar.root.requestLayout()
        refreshStrip(); c.split.layout(); refreshToolbar(false)
        if (c.media.state.inPip) hidePipChrome()
        updateBookmarksBar(false)
        if (customView != null) { toolbar.bar.isVisible = false; navBar.bar.isVisible = false; c.findBar.view.isVisible = false; c.reader.view.isVisible = false; c.translate.view.isVisible = false } // full-screen video owns the window (the tabs are already covered by applyTabBar)
        overlays.guide.layoutChanged() // phone and desktop layout swapped, or the window changed: the guide's steps and form follow
    }

    // ---- Picture-in-Picture: only the video is left, then the chrome comes back ----
    private val pipSaved = HashMap<View, Int>()
    private val pipChromeViews get() = c.tabBar.views + listOf(toolbar.bar, c.sidebar.root, c.switcher.root, c.findBar.view, c.reader.view, c.translate.view, c.sharePresenter.banner, c.bookmarksBar.view, navBar.bar, pipButton, overlays.topLayer) + overlays.views.map { it.first } + appSwitch.button + appSwitch.bar

    private fun hidePipChrome() { pipChromeViews.forEach { v -> if (v !in pipSaved) pipSaved[v] = v.visibility; v.visibility = View.GONE } }

    private fun setPipChrome(visible: Boolean) {
        if (!visible) { c.omnibox.dismissEdit(); hidePipChrome(); return } // nor the address panel over a floating video
        pipChromeViews.forEach { v -> pipSaved.remove(v)?.let { v.visibility = it } }
        pipSaved.clear(); applyLayout(); refreshToolbar(true)
    }

    /** Where the page area starts, measured from the top of this view: the floating pills sit just below it. */
    fun pageTopPx(): Int = c.tabBar.frame.top

    /** Activity.onUserLeaveHint. */
    fun onUserLeaveHint() {
        // No floating window of a locked tab. A floating one must keep playing, or the page pauses itself on the way out.
        // Leaving the app with a small video playing: it becomes the full page again, so the floating window shows it.
        val small = mini.tab?.takeIf { it.isAudible && !c.privateLock.coverShown }
        if (small != null && mini.restore()) { if (c.media.floatFor()) { small.setBackgroundPlay(true); closePopups() }; return }
        if (!c.privateLock.coverShown && c.media.onUserLeaveHint()) { model.current?.setBackgroundPlay(true); closePopups() }
    }

    /** Dialogs and panels are windows or layers of their own: left open, they are drawn inside the floating window. */
    private fun closePopups() {
        ShieldsCard.dismiss(); c.contextMenu.dismiss(); c.omnibox.dismissIfShowing(); c.translate.dismiss(); c.dlFlyout.dismiss()
        c.dlPrompt.dismiss(); c.fileUpload.dismissSheet(); c.qrScanner.dismiss(); c.tabBar.closeFloating()
        overlays.dismissDefaultPrompt()
    }

    fun onPipAction(action: Int) = c.media.onPipAction(action)

    /** Mack stopped while floating: locked (the sound may go on, as with "Play in background") or closed (it ends). */
    private fun leftFloating(tab: EngineTab) {
        if (!host.isScreenOn()) c.playback.onLeaving(tab)
        else { if (c.playback.uses(tab)) c.playback.stop(); tab.runScript(MediaScript.PAUSE); tab.pauseMedia() }
        if (host.isScreenOn() || !c.playback.uses(tab)) tab.setBackgroundPlay(false)
    }

    /** Activity.onPictureInPictureModeChanged. */
    fun onPictureInPictureModeChanged(inPip: Boolean) {
        c.media.onPipChanged(inPip)
        val tab = model.current ?: return
        if (!inPip) {
            if (host.isInFront()) c.playback.onReturn(tab) // expanded again: what was held over a lock is let go
            if (!c.playback.uses(tab)) tab.setBackgroundPlay(false)
        }
        else if (!c.privateLock.hidesPage(tab)) { tab.setBackgroundPlay(true); tab.onResume() }
    }

    private val pipButton by lazy {
        kit.icon("pip", Color.WHITE, 22).apply {
            val pad = dp(13); setPadding(pad, pad, pad, pad); localized { contentDescription = context.getString(R.string.pip) }
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x99000000.toInt()) }
            setOnClickListener { c.media.enterPip() }; announceAs()
        }
    }

    private fun arrangeChromeNow() {
        val mode = appliedMode ?: return
        removeAllViews()
        val mp = LayoutParams.MATCH_PARENT
        if (mode == ChromeMode.DESKTOP) {
            addView(c.tabBar.strip.scroll, LayoutParams(mp, dp(48))) // each tab is a 48 dp target and is drawn at its own height inside it
            addView(toolbar.bar, LayoutParams(mp, dp(52)))
            addView(c.bookmarksBar.view, LayoutParams(mp, LayoutParams.WRAP_CONTENT))
            addView(c.findBar.view, LayoutParams(mp, dp(52)))
            addView(c.reader.view, LayoutParams(mp, dp(52)))
            addView(c.translate.view, LayoutParams(mp, dp(52)))
            addView(c.sharePresenter.banner, LayoutParams(mp, dp(52)))
            addView(c.tabBar.frame, LayoutParams(mp, 0, 1f))
        } else {
            if (toolbar.barOnTop) addView(toolbar.bar, LayoutParams(mp, dp(52)))
            addView(c.findBar.view, LayoutParams(mp, dp(52)))
            addView(c.reader.view, LayoutParams(mp, dp(52)))
            addView(c.translate.view, LayoutParams(mp, dp(52)))
            addView(c.sharePresenter.banner, LayoutParams(mp, dp(52)))
            addView(c.tabBar.frame, LayoutParams(mp, 0, 1f))
            addView(appSwitch.bar, LayoutParams(mp, dp(56))) // the site's bar on Shorts: below the page, never over it
            if (splitLayout) addView(navBar.bar, LayoutParams(mp, LayoutParams.WRAP_CONTENT))
            else if (!toolbar.barOnTop) addView(toolbar.bar, LayoutParams(mp, dp(52) + toolbar.extraBottom))
        }
        mobile.setEnabled(mode == ChromeMode.TOUCH)
    }

    private var touchOnMini = false

    private var pinched = 1f
    /** Where one finger went down on a full-screen video, or null once a second joins. */
    private var pullFrom: Pair<Float, Float>? = null

    /** The finger on a full-screen video is pulling it down: the touch is now the browser's. */
    private var pulling = false

    /**
     * A pull downward on a full-screen video brings the half view back, as in the video apps. True once the touch is taken:
     * the page is told it was cancelled, or it would think the finger still held (YouTube then plays at double speed).
     */
    private fun pullOutOfFullScreen(ev: MotionEvent): Boolean {
        val from = pullFrom
        when (ev.actionMasked) {
            // Not from the very top: that pull is Android's, for the status bar.
            MotionEvent.ACTION_DOWN -> { pulling = false; pullFrom = if (ev.y > dp(40)) ev.x to ev.y else null }
            MotionEvent.ACTION_POINTER_DOWN -> if (!pulling) pullFrom = null
            MotionEvent.ACTION_MOVE -> if (!pulling && from != null &&
                io.github.mackweb.browser.engine.MiniPlayerPolicy.isMinimiseDrag(ev.x - from.first, ev.y - from.second, 2f * android.view.ViewConfiguration.get(context).scaledTouchSlop)) {
                pulling = true
                MotionEvent.obtain(ev).let { c -> c.action = MotionEvent.ACTION_CANCEL; super.dispatchTouchEvent(c); c.recycle() }
            }
            MotionEvent.ACTION_UP -> {
                val was = pulling
                pulling = false; pullFrom = null
                if (was && from != null && ev.y - from.second >= io.github.mackweb.browser.engine.MiniPlayerPolicy.DRAG_DP * resources.displayMetrics.density) hideCustomView(callEngine = true)
                return was
            }
            MotionEvent.ACTION_CANCEL -> pullFrom = null
        }
        return pulling
    }
    /** Two fingers on a full-screen video: apart fills the screen with it, together puts it back. */
    private val pinch by lazy {
        android.view.ScaleGestureDetector(context, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean { pinched = 1f; return true }
            override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                pinched *= d.scaleFactor
                return true
            }
            override fun onScaleEnd(d: android.view.ScaleGestureDetector) { if (pinched > 1.1f) zoomVideo(true) else if (pinched < 0.9f) zoomVideo(false) }
        })
    }

    private fun zoomVideo(fill: Boolean) {
        val view = customView ?: return
        model.current?.evaluate(MediaScript.zoom(fill)) { r ->
            if (customView !== view || r != "\"frame\"") return@evaluate
            // Another site's player: the whole of it is grown instead.
            val (w, h) = c.media.shape
            val grown = if (!fill || w <= 0 || h <= 0 || view.height <= 0) 1f else (view.width.toFloat() / view.height / (w.toFloat() / h)).let { maxOf(it, 1 / it) }
            view.animate().scaleX(grown).scaleY(grown).setDuration(200).start()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (customView != null) { pinch.onTouchEvent(ev); if (pullOutOfFullScreen(ev)) return true }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_UP) notePress(ev)
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) touchOnMini = appliedMode == ChromeMode.TOUCH && mini.holds(ev.rawX, ev.rawY)
        // A finger dragging the small window must not also pull the page under it to reload, or move its bars.
        if (appliedMode == ChromeMode.TOUCH && !touchOnMini) { gestures.onTouch(ev); mini.onTouch(ev); if (ev.actionMasked == MotionEvent.ACTION_UP) appSwitch.onTap() }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val presses = event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
            event.keyCode == KeyEvent.KEYCODE_SPACE || event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER
        if (presses) listOfNotNull(model.current, model.split).filter { it.view.hasFocus() }.forEach(c.share::onUserInput)
        return super.dispatchKeyEvent(event)
    }

    /** A touch or a click on a page: screen sharing asks only right after one. A press on the browser's own bars is not one. */
    private fun notePress(ev: MotionEvent) {
        if (c.omnibox.panel.showing) return // the panel lies over the page: a press on it is not one on the page
        val at = IntArray(2)
        for (tab in listOfNotNull(model.current, model.split)) {
            val v = tab.view
            if (!v.isShown) continue
            v.getLocationOnScreen(at)
            if (ev.rawX >= at[0] && ev.rawX < at[0] + v.width && ev.rawY >= at[1] && ev.rawY < at[1] + v.height) c.share.onUserInput(tab)
        }
    }

    companion object {
        /** Mack opening one of its own links: Back stays in Mack. */
        const val EXTRA_OWN_LINK = "mdx.own_link"

        private const val TAG = "MackDexUI"
        /** Every 15 s of the 1.5 s ticker. */
        private const val MEMORY_CHECK_TICKS = 10

        /** The page bridges the engine must be created with: screen sharing and the Meetings home page. */
        fun bridges(): List<PageBridge> = BrowserComponent.bridges()
    }
}
