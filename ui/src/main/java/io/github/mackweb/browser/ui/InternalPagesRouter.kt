package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.InternalPage
import io.github.mackweb.browser.engine.InternalPlan
import io.github.mackweb.browser.engine.InternalRouting
import io.github.mackweb.browser.engine.TabRef
import java.util.concurrent.atomic.AtomicInteger

/** Builds the content of one internal page. Kept apart from the router so the router only decides which tab shows what. */
interface InternalPageSource {
    /** The view for [page] (created once, reused), shown now. [section] is the optional sub-page of the address. */
    fun show(page: InternalPage, section: String?): View
    /** The page's tab closed: release it so it can be shown again later. */
    fun dispose(page: InternalPage)
    /** Data changed: redraw the visible internal pages. */
    fun renderOpen()
    fun restyle()
}

/**
 * Opens Settings, About & Support, Downloads, History and Bookmarks as real tabs under `mack://` addresses. An internal tab that is
 * already open is brought to the front instead of being duplicated; otherwise a new tab opens right after the active one.
 */
class InternalPagesRouter(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val tabs: TabController,
    private val source: InternalPageSource,
) {
    private val ids = AtomicInteger(-1000)

    /** Open (or reuse) the tab for [page]. */
    fun open(page: InternalPage, section: String? = null): EngineTab? {
        val plan = InternalRouting.plan(model.tabs.map { TabRef(it.id, it.url) }, model.current?.id, page)
        return when (plan) {
            is InternalPlan.Switch -> model.byId(plan.tabId)?.also { t ->
                if (section != null) { source.show(page, section); (t as? InternalTab)?.fragment = section }
                tabs.select(t)
            }
            is InternalPlan.Open -> tabs.openTab(if (section == null) page.url else "${page.url}#$section", insertAt = plan.index)
        }
    }

    /** Called by [TabController] for a `mack://` address. */
    fun create(page: InternalPage, section: String?): EngineTab {
        val view = FrameLayout(context)
        var shown = false
        var self: InternalTab? = null
        return InternalTab(ids.decrementAndGet(), page, view, icon(page),
            onShow = {
                val content = source.show(page, self?.fragment ?: section)
                if (content.parent !== view) { (content.parent as? ViewGroup)?.removeView(content); view.removeAllViews(); view.addView(content, FrameLayout.LayoutParams(-1, -1)) }
                shown = true
                // A page that opens in a tab must not pop up the keyboard on its own (Settings focuses its search field when it builds).
                view.isFocusableInTouchMode = true; view.requestFocus()
                (context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(view.windowToken, 0)
            },
            onDispose = { if (shown) { view.removeAllViews(); source.dispose(page) } },
            onNavigateAway = { tab, url ->
                val at = model.tabs.indexOf(tab)
                // One tab for one tab, so the tab limit does not apply; and the Mack page only goes once its successor exists.
                if (tabs.openTab(url.takeIf { it != io.github.mackweb.browser.engine.UrlPolicy.BLANK }, insertAt = if (at < 0) null else at + 1, replacing = true) != null) tabs.closeTab(tab)
            }).also { it.fragment = section; self = it }
    }

    /** Closes the tab showing [page], if there is one (the page's own close button). */
    fun close(page: InternalPage) { model.tabs.firstOrNull { InternalPage.parse(it.url) == page }?.let { tabs.closeTab(it) } }

    /** Updates the `#section` of the open [page] tab; true when the address changed. */
    fun setFragment(page: InternalPage, fragment: String?): Boolean {
        val t = model.tabs.firstOrNull { InternalPage.parse(it.url) == page } as? InternalTab ?: return false
        if (t.fragment == fragment) return false
        t.fragment = fragment; return true
    }

    fun isOpen(page: InternalPage) = model.tabs.any { InternalPage.parse(it.url) == page }

    fun renderOpen() = source.renderOpen()
    fun restyle() = source.restyle()

    private fun iconName(p: InternalPage) = when (p) {
        InternalPage.SETTINGS -> "settings"; InternalPage.ABOUT -> "heart"; InternalPage.DOWNLOADS -> "download"
        InternalPage.HISTORY -> "history"; InternalPage.BOOKMARKS -> "star"; InternalPage.SHIELDS -> "shield"; InternalPage.SAVED -> "download"
    }

    /** The tab icon: the page's glyph in the accent colour, drawn once. */
    private fun icon(p: InternalPage): Bitmap {
        val s = 64
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val d = if (p == InternalPage.ABOUT) BrandIcons.heart() else Icons.get(iconName(p), theme.kit.accent)
        d.setBounds(4, 4, s - 4, s - 4); d.draw(Canvas(bmp))
        return bmp
    }
}
