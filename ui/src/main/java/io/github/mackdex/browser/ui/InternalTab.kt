package io.github.mackdex.browser.ui

import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import io.github.mackdex.browser.engine.CertInfo
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.InternalPage
import io.github.mackdex.browser.engine.Profiles

/**
 * A tab whose page is one of the browser's own screens (Settings, History, ...) instead of a WebView. It sits in the tab strip like
 * any other tab: it has a title, an icon, a close button and a `mackdex://` address. [onShow] runs when the tab comes to the front so the
 * page can rebuild itself in the current theme; [onDispose] runs when the tab closes.
 */
class InternalTab(
    override val id: Int, val page: InternalPage, override val view: View, override val favicon: Bitmap?,
    private val onShow: () -> Unit, private val onDispose: () -> Unit, private val onNavigateAway: (InternalTab, String) -> Unit,
) : EngineTab {
    /** The section shown, as the address fragment: `mackdex://settings#profiles`. */
    var fragment: String? = null
    override val url: String get() = fragment?.let { "${page.url}#$it" } ?: page.url
    override val title: String get() = page.title
    override val progress = 100
    override val canGoBack = false
    override val canGoForward = false
    override val desktopMode = true
    override val isErrorPage = false
    override val isPrivate = false
    override val profile = Profiles.DEFAULT
    override val userAgent = ""
    override val isSleeping = false
    override fun sleep() {}
    override fun wake() {}
    /** Typing an address in the omnibox replaces this tab with a normal tab at that address. */
    override fun loadUrl(url: String) = onNavigateAway(this, url)
    override fun loadHomePage(html: String) = onNavigateAway(this, io.github.mackdex.browser.engine.UrlPolicy.BLANK)
    override fun goBack() {}
    override fun goForward() {}
    override fun reload() = onShow()
    override fun stop() {}
    override fun setDesktopMode(enabled: Boolean) {}
    override fun setZoomPercent(percent: Int) {}
    override fun setPopupsAllowed(allowed: Boolean) {}
    override fun setThirdPartyCookies(enabled: Boolean) {}
    override fun runScript(js: String) {}
    override fun setRequestLogging(on: Boolean) {}
    override fun certificate(): CertInfo? = null
    override fun setDisableCache(on: Boolean) {}
    override fun setUserAgentOverride(ua: String?) {}
    override fun evaluate(js: String, result: (String?) -> Unit) = result(null)
    override fun find(query: String) {}
    override fun findNext(forward: Boolean) {}
    override fun clearFind() {}
    override fun postToPage(bridge: String, text: String) {}
    override fun postToPage(bridge: String, bytes: ByteArray) {}
    override fun saveState(): Bundle? = null
    override fun restoreState(state: Bundle) {}
    override fun onPause() {}
    override fun onResume() = onShow()
    override fun destroy() = onDispose()
}
