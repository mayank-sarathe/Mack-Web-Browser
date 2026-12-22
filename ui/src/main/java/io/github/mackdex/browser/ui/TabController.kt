package io.github.mackdex.browser.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import io.github.mackdex.browser.engine.BrowserEngine
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.Profiles
import io.github.mackdex.browser.engine.TabListener
import io.github.mackdex.browser.engine.TabRequest
import io.github.mackdex.browser.engine.UrlPolicy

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
    private val profiles: ProfileBook,
    private val defaults: PageDefaults,
    private val thumbs: Thumbnails,
    private val home: HomePage,
    private val signals: UiSignals,
) {
    /** Set once by the composition root before the first tab opens (the listener itself needs this controller). */
    lateinit var listener: TabListener
    var hooks: TabHooks = object : TabHooks {}

    /** Opens a tab (the home page when [url] is null), or returns null with a toast at the tab limit. */
    fun openTab(url: String?, select: Boolean = true, private: Boolean = false): EngineTab? {
        if (model.size >= PrefKeys.MAX_TABS) { signals.toast("Tab limit reached (${PrefKeys.MAX_TABS})"); return null }
        val tab = engine.createTab(TabRequest(profile = if (private || profiles.isGuest) Profiles.PRIVATE else profiles.engineProfile(), desktopMode = defaults.desktopMode, zoomPercent = defaults.zoom), listener)
        tab.view.visibility = View.GONE
        pages.addView(tab.view)
        model.add(tab)
        hooks.created(tab)
        if (url != null) { model.loadingRequested += tab.id; tab.loadUrl(url) } else tab.loadHomePage(home.html())
        if (select) select(tab) else signals.refreshStrip()
        return tab
    }

    fun closeTab(tab: EngineTab) {
        if (tab !in model.tabs) return
        val wasSplit = model.split === tab
        hooks.closing(tab)
        val i = model.remove(tab)
        thumbs.dropThumb(tab, model.tabs)
        if (wasSplit) signals.layoutPanes()
        if (!tab.isSleeping) pages.removeView(tab.view)
        tab.destroy()
        if (tab.isPrivate && model.tabs.none { it.isPrivate }) engine.deletePrivateData().also { signals.ui.postDelayed({ if (model.tabs.none { it.isPrivate }) engine.deletePrivateData() }, 1500) }
        if (model.tabs.isEmpty()) { model.current = null; openTab(null) }
        else if (model.current === tab) select(model.tabs[minOf(i, model.tabs.lastIndex)]) else signals.refreshStrip()
    }

    /** Destroys every tab (profile switch). The model is cleared; the caller opens the next profile's tabs. */
    fun closeAll() {
        model.split = null
        hooks.closingAll()
        model.tabs.toList().forEach { t ->
            hooks.closing(t)
            thumbs.dropThumb(t, model.tabs - t)
            if (!t.isSleeping) pages.removeView(t.view)
            t.destroy()
        }
        model.clear()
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
        tab.onResume()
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
