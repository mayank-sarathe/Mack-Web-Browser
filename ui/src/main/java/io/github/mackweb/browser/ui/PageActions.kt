package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.UrlPolicy

/** Things you do to the page in front of you: back and forward, home, bookmark it. */
class PageActions(private val model: TabsModel, private val session: ProfileSession, private val home: HomePage, private val signals: UiSignals) {
    /** Set by the chrome: an open address bar panel closes when the user sends the page somewhere else. */
    var onNavigate: () -> Unit = {}

    /** Back and forward answer at once, then once more after the page reports its new history (the engine posts it). */
    fun navigate(go: (EngineTab) -> Unit) {
        val tab = model.current ?: return
        onNavigate(); go(tab); signals.refreshToolbar()
        signals.ui.postDelayed({ signals.refreshToolbar() }, 150); signals.ui.postDelayed({ signals.refreshToolbar() }, 700)
    }

    fun goHome() { onNavigate(); model.current?.let { it.loadHomePage(home.html(it.isPrivate && !session.profiles.isGuest)) } }

    fun toggleBookmark() {
        val tab = model.current ?: return
        if (tab.url == UrlPolicy.BLANK || tab.isErrorPage) return
        signals.toast(if (session.store.toggleBookmark(tab.title, tab.url)) signals.words(R.string.bookmarked) else signals.words(R.string.bookmark_removed))
        signals.refreshToolbar()
        signals.renderPanel()
    }
}
