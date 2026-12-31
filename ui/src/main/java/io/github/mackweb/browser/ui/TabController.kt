package io.github.mackweb.browser.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.ClosedTab
import io.github.mackweb.browser.engine.ClosedTabs
import io.github.mackweb.browser.engine.GroupPage
import io.github.mackweb.browser.engine.SavedGroups
import io.github.mackweb.browser.engine.TabGroupMoves
import io.github.mackweb.browser.engine.TabGroupScope
import io.github.mackweb.browser.engine.TabOrder
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.HistoryRemoval
import io.github.mackweb.browser.engine.InternalPage
import io.github.mackweb.browser.engine.NoResidency
import io.github.mackweb.browser.engine.NoTabStates
import io.github.mackweb.browser.engine.TabResidency
import io.github.mackweb.browser.engine.TabStates
import io.github.mackweb.browser.engine.Profiles
import io.github.mackweb.browser.engine.TabListener
import io.github.mackweb.browser.engine.TabRequest
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.engine.followRemoval

/** What else has to happen when a tab appears, goes, or comes to the front. Implemented by the chrome. */
interface TabHooks {
    fun created(tab: EngineTab) {}
    /** A sleeping tab was given a new WebView: what [created] set on the old one is set again. */
    fun woke(tab: EngineTab) = created(tab)
    fun closing(tab: EngineTab) {}
    /** Before every tab of a profile is torn down (profile switch): close overlays that point at tabs. */
    fun closingAll() {}
    fun selected(tab: EngineTab) {}
}

