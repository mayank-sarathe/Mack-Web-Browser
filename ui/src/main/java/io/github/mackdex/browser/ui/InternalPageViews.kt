package io.github.mackdex.browser.ui

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import io.github.mackdex.browser.engine.InternalPage

/**
 * The content behind each `mackdex://` address. Settings and About & Support are the existing full-page views, now hosted by a tab;
 * Downloads, History and Bookmarks are the sidebar panels drawn as full pages (the sidebar stays as a quick drawer).
 */
class InternalPageViews(
    private val context: Context, private val theme: ChromeTheme, private val overlays: OverlayHost,
    private val panelPages: Map<InternalPage, Sidebar>,
) : InternalPageSource {
    private val open = HashSet<InternalPage>()

    override fun show(page: InternalPage, section: String?): View {
        open += page
        return when (page) {
            InternalPage.SETTINGS -> overlays.settings.root.also { overlays.settings.open(SettingsPage.Section.entries.firstOrNull { it.name.equals(section, true) }) }
            InternalPage.ABOUT -> overlays.about.root.also { overlays.about.open(AboutPage.Tab.entries.firstOrNull { it.name.equals(section, true) } ?: AboutPage.Tab.ABOUT) }
            else -> panelPages.getValue(page).also { it.restyle() }.root
        }
    }

    override fun dispose(page: InternalPage) {
        open -= page
        when (page) {
            InternalPage.SETTINGS -> overlays.settings.root.visibility = View.GONE
            InternalPage.ABOUT -> overlays.about.root.visibility = View.GONE
            else -> {}
        }
    }

    override fun renderOpen() { panelPages.forEach { (p, s) -> if (p in open) s.render() }; overlays.settings.refresh() }

    override fun restyle() { panelPages.forEach { (p, s) -> if (p in open) s.restyle() } }
}
