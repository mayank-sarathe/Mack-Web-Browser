package io.github.mackweb.browser.ui

import android.view.View
import io.github.mackweb.browser.engine.AppBars
import io.github.mackweb.browser.engine.AppModePolicy
import io.github.mackweb.browser.engine.InternalPage
import io.github.mackweb.browser.engine.ScrollChromeBehavior
import io.github.mackweb.browser.engine.UrlPolicy

/**
 * Phone (Touch) chrome only: slides the address bar off the screen while a page is read downward and brings it back on the way up,
 * at the top or bottom of the page, and whenever it must be usable (Start Page, `mack://` pages, typing, find). The thresholds live in
 * [ScrollChromeBehavior]; this class only measures the page and moves the bars. One behaviour drives every bar (the split layout's top
 * bar and bottom navigation bar hide and return together); each [Bar] leaves through its own edge.
 */
class MobileChrome(
    private val model: TabsModel, private val bars: () -> List<Bar>, private val signals: UiSignals,
    /** True while the user is typing in the omnibox or the find bar. */
    private val typing: () -> Boolean,
    private val behavior: ScrollChromeBehavior = ScrollChromeBehavior(),
    /** The app-mode choice when the page shown is a video or meeting site, else null. */
    private val appBars: () -> AppBars? = { null },
    /** The page shown is playing sound or is in a call. */
    private val active: () -> Boolean = { false },
    /** Full-screen video, picture-in-picture, a sheet, the tab grid or the keyboard is over the page: app mode leaves the bars alone. */
    private val covered: () -> Boolean = { false },
    /** Told the first time app mode takes the bars away, so the user can be told how to get them back. */
    private val tookAway: () -> Unit = {},
    /** Told whether the handle that brings the bars back belongs on screen. */
    private val handle: (shown: Boolean, barsHidden: Boolean) -> Unit = { _, _ -> },
) {
    /** A chrome bar and the screen edge it slides off through. */
    class Bar(val view: View, val onTop: Boolean)

    private var enabled = false
    private var revealUntil = 0L
    /** The bars are away because of app mode, not because of a scroll: they come back when playback stops. */
    private var appHidden = false
    /** Playback counts as going on until this time, so the gap between two videos does not flash the bars. */
    private var activeUntil = 0L
    private var lastUrl = ""
    private var lastTab = -1
    private val settle = Runnable { feed(0f) }

    /** Touch chrome on or off; off (desktop) puts the bar back for good. */
    fun setEnabled(on: Boolean) { enabled = on; if (!on) show(false) }

    /** The set of bars changed (layout switch): bring everything back so nothing is left hidden. */
    fun resetBars() = show(false)

    /** The current page must always have its bars (Start Page, `mack://`, error page, sleeping tab). */
    fun pageForcesBars(): Boolean {
        val tab = model.current ?: return true
        return tab.url == UrlPolicy.BLANK || InternalPage.isInternal(tab.url) || tab.isErrorPage || tab.isSleeping
    }

    private fun pinned(): Boolean {
        val tab = model.current ?: return true
        return appBars() == AppBars.VISIBLE || typing() || tab.url == UrlPolicy.BLANK || InternalPage.isInternal(tab.url) || tab.isErrorPage || tab.isSleeping
    }

    /** Vertical finger movement over the page, in px (negative = the finger moves up = the page is read downward). */
    fun onPageDrag(dy: Float) {
        if (!enabled || (appBars() != null && behavior.hidden && (appBars() == AppBars.HIDDEN || !dragReveals()))) return
        feed(dy)
        signals.ui.removeCallbacks(settle); signals.ui.postDelayed(settle, 350)
    }

    private fun feed(dy: Float) {
        val v = model.current?.view
        val atTop = v == null || !v.canScrollVertically(-1)
        val atBottom = v != null && !v.canScrollVertically(1)
        // With the bars hidden by choice, being at the top of the page does not bring them back.
        // While app mode has the bars away, only a real upward scroll brings them back: not a touch at the top or the end of the page.
        behavior.onScroll(dy, atTop && !appHidden, atBottom && !appHidden, pinned())?.let { hide ->
            if (!hide) { appHidden = false; revealUntil = now() + AppModePolicy.REVEAL_MS }
            animate(hide)
        }
    }

    private fun now() = android.os.SystemClock.uptimeMillis()

    /** A page that cannot scroll (a call) or swipes between videos (Shorts) uses drags itself: they are not a wish for the bars. */
    private fun dragReveals(): Boolean {
        val tab = model.current ?: return false
        val v = tab.view
        return AppModePolicy.dragReveals(tab.url) && (v.canScrollVertically(-1) || v.canScrollVertically(1))
    }

    /** Called on the ticker and when the page or the choice changes. */
    fun updateAppMode() {
        val mode = if (enabled) appBars() else null
        if (mode != null && covered()) { handle(false, true); return }
        if (active()) activeUntil = now() + AppModePolicy.IDLE_MS
        if (mode == null || pinned()) {
            // "Always shown" also brings back bars a scroll had taken before it was chosen.
            if (appHidden || mode == AppBars.VISIBLE) { appHidden = false; if (behavior.reveal() != null) animate(false) }
        } else if (AppModePolicy.wantsAway(mode, now() < activeUntil, now(), revealUntil)) {
            if (behavior.hide()) { animate(true); tookAway() }
            appHidden = true
        } else if (appHidden) {
            appHidden = false
            if (behavior.reveal() != null) animate(false)
        }
        // Full-screen video puts the address bar back by itself: take it away again.
        if (mode != null && behavior.hidden && bars().any { if (stays(it)) it.view.visibility != View.VISIBLE else it.view.visibility == View.VISIBLE && it.view.alpha == 1f && it.view.translationY == 0f }) animate(true)
        // With "Hidden" the tab stays while the bars are out, to put them away again.
        handle(mode != null && (behavior.hidden || mode == AppBars.HIDDEN), behavior.hidden)
    }

    /** The handle or Back: the bars come back for a while. False when app mode has nothing to give back. */
    fun revealAppBars(): Boolean {
        if (!enabled || appBars() == null || !behavior.hidden || covered()) return false
        revealUntil = now() + AppModePolicy.REVEAL_MS
        appHidden = false; behavior.reveal(); animate(false); handle(appBars() == AppBars.HIDDEN, false)
        return true
    }

    /** The edge tab: brings the bars back, or puts them away again. */
    fun toggleAppBars() {
        if (revealAppBars()) return
        revealUntil = 0L; activeUntil = 0L
        updateAppMode()
    }

    /** A different tab is shown: its page decides again, so the bar is back. */
    fun onTabShown(id: Int, url: String) {
        val moved = url != lastUrl
        lastUrl = url
        if (id != lastTab) { lastTab = id; appHidden = false; revealUntil = 0L; activeUntil = 0L; behavior.reveal()?.let { animate(false) } }
        else if (!moved) return // this runs each time the loading bar moves: the ticker does the rest
        updateAppMode() // also after going to another page in the same tab
    }

    private fun show(animated: Boolean) {
        behavior.reveal(); appHidden = false; handle(false, true)
        for (b in bars()) { b.view.animate().cancel(); b.view.visibility = View.VISIBLE; b.view.alpha = 1f; b.view.translationY = 0f }
    }

    /** In a meeting only the bar at the top leaves: the one at the bottom stays at hand. */
    private fun stays(b: Bar) = !b.onTop && appBars() != null && AppModePolicy.isMeetingSite(model.current?.url.orEmpty())

    private fun animate(hide: Boolean) {
        for (b in bars()) {
            val bar = b.view
            val away = hide && !stays(b)
            if (bar.visibility == View.GONE && away) continue
            bar.animate().cancel()
            // One that is already there is left alone, not faded in again.
            if (!away && bar.visibility == View.VISIBLE && bar.alpha == 1f && bar.translationY == 0f) continue
            val off = (if (b.onTop) -1 else 1) * bar.height.toFloat().coerceAtLeast(1f)
            if (away) bar.animate().translationY(off).alpha(0f).setDuration(180).withEndAction { if (behavior.hidden) { bar.visibility = View.GONE; bar.translationY = 0f; bar.alpha = 1f } }.start()
            else { bar.visibility = View.VISIBLE; bar.translationY = off; bar.alpha = 0f; bar.animate().translationY(0f).alpha(1f).setDuration(180).start() }
        }
    }
}
