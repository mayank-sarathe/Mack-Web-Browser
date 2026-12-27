package io.github.mackweb.browser.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.ClosedTab
import io.github.mackweb.browser.engine.ClosedTabs
import io.github.mackweb.browser.engine.TabOrder
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.InternalPage
import io.github.mackweb.browser.engine.Profiles
import io.github.mackweb.browser.engine.TabListener
import io.github.mackweb.browser.engine.TabRequest
import io.github.mackweb.browser.engine.UrlPolicy

/** What else has to happen when a tab appears, goes, or comes to the front. Implemented by the chrome. */
interface TabHooks {
    fun created(tab: EngineTab) {}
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
    /** Private tabs are locked ([PrivateTabLock]): asks for the passcode and runs the given block after it, and answers true. False when nothing is locked. */
    var privateGate: ((() -> Unit) -> Boolean)? = null
    /** True while this private tab is locked and its page must stay paused when it is chosen ([PrivateTabLock.hidesPage]). */
    var privateHidden: (EngineTab) -> Boolean = { false }
    /**
     * True from the moment a private tab is opened until the private cookies and site data are deleted. Every way of closing the
     * last private tab deletes them ([wipePrivateData]); the lock reads this so that it never opens by itself while they exist.
     */
    var privateDataLeft = false
        private set

    /** Deletes the private tabs' cookies and site data. Twice: a WebView that was just destroyed may still write for a moment. */
    fun wipePrivateData() {
        engine.deletePrivateData(); privateDataLeft = false
        signals.ui.postDelayed({ if (model.tabs.none { it.isPrivate }) engine.deletePrivateData() }, 1500)
    }

    /** The tabs each profile closed most recently, for Ctrl+Shift+T. */
    val closed = ClosedTabs()
    private val pendingScroll = HashMap<Int, Int>()

    private var capToastAt = 0L
    /** True once, within 3 s of the "Tab limit reached" toast: Back then just dismisses that notice instead of closing a tab or leaving the app. */
    fun consumeCapToast(): Boolean { val hit = capToastAt != 0L && android.os.SystemClock.uptimeMillis() - capToastAt < 3000; capToastAt = 0L; return hit }

    /** Opens a tab (the home page when [url] is null), or returns null with a toast at the tab limit (`mack://` pages are exempt). */
    /** [popup]: the page the opener asked for arrives through the WebView transport, so a popup tab must stay un-navigated (no start page). */
    /** [replacing]: the new tab takes the place of one that is closed right after (a crashed tab), so the tab limit does not apply. */
    fun openTab(url: String?, select: Boolean = true, private: Boolean = false, insertAt: Int? = null, popup: Boolean = false, replacing: Boolean = false): EngineTab? {
        // Without separate WebView profiles a "private" tab would share the normal cookies and storage. Refuse it instead of pretending.
        if (private && !profiles.isGuest && !engine.supportsProfiles) { signals.toast("Private tabs need a newer Android System WebView. Update it in the Play Store."); return null }
        // The user asks for another private tab while they are locked: the passcode first, then this same call again. Popups and replacements of a locked tab stay locked with the rest.
        if (private && !profiles.isGuest && !popup && !replacing && privateGate?.invoke { openTab(url, select, private, insertAt) } == true) return null
        if (!replacing && !io.github.mackweb.browser.engine.TabLimit.allows(url, model.size)) { capToastAt = android.os.SystemClock.uptimeMillis(); signals.toast("Tab limit reached (${PrefKeys.MAX_TABS})"); return null }
        val page = InternalPage.parse(url)
        val tab = if (page != null && internal != null) internal!!(page, InternalPage.section(url))
        else engine.createTab(TabRequest(profile = if (private || profiles.isGuest) Profiles.PRIVATE else profiles.engineProfile(), desktopMode = defaults.desktopMode, zoomPercent = defaults.zoom), listener)
        if (tab.isPrivate) privateDataLeft = true
        tab.view.visibility = View.GONE
        pages.addView(tab.view)
        if (insertAt != null) model.addAt(tab, insertAt) else model.add(tab)
        hooks.created(tab)
        if (tab is InternalTab) Unit
        else if (url != null) { model.loadingRequested += tab.id; tab.loadUrl(url) } else if (!popup) tab.loadHomePage(home.html())
        if (select) select(tab) else signals.refreshStrip()
        signals.sessionChanged()   // also saves which tab is in front
        return tab
    }

    fun closeTab(tab: EngineTab) {
        if (tab !in model.tabs) return
        val wasSplit = model.split === tab
        remember(tab)
        hooks.closing(tab)
        val i = model.remove(tab)
        thumbs.dropThumb(tab, model.tabs)
        if (wasSplit) signals.layoutPanes()
        if (!tab.isSleeping) pages.removeView(tab.view)
        tab.destroy()
        if (tab.isPrivate && model.tabs.none { it.isPrivate }) wipePrivateData()
        if (model.tabs.isEmpty()) { model.current = null; openTab(null) }
        else if (model.current === tab) select(model.tabs[minOf(i, model.tabs.lastIndex)]) else signals.refreshStrip()
        // A closed tab must be gone from the saved session at once. It used to be written only on the next address change or when the
        // app paused, so a tab closed just before the process was killed came back on the next start (seen with an About & Support tab).
        signals.sessionChanged()
    }

