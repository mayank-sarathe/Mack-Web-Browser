package io.github.mackweb.browser.ui

import android.content.Context
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.Profiles
import io.github.mackweb.browser.engine.SiteForget
import io.github.mackweb.browser.shields.ShieldsRequestFilter

/**
 * "Forget this site" in the active profile: its web data (normal and private), history, saved site choices, open and recently
 * closed tabs. Bookmarks and downloads stay. Private tabs the lock holds out of sight are not touched.
 */
class SiteForgetter(
    private val context: Context, private val theme: ChromeTheme, private val engine: BrowserEngine, private val model: TabsModel,
    private val tabs: TabController, private val session: ProfileSession, private val sites: SiteStore,
    private val shields: ShieldsRequestFilter, private val policy: SitePolicy, private val signals: UiSignals,
) {
    fun ask(host: String) {
        if (!engine.canForgetSite) { signals.toast(SiteForget.UNSUPPORTED); return }
        val site = SiteForget.siteOf(host)
        StyledDialog.show(context, theme.kit, SiteForget.title(site), SiteForget.message(site), positive = SiteForget.CONFIRM, danger = true) { forget(site) }
    }

    private fun forget(site: String) {
        val profiles = session.profiles
        val own = if (profiles.isGuest) Profiles.PRIVATE else profiles.engineProfile()
        // Tabs first: an open page would write its cookies and storage back.
        closeTabs(site)
        var running = 0
        var domain: String? = null
        val done = { if (--running == 0) signals.toast(SiteForget.done(domain ?: site)) }
        for (p in listOf(own, tabs.privateProfile()).distinct()) {
            running++
            val deleted = engine.forgetSite(p, site, done)
            if (deleted == null) running-- else domain = deleted
        }
        // WebView knows the real boundary of the site: the rest follows what it deleted, never a wider guess.
        val gone = domain ?: run { signals.toast(SiteForget.FAILED); return }
        closeTabs(gone)
        session.store.removeHistory { SiteForget.coversUrl(gone, it) }
        // Tabs that left the site can still go Back to it: in memory and in what is saved of them.
        tabs.forgetBackHistory { t -> t.backForwardUrls().any { SiteForget.coversUrl(gone, it) } }
        tabs.states.forgetSites(profiles.suffix()) { SiteForget.coversUrl(gone, it) }
        FaviconStore.shared?.forgetSite(gone)
        tabs.closed.of(profiles.activeId).removeIf { SiteForget.coversUrl(gone, it.url) }
        model.groups.forgetSaved { SiteForget.coversUrl(gone, it) } // pages of that site a tab group kept
        sites.forget { SiteForget.covers(gone, it) }
        shields.sites.forget { SiteForget.covers(gone, it) }
        policy.forgetMediaChoices()
        signals.renderPanel(); signals.refreshToolbar(); signals.sessionChanged()
    }

    private fun closeTabs(site: String) = model.tabs.filter { SiteForget.coversUrl(site, it.url) }.forEach { tabs.closeTab(it) }
}