/** Opens, closes, selects and wakes tabs, and keeps their views in the page area. The list itself lives in [TabsModel]. */
class TabController(
    private val engine: BrowserEngine,
    private val model: TabsModel,
    private val pages: ViewGroup,
    private val profiles: ProfileRepository,
    private val defaults: PageDefaults,
    private val thumbs: Thumbnails,
    private val home: HomePage,
    private val signals: UiSignals,
) {
    /** Set once by the composition root before the first tab opens (the listener itself needs this controller). */
    lateinit var listener: TabListener
    /** Creates the tab of a `mack://` page. Set once by the composition root. */
    var internal: ((InternalPage, String?) -> EngineTab)? = null
    var hooks: TabHooks = object : TabHooks {}
    /** Back history of the normal tabs, kept across restarts. Set by the composition root. */
    var states: TabStates = NoTabStates
    /** Which tabs stay awake. Set by the composition root. */
    var residency: TabResidency = NoResidency
    /** The page in the miniplayer: it is on screen, so choosing another tab does not pause it. */
    var keepsPlaying: () -> EngineTab? = { null }
    /** Private tabs are locked ([PrivateTabLock]): asks for the passcode and runs the given block after it, and answers true. False when nothing is locked. */
    var privateGate: ((() -> Unit) -> Boolean)? = null
    /** True while "Lock private tabs" is on (never in Guest). */
    var privateLockOn: () -> Boolean = { false }
    /** Locks the private tabs at once. */
    var lockNow: () -> Unit = {}
    /** True while this private tab is locked and its page must stay paused when it is chosen ([PrivateTabLock.hidesPage]). */
    var privateHidden: (EngineTab) -> Boolean = { false }
    /**
     * True from the moment a private tab is opened until the private cookies and site data are deleted. Every way of closing the
     * last private tab deletes them ([wipePrivateData]); the lock reads this so that it never opens by itself while they exist.
     */
    var privateDataLeft = false
        private set
    /** Private tabs the lock holds out of [model] while locked ([PrivateTabLock]). They count: their data stays while any exists. */
    var hiddenPrivate: () -> Int = { 0 }
    /** The private data was deleted: the lock drops the tabs it holds and the saved list with it. */
    var privateWiped: () -> Unit = {}
    /** Clearing browsing data also closes the private tabs the lock would otherwise keep. */
    var clearLockedPrivate: () -> Unit = {}
    /** Ids of the tabs that were in front, most recent first: which normal tab shows when the lock closes. */
    val recent = ArrayList<Int>()
    val supportsProfiles: Boolean get() = engine.supportsProfiles
    /** The renderer of a tab held by the lock died. */
    var hiddenCrashed: (EngineTab) -> Unit = {}

    /** A tab's page is destroyed for good: the files Mack's cache holds for it go with it. */
    var pageGone: (EngineTab) -> Unit = {}
    /** Cookies, site data or history are being cleared: the cached files handed to pages and apps go too. */
    var cachedFilesCleared: () -> Unit = {}
    /** A tab the private-tab lock held was not in [model] when a page default changed: it takes it on its way back. */
    fun applyDefaults(tab: EngineTab) = tab.setForceZoom(defaults.forceZoom)

    /** Deletes the private tabs' cookies and site data. Twice: a WebView that was just destroyed may still write for a moment. */
    fun wipePrivateData() {
        val name = privateProfile()
        privateWiped()
        engine.deletePrivateData(name); privateDataLeft = false
        signals.ui.postDelayed({ if (!disposed && model.tabs.none { it.isPrivate && it.profile == name } && (name != privateProfile() || hiddenPrivate() == 0)) engine.deletePrivateData(name) }, 1500)
    }

    /** The activity is gone: nothing it posted may act on what a later one holds. */
    var disposed = false

    /** The engine profile of private tabs opened now: the Guest's, or the one of the active Mack profile. */
    fun privateProfile() = if (profiles.isGuest) Profiles.PRIVATE else Profiles.privateFor(profiles.engineProfile())

    /** Signs the private tabs out: their cookies and site data go, the tabs stay. */
    fun clearSignIns(profile: String = privateProfile()) = engine.deletePrivateData(profile)

    /** The lock set the private tabs aside for another profile: nothing of them is left to wipe here. */
    fun forgetPrivateData() { privateDataLeft = false }

    /** Takes a tab down without recording it as closed and without deleting anything it stored. */
    fun discard(tab: EngineTab) {
        hooks.closing(tab)
        thumbs.dropThumb(tab, model.tabs - tab)
        if (!tab.isSleeping) pages.removeView(tab.view)
        model.remove(tab)
        if (model.current === tab) model.current = null
        residency.forget(tab)
        tab.destroy()
        pageGone(tab)
    }

    /** A saved private tab as a sleeping one: it loads when it is first chosen. The caller places it in the model. */
    fun sleepingPrivate(url: String, title: String): EngineTab {
        val tab = engine.createSleepingTab(TabRequest(profile = privateProfile(), desktopMode = defaults.desktopMode, zoomPercent = defaults.zoom, forceZoom = defaults.forceZoom), listener, url, title)
        privateDataLeft = true
        tab.view.visibility = View.GONE
        hooks.created(tab)
        return tab
    }

    /** A saved normal tab. A Mack page opens as it is; a web page waits asleep, so a start loads the tab in front and no other. */
    fun restoreSaved(url: String, title: String, pdf: Boolean): EngineTab? =
        if (InternalPage.isInternal(url)) openTab(url, select = false) else openAsleep(url, title, pdf)

    /** A tab that does not load until it is chosen; null at the tab limit. */
    private fun openAsleep(url: String, title: String, pdf: Boolean): EngineTab? {
        if (!io.github.mackweb.browser.engine.TabLimit.allows(url, model.size)) return null
        val tab = engine.createSleepingTab(TabRequest(profile = if (profiles.isGuest) privateProfile() else profiles.engineProfile(), desktopMode = defaults.desktopMode, zoomPercent = defaults.zoom, forceZoom = defaults.forceZoom), listener,
            url, title.ifBlank { if (pdf) io.github.mackweb.browser.engine.DownloadNames.resolve(url, null, "application/pdf") else "" })
        tab.view.visibility = View.GONE
        model.add(tab)
        hooks.created(tab)
        return tab
    }

    /** Saved private tabs exist from before this start, so their cookies do too. */
    fun markPrivateData() { privateDataLeft = true }

    /** The tabs each profile closed most recently, for Ctrl+Shift+T. */
    val closed = ClosedTabs()
    private val pendingScroll = HashMap<Int, Int>()

    private var capToastAt = 0L
    /** True once, within 3 s of the "Tab limit reached" toast: Back then just dismisses that notice instead of closing a tab or leaving the app. */
    fun consumeCapToast(): Boolean { val hit = capToastAt != 0L && android.os.SystemClock.uptimeMillis() - capToastAt < 3000; capToastAt = 0L; return hit }

    /** Opens a tab (the home page when [url] is null), or returns null with a toast at the tab limit (`mack://` pages are exempt). */
    /** [popup]: the page the opener asked for arrives through the WebView transport, so a popup tab must stay un-navigated (no start page). */
    /** [replacing]: the new tab takes the place of one that is closed right after (a crashed tab), so the tab limit does not apply. */
    /** [place]: puts the new tab where it belongs (group, workspace) before it can come to the front. */
    fun openTab(url: String?, select: Boolean = true, private: Boolean = false, insertAt: Int? = null, popup: Boolean = false, replacing: Boolean = false, place: ((EngineTab) -> Unit)? = null): EngineTab? {
        // Without separate WebView profiles a "private" tab would share the normal cookies and storage. Refuse it instead of pretending.
        if (private && !profiles.isGuest && !engine.supportsProfiles) { signals.toast(signals.words(R.string.private_needs_webview)); return null }
        // The user asks for another private tab while they are locked: the passcode first, then this same call again. Popups and replacements of a locked tab stay locked with the rest.
        if (private && !profiles.isGuest && !popup && !replacing && privateGate?.invoke { openTab(url, select, private, insertAt, place = place) } == true) return null
        if (!replacing && !io.github.mackweb.browser.engine.TabLimit.allows(url, model.size)) { capToastAt = android.os.SystemClock.uptimeMillis(); signals.toast(if (popup) io.github.mackweb.browser.engine.TabLimit.POPUP_REFUSED.let(signals::said) else signals.words(R.string.tab_limit, PrefKeys.MAX_TABS)); return null }
        val page = InternalPage.parse(url)
        val tab = if (page != null && internal != null) internal!!(page, InternalPage.section(url))
        else engine.createTab(TabRequest(profile = if (private || profiles.isGuest) privateProfile() else profiles.engineProfile(), desktopMode = defaults.desktopMode, zoomPercent = defaults.zoom, forceZoom = defaults.forceZoom), listener)
        if (tab.isPrivate) privateDataLeft = true
        tab.view.visibility = View.GONE
        pages.addView(tab.view)
        if (insertAt != null) model.addAt(tab, insertAt) else model.add(tab)
        place?.invoke(tab)
        hooks.created(tab)
        if (tab is InternalTab) Unit
        else if (url != null) { model.loadingRequested += tab.id; tab.loadUrl(url) } else if (!popup) tab.loadHomePage(home.html(tab.isPrivate && !profiles.isGuest))
        residency.used(tab) // a tab just opened behind is not the first to sleep
        if (select) select(tab) else { signals.refreshStrip(); residency.enforceSoon() }
        signals.sessionChanged()   // also saves which tab is in front
        return tab
    }

    /**
     * A page loaded ahead of need, under the one in front and not yet a tab: the miniplayer's home, so that minimising shows
     * a page that is already there. [adoptPrepared] makes it a tab, [dropPrepared] throws it away.
     */
    fun prepare(url: String): EngineTab {
        val tab = engine.createTab(TabRequest(profile = if (profiles.isGuest) privateProfile() else profiles.engineProfile(), desktopMode = defaults.desktopMode, zoomPercent = defaults.zoom, forceZoom = defaults.forceZoom), listener)
        tab.view.translationZ = -2f
        tab.view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        pages.addView(tab.view, 0)
        hooks.created(tab)
        tab.loadUrl(url)
        return tab
    }

    /** A prepared page becomes a tab and comes to the front. False at the tab limit. */
    fun adoptPrepared(tab: EngineTab, like: EngineTab): Boolean {
        if (!io.github.mackweb.browser.engine.TabLimit.allows(tab.url, model.size)) return false
        model.add(tab)
        sameHome(tab, like)
        residency.used(tab)
        select(tab)
        signals.sessionChanged()
        return true
    }

    /** The reverse of [adoptPrepared]: the page leaves the tabs and stays loaded, with its scroll position. */
    fun unadopt(tab: EngineTab) {
        thumbs.dropThumb(tab, model.tabs - tab)
        model.remove(tab)
        if (model.current === tab) model.current = null
        residency.forget(tab)
        tab.view.translationZ = -2f
        tab.view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun dropPrepared(tab: EngineTab) {
        pages.removeView(tab.view)
        tab.destroy()
        pageGone(tab)
    }

    /** Adds a tab that was built elsewhere ([PdfViewerHost]). False at the tab limit; [replacing] a tab that is dropped right after. */
    fun adopt(tab: EngineTab, insertAt: Int, select: Boolean, replacing: Boolean, place: ((EngineTab) -> Unit)? = null): Boolean {
        if (!replacing && !io.github.mackweb.browser.engine.TabLimit.allows(tab.url, model.size)) return false
        if (tab.isPrivate) privateDataLeft = true
        tab.view.visibility = View.GONE
        pages.addView(tab.view)
        model.addAt(tab, insertAt)
        place?.invoke(tab)
        hooks.created(tab)
        if (select) select(tab)
        return true
    }

    /** [tab] takes the group and the workspace of [like], or none as it does: a pop-up stays with the page that opened it. */
    fun sameHome(tab: EngineTab, like: EngineTab) {
        model.groups.ungroup(tab.id); model.workspaces.remove(tab.id)
        model.groups.groupOf(like.id)?.let { model.groups.assign(tab.id, it) }
        model.workspaces[like.id]?.let { model.workspaces[tab.id] = it }
    }

    /** Tab id of a window a page opened, to the id of the tab that opened it. */
    private val openers = HashMap<Int, Int>()

    fun openedBy(tab: EngineTab, opener: EngineTab) { openers[tab.id] = opener.id }

    /** The open windows that [tab]'s page opened. */
    fun windowsOf(tab: EngineTab) = model.tabs.filter { openers[it.id] == tab.id }

    /** A page closes its own window: the user goes back to the page that opened it, not to whatever sits beside it. */
    fun closeRequested(tab: EngineTab) {
        val opener = openers.remove(tab.id)?.let { id -> model.tabs.firstOrNull { it.id == id } }
        val inFront = model.current === tab
        closeTab(tab)
        if (inFront && opener != null && opener in model.tabs) select(opener)
    }

    fun closeTab(tab: EngineTab) {
        if (tab !in model.tabs) return
        val wasSplit = model.split === tab
        val shownBefore = model.visible().map { it.id }
        remember(tab)
        keepForGroup(tab)
        hooks.closing(tab)
        val i = model.remove(tab)
        thumbs.dropThumb(tab, model.tabs)
        if (wasSplit) signals.layoutPanes()
        if (!tab.isSleeping) pages.removeView(tab.view)
        states.drop(tab)
        residency.forget(tab)
        tab.destroy()
        pageGone(tab)
        if (tab.isPrivate && model.tabs.none { it.isPrivate } && hiddenPrivate() == 0) wipePrivateData()
        if (model.tabs.isEmpty()) { model.current = null; openTab(null) }
        else if (model.current === tab) {
            val next = TabGroupScope.afterClose(shownBefore, tab.id)?.let(model::byId)
            when {
                next != null -> select(next)
                // The shown group's last tab: the group stays, with a new tab in it.
                model.activeGroup != null -> { model.current = null; if (openTab(null) == null) select(model.tabs[minOf(i, model.tabs.lastIndex)]) }
                else -> select(model.tabs[minOf(i, model.tabs.lastIndex)])
            }
        } else signals.refreshStrip()
        // A closed tab must be gone from the saved session at once. It used to be written only on the next address change or when the
        // app paused, so a tab closed just before the process was killed came back on the next start (seen with an About & Support tab).
        signals.sessionChanged()
    }

    /** Puts a closing tab on its profile's closed-tab stack. Private tabs and the guest session leave nothing behind. */
    private fun remember(tab: EngineTab) {
        if (tab.isPrivate || profiles.isGuest || tab is InternalTab) return
        closed.of(profiles.activeId).push(ClosedTab(tab.url, tab.title, model.groups.groupOf(tab.id), model.workspaces[tab.id], tab.scrollOffset, model.isPinned(tab), System.currentTimeMillis()))
        closedChanged()
    }

    private val redrawClosed = Runnable { if (!disposed) signals.renderPanel() }
    /** The History page lists closed tabs. Posted once, so that closing many tabs redraws it one time. */
    private fun closedChanged() { signals.ui.removeCallbacks(redrawClosed); signals.ui.post(redrawClosed) }

    /** Ctrl+Shift+T: brings back the most recently closed tab of this profile. */
    fun reopenClosed(): EngineTab? {
        val c = closed.of(profiles.activeId).peek() ?: run { signals.toast(signals.words(R.string.no_closed_tabs)); return null }
        return reopenClosed(c)
    }

    /** Brings back one closed tab of this profile, with its group, workspace, pin and scroll position. It stays listed at the tab limit. */
    fun reopenClosed(c: ClosedTab): EngineTab? {
        val stack = closed.of(profiles.activeId)
        if (c !in stack) return null // already reopened from a list drawn before
        val t = openTab(c.url, place = { n ->
            c.groupId?.let { model.groups.get(it) }?.let { g -> model.groups.assign(n.id, g.id); if (!n.isPrivate) g.saved = SavedGroups.reopened(g.saved, c.url) }
            c.workspace?.takeIf { it in Workspaces.NAMES }?.let { model.workspaces[n.id] = it }
        }) ?: return null
        stack.remove(c)
        if (c.pinned) model.pin(t)
        if (c.scrollY > 0) pendingScroll[t.id] = c.scrollY
        signals.refreshStrip()
        closedChanged()
        return t
    }

    /** A page finished loading: restore a reopened tab's scroll position once. */
    fun pageFinished(tab: EngineTab) {
        val y = pendingScroll.remove(tab.id) ?: return
        tab.runScript("setTimeout(function(){window.scrollTo(0,$y/(window.devicePixelRatio||1))},120)")
    }

    fun duplicate(tab: EngineTab): EngineTab? {
        if (!UrlPolicy.isNavigable(tab.url) || tab.url == UrlPolicy.BLANK) return openTab(null)
        val idx = TabOrder.duplicateIndex(model.tabs.map { it.id }, tab.id)
        val t = openTab(tab.url, private = tab.isPrivate, insertAt = idx, place = { sameHome(it, tab) }) ?: return null
        signals.refreshStrip(); return t
    }

    fun togglePin(tab: EngineTab) { if (model.isPinned(tab)) model.unpin(tab) else model.pin(tab); signals.refreshStrip() }
    /** Moves a tab one place in the strip or the side list. The new order is saved with the session at once. */
    fun move(tab: EngineTab, step: Int) {
        // Grouped tabs are drawn together wherever they sit in the list, so one place in the list is not always one place on screen: keep going until the shown order changes.
        fun shown() = io.github.mackweb.browser.engine.TabGroupLogic.order(model.visible().map { it.id }) { model.groups.groupOf(it) }
        val before = shown(); var moved = false
        while (model.move(tab, step)) { moved = true; if (shown() != before) break }
        if (moved) { signals.refreshStrip(); signals.sessionChanged() }
    }
    /**
     * A tab was dragged and dropped: [entries] is what the strip, the side panel or the phone's list was showing, [over] the entry under
     * the pointer and [after] its later half ([io.github.mackweb.browser.engine.TabReorder] holds the rules). The tab in use and a split-view
     * pair are kept by tab, so neither changes. The new order and group are saved with the session at once. False when nothing changed.
     */
    fun drop(tab: EngineTab, entries: List<io.github.mackweb.browser.engine.TabPanelList.Entry>, over: Int, after: Boolean): Boolean {
        val plan = io.github.mackweb.browser.engine.TabReorder.drop(entries, model.tabs.map { it.id }, model.pinned, { model.groups.groupOf(it) }, tab.id, over, after) ?: return false
        model.reorder(plan.ids)
        // While one group is shown a drag only reorders: dropping a tab below the last one must not take it out of the group and out of sight.
        if (model.activeGroup == null && !model.isPinned(tab) && plan.groupId != model.groups.groupOf(tab.id)) {
            model.groups.ungroup(tab.id) // also drops a group this tab was the last of
            plan.groupId?.let { model.groups.assign(tab.id, it) }
        }
        signals.refreshStrip(); signals.sessionChanged()
        return true
    }
    fun toggleMute(tab: EngineTab) { tab.setMuted(!tab.isMuted); signals.refreshStrip() }

    // Only the shown tabs: "other tabs" never means ones that are out of sight in another group.
    fun closeOthers(tab: EngineTab) { closeThese(TabOrder.others(model.visible().map { it.id }, tab.id, model.pinned).mapNotNull { model.byId(it) }) }
    fun closeToTheRight(tab: EngineTab) { closeThese(TabOrder.toTheRight(model.visible().map { it.id }, tab.id, model.pinned).mapNotNull { model.byId(it) }) }

    /** The tab in front goes last, so that closing many does not wake one after the other just to close it. */
    private fun closeThese(tabs: List<EngineTab>) {
        rememberEmptied(tabs)
        tabs.sortedBy { it === model.current }.forEach { closeTab(it) }
    }

    /** Closes the tabs of the shown group (pinned ones too); a shown group stays, with a new tab. */
    fun closeShown() = closeThese(model.visible().toList())

    // ---- groups ----

    /** True while the shown group is being changed: the tab overview and a floating tab panel stay open. */
    var switchingScope = false
        private set

    /** Shows one group, or all tabs (null). An empty group gets a new tab. [preferred]: the tab to show if none is in front yet. */
    fun showGroup(id: Int?, preferred: EngineTab? = null) = show(id?.takeIf { model.groups.get(it) != null }, null, preferred)
    fun showWorkspace(name: String) = show(null, name, null)

    private inline fun changingScope(block: () -> Unit) {
        val was = switchingScope; switchingScope = true
        try { block() } finally { switchingScope = was }
    }

    private fun show(group: Int?, workspace: String?, preferred: EngineTab?) {
        val oldGroup = model.activeGroup; val oldWorkspace = model.activeWorkspace
        fun choose(g: Int?, w: String?) { model.activeWorkspace = null; model.activeGroup = null; if (g != null) model.activeGroup = g else model.activeWorkspace = w }
        changingScope {
            choose(group, workspace)
            group?.let(model.groups::expand)
            // A closed group that is chosen comes back with its pages.
            group?.let(model.groups::get)?.takeIf { model.groups.count(it.id) == 0 }?.let(::openSaved)
            val shown = model.visible()
            val front = model.current ?: preferred
            val next = TabGroupScope.pick(shown.map { it.id }, front?.id, recent) { model.byId(it)?.isPrivate == true }?.let(model::byId)
            when {
                next != null -> { endSplitOutside(shown); if (next !== model.current) select(next) }
                openTab(null) != null -> endSplitOutside(model.visible())
                else -> choose(oldGroup, oldWorkspace) // the tab limit: the tab in front stays in sight
            }
        }
        signals.refreshStrip(); signals.sessionChanged()
    }

    private fun endSplitOutside(shown: List<EngineTab>) {
        val other = model.split?.takeIf { it !in shown } ?: return
        if (other === model.current) return
        model.split = null; other.onPause(); signals.layoutPanes()
    }

    /** A new empty group, shown at once with a new tab in it. */
    fun newGroup(name: String) { showGroup(model.groups.create(name = name).id) }

    fun newGroupWith(tab: EngineTab, name: String): Int {
        val g = model.groups.create(tab.id, name)
        moved(tab)
        return g.id
    }

    /** Null takes the tab out of its group. */
    fun moveToGroup(tab: EngineTab, id: Int?) {
        if (id == null) model.groups.ungroup(tab.id) else model.groups.assign(tab.id, id)
        moved(tab)
    }

    /** The front tab takes the shown group with it: it is never left out of sight. */
    private fun moved(tab: EngineTab) {
        if (tab === model.current) model.activeGroup = TabGroupScope.follow(model.activeGroup, model.groups.groupOf(tab.id))
        endSplitOutside(model.visible())
        signals.refreshStrip(); signals.sessionChanged()
    }

    /** Deletes a group; [closeTabs] closes its tabs, otherwise they stay open with no group. */
    fun deleteGroup(id: Int, closeTabs: Boolean) {
        val members = model.tabs.filter { model.groups.groupOf(it.id) == id }
        if (model.activeGroup == id) model.activeGroup = null
        model.groups.disband(id)
        if (closeTabs) changingScope { closeThese(members) }
        signals.refreshStrip(); signals.sessionChanged()
    }

    // ---- closed and saved groups ----

    private fun pageOf(tab: EngineTab) = GroupPage(tab.url, tab.title)

    private fun remember(g: TabGroups.Group, tabs: List<EngineTab>) { g.saved = SavedGroups.remember(g.saved, tabs.filter { SavedGroups.keeps(it.url, it.isPrivate) }.map(::pageOf)) }

    /** [tab] is closing on its own. The shown group is left out: it gets a new tab and stays open. */
    private fun keepForGroup(tab: EngineTab) {
        val g = model.groups.get(model.groups.groupOf(tab.id)) ?: return
        if (model.activeGroup != g.id && SavedGroups.keeps(tab.url, tab.isPrivate)) g.saved = SavedGroups.closedOne(g.saved, pageOf(tab), model.groups.count(g.id) - 1)
    }

    /** Many tabs close at once: a group that loses all of its open ones keeps all their pages. */
    private fun rememberEmptied(closing: List<EngineTab>) {
        for ((id, tabs) in closing.groupBy { model.groups.groupOf(it.id) }) {
            val g = model.groups.get(id) ?: continue
            if (model.activeGroup != g.id && tabs.size == model.groups.count(g.id)) remember(g, tabs)
        }
    }

    /** Opens the pages [g] keeps, asleep, so that only the one looked at loads. What the tab limit refuses stays kept. */
    private fun openSaved(g: TabGroups.Group): List<EngineTab> {
        val opened = ArrayList<EngineTab>()
        for (page in g.saved) {
            val tab = restoreSaved(page.url, page.title, false) ?: break
            model.groups.assign(tab.id, g.id)
            opened += tab
        }
        g.saved = g.saved.drop(opened.size)
        if (g.saved.isNotEmpty()) signals.toast(signals.words(R.string.tab_limit_group, PrefKeys.MAX_TABS, g.name))
        return opened
    }

    /** Opens a saved group, or goes to it when it is open already. */
    fun openGroup(id: Int) {
        val g = model.groups.get(id) ?: return
        model.activeWorkspace = null // the group's pages are not filed under the workspace that happens to be shown
        val opened = openSaved(g)
        g.collapsed = false
        val members = model.tabs.filter { model.groups.groupOf(it.id) == id }
        val current = model.current
        val next = opened.firstOrNull() ?: current?.takeIf { it in members } ?: recent.firstNotNullOfOrNull { r -> members.firstOrNull { it.id == r } } ?: members.firstOrNull()
        if (next == null) { if (g.saved.isNotEmpty() || newTabInGroup(id) == null) return } else { select(next); endSplitOutside(model.visible()) }
        signals.refreshStrip(); signals.sessionChanged()
    }

    fun newTabInGroup(id: Int): EngineTab? {
        val g = model.groups.get(id) ?: return null
        g.collapsed = false
        return openTab(null, place = { model.groups.assign(it.id, id) })
    }

    /** Closes the group's tabs and keeps the group with their pages, to be opened again. */
    fun closeGroup(id: Int) {
        val g = model.groups.get(id) ?: return
        val members = model.tabs.filter { model.groups.groupOf(it.id) == id }
        if (model.activeGroup == id) model.activeGroup = null
        g.collapsed = false
        changingScope { closeThese(members) }
        signals.refreshStrip(); signals.sessionChanged()
    }

    /** A tap on a group's chip. The tab in front is never hidden by it: another tab comes forward, or a new one when there is none. */
    fun toggleGroup(id: Int) {
        val g = model.groups.get(id) ?: return
        if (g.collapsed) g.collapsed = false
        else {
            val current = model.current
            if (current != null && model.activeGroup == null && model.groups.groupOf(current.id) == id) {
                val ids = io.github.mackweb.browser.engine.TabGroupLogic.order(model.visible().map { it.id }) { model.groups.groupOf(it) }
                val next = TabGroupMoves.leaveFor(ids, { model.groups.groupOf(it) }, { it == id || model.groups.get(it)?.collapsed == true }, current.id) { model.byId(it)?.isPrivate == true }
                changingScope { if (next != null) model.byId(next)?.let(::select) else openTab(null) } // the tab list it was tapped in stays open
            }
            g.collapsed = true
        }
        signals.refreshStrip(); signals.sessionChanged()
    }

    /** Moves the whole group one place towards the start (-1) or the end. */
    fun moveGroup(id: Int, step: Int) {
        val ids = TabGroupMoves.move(model.tabs.map { it.id }, model.pinned, { model.groups.groupOf(it) }, id, step) ?: return
        if (model.reorder(ids)) { signals.refreshStrip(); signals.sessionChanged() }
    }

    /** A group's name chip was dragged beside the tab [anchor]. False when the order stays as it was. */
    fun dropGroup(id: Int, anchor: Int, after: Boolean): Boolean {
        val ids = TabGroupMoves.moveNextTo(model.tabs.map { it.id }, model.pinned, { model.groups.groupOf(it) }, id, anchor, after) ?: return false
        if (!model.reorder(ids)) return false
        signals.refreshStrip(); signals.sessionChanged()
        return true
    }

    /**
     * Destroys every tab (profile switch, Guest, "Close all tabs"). The model is cleared; the caller opens the next tabs.
     * Private tabs closed this way leave nothing behind, exactly as when the last one is closed by hand. [keepHidden]: the locked
     * private tabs, which the user cannot see, stay.
     */
    fun closeAll(keepHidden: Boolean = false, keepGroups: Boolean = false) {
        val hadPrivate = (privateDataLeft || model.tabs.any { it.isPrivate }) && !(keepHidden && hiddenPrivate() > 0)
        model.split = null
        // "Close all tabs" keeps the groups, and with them their pages. A profile switch keeps neither here: they are saved already.
        if (keepGroups) model.groups.all().forEach { g -> remember(g, model.tabs.filter { model.groups.groupOf(it.id) == g.id }) }
        hooks.closingAll()
        model.tabs.toList().forEach { t ->
            hooks.closing(t)
            thumbs.dropThumb(t, model.tabs - t)
            if (!t.isSleeping) pages.removeView(t.view)
            residency.forget(t)
            t.destroy()
            pageGone(t)
        }
        model.clear(keepGroups)
        if (hadPrivate) wipePrivateData()
    }

    fun select(tab: EngineTab) {
        ensureAwake(tab)
        val old = model.current
        if (model.split === tab) { model.split = old; model.currentOnRight = !model.currentOnRight }
        old?.takeIf { it !== tab }?.let(residency::used) // what was just looked at sleeps after what was not
        old?.takeIf { it !== tab && it !== model.split && it !== keepsPlaying() }?.let { it.onPause(); it.clearFind() }
        model.current = tab
        recent.remove(tab.id); recent.add(0, tab.id)
        val g = model.workspaces[tab.id]
        if (model.activeWorkspace != null && g != model.activeWorkspace) model.activeWorkspace = g
        model.activeGroup = TabGroupScope.follow(model.activeGroup, model.groups.groupOf(tab.id))
        model.groups.groupOf(tab.id)?.let { model.groups.expand(it) }
        signals.layoutPanes()
        if (!privateHidden(tab)) tab.onResume()
        residency.used(tab); residency.enforceSoon()
        hooks.selected(tab)
    }

    fun cycle(step: Int) { model.neighbour(step)?.let { select(it) } }

    /** A sleeping tab has no WebView; give it one and put its view back in the page area. */
    fun ensureAwake(tab: EngineTab) {
        if (!tab.isSleeping) return
        val blank = tab.url == UrlPolicy.BLANK
        states.load(tab)
        tab.wake()
        tab.view.visibility = View.GONE
        pages.addView(tab.view)
        hooks.woke(tab)
        residency.used(tab); residency.enforceSoon()
        if (blank) tab.loadHomePage(home.html(tab.isPrivate && !profiles.isGuest))
    }

    /** Drops the Back and Forward steps of the open tabs [which] picks: history was cleared, or a site forgotten. */
    fun forgetBackHistory(which: (EngineTab) -> Boolean = { !it.isPrivate }) = model.tabs.filter(which).forEach { it.forgetBackHistory() }

    /** Entries were deleted from the history of the profile with this [suffix]: its Back history, saved and open, follows. */
    fun historyRemoved(suffix: String, removal: HistoryRemoval) =
        states.followRemoval(suffix, removal, if (suffix == profiles.suffix()) model.tabs.filter { !it.isPrivate } else emptyList())
}