    /** Puts a closing tab on its profile's closed-tab stack. Private tabs and the guest session leave nothing behind. */
    private fun remember(tab: EngineTab) {
        if (tab.isPrivate || profiles.isGuest || tab is InternalTab) return
        closed.of(profiles.activeId).push(ClosedTab(tab.url, tab.title, model.groups.groupOf(tab.id), model.workspaces[tab.id], tab.scrollOffset, model.isPinned(tab)))
    }

    /** Ctrl+Shift+T: brings back the most recently closed tab of this profile, with its group, workspace, pin and scroll position. */
    fun reopenClosed(): EngineTab? {
        val stack = closed.of(profiles.activeId)
        val c = stack.pop() ?: run { signals.toast("No recently closed tabs"); return null }
        val t = openTab(c.url) ?: run { stack.push(c); return null }
        c.groupId?.takeIf { model.groups.get(it) != null }?.let { model.groups.assign(t.id, it) }
        c.workspace?.takeIf { it in Workspaces.NAMES }?.let { model.workspaces[t.id] = it }
        if (c.pinned) model.pin(t)
        if (c.scrollY > 0) pendingScroll[t.id] = c.scrollY
        signals.refreshStrip()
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
        val t = openTab(tab.url, private = tab.isPrivate, insertAt = idx) ?: return null
        model.groups.groupOf(tab.id)?.let { model.groups.assign(t.id, it) }
        model.workspaces[tab.id]?.let { model.workspaces[t.id] = it }
        signals.refreshStrip(); return t
    }

    fun togglePin(tab: EngineTab) { if (model.isPinned(tab)) model.unpin(tab) else model.pin(tab); signals.refreshStrip() }
    /** Moves a tab one place in the strip or the side list. The new order is saved with the session at once. */
    fun move(tab: EngineTab, step: Int) {
        // Grouped tabs are drawn together wherever they sit in the list, so one place in the list is not always one place on screen: keep going until the shown order changes.
        fun shown() = io.github.mackweb.browser.engine.TabGroupLogic.order(model.tabs.map { it.id }) { model.groups.groupOf(it) }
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
        if (!model.isPinned(tab) && plan.groupId != model.groups.groupOf(tab.id)) {
            model.groups.ungroup(tab.id) // also drops a group this tab was the last of
            plan.groupId?.let { model.groups.assign(tab.id, it) }
        }
        signals.refreshStrip(); signals.sessionChanged()
        return true
    }
    fun toggleMute(tab: EngineTab) { tab.setMuted(!tab.isMuted); signals.refreshStrip() }

    fun closeOthers(tab: EngineTab) { TabOrder.others(model.tabs.map { it.id }, tab.id, model.pinned).mapNotNull { model.byId(it) }.forEach { closeTab(it) } }
    fun closeToTheRight(tab: EngineTab) { TabOrder.toTheRight(model.tabs.map { it.id }, tab.id, model.pinned).mapNotNull { model.byId(it) }.forEach { closeTab(it) } }

    /**
     * Destroys every tab (profile switch, Guest, "Close all tabs"). The model is cleared; the caller opens the next tabs.
     * Private tabs closed this way leave nothing behind, exactly as when the last one is closed by hand.
     */
    fun closeAll() {
        val hadPrivate = privateDataLeft || model.tabs.any { it.isPrivate }
        model.split = null
        hooks.closingAll()
        model.tabs.toList().forEach { t ->
            hooks.closing(t)
            thumbs.dropThumb(t, model.tabs - t)
            if (!t.isSleeping) pages.removeView(t.view)
            t.destroy()
        }
        model.clear()
        if (hadPrivate) wipePrivateData()
    }

    fun select(tab: EngineTab) {
        ensureAwake(tab)
        val old = model.current
        if (model.split === tab) { model.split = old; model.currentOnRight = !model.currentOnRight }
        old?.takeIf { it !== tab && it !== model.split }?.let { it.onPause(); it.clearFind() }
        model.current = tab
        val g = model.workspaces[tab.id]
        if (model.activeWorkspace != null && g != model.activeWorkspace) model.activeWorkspace = g
        model.groups.groupOf(tab.id)?.let { model.groups.expand(it) }
        signals.layoutPanes()
        if (!privateHidden(tab)) tab.onResume()
        hooks.selected(tab)
    }

    fun cycle(step: Int) { model.neighbour(step)?.let { select(it) } }

    /** A sleeping tab has no WebView; give it one and put its view back in the page area. */
    fun ensureAwake(tab: EngineTab) {
        if (!tab.isSleeping) return
        val blank = tab.url == UrlPolicy.BLANK
        tab.wake()
        tab.view.visibility = View.GONE
        pages.addView(tab.view)
        if (blank) tab.loadHomePage(home.html())
    }

    /** Frees the WebView of every background tab (low memory). They wake when selected. */
    fun sleepBackground(except: EngineTab?): Int {
        var n = 0
        for (t in model.tabs) if (t !== model.current && t !== model.split && t !== except && !t.isSleeping) { t.sleep(); n++ }
        if (n > 0) signals.refreshStrip()
        return n
    }
}
