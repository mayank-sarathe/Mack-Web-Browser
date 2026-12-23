package io.github.mackdex.browser.ui

import android.view.View
import io.github.mackdex.browser.engine.InternalPage
import io.github.mackdex.browser.engine.ScrollChromeBehavior
import io.github.mackdex.browser.engine.UrlPolicy

/**
 * Phone (Touch) chrome only: slides the address bar off the screen while a page is read downward and brings it back on the way up,
 * at the top or bottom of the page, and whenever it must be usable (Start Page, `mackdex://` pages, typing, find). The thresholds live in
 * [ScrollChromeBehavior]; this class only measures the page and moves the bar. [barOnTop] says which edge it leaves through.
 */
class MobileChrome(
    private val model: TabsModel, private val bar: View, private val signals: UiSignals,
    /** True while the user is typing in the omnibox or the find bar. */
    private val typing: () -> Boolean,
    private val behavior: ScrollChromeBehavior = ScrollChromeBehavior(),
) {
    var barOnTop = false
    private var enabled = false
    private var lastTab = -1
    private val settle = Runnable { feed(0f) }

    /** Touch chrome on or off; off (desktop) puts the bar back for good. */
    fun setEnabled(on: Boolean) { enabled = on; if (!on) show(false) }

    private fun pinned(): Boolean {
        val tab = model.current ?: return true
        return typing() || tab.url == UrlPolicy.BLANK || InternalPage.isInternal(tab.url) || tab.isErrorPage || tab.isSleeping
    }

    /** Vertical finger movement over the page, in px (negative = the finger moves up = the page is read downward). */
    fun onPageDrag(dy: Float) {
        if (!enabled) return
        feed(dy)
        signals.ui.removeCallbacks(settle); signals.ui.postDelayed(settle, 350)
    }

    private fun feed(dy: Float) {
        val v = model.current?.view
        val atTop = v == null || !v.canScrollVertically(-1)
        val atBottom = v != null && !v.canScrollVertically(1)
        behavior.onScroll(dy, atTop, atBottom, pinned())?.let { hide -> animate(hide) }
    }

    /** A different tab is shown: its page decides again, so the bar is back. */
    fun onTabShown(id: Int) { if (id != lastTab) { lastTab = id; behavior.reveal()?.let { animate(false) } } }

    private fun show(animated: Boolean) { behavior.reveal(); bar.animate().cancel(); bar.visibility = View.VISIBLE; bar.alpha = 1f; bar.translationY = 0f; if (!animated) return }

    private fun animate(hide: Boolean) {
        bar.animate().cancel()
        val off = (if (barOnTop) -1 else 1) * bar.height.toFloat().coerceAtLeast(1f)
        if (hide) bar.animate().translationY(off).alpha(0f).setDuration(180).withEndAction { if (behavior.hidden) { bar.visibility = View.GONE; bar.translationY = 0f; bar.alpha = 1f } }.start()
        else { bar.visibility = View.VISIBLE; bar.translationY = off; bar.alpha = 0f; bar.animate().translationY(0f).alpha(1f).setDuration(180).start() }
    }
}
