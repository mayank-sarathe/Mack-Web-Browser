package io.github.mackweb.browser.engine.webview

import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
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
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewFeature
import io.github.mackweb.browser.engine.FrameAudio
import io.github.mackweb.browser.engine.CrashLog
import io.github.mackweb.browser.engine.DevCapture
import io.github.mackweb.browser.engine.DialogLimit
import io.github.mackweb.browser.engine.ExternalLinks
import io.github.mackweb.browser.engine.HttpsOnly
import io.github.mackweb.browser.engine.PageGuard
import io.github.mackweb.browser.engine.StartPageAssets
import io.github.mackweb.browser.engine.WarningLinks
import io.github.mackweb.browser.engine.SecurityIssue
import io.github.mackweb.browser.engine.SslExceptionStore
import io.github.mackweb.browser.engine.SslKind
import io.github.mackweb.browser.engine.SslPolicy
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.HttpAuthPolicy
import io.github.mackweb.browser.engine.LoadError
import io.github.mackweb.browser.engine.MediaKind
import io.github.mackweb.browser.engine.PageBridge
import io.github.mackweb.browser.engine.RequestFilter
import io.github.mackweb.browser.engine.TabListener
import io.github.mackweb.browser.engine.TabRequest
import io.github.mackweb.browser.engine.UrlPolicy
import java.io.ByteArrayInputStream
import java.net.URI

private const val TAG = "MackDexTab"
private const val DOWNGRADE_SCHEME = "mdxhttp"
private const val ALWAYS_SCHEME = "mdxhttpalways"
private const val BACK_SCHEME = "mdxback"
private const val HOME_BASE = "https://browser.mackdex.invalid/home"
/** The bundled Material You start page is served by [WebViewAssetLoader] from the app's assets, never from `file://`. */
private const val MY_HOME_PREFIX = StartPageAssets.PREFIX
private fun isScriptLink(url: String) = url.startsWith("https://", true) && url.substringBefore('#').substringBefore('?').endsWith(".user.js", true)
private fun isHomeUrl(url: String) = url.startsWith(HOME_BASE) || url.startsWith(MY_HOME_PREFIX)

private fun refused(status: Int, reason: String) = WebResourceResponse("text/plain", "utf-8", status, reason, emptyMap(), ByteArrayInputStream(ByteArray(0)))

/**
 * What a blocked request gets: the list's stand-in body when a `$redirect` rule matched, else an empty 204. Same thread as `shouldBlock`.
 * Both carry [io.github.mackweb.browser.engine.BlockedAnswer]'s headers, so the page's own fetch succeeds instead of failing.
 */
internal fun blockedResponse(filter: RequestFilter, tabId: Int, request: WebResourceRequest): WebResourceResponse {
    val headers = io.github.mackweb.browser.engine.BlockedAnswer.headers(request.method, request.requestHeaders)
    val r = filter.replacementFor(tabId, request.url.toString())
        ?: return WebResourceResponse("text/plain", "utf-8", 204, "Blocked", headers, ByteArrayInputStream(ByteArray(0)))
    return WebResourceResponse(r.mime, if (r.mime.startsWith("text/") || r.mime.contains("javascript") || r.mime.contains("json")) "utf-8" else null, 200, "OK",
        headers, ByteArrayInputStream(r.bytes))
}

