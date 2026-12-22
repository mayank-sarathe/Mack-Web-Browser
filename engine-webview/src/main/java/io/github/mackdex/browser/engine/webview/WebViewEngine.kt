package io.github.mackdex.browser.engine.webview

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.mackdex.browser.engine.BrowserEngine
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.PageBridge
import io.github.mackdex.browser.engine.Profiles
import io.github.mackdex.browser.engine.RequestFilter
import io.github.mackdex.browser.engine.TabListener
import io.github.mackdex.browser.engine.TabRequest
import java.util.concurrent.atomic.AtomicInteger

/** [context] should be an Activity: WebView needs it for dialogs and themes. */
class WebViewEngine(
    private val context: Context,
    private val filter: RequestFilter = RequestFilter.ALLOW_ALL,
    private val bridges: List<PageBridge> = emptyList(),
) : BrowserEngine {
    private val ids = AtomicInteger()
    private val liveTabs = java.util.Collections.newSetFromMap(java.util.WeakHashMap<WebViewTab, Boolean>())
    private val desktopUa = Hardening.desktopUserAgent(WebSettings.getDefaultUserAgent(context))

    override val name: String = WebViewCompat.getCurrentWebViewPackage(context)
        ?.let { "System WebView ${it.versionName}" } ?: "System WebView"

    override fun createTab(request: TabRequest, listener: TabListener): EngineTab =
        WebViewTab(ids.incrementAndGet(), context, request, listener, desktopUa, filter, bridges).also { liveTabs += it }

    override fun clearBrowsingData() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            val store = ProfileStore.getInstance()
            for (name in store.allProfileNames) store.getProfile(name)?.let { p ->
                p.cookieManager.removeAllCookies(null)
                p.webStorage.deleteAllData()
            }
        } else {
            CookieManager.getInstance().removeAllCookies(null)
            android.webkit.WebStorage.getInstance().deleteAllData()
        }
        liveTabs.toList().forEach { it.clearCache() }
    }

    override fun cookiesFor(url: String): String? =
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
            ProfileStore.getInstance().getProfile(Profiles.DEFAULT)?.cookieManager?.getCookie(url)
        else CookieManager.getInstance().getCookie(url)
}
