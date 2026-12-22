package io.github.mackdex.browser.engine.webview

import android.content.Context
import android.webkit.WebSettings
import androidx.webkit.WebViewCompat
import io.github.mackdex.browser.engine.BrowserEngine
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.RequestFilter
import io.github.mackdex.browser.engine.TabListener
import io.github.mackdex.browser.engine.TabRequest
import java.util.concurrent.atomic.AtomicInteger

/** [context] should be an Activity: WebView needs it for dialogs and themes. */
class WebViewEngine(
    private val context: Context,
    private val filter: RequestFilter = RequestFilter.ALLOW_ALL,
) : BrowserEngine {
    private val ids = AtomicInteger()
    private val desktopUa = Hardening.desktopUserAgent(WebSettings.getDefaultUserAgent(context))

    override val name: String = WebViewCompat.getCurrentWebViewPackage(context)
        ?.let { "System WebView ${it.versionName}" } ?: "System WebView"

    override fun createTab(request: TabRequest, listener: TabListener): EngineTab =
        WebViewTab(ids.incrementAndGet(), context, request, listener, desktopUa, filter)
}