internal class WebViewTab(
    override val id: Int,
    private val ctx: Context,
    private val request: TabRequest,
    private val listener: TabListener,
    private val desktopUa: String,
    private val mobileUa: String,
    private val filter: RequestFilter,
    private val bridges: List<PageBridge>,
    /** The developer tools' capture, installed only while they are open ([setRequestLogging]). */
    private val devScripts: List<String> = emptyList(),
    private val ssl: SslExceptionStore = SslExceptionStore(),
    /** A pre-built, profile-bound WebView from the warm slot, or null. */
    warm: WebView? = null,
    private val dataSaver: () -> Boolean = { false },
    private val gpcEverywhere: Boolean = false,
    private val pageScripts: () -> io.github.mackweb.browser.engine.PageScripts? = { null },
    /** The page process died: the engine drops what else was on it. */
    private val onRendererGone: () -> Unit = {},
    /** Made as a sleeping tab: no WebView until [wake]. */
    startAsleep: Boolean = false,
    /** A sleeping tab was given its WebView and is about to load: what the engine does once per profile is done now. */
    private val onAwake: () -> Unit = {},
) : EngineTab {
    /** Null while the tab sleeps. Declared before the init block, like everything [setup] touches. */
    @Volatile private var web: WebView? = if (startAsleep) null else warm ?: ShareAwareWebView(ctx)
    /** What [view] is while there is no WebView, so that its visibility can still be set. */
    private val placeholder by lazy { View(ctx) }
    override val view: View get() = web ?: placeholder
    override var isSleeping: Boolean = startAsleep
        private set
    override var desktopMode: Boolean = request.desktopMode
        private set
    override var progress: Int = 0
        private set
    private var currentUrl: String = UrlPolicy.BLANK
    /** URL of the latest main-frame request; the source page for sub-resource filtering. */
    @Volatile private var loadingUrl: String? = null
    private var currentTitle: String = ""
    /** The latest main-frame request, redirects included: only its host may ask for a sign-in. */
    @Volatile private var authPage: String? = null
    private val auth = HttpAuthPolicy.PageLoad()
    override var favicon: Bitmap? = null
        private set
    private var destroyed = false
    @Volatile private var errorUrl: String? = null
    /** Secret of the warning page now shown; its links carry it. */
    private var errorToken: String? = null
    /** The address of the warning page is being asked for over the network again. */
    @Volatile private var retrying = false
    /** The navigation under way was started by the page, not by the app. */
    private var pageChain = false
    /** The tab whose page opened this one as a new window, and whether a tap did it. */
    private var openedBy: WebViewTab? = null
    private var openedByGesture = false
    /** Where a load goes that arrives after this tab, an empty new window, has closed itself. */
    private var loadsGoTo: WebViewTab? = null
    /** A web page has started to load here. */
    @Volatile private var committedPage = false
    private val askGate = ExternalLinks.AskGate()
    private val dialogs = DialogLimit()
    private var jsDialog: android.app.AlertDialog? = null
    // These are set by setup(), so they must be declared before the init block: a later initialiser would overwrite them.
    private var captureHandlers: List<androidx.webkit.ScriptHandler> = emptyList()
    private var fingerprintHandler: androidx.webkit.ScriptHandler? = null
    private var fingerprintText = ""
    private var forceZoom = request.forceZoom
    private var forceZoomHandler: androidx.webkit.ScriptHandler? = null
    private var dataSaverScript: androidx.webkit.ScriptHandler? = null
    private val frameAudio = FrameAudioBridge()
    private var sentDesktop: Boolean? = null
    /** The browser's zoom for this tab. The text is drawn at this times Android's font size ([TextZoom]). */
    private var zoomPercent = request.zoomPercent
    private val scriptletKey = WarningLinks.newToken()
    /** A POST on its way, so a certificate error where it was redirected to still shows the warning. */
    private val sentForm = io.github.mackweb.browser.engine.SentForm(android.os.SystemClock::elapsedRealtime)
    /** Made up for each tab, so that no page can tell Mack by this name. */
    private val scriptletBridgeName = "_" + WarningLinks.newToken()
    private var issue: SecurityIssue? = null
    private var downgradeOffer: String? = null
    /** The https address of the last host typed without a scheme. */
    private var typedHost: String? = null
    private val httpsOnly = io.github.mackweb.browser.engine.HttpsOnlyTab()
    private val alwaysHttp: (String) -> Boolean = { listener.allowsHttp(this, it) }
    /** True when the profile itself puts Sec-GPC on every request. */
    private var profileAddsGpc = false
    private var lastUpgradeFrom = ""
    private var lastUpgradeTo = ""
    private val replyProxies = HashMap<String, JavaScriptReplyProxy>()

    override val url: String get() = currentUrl
    override val title: String get() = currentTitle
    override val canGoBack: Boolean get() = if (web == null || destroyed) navBack else backSteps() > 0
    // The start page does not count: a PDF address typed on it takes its place.
    override val hasOwnPage: Boolean get() = destroyed || web.let { w ->
        w == null || w.copyBackForwardList().currentItem?.url.let { it != null && it != UrlPolicy.BLANK && !isHomeUrl(it) }
    }
    override val canGoForward: Boolean get() = web?.takeUnless { destroyed }?.canGoForward() ?: navForward
    override val isErrorPage: Boolean get() = errorUrl != null
    override val securityIssue: SecurityIssue? get() = issue
    override fun proceedAnyway() {
        val webView = web ?: return
        pageChain = false
        val i = issue ?: return
        if (i.kind != SslKind.CERT) return // a blocked protocol cannot be bypassed over HTTPS
        ssl.allow(i.host)
        webView.loadUrl(i.failingUrl)
    }
    override fun tryHttp() {
        val webView = web ?: return
        pageChain = false
        val u = issue?.httpUrl ?: return
        downgradeOffer = null
        httpsOnly.allowOnce(u)
        webView.loadUrl(u)
    }
    override fun revokeSslException() {
        val webView = web ?: return
        val i = issue ?: return
        ssl.revoke(i.host, i.copy(bypassed = false))
        issue = null
        webView.clearCache(true) // a cached copy would be shown without any certificate check
        webView.clearSslPreferences() // Chromium remembers a "proceed" per WebView; forget it so the certificate is checked again
        // Leave the bypassed page first, then clear again and load: a reload of the page that was opened with the exception can reuse its accepted certificate.
        webView.loadUrl("about:blank")
        // A connection that was opened with the exception stays in Chromium's pool and is reused without checking the certificate again, so the warning would never come
        // back. Changing the proxy config and changing it back makes the network stack drop its pooled connections.
        flushPooledConnections {
            webView.postDelayed({ if (!destroyed && web === webView) { webView.clearSslPreferences(); webView.loadUrl(i.failingUrl) } }, 200) // the certificate is checked again, so the error page comes back
        }
    }
    /** Changes the proxy override and back; [ProxyApplier] puts the user's own proxy back, and never lets it lapse to direct. */
    private fun flushPooledConnections(then: () -> Unit) = ProxyApplier.flush(then)
    override val isPrivate: Boolean = request.isPrivate
    override val profile: String get() = request.profile
    override val userAgent: String get() = web?.settings?.userAgentString.orEmpty()
    // Back/forward as the user sees it. A load error replaces its page with an error entry that repeats the failed URL, so Back skips those twins.
    private var navBack = false
    private var navForward = false
    private fun backSteps(): Int {
        val webView = web
        if (webView == null || destroyed) return if (navBack) 1 else 0
        val l = webView.copyBackForwardList(); val i = l.currentIndex
        var s = 1
        while (i - s >= 0 && errorUrl != null && l.getItemAtIndex(i - s).url == errorUrl) s++
        return if (i - s >= 0) s else 0
    }
    private fun updateNav() {
        val webView = web ?: return // a sleeping tab keeps what it had
        navBack = backSteps() > 0
        navForward = !destroyed && webView.canGoForward()
    }
    private var popupsAllowed = request.popupsAllowed
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    /** The network log costs a callback per request, so the engine only reports while developer tools are open. */
    @Volatile private var logRequests = false
    override fun setRequestLogging(on: Boolean) { logRequests = on; applyCapture() }

    /** Keeps the developer tools' document-start capture in step with [logRequests]: no page carries it while the tools are closed. */
    private fun applyCapture() {
        val webView = web ?: return
        if (destroyed || !docStart) return
        if (logRequests) {
            if (captureHandlers.isEmpty()) captureHandlers = devScripts.map { WebViewCompat.addDocumentStartJavaScript(webView, DevCapture.guarded(it), setOf("*")) }
        } else if (captureHandlers.isNotEmpty()) {
            captureHandlers.forEach { it.remove() }
            captureHandlers = emptyList()
            webView.evaluateJavascript("window.__mdx&&window.__mdx.net&&(window.__mdx.net.length=0)", null) // what it had kept goes too
        }
    }

    override fun certificate(): io.github.mackweb.browser.engine.CertInfo? {
        val c = web?.certificate ?: return null
        return io.github.mackweb.browser.engine.CertInfo(c.issuedTo?.cName ?: c.issuedTo?.dName.orEmpty(), c.issuedBy?.cName ?: c.issuedBy?.dName.orEmpty(), c.validNotBeforeDate?.time ?: 0L, c.validNotAfterDate?.time ?: 0L)
    }

    override fun setDisableCache(on: Boolean) { web?.settings?.cacheMode = if (on) android.webkit.WebSettings.LOAD_NO_CACHE else android.webkit.WebSettings.LOAD_DEFAULT }

    /** Device mode's own user agent is in place: the tab's rules leave it alone until it is lifted. */
    private var uaOverridden = false

    override fun setUserAgentOverride(ua: String?) {
        val webView = web ?: return
        uaOverridden = ua != null
        if (ua != null) { webView.settings.userAgentString = ua; return }
        sentDesktop = null; applyUserAgentFor(currentUrl) // back to the tab's own rule, for the page it is on now
    }

    private fun kindOf(r: WebResourceRequest): String {
        if (r.isForMainFrame) return "document"
        val a = r.requestHeaders["Accept"].orEmpty()
        val ext = r.url.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()
        return when {
            ext in setOf("js", "mjs") -> "script"; ext == "css" -> "style"
            ext in setOf("png", "jpg", "jpeg", "gif", "webp", "svg", "ico", "avif") || a.startsWith("image/") -> "image"
            ext in setOf("woff", "woff2", "ttf", "otf") -> "font"
            ext in setOf("mp4", "webm", "mp3", "m3u8", "ogg") -> "media"
            a.contains("json") || ext == "json" -> "xhr"
            else -> "other"
        }
    }

    // ---- userscripts (declared before init: setup() installs them) ----
    private var userScripts: io.github.mackweb.browser.engine.PageScripts.Tab? = null
    private var scriptHandlers: List<androidx.webkit.ScriptHandler> = emptyList()
    private val scriptBridge = io.github.mackweb.browser.engine.PageScripts.BRIDGE
    override val runsUserscripts: Boolean get() = userScripts != null && docStart

    /** The one method userscripts call. It answers by return value only, and only to a caller that knows a script's token. */
    private inner class UserScriptBridge(private val scripts: io.github.mackweb.browser.engine.PageScripts.Tab) {
        @android.webkit.JavascriptInterface fun c(token: String?, op: String?, a: String?, b: String?): String =
            if (destroyed) "" else try { scripts.call(token.orEmpty(), op.orEmpty(), a.orEmpty(), b.orEmpty()) } catch (e: Exception) { Log.w(TAG, "userscript call failed: ${e.javaClass.simpleName}"); "" }
    }

    private val scriptActions = object : io.github.mackweb.browser.engine.PageScripts.Actions {
        override fun openTab(url: String, active: Boolean) { web?.post { if (!destroyed) listener.onScriptOpenTab(this@WebViewTab, url, active) } }
        override fun copy(scriptName: String, text: String) { web?.post { if (!destroyed) listener.onScriptCopy(this@WebViewTab, scriptName, text) } }
    }

    init { setup() } // does nothing for a tab made asleep

    private fun setup() {
        val webView = web ?: return
        Hardening.harden(webView, request.profile)
        (webView as? ShareAwareWebView)?.noLearning = request.isPrivate
        profileAddsGpc = Hardening.gpcOnProfile(webView, gpcEverywhere)
        sentDesktop = desktopMode; uaOverridden = false // a new WebView has no device-mode user agent
        Hardening.applyDesktopMode(webView, desktopMode, desktopUa, mobileUa)
        applyTextZoom()
        webView.settings.setGeolocationEnabled(true) // pages still get nothing unless the chrome says yes (onGeolocationRequest)
        webView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES // Android Autofill framework hook (password managers)
        setThirdPartyCookies(!request.blockThirdPartyCookies)
        installContextMenu()
        webView.webViewClient = Client()
        webView.webChromeClient = Chrome()
        webView.setDownloadListener { u, ua, cd, mime, len -> sentForm.ended(); listener.onDownloadRequested(this, u, ua, cd, mime, len) }
        webView.setFindListener { active, total, done -> if (done) listener.onFindResult(this, if (total == 0) 0 else active + 1, total) }
        webView.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) WebSettingsCompat.setSafeBrowsingEnabled(webView.settings, true)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(webView, GPC_JS + io.github.mackweb.browser.engine.GeoScript.JS + DL_JS, setOf("*")) // Global Privacy Control, and full-accuracy location requests
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(webView, io.github.mackweb.browser.engine.MeetSpeechShim.JS, io.github.mackweb.browser.engine.MeetSpeechShim.ORIGIN_RULES) // Meet only: no Web Speech API, so no on-device speech Mojo kill
        if (docStart) WebViewCompat.addDocumentStartJavaScript(webView, io.github.mackweb.browser.engine.UnsentInput.MARK, setOf("*")) // asked before the tab sleeps
        captureHandlers = emptyList(); applyCapture()
        installScriptlets()
        fingerprintHandler = null; fingerprintText = "" // a new WebView has no script
        dataSaverScript = null
        applyFingerprint()
        forceZoomHandler = null; applyForceZoom()
        scriptHandlers = emptyList(); installUserScripts() // a new WebView has none of the old handlers
        bridges.forEach { installBridge(it) }
        frameAudio.install(webView)
        applyDataSaver(dataSaver())
    }

    /** Last scriptlet text handed to a page and the address it was for, kept for the CSP fallback below. */
    @Volatile private var lastScriptlets: Pair<String, String>? = null
    private val lateScriptlets = LateScriptlets({ Thread(it, "mdx-scriptlets").start() }, { work -> web?.post(work) })
    private val docStart get() = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    /**
     * The page-side handle to [filter]'s scriptlets. `addJavascriptInterface` shows it to every frame, so it answers only to a caller
     * with [scriptletKey]. Only the bootstrap below has it: it is written into that script's own closure and used before any page
     * script runs, and in the main frame only, so no page can name an address of its choosing.
     */
    private inner class ScriptletBridge {
        @android.webkit.JavascriptInterface fun s(key: String?, u: String?): String {
            val url = u.orEmpty()
            if (key != scriptletKey || url.length > 2048 || destroyed) return ""
            val code = try { filter.scriptletsFor(url) } catch (_: Throwable) { "" }
            lastScriptlets = url to code
            return code
        }
        /** The page's CSP refused eval: run the same script through the embedder instead (a little later, but still ahead of deferred scripts). */
        @android.webkit.JavascriptInterface fun f(key: String?) {
            if (key != scriptletKey || destroyed) return
            val (url, c) = lastScriptlets ?: return
            if (c.isEmpty()) return
            Log.i("MdxShields", "scriptlet eval refused by the page's CSP; running through the embedder (${c.length} chars)")
            web?.post { if (!destroyed) web?.evaluateJavascript(PageGuard.forPage(url, c), null) }
        }
    }

    /**
     * Scriptlets (set-constant, json-prune, abort-on-property-read ...) must run before the page's own scripts. A document-start script,
     * that itself refuses anything but http(s) pages (never the bundled Start Page host, `file:`, `data:` or `about:`), asks the bridge for the script that applies to
     * this page's URL and runs it in the main frame. WebViews without DOCUMENT_START_SCRIPT get the same script from onPageStarted instead.
     */
    private fun installScriptlets() {
        val webView = web ?: return
        if (!docStart) return
        webView.addJavascriptInterface(ScriptletBridge(), scriptletBridgeName)
        WebViewCompat.addDocumentStartJavaScript(webView, SCRIPTLET_BOOTSTRAP.replace("BRIDGE", scriptletBridgeName).replace("KEY", scriptletKey), setOf("*")) // the API takes no scheme wildcards; the bootstrap itself refuses everything but http(s) and the bundled-asset host
    }

    /** Keeps the fingerprinting-protection script of this tab in step with the switches, for the documents that load from now on. */
    private fun applyFingerprint() {
        val webView = web ?: return
        if (destroyed || !docStart) return
        val js = filter.fingerprintScript(isPrivate)
        if (js == fingerprintText) return
        fingerprintHandler?.remove()
        fingerprintHandler = if (js.isEmpty()) null else WebViewCompat.addDocumentStartJavaScript(webView, js, setOf("*"))
        fingerprintText = js
    }

    /** Adds or removes [io.github.mackweb.browser.engine.ForceZoom] for the documents that load from now on. */
    private fun applyForceZoom() {
        val webView = web ?: return
        if (destroyed || !docStart) return // without document-start support it runs after the load (onPageFinished)
        if (forceZoom) { if (forceZoomHandler == null) forceZoomHandler = WebViewCompat.addDocumentStartJavaScript(webView, io.github.mackweb.browser.engine.ForceZoom.SCRIPT, setOf("*")) }
        else { forceZoomHandler?.remove(); forceZoomHandler = null }
    }

    override fun setForceZoom(on: Boolean) {
        if (forceZoom == on) return // told again (a tab back from the private-tab lock): the open page is not changed twice
        forceZoom = on
        val webView = web ?: return // a sleeping tab takes it when it wakes
        if (destroyed) return
        applyForceZoom()
        if (on) webView.evaluateJavascript(io.github.mackweb.browser.engine.ForceZoom.SCRIPT, null) // the page already open, without reloading it
    }

    /** (Re)installs the userscripts for pages this tab loads next. Without document-start support the UI runs them after the load instead. */
    fun installUserScripts() {
        val webView = web ?: return
        if (destroyed || !docStart) return
        val host = pageScripts() ?: return
        val tab = userScripts ?: host.forTab(isPrivate, scriptActions).also { userScripts = it }
        scriptHandlers.forEach { it.remove() }
        val sources = tab.sources(scriptBridge)
        if (sources.isNotEmpty()) webView.addJavascriptInterface(UserScriptBridge(tab), scriptBridge) // a tab without scripts gives pages nothing
        else webView.removeJavascriptInterface(scriptBridge)
        scriptHandlers = sources.map { WebViewCompat.addDocumentStartJavaScript(webView, it, setOf("*")) }
    }

    /** Installs (or removes) the Data Saver document-start script for pages this tab loads next. */
    fun applyDataSaver(on: Boolean) {
        val webView = web ?: return
        if (destroyed) return
        dataSaverScript?.remove(); dataSaverScript = null
        if (on && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            dataSaverScript = WebViewCompat.addDocumentStartJavaScript(webView, io.github.mackweb.browser.engine.DataSaver.script(true), setOf("*"))
    }

    private val gate = io.github.mackweb.browser.engine.Preconnect.Gate()

    /** Warms [origin] by adding a preconnect hint, but only into the bundled Start Page: a page of another site never gets elements added by the browser. */
    override fun preconnect(origin: String) {
        val webView = web ?: return
        if (destroyed || !ProxyApplier.ready) return
        val o = io.github.mackweb.browser.engine.Preconnect.originOf(origin) ?: return
        if (!isHomeUrl(currentUrl) && currentUrl != UrlPolicy.BLANK) return
        // With a proxy on, a dns-prefetch hint would still look the name up on this device.
        if (io.github.mackweb.browser.engine.NetRoute.proxied(java.net.URL(o).host)) return
        if (!gate.allow(o, android.os.SystemClock.uptimeMillis())) return
        val perf = "MdxPerf"
        if (Log.isLoggable(perf, Log.DEBUG)) Log.d(perf, "preconnect $o") // which tile was touched is browsing data: never logged by default
        // The page may have changed by the time this runs: still only into a Start Page.
        webView.evaluateJavascript("if(location.protocol==='about:'||location.hostname==='${StartPageAssets.HOST}'||location.hostname==='browser.mackdex.invalid'){\n${io.github.mackweb.browser.engine.Preconnect.script(o)}\n}", null)
    }

    private fun installBridge(b: PageBridge) {
        val webView = web ?: return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        try {
            WebViewCompat.addWebMessageListener(webView, b.name, b.allowedOrigins) { _, message, sourceOrigin, isMainFrame, reply ->
                val origin = sourceOrigin.toString().trimEnd('/')
                if (!b.acceptOrigin(origin)) return@addWebMessageListener
                if (message.type != WebMessageCompat.TYPE_STRING) return@addWebMessageListener
                if (!isMainFrame && !b.acceptFromFrame(message.data.orEmpty())) return@addWebMessageListener
                if (isMainFrame) replyProxies[b.name] = reply // replies go to the top page only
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

    /** `Sec-GPC` for a load Mack starts itself: left out when the profile already adds it to every request, so it is never sent twice. */
    private fun gpcHeader(): Map<String, String> = if (profileAddsGpc) emptyMap() else mapOf("Sec-GPC" to "1")

    override val usedRecently: Boolean get() = askGate.touchedRecently(android.os.SystemClock.uptimeMillis())

    override fun loadUrl(url: String) {
        // Opened by the user or the chrome (address bar, bookmark, a link from another app): if it redirects to an app, it may ask.
        askGate.touched(android.os.SystemClock.uptimeMillis())
        openedBy = null
        load(url)
    }

    /** [loadUrl] for the engine's own re-loads: a page's navigation loaded again is not something the user just did. */
    private fun load(url: String) {
        if (destroyed) { loadsGoTo?.takeIf { !it.destroyed }?.let { it.listener.onCreateTab(it)?.loadUrl(url) }; return }
        if (!UrlPolicy.isNavigable(url) || StartPageAssets.isAssetHost(url)) return // the Start Page is opened by loadHomePage only
        val webView = web
        if (webView == null) { if (url != UrlPolicy.BLANK && url != currentUrl) pointAsleep(url, ""); return }
        if (url == UrlPolicy.BLANK && webView.url != null) return // the Start Page marker (an empty address) never wipes a page
        pageChain = false
        noteRetry(url)
        val target = upgrade(filter.rewriteNavigation(io.github.mackweb.browser.engine.MeetingSites.unwrap(url)))
        applyUserAgentFor(target)
        applyFingerprint()
        webView.loadUrl(target, gpcHeader() + io.github.mackweb.browser.engine.DataSaver.headers(dataSaver())) // GPC (and, with Data Saver, Save-Data) on the main request
    }

    override fun loadTypedHost(url: String) {
        val http = SslPolicy.httpFallback(url)
        if (http != null && httpsOnly.allows(http, alwaysHttp)) { loadUrl(http); return } // the user's own choice to stay on HTTP
        typedHost = url
        loadUrl(url)
    }

    /** A sleeping tab is sent somewhere else: [wake] loads that address, and the steps saved for the old page no longer belong. */
    private fun pointAsleep(url: String, title: String) {
        currentUrl = url; currentTitle = title
        sleepState = null; sleepUrls = emptyList(); keptState = null
        navBack = false; navForward = false
        errorUrl = null; retrying = false; issue = null
        listener.onUrlChanged(this, url); listener.onTitleChanged(this, title)
        listener.onNavigationStateChanged(this)
    }

    /** A tapped link re-issued with Save-Data. The Referer is kept the way the browser would send it: whole URL within a site, only the origin across sites. */
    private fun loadLinkTagged(target: String) {
        val webView = web ?: return
        if (!UrlPolicy.isNavigable(target)) return
        val from = currentUrl
        fun origin(u: String) = Regex("^(https?://[^/?#]+)", RegexOption.IGNORE_CASE).find(u)?.groupValues?.get(1)?.lowercase()
        val ref = when {
            !from.startsWith("http", true) -> null
            from.startsWith("https://", true) && target.startsWith("http://", true) -> null // never downgrade a Referer
            origin(from) == origin(target) -> from.substringBefore('#')
            else -> origin(from)?.plus("/")
        }
        val h = gpcHeader().toMutableMap()
        h.putAll(io.github.mackweb.browser.engine.DataSaver.headers(true))
        if (ref != null) h["Referer"] = ref
        webView.loadUrl(upgrade(filter.rewriteNavigation(target)), h)
    }

    // ---- mute and audio ----
    override var isMuted: Boolean = false
        private set
    override var isAudible: Boolean = false
        private set

    override val silencesFully: Boolean get() = WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)
    override fun setMuted(muted: Boolean) { isMuted = muted; if (!destroyed) web?.let(::applyMute); isAudible = isAudible && !muted }
    /** The WebView's own mute where it has one (it reaches frames and audio the script cannot), and the script everywhere. */
    private fun applyMute(view: WebView) {
        if (silencesFully) WebViewCompat.setAudioMuted(view, isMuted)
        view.evaluateJavascript(MuteScript.js(isMuted, frameAudio.name, webAudio = !silencesFully), null)
    }

    override fun refreshAudio() {
        val webView = web ?: return
        if (destroyed) return
        // The top page is counted by script, Web Audio included; embedded frames report for themselves.
        webView.evaluateJavascript(MuteScript.count(frameAudio.name)) { r -> isAudible = web === webView && !isMuted && ((r?.trim('"')?.toIntOrNull() ?: 0) > 0 || frameAudio.audible) }
    }

    override fun pauseMedia() { if (!isSleeping && !destroyed) { web?.evaluateJavascript(MuteScript.pause(frameAudio.name), null); frameAudio.pause() } }
    override fun resumeMedia() { if (!isSleeping && !destroyed) { web?.evaluateJavascript(MuteScript.resume(frameAudio.name), null); frameAudio.resume() } }

    override val isFrameVideoPlaying: Boolean get() = !isSleeping && !destroyed && frameAudio.video
    override val frameVideoSize: Pair<Int, Int>? get() = if (isFrameVideoPlaying) frameAudio.videoSize else null
    override val frameShape: Pair<Int, Int>? get() = frameAudio.shape
    override fun frameCommand(command: String) {
        if (isSleeping || destroyed) return
        frameAudio.tell(command)
        // Music made with new Audio() is in no document: only the mute script's own list reaches it.
        if (command.startsWith(FrameAudio.SEEK)) command.removePrefix(FrameAudio.SEEK).toIntOrNull()?.let { by ->
            web?.evaluateJavascript("(function(){try{var A=window['${frameAudio.name}'];A&&A.els&&A.els.forEach(function(m){if(!m.isConnected&&!m.paused)m.currentTime+=($by)})}catch(e){}})()", null)
        }
    }
    override fun mediaTrack(forward: Boolean, otherwise: String) {
        if (isSleeping || destroyed) return
        val word = if (forward) FrameAudio.NEXT else FrameAudio.PREVIOUS
        frameAudio.tell(word)
        web?.evaluateJavascript("(function(){try{var A=window['${frameAudio.name}'],h=A&&A.h&&A.h['$word'];if(h){h({action:'$word'});return}}catch(e){}$otherwise})()", null)
    }

    override fun saveArchive(path: String, done: (Boolean) -> Unit) {
        val webView = web
        if (webView == null || destroyed || isErrorPage) { done(false); return }
        webView.saveWebArchive(path, false) { saved -> done(saved != null) }
    }

    override fun printAdapter(jobName: String) = web?.takeUnless { destroyed }?.createPrintDocumentAdapter(jobName)

    @Suppress("DEPRECATION")
    override val contentHeightPx: Int get() = web?.takeUnless { destroyed }?.let { (it.contentHeight * it.scale).toInt() } ?: 0

    override val scrollOffset: Int get() = web?.takeUnless { destroyed }?.scrollY ?: 0

    // ---- context menu ----
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var lastMenuAt = 0L

    private fun installContextMenu() {
        val webView = web ?: return
        webView.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                lastTouchX = ev.x; lastTouchY = ev.y
                askGate.touched(android.os.SystemClock.uptimeMillis())
                // A mouse right-click: let the WebView see the press first so its hit test is current, then ask.
                // On a map page the right-click belongs to the page: Google Maps drops its own pin and shows its own coordinate menu.
                if (ev.buttonState and MotionEvent.BUTTON_SECONDARY != 0 && !passThroughContext()) { val x = ev.x; val y = ev.y; webView.postDelayed({ requestContext(x, y, mouse = true) }, 40) }
            }
            false
        }
        // Following a link from the keyboard counts like a touch.
        webView.setOnKeyListener { _, code, ev ->
            if (ev.action == KeyEvent.ACTION_DOWN && (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_SPACE))
                askGate.touched(android.os.SystemClock.uptimeMillis())
            false
        }
        // A press-and-hold on a link or image opens the menu; on plain text the system keeps its selection handles.
        webView.setOnLongClickListener {
            val t = webView.hitTestResult.type
            if (t == WebView.HitTestResult.SRC_ANCHOR_TYPE || t == WebView.HitTestResult.IMAGE_TYPE || t == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                requestContext(lastTouchX, lastTouchY, mouse = false); true
            } else false
        }
    }

    /** Called by the chrome for keyboard-triggered menus (Shift+F10, Menu key): the menu opens where the pointer last was. */
    override fun requestContextMenuAtLastPoint() { lastMenuViaKeyboard = true; try { requestContext(lastTouchX, lastTouchY, mouse = true) } finally { lastMenuViaKeyboard = false } }
    private var lastMenuViaKeyboard = false

    private fun passThroughContext() = io.github.mackweb.browser.engine.ContextPolicy.passesThrough(web?.url)

    private fun requestContext(x: Float, y: Float, mouse: Boolean) {
        val webView = web ?: return
        if (destroyed) return
        if (passThroughContext() && lastMenuViaKeyboard.not()) return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastMenuAt < 350) return // a press can report both a right-click and a long-press
        lastMenuAt = now
        val hit = webView.hitTestResult
        val type = hit.type; val extra = hit.extra
        val msg = android.os.Handler(android.os.Looper.getMainLooper()) { m ->
            val d = m.data
            val href = d?.getString("url"); val text = d?.getString("title"); val src = d?.getString("src")
            webView.evaluateJavascript("(function(){var s=window.getSelection();return s?String(s):''})()") { raw ->
                val sel = try { org.json.JSONArray("[$raw]").optString(0) } catch (_: Exception) { "" }
                val image = when (type) { WebView.HitTestResult.IMAGE_TYPE -> extra; WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> extra ?: src; else -> null }
                val link = when (type) { WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> href ?: extra.takeIf { type == WebView.HitTestResult.SRC_ANCHOR_TYPE }; else -> null }
                listener.onContextMenuRequested(this@WebViewTab,
                    io.github.mackweb.browser.engine.ContextProbe(x.toInt(), y.toInt(), webView.width, webView.height, link, text?.takeIf { link != null }, image, sel.takeIf { it.isNotBlank() }, type == WebView.HitTestResult.EDIT_TEXT_TYPE), mouse)
            }
            true
        }.obtainMessage()
        webView.requestFocusNodeHref(msg)
    }

    override fun setPopupsAllowed(allowed: Boolean) { popupsAllowed = allowed }

    override fun setThirdPartyCookies(enabled: Boolean) {
        // The tab's own profile jar, not the process-wide default one (which would silently apply the policy to the wrong profile).
        val webView = web ?: return
        val cm = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.getProfile(webView).cookieManager else CookieManager.getInstance()
        cm.setAcceptThirdPartyCookies(webView, enabled)
    }

    override fun flushCookies() {
        val webView = web ?: return
        val cm = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.getProfile(webView).cookieManager else CookieManager.getInstance()
        cm.flush()
    }

    // The script was chosen for the address the tab showed when asked: if the page has moved to another host it does nothing.
    override fun runScript(js: String) { if (!destroyed) web?.evaluateJavascript(PageGuard.forPage(currentUrl, js), null) }

    override fun evaluate(js: String, result: (String?) -> Unit) { val w = web; if (destroyed || w == null) result(null) else w.evaluateJavascript(js) { result(it) } }

    private val assetLoader by lazy { WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(ctx)).build() }

    override fun loadHomePage(html: String) {
        openedBy = null
        // Asleep: [wake] is followed by this again for a blank tab. A sleeping Start Page keeps its steps.
        val webView = web ?: run { if (currentUrl != UrlPolicy.BLANK) pointAsleep(UrlPolicy.BLANK, io.github.mackweb.browser.engine.HomePageTarget.TITLE); return }
        errorUrl = null; retrying = false; pageChain = false
        if (html == io.github.mackweb.browser.engine.HomePageTarget.MATERIAL_YOU) webView.loadUrl(io.github.mackweb.browser.engine.HomePageTarget.MATERIAL_YOU_URL)
        else webView.loadDataWithBaseURL(HOME_BASE, html, "text/html", "utf-8", HOME_BASE)
        currentUrl = UrlPolicy.BLANK
        currentTitle = io.github.mackweb.browser.engine.HomePageTarget.TITLE
        listener.onUrlChanged(this, currentUrl)
        listener.onTitleChanged(this, currentTitle)
    }

    private fun upgrade(url: String): String {
        val https = httpsOnly.upgrade(url, alwaysHttp)
        if (https != url) { lastUpgradeFrom = url; lastUpgradeTo = https; listener.onHttpsUpgrade(this, url, https) }
        return https
    }

    /** The address a warning-page link names, only for a link of the warning now shown, and only when it is the address that was offered. */
    private fun offered(link: String, scheme: String): String? {
        val payload = WarningLinks.payload(link, scheme, errorToken) ?: return null
        val wanted = try { java.net.URLDecoder.decode(payload, "UTF-8") } catch (_: Exception) { return null }
        return wanted.takeIf { errorUrl != null && it == downgradeOffer && UrlPolicy.isNavigable(it) }
    }

    private fun openDowngrade(link: String) {
        val webView = web ?: return
        val wanted = offered(link, DOWNGRADE_SCHEME) ?: return
        downgradeOffer = null; httpsOnly.allowOnce(wanted); pageChain = false; webView.loadUrl(wanted)
    }

    private fun allowAlways(link: String) {
        val webView = web ?: return
        val wanted = offered(link, ALWAYS_SCHEME) ?: return
        val host = UrlPolicy.webHostOf(wanted)?.lowercase() ?: return
        if (isPrivate) return
        downgradeOffer = null; listener.onAllowHttpAlways(this, host); httpsOnly.allowOnce(wanted); pageChain = false; webView.loadUrl(wanted)
    }

    /** "Go back" on a warning page; a tab with nowhere to go back to is closed. */
    private fun leaveWarning(link: String) {
        if (errorUrl == null || WarningLinks.payload(link, BACK_SCHEME, errorToken) == null) return
        downgradeOffer = null
        if (backSteps() > 0) goBack() else view.post { listener.onCloseRequested(this) }
    }

    /** Asking for the warning page's own address again ("Try again"): if it loads, it is an ordinary page once more. */
    private fun noteRetry(url: String) { errorUrl?.let { if (HttpsOnly.sameDocument(url, it)) retrying = true } }

    /** A site that answers HTTPS by sending the browser back to HTTP would be upgraded again for ever: stop and ask. */
    private fun showRedirectLoop(httpUrl: String) {
        val https = UrlPolicy.upgradeToHttps(httpUrl)
        lastUpgradeFrom = httpUrl; lastUpgradeTo = https
        showErrorPage(https, ctx.getString(R.string.web_not_secure), "${ctx.getString(R.string.web_redirect_loop)} ${ctx.getString(R.string.web_http_risk)}")
        listener.onLoadError(this, https, LoadError.TLS)
    }

    private var crashedUrl: String? = null

    private fun webViewVersion(): String = try { WebViewCompat.getCurrentWebViewPackage(ctx)?.versionName.orEmpty() } catch (_: Exception) { "" }

    override fun showCrashed(url: String) {
        val webView = web ?: return
        crashedUrl = url
        downgradeOffer = null
        errorUrl = url
        retrying = false
        val token = WarningLinks.newToken().also { errorToken = it }
        val scheme = io.github.mackweb.browser.engine.CrashRecovery.EXTERNAL_SCHEME
        val html = crashPage(url).replace("href=\"$scheme:", "href=\"${WarningLinks.href(scheme, token)}")
        webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", url)
        currentUrl = url; currentTitle = io.github.mackweb.browser.engine.CrashRecovery.HEADING
        listener.onUrlChanged(this, url); listener.onTitleChanged(this, currentTitle)
    }

    /** The engine's crash page with its sentences in the current language. */
    private fun crashPage(url: String?): String {
        val rules = io.github.mackweb.browser.engine.CrashRecovery
        return rules.html(url).replace(rules.HEADING, esc(ctx.getString(R.string.web_stopped_title)))
            .replace("The page's process was stopped. It was not reloaded automatically.", esc(ctx.getString(R.string.web_stopped)))
            .replace(">Reload</a>", ">${esc(ctx.getString(R.string.web_reload))}</a>")
            .replace(">Open in another app</a>", ">${esc(ctx.getString(R.string.web_open_other))}</a>")
    }

    /** "Open in another app" on the crash page: only for the very URL that crashed, through a chooser that leaves this browser out. */
    private fun openExternal(link: String) {
        val payload = WarningLinks.payload(link, io.github.mackweb.browser.engine.CrashRecovery.EXTERNAL_SCHEME, errorToken) ?: return
        val wanted = try { java.net.URLDecoder.decode(payload, "UTF-8") } catch (_: Exception) { return }
        if (errorUrl == null || wanted != crashedUrl || !io.github.mackweb.browser.engine.CrashRecovery.offersExternal(wanted)) return
        try {
            val view = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(wanted)).addCategory(android.content.Intent.CATEGORY_BROWSABLE)
            val chooser = android.content.Intent.createChooser(view, ctx.getString(R.string.web_open_with))
                .putExtra(android.content.Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(ctx.packageName, "io.github.mackweb.browser.MainActivity")))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(chooser)
        } catch (_: Exception) {}
    }

    override fun goBack() {
        val webView = web ?: return
        pageChain = false
        val s = backSteps()
        applyFingerprint()
        if (s > 0) { historyUrl(-s)?.let { applyUserAgentFor(it) }; if (s == 1) webView.goBack() else webView.goBackOrForward(-s) }
        view.post { updateNav(); listener.onNavigationStateChanged(this) }
    }
    /** Where a step through the tab's history lands, so the right identity is in place before the request goes out. */
    private fun historyUrl(steps: Int): String? = try { web?.copyBackForwardList()?.let { l -> l.getItemAtIndex(l.currentIndex + steps)?.url } } catch (_: Exception) { null }

    override fun goForward() {
        val webView = web ?: return
        pageChain = false
        applyFingerprint()
        if (webView.canGoForward()) { historyUrl(1)?.let { applyUserAgentFor(it) }; webView.goForward() }
        view.post { updateNav(); listener.onNavigationStateChanged(this) }
    }
    override fun reload() { val webView = web ?: return; pageChain = false; applyUserAgentFor(currentUrl); applyFingerprint(); webView.reload() }
    override fun stop() { sentForm.ended(); web?.stopLoading() }

    override fun setDesktopMode(enabled: Boolean) {
        if (enabled == desktopMode) return
        desktopMode = enabled
        applyUserAgentFor(currentUrl)
    }

    /** The tab's own choice, except that a meeting site is asked for as a desktop site even in the phone layout. True when the user agent changed. */
    private fun wantsDesktop(url: String) = !io.github.mackweb.browser.engine.SafeHosts.needsDeviceIdentity(UrlPolicy.hostOf(url)) &&
        (desktopMode || (io.github.mackweb.browser.engine.MeetingSites.needsDesktop(url) && listener.allowsMeetingDesktop(this, url)))

    private fun applyUserAgentFor(url: String): Boolean {
        if (uaOverridden) return false
        val webView = web ?: return false // setup() gives the new view its identity
        // Google's sign-in gets the device's own identity whatever the layout (SafeHosts.needsDeviceIdentity says why).
        val want = wantsDesktop(url)
        if (want == sentDesktop) return false
        sentDesktop = want
        Hardening.applyDesktopMode(webView, want, desktopUa, mobileUa)
        return true
    }

    override fun setDarkTheme(dark: Boolean) {
        val webView = web ?: return // set again when it wakes
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, dark)
    }

    override fun setZoomPercent(percent: Int) {
        zoomPercent = percent
        if (!destroyed) applyTextZoom() // a sleeping tab takes it when it wakes
    }

    // The activity is not rebuilt for a changed font size: the chrome sets the zoom again, and the size is read here.
    private fun applyTextZoom() { web?.settings?.textZoom = io.github.mackweb.browser.engine.TextZoom.effective(zoomPercent, ctx.resources.configuration.fontScale) }

    override fun find(query: String) { val webView = web ?: return; if (query.isEmpty()) webView.clearMatches() else webView.findAllAsync(query) }
    override fun findNext(forward: Boolean) { web?.findNext(forward) }
    override fun clearFind() { web?.clearMatches() }

    override fun saveState(): Bundle? {
        val webView = web?.takeUnless { destroyed } ?: return null
        return Bundle().also { if (webView.saveState(it) == null) return null }
    }
    override fun restoreState(state: Bundle) { web?.restoreState(state)?.let { l -> l.currentItem?.url?.let { applyUserAgentFor(it) } } }

    /** Web addresses only: they are all that a site can be found by. The address asked for counts too, where a redirect led elsewhere. */
    private fun listedUrls(webView: WebView): List<String> = try {
        webView.copyBackForwardList().let { l -> (0 until l.size).flatMap { l.getItemAtIndex(it).let { item -> listOfNotNull(item.url, item.originalUrl) } } }
            .filter { it.startsWith("http", true) }.distinct()
    } catch (_: Exception) { emptyList() }

    override fun backForwardUrls(): List<String> = if (destroyed) emptyList() else web?.let(::listedUrls) ?: sleepUrls

    override fun snapshot(): io.github.mackweb.browser.engine.TabSnapshot? {
        if (isPrivate || destroyed || isErrorPage || currentUrl == UrlPolicy.BLANK) return null
        // While another page is on its way the engine's steps still end at the old one, and would bring that one back.
        if (web?.let { it.copyBackForwardList().currentItem?.url != currentUrl } == true) return null
        val state = (if (web != null) saveState() else sleepState) ?: return null
        val parts = LinkedHashMap<String, ByteArray>()
        // Only byte arrays are written to disk. Anything else in the bundle means it cannot be kept.
        for (name in state.keySet()) parts[name] = state.getByteArray(name) ?: return null
        return if (parts.isEmpty()) null else io.github.mackweb.browser.engine.TabSnapshot(currentUrl, backForwardUrls(), parts)
    }

    override fun restoreSnapshot(snapshot: io.github.mackweb.browser.engine.TabSnapshot) {
        // A state already in memory is newer than any file.
        if (destroyed || !isSleeping || isPrivate || sleepState != null || snapshot.url != currentUrl) return
        sleepState = Bundle().apply { snapshot.parts.forEach { (name, bytes) -> putByteArray(name, bytes) } }
        sleepUrls = snapshot.historyUrls
    }

    override fun forgetBackHistory() {
        if (destroyed) return
        sleepState = null; sleepUrls = emptyList(); keptState = null; keptUrls = emptyList()
        val webView = web
        if (webView == null) { navBack = false; navForward = false } else { webView.clearHistory(); updateNav() }
        listener.onNavigationStateChanged(this)
    }
    private var sharing = false
    private var playingBehind = false
    private val keptRunning get() = sharing || playingBehind
    override fun setSharing(sharing: Boolean) { this.sharing = sharing; keepRunningChanged() }
    override fun setBackgroundPlay(on: Boolean) { if (on != playingBehind) { playingBehind = on; keepRunningChanged() } }
    private fun keepRunningChanged() {
        val webView = web ?: return
        (webView as? ShareAwareWebView)?.keepVisible = keptRunning
        if (!keptRunning && webView.windowVisibility != android.view.View.VISIBLE) webView.onPause()
    }
    override fun onPause() { if (!keptRunning) web?.onPause() }
    override fun onResume() { web?.onResume() }

    fun clearCache() { if (!destroyed) web?.clearCache(true) }

    private var sleepState: Bundle? = null
    /** The addresses of the Back/Forward list that [sleepState] holds. */
    private var sleepUrls: List<String> = emptyList()
    private var keptUrls: List<String> = emptyList()
    /** Back/forward of a page that was in front when Mack was left, with its address. In memory only; for [releaseDeadView]. */
    private var keptState: Pair<String, Bundle>? = null

    override fun keepStateForReclaim() {
        keptState = null; keptUrls = emptyList()
        if (destroyed || isSleeping || isErrorPage || currentUrl == UrlPolicy.BLANK) return
        keptState = saveState()?.let { currentUrl to it }
        keptUrls = backForwardUrls()
    }

    /** Frees the WebView (renderer, memory) but keeps URL, title and back/forward state. [wake] brings it back. */
    override fun sleep() {
        val webView = web ?: return
        if (destroyed || sharing) return // sleeping would end a call or a share
        updateNav()
        sleepState = saveState(); sleepUrls = listedUrls(webView)
        keptState = null; keptUrls = emptyList()
        jsDialog?.dismiss()
        frameAudio.clear()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading(); webView.webChromeClient = null; webView.destroy()
        web = null
        isSleeping = true
        replyProxies.clear()
        progress = 100; isAudible = false
    }

    /** The page process is gone and this view with it: only removing and destroying it is allowed. The tab sleeps; [wake] loads the address. */
    private fun releaseDeadView() {
        val webView = web ?: return
        customViewCallback?.let { customViewCallback = null; listener.onHideCustomView(this) }
        jsDialog?.dismiss()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
        web = null
        sleepState = keptState?.takeIf { it.first == currentUrl }?.second // saved while the view was alive, so Back still works
        sleepUrls = if (sleepState != null) keptUrls else emptyList()
        keptState = null; keptUrls = emptyList()
        isSleeping = true
        replyProxies.clear()
        sharing = false; playingBehind = false // the call, share or sound ended with the page
        frameAudio.clear()
        errorUrl = null; retrying = false
        if (sleepState == null) { navBack = false; navForward = false }
        progress = 100; isAudible = false
    }

    override fun restoreAsleep(url: String, title: String) {
        if (destroyed) return
        sleep() // nothing to do for a tab made asleep
        if (!isSleeping) return
        currentUrl = url; currentTitle = title
        // What a new, empty view held is not worth bringing back: wake loads the address, unless a saved state is given first.
        sleepState = null; sleepUrls = emptyList(); navBack = false; navForward = false
    }

    override fun wake() {
        if (destroyed || !isSleeping) return
        val webView = ShareAwareWebView(ctx)
        web = webView
        replyProxies.clear()
        isSleeping = false // before setup(): the userscript and Data Saver scripts are not installed into a sleeping tab
        setup()
        onAwake() // after setup(), which gives the view its profile, and before anything loads
        val st = sleepState; sleepState = null; sleepUrls = emptyList()
        applyUserAgentFor(currentUrl)
        // A state this WebView does not take (an update changed its form) restores nothing: the address is loaded instead.
        if (st != null) webView.restoreState(st)?.takeIf { it.size > 0 }?.let { l -> l.currentItem?.url?.let { applyUserAgentFor(it) }; return }
        // Loaded as [loadUrl] would, so a tab restored asleep at start keeps the HTTPS upgrade, link cleaning and privacy headers.
        if (currentUrl != UrlPolicy.BLANK) load(currentUrl)
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        userScripts?.close()
        jsDialog?.dismiss()
        sleepState = null; keptState = null
        val webView = web ?: return
        if (isPrivate) { webView.clearCache(true); webView.clearHistory(); webView.clearFormData() }
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.webChromeClient = null
        webView.destroy()
    }

    @android.annotation.SuppressLint("MissingPermission") // the app manifest declares ACCESS_NETWORK_STATE; a library module's lint cannot see it
    private fun isOnline(): Boolean = try { ctx.getSystemService(android.net.ConnectivityManager::class.java)?.activeNetwork != null } catch (_: Exception) { true }

    private fun esc(v: String) = v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun showErrorPage(failingUrl: String?, heading: String, detail: String, offerHttp: String? = null, mayOffer: Boolean = true) {
        val webView = web ?: return
        downgradeOffer = null
        val fromUpgrade = failingUrl != null && failingUrl.startsWith("https://", true) && io.github.mackweb.browser.engine.HttpsOnly.sameAddress(failingUrl, lastUpgradeTo)
        downgradeOffer = if (!mayOffer) null else if (fromUpgrade) lastUpgradeFrom else offerHttp
        var offer = ""
        val token = WarningLinks.newToken().also { errorToken = it }
        downgradeOffer?.let { http ->
            val link = esc(java.net.URLEncoder.encode(http, "UTF-8"))
            offer = """<p><a href="${WarningLinks.href(BACK_SCHEME, token)}">${esc(ctx.getString(R.string.web_go_back))}</a></p><p><a href="${WarningLinks.href(DOWNGRADE_SCHEME, token, link)}">${esc(ctx.getString(R.string.web_continue_once))}</a></p>"""
            if (!isPrivate) UrlPolicy.webHostOf(http)?.let { offer += """<p><a href="${WarningLinks.href(ALWAYS_SCHEME, token, link)}">${esc(ctx.getString(R.string.web_always_http, it.lowercase()))}</a></p>""" }
        }
        val retry = if (failingUrl != null && UrlPolicy.isNavigable(failingUrl)) """<p><a href="${esc(failingUrl)}">${esc(ctx.getString(R.string.web_try_again))}</a></p>""" else ""
        val html = """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>${esc(heading)}</title><body style="font-family:sans-serif;margin:12vh 8vw;color:#1f2430;background:#f6f7fb">
            <h2>${esc(heading)}</h2><p>${esc(detail)}</p>$retry$offer<p style="color:#666;word-break:break-all">${esc(failingUrl ?: "")}</p></body>"""
        errorUrl = failingUrl
        retrying = false
        webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", failingUrl)
        if (failingUrl != null) { currentUrl = failingUrl; currentTitle = heading; listener.onUrlChanged(this, failingUrl); listener.onTitleChanged(this, heading) }
    }

    /**
     * Loads [target], rewritten (https, tracking parameters), in place of a navigation that was stopped. When the page itself started it and it
     * goes to another origin, the page is asked to go there, so it stays the initiator: a loadUrl is sent like a typed address, with
     * SameSite=Strict cookies. Where that cannot be done it is loaded the ordinary way.
     *
     * The user agent the next address needs is set first. Changing it while a load runs makes the engine load again by itself, so
     * that load is stopped before.
     */
    private fun reissue(target: String, fromPage: Boolean) {
        val webView = web ?: return
        if (destroyed) return
        val from = webView.url
        val rewritten = filter.rewriteNavigation(io.github.mackweb.browser.engine.MeetingSites.unwrap(target))
        val next = httpsOnly.upgrade(rewritten, alwaysHttp)
        if (!fromPage || errorUrl != null || from == null || !PageGuard.reissueInPage(from, next) || !UrlPolicy.isNavigable(next)) {
            load(target); return
        }
        upgrade(rewritten) // tells the chrome about an https upgrade
        if (!uaOverridden && wantsDesktop(next) != sentDesktop) { webView.stopLoading(); applyUserAgentFor(next) }
        applyFingerprint()
        webView.evaluateJavascript("(function(){try{location.assign(${org.json.JSONObject.quote(next)});return 1}catch(e){return 0}})()") { if (it != "1") load(target) }
    }

    /**
     * A new window whose only address is one for another app (`target=_blank` on a mail link) would stay as an empty tab: it asks
     * the question, under the opener's address, and closes itself.
     */
    private fun closeEmptyWindow(opener: WebViewTab, link: ExternalLinks.Link, gesture: Boolean, redirect: Boolean) {
        openedBy = null
        loadsGoTo = opener
        val ask = opener.askGate.mayAsk(true, gesture, redirect, android.os.SystemClock.uptimeMillis())
        opener.view.post {
            if (destroyed) return@post
            if (ask) { currentUrl = opener.currentUrl; listener.onExternalLink(this, link); currentUrl = UrlPolicy.BLANK }
            listener.onCloseRequested(this)
        }
    }

    /** `alert()`, `confirm()` and `prompt()`: the system's own dialog at first, then one that can also stop the page's dialogs. */
    private fun pageDialog(url: String?, message: String?, result: JsResult, cancellable: Boolean, default: String?): Boolean {
        when (dialogs.next()) {
            DialogLimit.Action.SYSTEM -> return false
            DialogLimit.Action.SUPPRESS -> { result.cancel(); return true }
            DialogLimit.Action.OFFER_STOP -> {}
        }
        val webView = web ?: run { result.cancel(); return true }
        val input = default?.let { d -> android.widget.EditText(webView.context).apply { setText(d) } }
        var answered = false
        fun answer(ok: Boolean) {
            if (answered) return
            answered = true
            if (!ok) result.cancel() else if (input != null && result is JsPromptResult) result.confirm(input.text.toString()) else result.confirm()
        }
        val builder = android.app.AlertDialog.Builder(webView.context)
            .setTitle(webView.context.run { getString(R.string.web_page_says, UrlPolicy.hostOf(url).ifEmpty { getString(R.string.web_this_page) }) })
            .setMessage(message.orEmpty().take(4000))
            .setPositiveButton(android.R.string.ok) { _, _ -> answer(true) }
            .setNeutralButton(R.string.web_stop_dialogs) { _, _ -> dialogs.stop(); answer(false) }
            .setOnDismissListener { answer(false); jsDialog = null }
        if (input != null) builder.setView(input)
        if (cancellable) builder.setNegativeButton(android.R.string.cancel) { _, _ -> answer(false) }
        try { jsDialog = builder.show() } catch (_: Exception) { answer(false) }
        return true
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val target = request.url.toString()
            // The warning pages' own links: only a tap, in the main frame, on the page now shown (they carry its token).
            if (target.startsWith("$DOWNGRADE_SCHEME:", true)) { if (request.isForMainFrame && request.hasGesture() && !request.isRedirect) openDowngrade(target); return true }
            if (target.startsWith("$ALWAYS_SCHEME:", true)) { if (request.isForMainFrame && request.hasGesture() && !request.isRedirect) allowAlways(target); return true }
            if (target.startsWith("$BACK_SCHEME:", true)) { if (request.isForMainFrame && request.hasGesture() && !request.isRedirect) leaveWarning(target); return true }
            if (target.startsWith("${io.github.mackweb.browser.engine.CrashRecovery.EXTERNAL_SCHEME}:", true)) { if (request.isForMainFrame && request.hasGesture() && !request.isRedirect) openExternal(target); return true }
            if (!UrlPolicy.isNavigable(target)) {
                // Not a web address. file:, javascript:, content: ... are refused outright. A link another app handles (tel:, upi:, intent: ...)
                // is offered to the user, who must say yes before anything leaves the browser; frames and scripts cannot raise the question.
                val link = ExternalLinks.parse(target) ?: return true
                if (!request.isForMainFrame) return true
                val opener = openedBy
                if (opener != null && !committedPage) closeEmptyWindow(opener, link, request.hasGesture() || openedByGesture, request.isRedirect)
                else if (ExternalLinks.mayAsk(request.isForMainFrame, request.hasGesture(), request.isRedirect) && askGate.mayAsk(true, request.hasGesture(), request.isRedirect, android.os.SystemClock.uptimeMillis())) view.post { listener.onExternalLink(this@WebViewTab, link) }
                return true
            }
            // The Start Page and the app's own files are the browser's to open, never a web page's.
            if (request.isForMainFrame && StartPageAssets.isAssetHost(target) && view.url?.startsWith(MY_HOME_PREFIX) != true) return true
            // Installing from a link: only a tap on it, and never from a private tab (the script and its address would be kept).
            if (request.isForMainFrame && request.hasGesture() && !request.isRedirect && !isPrivate && isScriptLink(target) && listener.onUserscriptLink(this@WebViewTab, target)) return true
            // A tapped link into a shop opens the shop's app, and Mack stays where it was. Never from a private tab.
            if (request.isForMainFrame && !isPrivate && request.method == "GET" &&
                (if (request.isRedirect) !committedPage || askGate.touchedRecently(android.os.SystemClock.uptimeMillis()) else request.hasGesture() || (!committedPage && openedByGesture)) &&
                io.github.mackweb.browser.engine.ShoppingSites.enters(view.url, target) && io.github.mackweb.browser.engine.ShoppingApp.open(ctx, target)) {
                // A tab with nothing in it yet keeps loading the page, so that coming back does not show a blank one.
                if (committedPage) return true
            }
            if (request.isForMainFrame) {
                if (!request.isRedirect) pageChain = true
                noteRetry(target)
                applyFingerprint()
                authPage = target // a redirect does not pass through shouldInterceptRequest
                val rewritten = filter.rewriteNavigation(target)
                val clean = httpsOnly.upgrade(rewritten, alwaysHttp)
                if (clean != rewritten && (request.isRedirect || !request.hasGesture()) && httpsOnly.isRedirectLoop(rewritten, android.os.SystemClock.uptimeMillis())) {
                    view.stopLoading(); view.post { if (!destroyed) showRedirectLoop(rewritten) }; return true
                }
                if (clean != target || io.github.mackweb.browser.engine.MeetingSites.unwrap(target) != target) { val fromPage = pageChain; view.post { reissue(target, fromPage) }; return true }
                // Entering or leaving a meeting site from a link or redirect: switch the user agent first, then load it ourselves.
                if (request.method == "GET") {
                    // Into or out of Google's sign-in: the load is stopped before the identity changes, so the engine does not
                    // itself ask again for the step that is under way (those addresses work once).
                    val ids = io.github.mackweb.browser.engine.SafeHosts
                    val fromPage = pageChain // taken before the load is stopped, which ends the chain
                    val across = fromPage && PageGuard.reissueInPage(view.url.orEmpty(), target)
                    if (!uaOverridden && wantsDesktop(target) != sentDesktop && (across || ids.needsDeviceIdentity(UrlPolicy.hostOf(target)) || ids.needsDeviceIdentity(UrlPolicy.hostOf(currentUrl)))) view.stopLoading()
                    // To another origin, the page asks again itself (reissue), so the new identity does not make this the app's own load.
                    if (applyUserAgentFor(target)) { view.post { reissue(target, fromPage) }; return true }
                }
                // Data Saver: a link the user tapped is re-issued with Save-Data (a WebView cannot add headers to a navigation it started itself).
                // Within one origin only: across sites a re-issued link would be sent as if it had been typed, SameSite=Strict cookies included.
                if (request.hasGesture() && PageGuard.sameOrigin(currentUrl, target) && io.github.mackweb.browser.engine.DataSaver.shouldTag(dataSaver(), target, request.method, request.isRedirect, request.requestHeaders.orEmpty())) {
                    view.post { loadLinkTagged(target) }; return true
                }
            }
            return false
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val target = request.url.toString()
            if (StartPageAssets.isAssetHost(target)) { // the bundled start page, for itself, and nothing else
                val referer = request.requestHeaders.orEmpty().entries.firstOrNull { it.key.equals("Referer", true) }?.value
                val emptyWindow = openedBy != null && !committedPage
                if (emptyWindow || !StartPageAssets.mayServe(target, request.isForMainFrame, request.method.orEmpty(), referer, loadingUrl)) return refused(404, "Not found")
                if (request.isForMainFrame) loadingUrl = null // no web page any more: nothing left over from it judges what the Start Page asks for
                return assetLoader.shouldInterceptRequest(request.url) ?: refused(404, "Not found")
            }
            ProxyApplier.refusal(request, ctx)?.let { return it }
            if (request.isForMainFrame) { authPage = target; auth.started(); noteRetry(target); sentForm.mainRequest(request.method.orEmpty()) }
            else sentForm.otherRequest(target)
            // The page a sub-resource belongs to is the main-frame request that began this load: currentUrl only moves once the page commits,
            // so the first requests of a new tab (about:blank) or of a navigation would otherwise be judged against the wrong page and let through.
            if (request.isForMainFrame && request.method == "GET") loadingUrl = target
            if (request.isForMainFrame && request.method == "GET" && target.startsWith("https://", true)) {
                ssl.revokedIssue(SslPolicy.hostOf(target))?.let { found ->
                    view.post { if (!destroyed) { issue = found; showErrorPage(target, ctx.getString(R.string.web_not_private), ctx.getString(R.string.web_attackers, ctx.tlsReason(found.reason), found.code, found.host)); listener.onLoadError(this@WebViewTab, target, LoadError.TLS) } }
                    return refused(204, "Blocked")
                }
            }
            val block = filter.shouldBlock(id, target, if (request.isForMainFrame) currentUrl else (loadingUrl ?: currentUrl), request.isForMainFrame)
            if (logRequests) listener.onRequestSeen(this@WebViewTab, request.method.orEmpty(), target, kindOf(request), block, if (block) 204 else 0)
            if (!block) return null
            // A $redirect rule matched: answered with its stand-in (an empty script, a 1x1 GIF ...) so the page keeps working instead of seeing a failed load.
            return blockedResponse(filter, id, request)
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            progress = 0
            // A sign-in form was probably just submitted: tell the autofill service so it can offer to save the credentials.
            runCatching { view.context.getSystemService(android.view.autofill.AutofillManager::class.java)?.takeIf { it.isEnabled }?.commit() }
            replyProxies.clear() // proxies belong to the previous page
            frameAudio.clear() // and so do its frames
            if (url != null && (url.startsWith("https://") || url.startsWith("http://"))) {
                committedPage = true
                dialogs.onPage(UrlPolicy.hostOf(url))
            }
            this@WebViewTab.favicon = null; filter.onNavigation(id, url.orEmpty())
            applyFingerprint()
            // Older WebViews: as early as onPageStarted allows, and never waiting here for filters that are still loading.
            if (!docStart && url != null && (url.startsWith("https://") || url.startsWith("http://")))
                lateScriptlets.start(url, filter::scriptletsNow, filter::scriptletsFor, { !destroyed && web === view && view.url == it }) { view.evaluateJavascript(it, null) }
            if (url != null && !isHomeUrl(url) && currentTitle.isNotEmpty()) { currentTitle = ""; listener.onTitleChanged(this@WebViewTab, "") } // no stale title from the previous page
            url?.let { updateUrl(it) }
            listener.onPageStarted(this@WebViewTab, url.orEmpty())
            listener.onProgressChanged(this@WebViewTab, 0)
            updateNav(); listener.onNavigationStateChanged(this@WebViewTab)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            progress = 100
            sentForm.ended()
            pageChain = false
            if (forceZoom && !docStart && url != null && (url.startsWith("https://") || url.startsWith("http://"))) view.evaluateJavascript(io.github.mackweb.browser.engine.ForceZoom.SCRIPT, null)
            // A reload keeps the title, so onReceivedTitle stays quiet after onPageStarted cleared it. Untitled pages report their address.
            if (currentTitle.isEmpty() && url != null && !isHomeUrl(url)) view.title?.takeIf { it.isNotEmpty() && !url.endsWith(it) }?.let { currentTitle = it; listener.onTitleChanged(this@WebViewTab, it) }
            listener.onProgressChanged(this@WebViewTab, 100)
            updateNav(); listener.onNavigationStateChanged(this@WebViewTab)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            sentForm.ended() // a page arrived
            url?.let { updateUrl(it) }
            updateNav(); listener.onNavigationStateChanged(this@WebViewTab) // also fires for pushState, so single-page apps keep Back live
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
            listener.onRequestSeen(this@WebViewTab, request.method.orEmpty(), request.url.toString(), kindOf(request), false, errorResponse.statusCode)
        }

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String?, realm: String?) {
            val challenge = auth.challenge(authPage, host.orEmpty(), realm.orEmpty(), retry = !handler.useHttpAuthUsernamePassword())
            if (challenge == null) { handler.cancel(); return }
            listener.onHttpAuthRequest(this@WebViewTab, challenge) { login ->
                if (!destroyed && !isSleeping && auth.answered(login) && login != null) handler.proceed(login.name, login.password) else handler.cancel()
            }
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            val found = SslPolicy.certIssue(error.url, error.primaryError)
            if (ssl.isAllowed(found.host)) {
                // The user already chose to open this exact host in this session. The warning icon stays so it is never forgotten.
                handler.proceed()
                issue = found.copy(bypassed = true)
                view.post { listener.onNavigationStateChanged(this@WebViewTab) }
                return
            }
            handler.cancel() // never automatic: only the user's explicit "Proceed anyway" adds the host
            // A picture or script with a bad certificate is only left out; the page it is on stays. Only the page's own request replaces it.
            val ownAddress = listOf(authPage, loadingUrl, view.url).any { HttpsOnly.sameDocument(error.url, it) }
            // A form redirected with its data (307, 308) goes to an address the browser has not seen; see SentForm.
            val formStopped = !ownAddress && sentForm.isItsRedirect(error.url)
            if (!ownAddress && !formStopped) return
            issue = found
            showErrorPage(error.url, ctx.getString(R.string.web_not_private),
                ctx.getString(R.string.web_attackers, ctx.tlsReason(found.reason), found.code, found.host) +
                    if (formStopped) " " + ctx.getString(R.string.web_form_not_sent) else "")
            listener.onLoadError(this@WebViewTab, error.url, LoadError.TLS)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            sentForm.ended()
            val failing = request.url.toString()
            // A proxy that fails is no fault of the site's, and no reason to offer the site without HTTPS.
            val proxy = io.github.mackweb.browser.engine.ProxySettings
            if (proxy.isProxyError(error.description?.toString())) {
                showErrorPage(failing, ctx.getString(R.string.web_proxy_down_title), "${ctx.getString(R.string.web_proxy_down)} (${error.description})", mayOffer = false)
                listener.onLoadError(this@WebViewTab, failing, LoadError.NETWORK)
                return
            }
            if (SslPolicy.isProtocolError(error.errorCode, error.description?.toString())) {
                val p = SslPolicy.protocolIssue(failing, error.description?.toString())
                issue = p
                showErrorPage(failing, ctx.getString(R.string.web_no_secure), "${ctx.tlsReason(p.reason)} (${p.code})", offerHttp = p.httpUrl)
                listener.onLoadError(this@WebViewTab, failing, LoadError.TLS)
                return
            }
            val rules = io.github.mackweb.browser.engine.HttpsOnly
            val typed = typedHost?.takeIf { rules.sameAddress(it, failing) }
            // Plain HTTP is offered only when HTTPS itself failed: never for an unknown name, or while the device is offline.
            val httpsFailed = rules.isHttpsFailure(error.description?.toString()) && isOnline()
            if (httpsFailed && (typed != null || rules.sameAddress(failing, lastUpgradeTo)))
                showErrorPage(failing, ctx.getString(R.string.web_not_secure), "${ctx.getString(R.string.web_https_failed, error.description?.toString().orEmpty())} ${ctx.getString(R.string.web_http_risk)}", offerHttp = typed?.let { SslPolicy.httpFallback(it) })
            else showErrorPage(failing, ctx.getString(R.string.web_cant_reach), error.description?.toString().orEmpty(), mayOffer = false)
            listener.onLoadError(this@WebViewTab, failing, LoadError.NETWORK)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onRendererGone() // first: the tab that may be opened next must not get a view of the dead process
            if (destroyed || isSleeping) return true
            if (CrashLog.notesPageCrash(detail.didCrash(), isPrivate)) listener.onPageCrashed(webViewVersion()) // which tab and which page is not passed on
            // Memory taken back by Android is not a crash. The page that did crash is never loaded again by itself.
            val crashPage = errorUrl != null && errorUrl == crashedUrl
            if (!detail.didCrash() && !crashPage && listener.onRendererReclaimed(this@WebViewTab)) { releaseDeadView(); return true }
            listener.onLoadError(this@WebViewTab, currentUrl, LoadError.CRASHED)
            return true // handled: the app survives; the UI replaces this tab
        }

        private fun updateUrl(url: String) {
            if (url.startsWith("data:")) return // error pages are data loads; keep showing the failing address
            if (isHomeUrl(url)) { errorUrl = null; retrying = false; if (currentUrl != UrlPolicy.BLANK) { currentUrl = UrlPolicy.BLANK; listener.onUrlChanged(this@WebViewTab, currentUrl) }; return }
            if (url == UrlPolicy.BLANK && errorUrl != null) return
            if (url != errorUrl || retrying) { errorUrl = null; retrying = false }
            issue?.let { if (SslPolicy.hostOf(url) != it.host || (it.failingUrl.startsWith("https", true) && !url.startsWith("https", true))) issue = null }
            if (url == currentUrl) return
            currentUrl = url
            keptState = null // another page now: the saved steps are out of date
            listener.onUrlChanged(this@WebViewTab, url)
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            progress = newProgress
            if (newProgress == 25 || newProgress == 60 || newProgress == 100) applyMute(view)
            listener.onProgressChanged(this@WebViewTab, newProgress)
        }

        override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
            val lvl = when (m.messageLevel()) { android.webkit.ConsoleMessage.MessageLevel.ERROR -> "error"; android.webkit.ConsoleMessage.MessageLevel.WARNING -> "warn"; android.webkit.ConsoleMessage.MessageLevel.TIP -> "info"; android.webkit.ConsoleMessage.MessageLevel.DEBUG -> "debug"; else -> "log" }
            listener.onConsoleMessage(this@WebViewTab, lvl, m.message().orEmpty(), m.sourceId().orEmpty(), m.lineNumber())
            return true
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
            val child = target.web ?: return false
            target.openedBy = this@WebViewTab
            target.openedByGesture = isUserGesture
            // A window the user's own tap opened counts as touched: a download link that opens one is still the user's download.
            if (isUserGesture) target.askGate.touched(android.os.SystemClock.uptimeMillis())
            (resultMsg.obj as WebView.WebViewTransport).webView = child
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) = listener.onCloseRequested(this@WebViewTab)

        override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean = pageDialog(url, message, result, cancellable = false, default = null)
        override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean = pageDialog(url, message, result, cancellable = true, default = null)
        override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean =
            pageDialog(url, message, result, cancellable = true, default = defaultValue.orEmpty())
        override fun onJsBeforeUnload(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
            if (!dialogs.stopped) return false
            result.confirm()
            return true
        }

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
            listener.onFileChooser(this@WebViewTab, params.acceptTypes.filter { it.isNotBlank() }, params.isCaptureEnabled, multiple) { uris ->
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

/** A page that demands Trusted Types (YouTube) refuses a plain string to eval, so it is offered as a TrustedScript before the
 * late run through the embedder.
 *
 * Document-start bootstrap for scriptlets (main frame only). `KEY` is replaced by the tab's secret for [WebViewTab]'s bridge. */
private const val SCRIPTLET_BOOTSTRAP = "(function(){try{if(window.top!==window)return;var p=location.protocol;if(p!=='https:'&&p!=='http:')return;if(location.hostname==='appassets.androidplatform.net')return;var b=window.BRIDGE;if(!b)return;var c=b.s('KEY',location.href);if(!c)return;try{(0,eval)(c)}catch(e){try{if(!(e instanceof EvalError))throw e;(0,eval)(window.trustedTypes.createPolicy('BRIDGE',{createScript:function(s){return s}}).createScript(c))}catch(x){try{b.f('KEY')}catch(_){}}}}catch(e){}})();"
private const val GPC_JS = "try{Object.defineProperty(Navigator.prototype,'globalPrivacyControl',{get:function(){return true},configurable:true})}catch(e){}"

/** Remembers the `download` attribute of the last anchor that was clicked (by the user or by script) so a blob: or data: download keeps its file name. */
private const val DL_JS = "try{(function(){function rec(a){try{if(a&&a.hasAttribute&&a.hasAttribute('download')){window.__mdxDl=a.getAttribute('download')||'';window.__mdxDlAt=Date.now()}}catch(e){}}" +
    "var c=HTMLAnchorElement.prototype.click;HTMLAnchorElement.prototype.click=function(){rec(this);return c.apply(this,arguments)};" +
    "document.addEventListener('click',function(e){var t=e.target;while(t&&t!==document){if(t.tagName==='A'){rec(t);break}t=t.parentNode}},true)})()}catch(e){}"
