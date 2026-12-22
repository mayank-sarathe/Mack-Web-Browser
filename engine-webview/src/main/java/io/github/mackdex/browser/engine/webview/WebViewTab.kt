package io.github.mackdex.browser.engine.webview

import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.ValueCallback
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.LoadError
import io.github.mackdex.browser.engine.MediaKind
import io.github.mackdex.browser.engine.PageBridge
import io.github.mackdex.browser.engine.RequestFilter
import io.github.mackdex.browser.engine.TabListener
import io.github.mackdex.browser.engine.TabRequest
import io.github.mackdex.browser.engine.UrlPolicy
import java.io.ByteArrayInputStream
import java.net.URI

private const val TAG = "MackDexTab"
private const val DOWNGRADE_SCHEME = "mdxhttp"
private const val HOME_BASE = "https://browser.mackdex.invalid/home"

internal class WebViewTab(
    override val id: Int,
    private val ctx: Context,
    private val request: TabRequest,
    private val listener: TabListener,
    private val desktopUa: String,
    private val filter: RequestFilter,
    private val bridges: List<PageBridge>,
) : EngineTab {
    var webView = WebView(ctx)
        private set
    override val view: View get() = webView
    override var desktopMode: Boolean = request.desktopMode
        private set
    override var progress: Int = 0
        private set
    private var currentUrl: String = UrlPolicy.BLANK
    private var currentTitle: String = ""
    override var favicon: Bitmap? = null
        private set
    private var destroyed = false
    private var errorUrl: String? = null
    private var downgradeOffer: String? = null
    private var lastUpgradeFrom = ""
    private var lastUpgradeTo = ""
    private val replyProxies = HashMap<String, JavaScriptReplyProxy>()

    override val url: String get() = currentUrl
    override val title: String get() = currentTitle
    override val canGoBack: Boolean get() = webView.canGoBack()
    override val canGoForward: Boolean get() = webView.canGoForward()
    override val isErrorPage: Boolean get() = errorUrl != null
    override val isPrivate: Boolean = request.isPrivate
    private var popupsAllowed = request.popupsAllowed
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    init { setup() }

    private fun setup() {
        Hardening.harden(webView, request.profile)
        Hardening.applyDesktopMode(webView, desktopMode, desktopUa)
        webView.settings.textZoom = request.zoomPercent
        webView.settings.setGeolocationEnabled(true) // pages still get nothing unless the chrome says yes (onGeolocationRequest)
        webView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES // Android Autofill framework hook (password managers)
        setThirdPartyCookies(!request.blockThirdPartyCookies)
        webView.webViewClient = Client()
        webView.webChromeClient = Chrome()
        webView.setDownloadListener { u, ua, cd, mime, len -> listener.onDownloadRequested(this, u, ua, cd, mime, len) }
        webView.setFindListener { active, total, done -> if (done) listener.onFindResult(this, if (total == 0) 0 else active + 1, total) }
        webView.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) WebSettingsCompat.setSafeBrowsingEnabled(webView.settings, true)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(webView, GPC_JS, setOf("*")) // Global Privacy Control for scripts
        bridges.forEach { installBridge(it) }
    }

    private fun installBridge(b: PageBridge) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        try {
            WebViewCompat.addWebMessageListener(webView, b.name, b.allowedOrigins) { _, message, sourceOrigin, isMainFrame, reply ->
                if (!isMainFrame) return@addWebMessageListener
                val origin = sourceOrigin.toString().trimEnd('/')
                if (!b.acceptOrigin(origin)) return@addWebMessageListener
                if (message.type != WebMessageCompat.TYPE_STRING) return@addWebMessageListener
                replyProxies[b.name] = reply
                listener.onPageMessage(this, b.name, origin, message.data.orEmpty())
            }
            val script = b.documentStartScript
            if (script != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                WebViewCompat.addDocumentStartJavaScript(webView, script, b.allowedOrigins)
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Bridge ${b.name} rejected: ${e.message}") // bad origin rule: the feature is off, the browser still runs
        }
    }

    override fun postToPage(bridge: String, text: String) {
        try { replyProxies[bridge]?.postMessage(text) } catch (e: Exception) { Log.w(TAG, "postToPage(text) failed: ${e.message}") }
    }

    override fun postToPage(bridge: String, bytes: ByteArray) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER)) return
        try { replyProxies[bridge]?.postMessage(bytes) } catch (e: Exception) { Log.w(TAG, "postToPage(bytes) failed: ${e.message}") }
    }

    override fun loadUrl(url: String) {
        if (!UrlPolicy.isNavigable(url)) return
        webView.loadUrl(upgrade(filter.rewriteNavigation(url)), mapOf("Sec-GPC" to "1")) // GPC header on the main request
    }

    override fun setPopupsAllowed(allowed: Boolean) { popupsAllowed = allowed }

    override fun setThirdPartyCookies(enabled: Boolean) { CookieManager.getInstance().setAcceptThirdPartyCookies(webView, enabled) }

    override fun runScript(js: String) { if (!destroyed && !isSleeping) webView.evaluateJavascript(js, null) }

    override fun loadHomePage(html: String) {
        errorUrl = null
        webView.loadDataWithBaseURL(HOME_BASE, html, "text/html", "utf-8", HOME_BASE)
        currentUrl = UrlPolicy.BLANK
        currentTitle = "Meetings home"
        listener.onUrlChanged(this, currentUrl)
        listener.onTitleChanged(this, currentTitle)
    }

    private fun upgrade(url: String): String {
        val https = UrlPolicy.upgradeToHttps(url)
        if (https != url) { lastUpgradeFrom = url; lastUpgradeTo = https; listener.onHttpsUpgrade(this, url, https) }
        return https
    }

    private fun openDowngrade(link: String) {
        val wanted = try { java.net.URLDecoder.decode(link.substring(DOWNGRADE_SCHEME.length + 1), "UTF-8") } catch (_: Exception) { return }
        if (wanted == downgradeOffer && UrlPolicy.isNavigable(wanted)) { downgradeOffer = null; webView.loadUrl(wanted) }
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

    override fun setZoomPercent(percent: Int) { webView.settings.textZoom = percent.coerceIn(50, 200) }

    override fun find(query: String) { if (query.isEmpty()) webView.clearMatches() else webView.findAllAsync(query) }
    override fun findNext(forward: Boolean) = webView.findNext(forward)
    override fun clearFind() = webView.clearMatches()

    override fun saveState(): Bundle? = Bundle().also { if (webView.saveState(it) == null) return null }
    override fun restoreState(state: Bundle) { webView.restoreState(state) }
    override fun onPause() { if (!isSleeping) webView.onPause() }
    override fun onResume() { if (!isSleeping) webView.onResume() }

    fun clearCache() { if (!destroyed) webView.clearCache(true) }

    override var isSleeping: Boolean = false
        private set
    private var sleepState: Bundle? = null

    /** Frees the WebView (renderer, memory) but keeps URL, title and back/forward state. [wake] brings it back. */
    override fun sleep() {
        if (destroyed || isSleeping) return
        val b = Bundle(); webView.saveState(b); sleepState = b
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading(); webView.webChromeClient = null; webView.destroy()
        isSleeping = true
    }

    override fun wake() {
        if (destroyed || !isSleeping) return
        webView = WebView(ctx)
        replyProxies.clear()
        setup()
        isSleeping = false
        val st = sleepState; sleepState = null
        if (st != null && webView.restoreState(st) != null) return
        if (currentUrl != UrlPolicy.BLANK) webView.loadUrl(currentUrl)
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        if (isSleeping) return
        if (isPrivate) { webView.clearCache(true); webView.clearHistory(); webView.clearFormData() }
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.webChromeClient = null
        webView.destroy()
    }

    private fun esc(v: String) = v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun showErrorPage(failingUrl: String?, heading: String, detail: String) {
        downgradeOffer = null
        var offer = ""
        if (failingUrl != null && failingUrl.startsWith("https://", true) && failingUrl == lastUpgradeTo) {
            downgradeOffer = lastUpgradeFrom
            offer = """<p><a href="$DOWNGRADE_SCHEME:${esc(java.net.URLEncoder.encode(lastUpgradeFrom, "UTF-8"))}">Open the http version (not secure)</a></p>"""
        }
        val retry = if (failingUrl != null && UrlPolicy.isNavigable(failingUrl)) """<p><a href="${esc(failingUrl)}">Try again</a></p>""" else ""
        val html = """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>${esc(heading)}</title><body style="font-family:sans-serif;margin:12vh 8vw;color:#1f2430;background:#f6f7fb">
            <h2>${esc(heading)}</h2><p>${esc(detail)}</p>$retry$offer<p style="color:#666;word-break:break-all">${esc(failingUrl ?: "")}</p></body>"""
        errorUrl = failingUrl
        webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", failingUrl)
        if (failingUrl != null) { currentUrl = failingUrl; currentTitle = heading; listener.onUrlChanged(this, failingUrl); listener.onTitleChanged(this, heading) }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val target = request.url.toString()
            if (target.startsWith("$DOWNGRADE_SCHEME:", true)) { openDowngrade(target); return true }
            if (!UrlPolicy.isNavigable(target)) return true // refuse intent:, market:, file: ... (nothing leaves the browser)
            if (request.isForMainFrame) {
                val clean = UrlPolicy.upgradeToHttps(filter.rewriteNavigation(target))
                if (clean != target) { view.post { loadUrl(target) }; return true }
            }
            return false
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val target = request.url.toString()
            return if (filter.shouldBlock(id, target, currentUrl, request.isForMainFrame))
                WebResourceResponse("text/plain", "utf-8", 204, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            else null
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            progress = 0
            replyProxies.clear() // proxies belong to the previous page
            this@WebViewTab.favicon = null; filter.onNavigation(id, url.orEmpty())
            if (url != null && !url.startsWith(HOME_BASE) && currentTitle.isNotEmpty()) { currentTitle = ""; listener.onTitleChanged(this@WebViewTab, "") } // no stale title from the previous page
            url?.let { updateUrl(it) }
            listener.onPageStarted(this@WebViewTab, url.orEmpty())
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
            if (url.startsWith("data:")) return // error pages are data loads; keep showing the failing address
            if (url.startsWith(HOME_BASE)) { if (currentUrl != UrlPolicy.BLANK) { currentUrl = UrlPolicy.BLANK; listener.onUrlChanged(this@WebViewTab, currentUrl) }; return }
            if (url == UrlPolicy.BLANK && errorUrl != null) return
            if (url != errorUrl) errorUrl = null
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

        override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
            favicon = icon
            listener.onFaviconChanged(this@WebViewTab)
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            currentTitle = title.orEmpty()
            listener.onTitleChanged(this@WebViewTab, currentTitle)
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture && !popupsAllowed) { listener.onPopupBlocked(this@WebViewTab); return false }
            val target = listener.onCreateTab(this@WebViewTab) as? WebViewTab ?: return false
            (resultMsg.obj as WebView.WebViewTransport).webView = target.webView
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) = listener.onCloseRequested(this@WebViewTab)

        override fun onPermissionRequest(request: PermissionRequest) {
            val origin = request.origin.toString().trimEnd('/')
            val host = try { URI(origin).host.orEmpty() } catch (_: Exception) { "" }
            val trusted = UrlPolicy.isSecure(origin) || (origin.startsWith("http://") && UrlPolicy.isLoopback(host))
            val wanted = HashSet<MediaKind>()
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in request.resources) wanted += MediaKind.CAMERA
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources) wanted += MediaKind.MICROPHONE
            if (!trusted || wanted.isEmpty()) { request.deny(); return }
            listener.onMediaPermissionRequest(this@WebViewTab, origin, wanted) { allowed ->
                val grant = ArrayList<String>()
                if (MediaKind.CAMERA in allowed) grant += PermissionRequest.RESOURCE_VIDEO_CAPTURE
                if (MediaKind.MICROPHONE in allowed) grant += PermissionRequest.RESOURCE_AUDIO_CAPTURE
                if (grant.isEmpty()) request.deny() else request.grant(grant.toTypedArray())
            }
        }

        // Location only after the chrome says yes (per-site setting, secure origins only); never remembered by the engine.
        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            val clean = origin.trimEnd('/')
            val h = try { URI(clean).host.orEmpty() } catch (_: Exception) { "" }
            if (!(UrlPolicy.isSecure(clean) || (clean.startsWith("http://") && UrlPolicy.isLoopback(h)))) { callback.invoke(origin, false, false); return }
            listener.onGeolocationRequest(this@WebViewTab, clean) { allow -> callback.invoke(origin, allow, false) }
        }

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            val multiple = params.mode == FileChooserParams.MODE_OPEN_MULTIPLE
            listener.onFileChooser(this@WebViewTab, params.acceptTypes.filter { it.isNotBlank() }, multiple) { uris ->
                callback.onReceiveValue(uris?.map { Uri.parse(it) }?.toTypedArray())
            }
            return true
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            customViewCallback?.onCustomViewHidden()
            customViewCallback = callback
            listener.onShowCustomView(this@WebViewTab, view) { customViewCallback?.onCustomViewHidden(); customViewCallback = null }
        }

        override fun onHideCustomView() {
            customViewCallback = null
            listener.onHideCustomView(this@WebViewTab)
        }
    }
}

private const val GPC_JS = "try{Object.defineProperty(Navigator.prototype,'globalPrivacyControl',{get:function(){return true},configurable:true})}catch(e){}"
