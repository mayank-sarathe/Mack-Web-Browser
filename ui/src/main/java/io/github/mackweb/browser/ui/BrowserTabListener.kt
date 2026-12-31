package io.github.mackweb.browser.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.view.View
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.LoadError
import io.github.mackweb.browser.engine.ReclaimedReloads
import io.github.mackweb.browser.engine.TabListener
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.screenshare.MackDexPresence
import io.github.mackweb.browser.screenshare.ScreenShareController
import io.github.mackweb.browser.shields.ShieldsRequestFilter
import io.github.mackweb.browser.userscripts.UserscriptStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything a page tells the browser: URL and title changes, load progress, console and request logging for DevTools, popups,
 * permission questions, downloads, full-screen video and messages from the built-in start page. Routes each to the object that owns the answer.
 */
class BrowserTabListener(
    private val context: Context, private val model: TabsModel, private val tabs: TabController, private val shields: ShieldsRequestFilter,
    private val overlays: OverlayHost, private val session: ProfileSession, private val scripts: UserscriptStore, private val thumbs: Thumbnails,
    private val signals: UiSignals, private val share: ScreenShareController, private val policy: SitePolicy, private val downloads: DownloadController,
    private val host: BrowserHost, private val omnibox: OmniboxController, private val search: SearchBook, private val findBar: FindBar, private val contextMenu: ContextMenuController, private val newTab: NewTabController, private val favicons: FaviconStore,
    private val pages: View, private val shell: () -> ShellOps,
) : TabListener {
    /** The Material You Start Page's `chrome.*` backend; set by the composition root. */
    var myBridge: MaterialYouBridge? = null
    var reader: ReaderBar? = null
    var translate: TranslateBar? = null
    var playback: PlaybackController? = null
    var pdf: PdfViewerHost? = null
        set(value) { field = value; value?.onFindResult = ::onFindResult }
    var scriptInstaller: UserscriptInstaller? = null
    var fileUpload: FileUpload? = null
    private val ui get() = signals.ui
    private val current get() = model.current
    private fun toast(t: String) = signals.toast(t)

    /** SponsorBlock (off by default; the controller does nothing until the user turns it on). */
    val sponsorBlock = SponsorBlockController.of(context)

    private val cookiePolls = CookieBannerPolls(shields, signals) { path -> context.assets.open(path).bufferedReader().use { it.readText() } }

    override fun onUrlChanged(tab: EngineTab, url: String) { model.loadingRequested -= tab.id; reader?.onUrlChanged(tab, url); translate?.onUrlChanged(tab, url); if (tab === current) signals.refreshToolbar(); sponsorBlock.onPage(tab, url); signals.sessionChanged() }
    override fun onContextMenuRequested(tab: EngineTab, probe: io.github.mackweb.browser.engine.ContextProbe, fromMouse: Boolean) = contextMenu.show(tab, probe, fromMouse)
    override fun allowsMeetingDesktop(tab: EngineTab, url: String) = policy.allowsMeetingDesktop(tab, url)
    // A tab the lock holds may belong to another profile than the one whose list is loaded: it gets no exception.
    override fun allowsHttp(tab: EngineTab, host: String) = !heldByLock(tab) && policy.allowsHttp(host)
    override fun onAllowHttpAlways(tab: EngineTab, host: String) { if (!tab.isPrivate) policy.allowHttpAlways(host) }
    override fun onTitleChanged(tab: EngineTab, title: String) = signals.refreshStrip()
    // A private tab leaves nothing on disk, so its site icon is not saved (the strip still shows it from the live tab).
    override fun onFaviconChanged(tab: EngineTab) { if (!tab.isPrivate) favicons.capture(tab.url, tab.favicon); signals.refreshStrip() }

    override fun onProgressChanged(tab: EngineTab, progress: Int) {
        if (progress in 20..100 && !tab.isErrorPage && UrlPolicy.isNavigable(tab.url)) hideElements(tab)
        if (progress in 30..100) sponsorBlock.onPage(tab, tab.url)
        cookiePolls.onProgress(tab, progress)
        if (progress == 100) { overlays.devTools.onPageFinished(tab); tabs.pageFinished(tab); tabs.residency.enforceSoon() } // a page that has loaded may sleep
        if (progress == 100) translate?.onPageLoaded(tab)
        // A sign-in may just have completed: write cookies now instead of waiting for Chromium's timer.
        if (progress == 100 && io.github.mackweb.browser.engine.AuthCookiePolicy.isAuthHost(io.github.mackweb.browser.shields.ShieldsRequestFilter.hostOf(tab.url))) tab.flushCookies()
        if (progress == 100 && !tab.isErrorPage) session.noteGoogleWeb(tab)
        if (progress == 100 && !tab.isErrorPage && tab.url != UrlPolicy.BLANK && UrlPolicy.isNavigable(tab.url)) {
            if (!tab.isPrivate) session.store.addHistory(tab.title, tab.url)
            tabs.states.saveSoon(tab) // so a crash while Mack is in front loses little
            runUserscripts(tab)
            ui.postDelayed({ if (tab === current && !tab.isSleeping) thumbs.captureThumb(tab) }, 900)
        }
        if (progress in 1..99 || progress == 100) ui.removeCallbacks(badgeTick).also { if (progress < 100 && tab === current) ui.postDelayed(badgeTick, 800) }
        if (tab === current) signals.refreshToolbar()
        signals.tabChanged(tab) // the side panel's row shows a spinner while the page loads
    }

    /**
     * Runs the element-hiding rules of the page the tab is on: at once when they are built, else when they are (never built on this
     * thread). Asked again then for the address the tab has by then, so one page's rules never go to the next.
     */
    private fun hideElements(tab: EngineTab, again: Int = 2) {
        shields.cosmeticScript(tab.url, tab.isPrivate, tab.id) {
            if (again > 0 && tab.progress >= 20 && !tab.isErrorPage && UrlPolicy.isNavigable(tab.url)) hideElements(tab, again - 1)
        }?.let { tab.runScript(it) }
    }

    private val reclaimedReloads = ReclaimedReloads()
    /** Tabs Android took the page of that have not been loaded again. */
    private val reclaimed = HashSet<Int>()

    override fun onRendererReclaimed(tab: EngineTab): Boolean {
        val inFront = tab === model.current || tab === model.split
        if (!reclaimedReloads.quiet(tab.id, inFront, SystemClock.elapsedRealtime())) return false
        reclaimed += tab.id
        // Posted: the tab lets go of its dead view first, and so do the other tabs that shared the process.
        ui.post {
            share.onTabNavigated(tab) // the share lived in the lost page
            playback?.drop(tab) // so did the sound: its notification goes
            if (pages.windowVisibility == View.VISIBLE) wakeReclaimed()
            signals.refreshStrip(); signals.refreshToolbar()
        }
        return true
    }

    override fun onPageCrashed(webViewVersion: String) = CrashReports.pageCrash(context, webViewVersion)

    /** Loads the page in front (and beside it) again if Android took it: at once while Mack is on screen, else when the user is back. */
    fun wakeReclaimed() {
        val gone = listOfNotNull(model.current, model.split).filter { it.id in reclaimed && it.isSleeping }
        if (gone.isEmpty()) return
        gone.forEach { reclaimed -= it.id; tabs.ensureAwake(it) }
        signals.layoutPanes()
    }

    private val badgeTick = object : Runnable { override fun run() { signals.refreshToolbar(); if ((current?.progress ?: 100) < 100) ui.postDelayed(this, 800) } }

    private val scriptsRan = HashSet<Int>() // tabs whose current page already got its userscripts (progress hits 100 more than once)
    fun forget(tab: EngineTab) { scriptsRan.remove(tab.id); reclaimed.remove(tab.id); reclaimedReloads.forget(tab.id) }

    private fun runUserscripts(tab: EngineTab) {
        if (tab.runsUserscripts || !scriptsRan.add(tab.id)) return // else the engine injects them at document start
        for (sc in scripts.scriptsFor(tab.url, tab.isPrivate)) {
            tab.runScript(sc.injection())
        }
    }

    override fun onPageStarted(tab: EngineTab, url: String) {
        if (url.startsWith("data:")) return
        scriptsRan.remove(tab.id)
        reader?.onPageStarted(tab)
        translate?.onPageStarted(tab)
        signals.tabChanged(tab)
        overlays.devTools.onNavigation(tab)
        policy.apply(tab, url)
        share.onTabNavigated(tab) // a new page load ends a share: the shim lived in the old page
        if (tab === current) signals.ui.post { signals.desktopHint(false) }
    }

    override fun onNavigationStateChanged(tab: EngineTab) { if (tab === current) signals.refreshToolbar() }
    /** True for a console message that is the browser's own page button speaking, which then goes no further. */
    var pageSignal: (EngineTab, String) -> Boolean = { _, _ -> false }
    override fun onConsoleMessage(tab: EngineTab, level: String, message: String, source: String, line: Int) { if (!pageSignal(tab, message)) overlays.devTools.onConsole(tab, level, message, source, line) }
    override fun onRequestSeen(tab: EngineTab, method: String, url: String, kind: String, blocked: Boolean, status: Int) { overlays.devTools.onRequest(tab, method, url, kind, blocked, status) }

    override fun onLoadError(tab: EngineTab, failingUrl: String?, error: LoadError) {
        if (error == LoadError.CRASHED) {
            // The dead WebView cannot be reused. Replace it in the same place by a tab that says what happened and offers Reload.
            // Never reopen the URL automatically: Meet crashed every 2 seconds, so that was an endless loop that looked like a swallowed link.
            if (tab !in model.tabs) { tabs.hiddenCrashed(tab); return }   // held by the private-tab lock: it loads again after unlock
            val url = failingUrl ?: tab.url
            val at = model.tabs.indexOf(tab)
            val ok = UrlPolicy.isNavigable(url) && url != UrlPolicy.BLANK
            // A one-for-one swap: it must work at the tab limit too, and a private tab stays private (its address must never reach the saved session).
            // The replacement takes the dead tab's group and workspace, joined before the old one leaves so the group survives.
            val shown = tabs.openTab(null, select = model.current === tab, private = tab.isPrivate, popup = ok, insertAt = if (at >= 0) at else null, replacing = true, place = { tabs.sameHome(it, tab) })
            if (ok) shown?.showCrashed(url)
            val pinned = model.isPinned(tab)
            if (pinned) shown?.let { model.pin(it) }
            tabs.closeTab(tab)   // the dead WebView goes away even if no replacement could be made
            if (pinned && shown != null && at >= 0) { // pinning put it last among the pinned ones: back to the dead tab's place
                val ids = model.tabs.map { it.id }.toMutableList()
                ids.remove(shown.id); ids.add(at.coerceAtMost(ids.size), shown.id)
                model.reorder(ids)
            }
            signals.refreshStrip(); signals.sessionChanged()
        }
    }

    /** A locked private tab is out of the model: its page may open no window and ask for nothing. */
    private fun heldByLock(tab: EngineTab) = tab.isPrivate && tab !in model.tabs
    override fun onCreateTab(opener: EngineTab): EngineTab? = if (heldByLock(opener)) null else tabs.openTab(null, private = opener.isPrivate, popup = true, place = { tabs.sameHome(it, opener) })?.also { tabs.openedBy(it, opener) }
    override fun onCloseRequested(tab: EngineTab) = tabs.closeRequested(tab)
    override fun onHttpsUpgrade(tab: EngineTab, from: String, to: String) { toast(context.getString(R.string.upgraded_https)) }
    /** Only the tab in front may ask: a background tab cannot raise a dialog over the page the user is looking at. */
    override fun onExternalLink(tab: EngineTab, link: io.github.mackweb.browser.engine.ExternalLinks.Link) { if (tab === current) overlays.externalLinks.ask(tab, link) }

    /** Like [onExternalLink], only the tab in front may ask, and a locked private tab never does, even one kept running for a call. */
    override fun onHttpAuthRequest(tab: EngineTab, challenge: io.github.mackweb.browser.engine.HttpAuthPolicy.Challenge, answer: (io.github.mackweb.browser.engine.HttpAuthPolicy.Login?) -> Unit) {
        val may = { tab === current && !heldByLock(tab) && overlays.privateLock?.hides(tab) != true }
        if (may()) overlays.httpAuth.ask(tab, challenge, may, answer) else answer(null)
    }

    override fun onPageMessage(tab: EngineTab, bridge: String, origin: String, message: String) {
        if (heldByLock(tab)) return
        when (bridge) {
            ScreenShareController.BRIDGE -> share.onPageMessage(tab, origin, message)
            PrefKeys.HOME_BRIDGE -> onHomeMessage(tab, message)
        }
    }

    private fun onHomeMessage(tab: EngineTab, message: String) {
        if (message.startsWith("pre:")) { io.github.mackweb.browser.engine.Preconnect.target(io.github.mackweb.browser.engine.Preconnect.Trigger.TILE_DOWN, message.removePrefix("pre:").take(2048), null)?.let { tab.preconnect(it) }; return }
        if (myBridge?.handle(tab, message) == true) return
        if (newTab.handle(tab, message)) return
        when {
            message.startsWith("open:") -> message.removePrefix("open:").let { typed ->
                val url = UrlPolicy.resolveInput(typed, search.default, search.all())
                if (io.github.mackweb.browser.engine.HttpsOnly.isBareHost(typed, url)) tab.loadTypedHost(url) else tab.loadUrl(io.github.mackweb.browser.engine.HttpsOnly.keepTypedHttp(typed, url))
            }
            message == "engine" -> omnibox.showEnginePicker(pages)
            message == "voice" -> if (tab === current) omnibox.voiceSearch() // the start page's mic works as the address bar's
            message == "paste" -> {
                val text = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                    ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().take(2000)
                tab.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", "paste").put("text", text).toString())
            }
            message == "status" -> {
                val helper = when {
                    !MackDexPresence.isMackDexInstalled(context) -> "missing"
                    !MackDexPresence.isMackDexTrusted(context) -> "untrusted"
                    else -> "ready"
                }
                tab.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", "status")
                    .put("helper", helper)
                    .put("blockedToday", shields.blockedToday())
                    .put("engine", omnibox.engineJson())
                    .put("newtab", newTab.json(tab))
                    .put("bookmarks", JSONArray().also { a -> session.store.bookmarks().take(12).forEach { e -> a.put(JSONObject().put("t", e.title).put("u", e.url)) } })
                    .put("icons", favicons.iconsJson(session.store.bookmarks().take(12).mapNotNull { favicons.hostOf(it.url) }))
                    .toString())
                newTab.nudgeTodo(tab)
            }
        }
    }

    /** Only the tab in front may raise the review screen or act for a script; a locked private tab never does. */
    private fun scriptMayAct(tab: EngineTab) = tab === current && !heldByLock(tab) && overlays.privateLock?.hides(tab) != true
    override fun onUserscriptLink(tab: EngineTab, url: String): Boolean {
        val installer = scriptInstaller ?: return false
        if (tab.isPrivate || !scriptMayAct(tab)) return false
        installer.fromLink(url)
        return true
    }
    override fun onScriptOpenTab(tab: EngineTab, url: String, active: Boolean) {
        if (scriptMayAct(tab)) tabs.openTab(url, select = active, private = tab.isPrivate)
    }
    override fun onScriptCopy(tab: EngineTab, scriptName: String, text: String) {
        if (tab.isPrivate || !scriptMayAct(tab)) return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(context.getString(R.string.userscript_word), text))
        toast(context.getString(R.string.script_copied, scriptName.take(30)))
    }

    override fun onFindResult(tab: EngineTab, activeIndex: Int, total: Int) = findBar.onResult(tab, activeIndex, total)

    override fun onMediaPermissionRequest(tab: EngineTab, origin: String, kinds: Set<io.github.mackweb.browser.engine.MediaKind>, decision: (Set<io.github.mackweb.browser.engine.MediaKind>) -> Unit) = if (heldByLock(tab)) decision(emptySet()) else policy.onMediaPermissionRequest(tab, origin, kinds) { allowed ->
        if (allowed.isNotEmpty()) share.onMediaGranted(tab, io.github.mackweb.browser.engine.MediaKind.CAMERA in allowed, io.github.mackweb.browser.engine.MediaKind.MICROPHONE in allowed)
        decision(allowed)
    }

    override fun onDownloadRequested(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {
        if (!heldByLock(tab) && pdf?.offer(tab, url, userAgent, contentDisposition, mimeType, contentLength) == true) return
        downloads.request(tab, url, userAgent, contentDisposition, mimeType, contentLength)
    }

    override fun onFileChooser(tab: EngineTab, acceptTypes: List<String>, capture: Boolean, multiple: Boolean, result: (List<String>?) -> Unit) {
        val upload = fileUpload
        if (heldByLock(tab) || upload == null) result(null) else upload.choose(tab, acceptTypes, capture, multiple, result)
    }

    override fun onShowCustomView(tab: EngineTab, view: View, onHidden: () -> Unit) = if (heldByLock(tab)) onHidden() else shell().showCustomView(view, onHidden)
    override fun onHideCustomView(tab: EngineTab) = shell().hideCustomView(callEngine = false)

    override fun onGeolocationRequest(tab: EngineTab, origin: String, decision: (Boolean) -> Unit) = if (heldByLock(tab)) decision(false) else policy.onGeolocationRequest(tab, origin, decision)

    override fun onPopupBlocked(tab: EngineTab) { toast(context.getString(R.string.popup_blocked)) }
}
