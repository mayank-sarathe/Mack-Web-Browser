package io.github.mackdex.browser.engine.webview

import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.LoadError
import io.github.mackdex.browser.engine.RequestFilter
import io.github.mackdex.browser.engine.TabListener
import io.github.mackdex.browser.engine.TabRequest
import io.github.mackdex.browser.engine.UrlPolicy
import java.io.ByteArrayInputStream

internal class WebViewTab(
    override val id: Int,
    context: Context,
    request: TabRequest,
    private val listener: TabListener,
    private val desktopUa: String,
    private val filter: RequestFilter,
) : EngineTab {
    val webView = WebView(context)
    override val view: View get() = webView
    override var desktopMode: Boolean = request.desktopMode
        private set
    override var progress: Int = 0
        private set
    private var currentUrl: String = UrlPolicy.BLANK
    private var currentTitle: String = ""
    private var destroyed = false

    override val url: String get() = currentUrl
    override val title: String get() = currentTitle
    override val canGoBack: Boolean get() = webView.canGoBack()
    override val canGoForward: Boolean get() = webView.canGoForward()

    init {
        Hardening.harden(webView, request.profile)
        Hardening.applyDesktopMode(webView, desktopMode, desktopUa)
        webView.webViewClient = Client()
        webView.webChromeClient = Chrome()
        webView.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    override fun loadUrl(url: String) {
        if (UrlPolicy.isNavigable(url)) webView.loadUrl(url)
    }
    override fun goBack() = webView.goBack()
    override fun goForward() = webView.goForward()
    override fun reload() = webView.reload()
    override fun stop() = webView.stopLoading()

    override fun setDesktopMode(enabled: Boolean) {
        if (enabled == desktopMode) return
        desktopMode = enabled
        Hardening.applyDesktopMode(webView, enabled, desktopUa)
    }

    override fun saveState(): Bundle? = Bundle().also { if (webView.saveState(it) == null) return null }
    override fun restoreState(state: Bundle) { webView.restoreState(state) }
    override fun onPause() = webView.onPause()
    override fun onResume() = webView.onResume()

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.webChromeClient = null
        webView.destroy()
    }

    private fun showErrorPage(failingUrl: String?, heading: String, detail: String) {
        val safeUrl = (failingUrl ?: "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val html = """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
            <body style="font-family:sans-serif;margin:12vh 8vw;color:#1f2430;background:#f6f7fb">
            <h2>$heading</h2><p>$detail</p><p style="color:#666;word-break:break-all">$safeUrl</p></body>"""
        webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", failingUrl)
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            !UrlPolicy.isNavigable(request.url.toString()) // refuse intent:, market:, file: ... (nothing leaves the browser)

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val target = request.url.toString()
            return if (filter.shouldBlock(target, currentUrl, request.isForMainFrame))
                WebResourceResponse("text/plain", "utf-8", 204, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            else null
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            progress = 0
            url?.let { updateUrl(it) }
            listener.onProgressChanged(this@WebViewTab, 0)
            listener.onNavigationStateChanged(this@WebViewTab)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            progress = 100
            listener.onProgressChanged(this@WebViewTab, 100)
            listener.onNavigationStateChanged(this@WebViewTab)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            url?.let { updateUrl(it) }
            listener.onNavigationStateChanged(this@WebViewTab)
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel() // hard fail, no "proceed anyway"
            showErrorPage(error.url, "Connection is not private", "The site's certificate could not be verified, so MackDex Browser did not load it.")
            listener.onLoadError(this@WebViewTab, error.url, LoadError.TLS)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            val failing = request.url.toString()
            showErrorPage(failing, "Can't reach this page", error.description?.toString().orEmpty())
            listener.onLoadError(this@WebViewTab, failing, LoadError.NETWORK)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            listener.onLoadError(this@WebViewTab, currentUrl, LoadError.CRASHED)
            return true // handled: the app survives; the UI replaces this tab
        }

        private fun updateUrl(url: String) {
            if (url == currentUrl) return
            currentUrl = url
            listener.onUrlChanged(this@WebViewTab, url)
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            progress = newProgress
            listener.onProgressChanged(this@WebViewTab, newProgress)
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            currentTitle = title.orEmpty()
            listener.onTitleChanged(this@WebViewTab, currentTitle)
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture) return false
            val target = listener.onCreateTab(this@WebViewTab) as? WebViewTab ?: return false
            (resultMsg.obj as WebView.WebViewTransport).webView = target.webView
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) = listener.onCloseRequested(this@WebViewTab)

        // Baseline: pages never get camera, microphone or location. A consent UI comes with the meetings work.
        override fun onPermissionRequest(request: PermissionRequest) = request.deny()
        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
            callback.invoke(origin, false, false)
    }
}
