package io.github.mackweb.browser.engine.webview

import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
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
private const val MY_HOME_PREFIX = "https://appassets.androidplatform.net/assets/material-you/"
private fun isScriptLink(url: String) = url.startsWith("https://", true) && url.substringBefore('#').substringBefore('?').endsWith(".user.js", true)
private fun isHomeUrl(url: String) = url.startsWith(HOME_BASE) || url.startsWith(MY_HOME_PREFIX)

internal class WebViewTab(
    override val id: Int,
    private val ctx: Context,
    private val request: TabRequest,
    private val listener: TabListener,
    private val desktopUa: String,
    private val mobileUa: String,
    private val filter: RequestFilter,
    private val bridges: List<PageBridge>,
    private val earlyScripts: List<String> = emptyList(),
    private val ssl: SslExceptionStore = SslExceptionStore(),
    /** A pre-built, profile-bound WebView from the warm slot, or null. */
    warm: WebView? = null,
    private val dataSaver: () -> Boolean = { false },
    private val gpcEverywhere: Boolean = false,
    private val pageScripts: () -> io.github.mackweb.browser.engine.PageScripts? = { null },
) : EngineTab {
    var webView = warm ?: ShareAwareWebView(ctx)
        private set
    override val view: View get() = webView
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
    private var errorUrl: String? = null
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
    override val canGoBack: Boolean get() = if (isSleeping || destroyed) navBack else backSteps() > 0
    // The start page does not count: a PDF address typed on it takes its place.
    override val hasOwnPage: Boolean get() = isSleeping || destroyed ||
        webView.copyBackForwardList().currentItem?.url.let { it != null && it != UrlPolicy.BLANK && !isHomeUrl(it) }
    override val canGoForward: Boolean get() = if (isSleeping || destroyed) navForward else webView.canGoForward()
    override val isErrorPage: Boolean get() = errorUrl != null
    override val securityIssue: SecurityIssue? get() = issue
    override fun proceedAnyway() {
        val i = issue ?: return
        if (i.kind != SslKind.CERT) return // a blocked protocol cannot be bypassed over HTTPS
        ssl.allow(i.host)
        webView.loadUrl(i.failingUrl)
    }
    override fun tryHttp() {
        val u = issue?.httpUrl ?: return
        downgradeOffer = null
        httpsOnly.allowOnce(u)
        webView.loadUrl(u)
    }
    override fun revokeSslException() {
        val i = issue ?: return
        ssl.revoke(i.host, i.copy(bypassed = false))
        issue = null
        webView.clearCache(true) // a cached copy would be shown without any certificate check
        webView.clearSslPreferences() // Chromium remembers a "proceed" per WebView; forget it so the certificate is checked again
        // Leave the bypassed page first, then clear again and load: a reload of the page that was opened with the exception can reuse its accepted certificate.
        webView.loadUrl("about:blank")
        // A connection that was opened with the exception stays in Chromium's pool and is reused without checking the certificate again, so the warning would never come
        // back. Changing the proxy config (to the same "direct" and back) makes the network stack drop its pooled connections.
        flushPooledConnections {
            webView.postDelayed({ if (!destroyed) { webView.clearSslPreferences(); webView.loadUrl(i.failingUrl) } }, 200) // the certificate is checked again, so the error page comes back
        }
    }
    private fun flushPooledConnections(then: () -> Unit) {
        val ok = try { androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.PROXY_OVERRIDE) } catch (_: Throwable) { false }
        if (!ok) { then(); return }
        try {
            val pc = androidx.webkit.ProxyController.getInstance()
            val direct = androidx.webkit.ProxyConfig.Builder().addDirect().build()
            pc.setProxyOverride(direct, { it.run() }) { pc.clearProxyOverride({ it.run() }) { then() } }
        } catch (_: Throwable) { then() }
    }
    override val isPrivate: Boolean = request.isPrivate
    override val profile: String get() = request.profile
    override val userAgent: String get() = if (isSleeping) "" else webView.settings.userAgentString.orEmpty()
    // Back/forward as the user sees it. A load error replaces its page with an error entry that repeats the failed URL, so Back skips those twins.
    private var navBack = false
    private var navForward = false
    private fun backSteps(): Int {
        if (isSleeping || destroyed) return if (navBack) 1 else 0
        val l = webView.copyBackForwardList(); val i = l.currentIndex
        var s = 1
        while (i - s >= 0 && errorUrl != null && l.getItemAtIndex(i - s).url == errorUrl) s++
        return if (i - s >= 0) s else 0
    }
    private fun updateNav() {
        navBack = backSteps() > 0
        navForward = !isSleeping && !destroyed && webView.canGoForward()
    }
    private var popupsAllowed = request.popupsAllowed
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    /** The network log costs a callback per request, so the engine only reports while developer tools are open. */
    @Volatile private var logRequests = false
    override fun setRequestLogging(on: Boolean) { logRequests = on }

    override fun certificate(): io.github.mackweb.browser.engine.CertInfo? {
        if (isSleeping) return null
        val c = webView.certificate ?: return null
        return io.github.mackweb.browser.engine.CertInfo(c.issuedTo?.cName ?: c.issuedTo?.dName.orEmpty(), c.issuedBy?.cName ?: c.issuedBy?.dName.orEmpty(), c.validNotBeforeDate?.time ?: 0L, c.validNotAfterDate?.time ?: 0L)
    }

    override fun setDisableCache(on: Boolean) { if (!isSleeping) webView.settings.cacheMode = if (on) android.webkit.WebSettings.LOAD_NO_CACHE else android.webkit.WebSettings.LOAD_DEFAULT }

    /** Device mode's own user agent is in place: the tab's rules leave it alone until it is lifted. */
    private var uaOverridden = false

    override fun setUserAgentOverride(ua: String?) {
        if (isSleeping) return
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
    private val scriptBridge = "__mk" + java.util.UUID.randomUUID().toString().replace("-", "")
    override val runsUserscripts: Boolean get() = userScripts != null && docStart

    /** The one method userscripts call. It answers by return value only, and only to a caller that knows a script's token. */
    private inner class UserScriptBridge(private val scripts: io.github.mackweb.browser.engine.PageScripts.Tab) {
        @android.webkit.JavascriptInterface fun c(token: String?, op: String?, a: String?, b: String?): String =
            if (destroyed) "" else try { scripts.call(token.orEmpty(), op.orEmpty(), a.orEmpty(), b.orEmpty()) } catch (e: Exception) { Log.w(TAG, "userscript call failed: ${e.javaClass.simpleName}"); "" }
    }

    private val scriptActions = object : io.github.mackweb.browser.engine.PageScripts.Actions {
        override fun openTab(url: String, active: Boolean) { webView.post { if (!destroyed) listener.onScriptOpenTab(this@WebViewTab, url, active) } }
        override fun copy(scriptName: String, text: String) { webView.post { if (!destroyed) listener.onScriptCopy(this@WebViewTab, scriptName, text) } }
    }

    init { setup() }

    private fun setup() {
        Hardening.harden(webView, request.profile)
        profileAddsGpc = Hardening.gpcOnProfile(webView, gpcEverywhere)
        sentDesktop = desktopMode; uaOverridden = false // a new WebView has no device-mode user agent
        Hardening.applyDesktopMode(webView, desktopMode, desktopUa, mobileUa)
        webView.settings.textZoom = request.zoomPercent
        webView.settings.setGeolocationEnabled(true) // pages still get nothing unless the chrome says yes (onGeolocationRequest)
        webView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES // Android Autofill framework hook (password managers)
        setThirdPartyCookies(!request.blockThirdPartyCookies)
        installContextMenu()
        webView.webViewClient = Client()
        webView.webChromeClient = Chrome()
        webView.setDownloadListener { u, ua, cd, mime, len -> listener.onDownloadRequested(this, u, ua, cd, mime, len) }
        webView.setFindListener { active, total, done -> if (done) listener.onFindResult(this, if (total == 0) 0 else active + 1, total) }
        webView.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) WebSettingsCompat.setSafeBrowsingEnabled(webView.settings, true)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(webView, GPC_JS + GEO_JS + DL_JS, setOf("*")) // Global Privacy Control, and full-accuracy location requests
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(webView, io.github.mackweb.browser.engine.MeetSpeechShim.JS, io.github.mackweb.browser.engine.MeetSpeechShim.ORIGIN_RULES) // Meet only: no Web Speech API, so no on-device speech Mojo kill
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) earlyScripts.forEach { WebViewCompat.addDocumentStartJavaScript(webView, it, setOf("*")) }
        installScriptlets()
        fingerprintHandler = null; fingerprintText = "" // a new WebView has no script
        applyFingerprint()
        scriptHandlers = emptyList(); installUserScripts() // a new WebView has none of the old handlers
        bridges.forEach { installBridge(it) }
        applyDataSaver(dataSaver())
    }

    /** Last scriptlet text handed to a page, kept for the CSP fallback below. */
    @Volatile private var lastScriptlets: String = ""
    private val docStart get() = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    /** The page-side handle to [filter]'s scriptlets. Read-only: it returns public filter-list scripts for a URL and changes nothing. */
    private inner class ScriptletBridge {
        @android.webkit.JavascriptInterface fun s(u: String?): String {
            val url = u.orEmpty()
            if (url.length > 2048 || destroyed) return ""
            val code = try { filter.scriptletsFor(url) } catch (_: Throwable) { "" }
            lastScriptlets = code
            return code
        }
        /** The page's CSP refused eval: run the same script through the embedder instead (a little later, but still ahead of deferred scripts). */
        @android.webkit.JavascriptInterface fun f() {
            val c = lastScriptlets
            if (c.isNotEmpty()) Log.i("MdxShields", "scriptlet eval refused by the page's CSP; running through the embedder (${c.length} chars)")
            if (c.isNotEmpty() && !destroyed) webView.post { if (!destroyed) webView.evaluateJavascript(c, null) }
        }
    }

    /**
     * Scriptlets (set-constant, json-prune, abort-on-property-read ...) must run before the page's own scripts. A document-start script,
     * that itself refuses anything but http(s) pages (never the bundled Start Page host, `file:`, `data:` or `about:`), asks the bridge for the script that applies to
     * this page's URL and runs it in the main frame. WebViews without DOCUMENT_START_SCRIPT get the same script from onPageStarted instead.
     */
    private fun installScriptlets() {
        webView.addJavascriptInterface(ScriptletBridge(), "__mdxsh")
        if (docStart) WebViewCompat.addDocumentStartJavaScript(webView, SCRIPTLET_BOOTSTRAP, setOf("*")) // the API takes no scheme wildcards; the bootstrap itself refuses everything but http(s) and the bundled-asset host
    }

    private var fingerprintHandler: androidx.webkit.ScriptHandler? = null
    private var fingerprintText = ""

    /** Keeps the fingerprinting-protection script of this tab in step with the switches, for the documents that load from now on. */
    private fun applyFingerprint() {
        if (destroyed || !docStart) return
        val js = filter.fingerprintScript(isPrivate)
        if (js == fingerprintText) return
        fingerprintHandler?.remove()
        fingerprintHandler = if (js.isEmpty()) null else WebViewCompat.addDocumentStartJavaScript(webView, js, setOf("*"))
        fingerprintText = js
    }

    /** (Re)installs the userscripts for pages this tab loads next. Without document-start support the UI runs them after the load instead. */
    fun installUserScripts() {
        if (isSleeping || destroyed || !docStart) return
        val host = pageScripts() ?: return
        val tab = userScripts ?: host.forTab(isPrivate, scriptActions).also { userScripts = it }
        scriptHandlers.forEach { it.remove() }
        val sources = tab.sources(scriptBridge)
        if (sources.isNotEmpty()) webView.addJavascriptInterface(UserScriptBridge(tab), scriptBridge) // a tab without scripts gives pages nothing
        else webView.removeJavascriptInterface(scriptBridge)
        scriptHandlers = sources.map { WebViewCompat.addDocumentStartJavaScript(webView, it, setOf("*")) }
    }

    private var dataSaverScript: androidx.webkit.ScriptHandler? = null

    /** Installs (or removes) the Data Saver document-start script for pages this tab loads next. */
    fun applyDataSaver(on: Boolean) {
        if (isSleeping || destroyed) return
        dataSaverScript?.remove(); dataSaverScript = null
        if (on && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            dataSaverScript = WebViewCompat.addDocumentStartJavaScript(webView, io.github.mackweb.browser.engine.DataSaver.script(true), setOf("*"))
    }

    private val gate = io.github.mackweb.browser.engine.Preconnect.Gate()

    /** Warms [origin] by adding a preconnect hint, but only into the bundled Start Page: a page of another site never gets elements added by the browser. */
    override fun preconnect(origin: String) {
        if (isSleeping || destroyed) return
        val o = io.github.mackweb.browser.engine.Preconnect.originOf(origin) ?: return
        if (!isHomeUrl(currentUrl) && currentUrl != UrlPolicy.BLANK) return
        if (!gate.allow(o, android.os.SystemClock.uptimeMillis())) return
        Log.i("MdxPerf", "preconnect $o")
        webView.evaluateJavascript(io.github.mackweb.browser.engine.Preconnect.script(o), null)
    }

    private fun installBridge(b: PageBridge) {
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

    override fun loadUrl(url: String) {
        if (!UrlPolicy.isNavigable(url)) return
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

    /** A tapped link re-issued with Save-Data. The Referer is kept the way the browser would send it: whole URL within a site, only the origin across sites. */
    private fun loadLinkTagged(target: String) {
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
    override fun setMuted(muted: Boolean) { isMuted = muted; if (!isSleeping && !destroyed) applyMute(webView); isAudible = isAudible && !muted }
    /** The WebView's own mute where it has one (it reaches frames and audio the script cannot), and the script everywhere. */
    private fun applyMute(view: WebView) {
        if (silencesFully) WebViewCompat.setAudioMuted(view, isMuted)
        view.evaluateJavascript(MuteScript.js(isMuted), null)
    }

    override fun refreshAudio() {
        if (isSleeping || destroyed) return
        webView.evaluateJavascript("(window.__mdxAudio&&window.__mdxAudio.n())|0") { r -> isAudible = !isMuted && (r?.trim('"')?.toIntOrNull() ?: 0) > 0 }
    }

    override fun saveArchive(path: String, done: (Boolean) -> Unit) {
        if (isSleeping || destroyed || isErrorPage) { done(false); return }
        webView.saveWebArchive(path, false) { saved -> done(saved != null) }
    }

    override fun printAdapter(jobName: String) = if (isSleeping || destroyed) null else webView.createPrintDocumentAdapter(jobName)

    @Suppress("DEPRECATION")
    override val contentHeightPx: Int get() = if (isSleeping || destroyed) 0 else (webView.contentHeight * webView.scale).toInt()

    override val scrollOffset: Int get() = if (isSleeping || destroyed) 0 else webView.scrollY

    // ---- context menu ----
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var lastMenuAt = 0L

    private fun installContextMenu() {
        webView.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                lastTouchX = ev.x; lastTouchY = ev.y
                // A mouse right-click: let the WebView see the press first so its hit test is current, then ask.
                // On a map page the right-click belongs to the page: Google Maps drops its own pin and shows its own coordinate menu.
                if (ev.buttonState and MotionEvent.BUTTON_SECONDARY != 0 && !passThroughContext()) { val x = ev.x; val y = ev.y; webView.postDelayed({ requestContext(x, y, mouse = true) }, 40) }
            }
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

    private fun passThroughContext() = io.github.mackweb.browser.engine.ContextPolicy.passesThrough(webView.url)

    private fun requestContext(x: Float, y: Float, mouse: Boolean) {
        if (isSleeping || destroyed) return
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
        if (isSleeping) return
        val cm = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.getProfile(webView).cookieManager else CookieManager.getInstance()
        cm.setAcceptThirdPartyCookies(webView, enabled)
    }

    override fun flushCookies() {
        if (isSleeping) return
        val cm = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.getProfile(webView).cookieManager else CookieManager.getInstance()
        cm.flush()
    }

    override fun runScript(js: String) { if (!destroyed && !isSleeping) webView.evaluateJavascript(js, null) }

    override fun evaluate(js: String, result: (String?) -> Unit) { if (destroyed || isSleeping) result(null) else webView.evaluateJavascript(js) { result(it) } }

    private val assetLoader by lazy { WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(webView.context)).build() }

    override fun loadHomePage(html: String) {
        errorUrl = null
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

    /** The address a warning-page link names, only while that warning is still the page shown and it is the address that was offered. */
    private fun offered(link: String, scheme: String): String? {
        val wanted = try { java.net.URLDecoder.decode(link.substring(scheme.length + 1), "UTF-8") } catch (_: Exception) { return null }
        return wanted.takeIf { errorUrl != null && it == downgradeOffer && UrlPolicy.isNavigable(it) }
    }

    private fun openDowngrade(link: String) {
        val wanted = offered(link, DOWNGRADE_SCHEME) ?: return
        downgradeOffer = null; httpsOnly.allowOnce(wanted); webView.loadUrl(wanted)
    }

    private fun allowAlways(link: String) {
        val wanted = offered(link, ALWAYS_SCHEME) ?: return
        val host = UrlPolicy.webHostOf(wanted)?.lowercase() ?: return
        if (isPrivate) return
        downgradeOffer = null; listener.onAllowHttpAlways(this, host); httpsOnly.allowOnce(wanted); webView.loadUrl(wanted)
    }

    /** "Go back" on a warning page; a tab with nowhere to go back to is closed. */
    private fun leaveWarning() {
        if (errorUrl == null) return
        downgradeOffer = null
        if (backSteps() > 0) goBack() else view.post { listener.onCloseRequested(this) }
    }

    /** A site that answers HTTPS by sending the browser back to HTTP would be upgraded again for ever: stop and ask. */
    private fun showRedirectLoop(httpUrl: String) {
        val https = UrlPolicy.upgradeToHttps(httpUrl)
        lastUpgradeFrom = httpUrl; lastUpgradeTo = https
        showErrorPage(https, "This connection is not secure", "This site sends HTTPS visitors back to plain HTTP. $HTTP_RISK")
        listener.onLoadError(this, https, LoadError.TLS)
    }

    private var crashedUrl: String? = null

    override fun showCrashed(url: String) {
        crashedUrl = url
        downgradeOffer = null
        errorUrl = url
        webView.loadDataWithBaseURL(null, io.github.mackweb.browser.engine.CrashRecovery.html(url), "text/html", "utf-8", url)
        currentUrl = url; currentTitle = io.github.mackweb.browser.engine.CrashRecovery.HEADING
        listener.onUrlChanged(this, url); listener.onTitleChanged(this, currentTitle)
    }

    /** "Open in another app" on the crash page: only for the very URL that crashed, through a chooser that leaves this browser out. */
    private fun openExternal(link: String) {
        val wanted = try { java.net.URLDecoder.decode(link.substring(io.github.mackweb.browser.engine.CrashRecovery.EXTERNAL_SCHEME.length + 1), "UTF-8") } catch (_: Exception) { return }
        if (wanted != crashedUrl || !io.github.mackweb.browser.engine.CrashRecovery.offersExternal(wanted)) return
        try {
            val view = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(wanted)).addCategory(android.content.Intent.CATEGORY_BROWSABLE)
            val chooser = android.content.Intent.createChooser(view, "Open with")
                .putExtra(android.content.Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(ctx.packageName, "io.github.mackweb.browser.MainActivity")))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(chooser)
        } catch (_: Exception) {}
    }

    override fun goBack() {
        val s = backSteps()
        applyFingerprint()
        if (s > 0) { historyUrl(-s)?.let { applyUserAgentFor(it) }; if (s == 1) webView.goBack() else webView.goBackOrForward(-s) }
        view.post { updateNav(); listener.onNavigationStateChanged(this) }
    }
    /** Where a step through the tab's history lands, so the right identity is in place before the request goes out. */
    private fun historyUrl(steps: Int): String? = try { webView.copyBackForwardList().let { l -> l.getItemAtIndex(l.currentIndex + steps)?.url } } catch (_: Exception) { null }

    override fun goForward() {
        applyFingerprint()
        if (webView.canGoForward()) { historyUrl(1)?.let { applyUserAgentFor(it) }; webView.goForward() }
        view.post { updateNav(); listener.onNavigationStateChanged(this) }
    }
    override fun reload() { applyUserAgentFor(currentUrl); applyFingerprint(); webView.reload() }
    override fun stop() = webView.stopLoading()

    override fun setDesktopMode(enabled: Boolean) {
        if (enabled == desktopMode) return
        desktopMode = enabled
        applyUserAgentFor(currentUrl)
    }

    private var sentDesktop: Boolean? = null

    /** The tab's own choice, except that a meeting site is asked for as a desktop site even in the phone layout. True when the user agent changed. */
    private fun wantsDesktop(url: String) = !io.github.mackweb.browser.engine.SafeHosts.needsDeviceIdentity(UrlPolicy.hostOf(url)) &&
        (desktopMode || (io.github.mackweb.browser.engine.MeetingSites.needsDesktop(url) && listener.allowsMeetingDesktop(this, url)))

    private fun applyUserAgentFor(url: String): Boolean {
        if (uaOverridden) return false
        // Google's sign-in gets the device's own identity whatever the layout (SafeHosts.needsDeviceIdentity says why).
        val want = wantsDesktop(url)
        if (want == sentDesktop) return false
        sentDesktop = want
        Hardening.applyDesktopMode(webView, want, desktopUa, mobileUa)
        return true
    }

    override fun setDarkTheme(dark: Boolean) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, dark)
    }

    override fun setZoomPercent(percent: Int) { webView.settings.textZoom = percent.coerceIn(50, 200) }

    override fun find(query: String) { if (query.isEmpty()) webView.clearMatches() else webView.findAllAsync(query) }
    override fun findNext(forward: Boolean) = webView.findNext(forward)
    override fun clearFind() = webView.clearMatches()

    override fun saveState(): Bundle? = Bundle().also { if (webView.saveState(it) == null) return null }
    override fun restoreState(state: Bundle) { webView.restoreState(state)?.let { l -> l.currentItem?.url?.let { applyUserAgentFor(it) } } }
    private var sharing = false
    private var playingBehind = false
    private val keptRunning get() = sharing || playingBehind
    override fun setSharing(sharing: Boolean) { this.sharing = sharing; keepRunningChanged() }
    override fun setBackgroundPlay(on: Boolean) { if (on != playingBehind) { playingBehind = on; keepRunningChanged() } }
    private fun keepRunningChanged() {
        (webView as? ShareAwareWebView)?.keepVisible = keptRunning
        if (!keptRunning && !isSleeping && webView.windowVisibility != android.view.View.VISIBLE) webView.onPause()
    }
    override fun onPause() { if (!isSleeping && !keptRunning) webView.onPause() }
    override fun onResume() { if (!isSleeping) webView.onResume() }

    fun clearCache() { if (!destroyed) webView.clearCache(true) }

    override var isSleeping: Boolean = false
        private set
    private var sleepState: Bundle? = null

    /** Frees the WebView (renderer, memory) but keeps URL, title and back/forward state. [wake] brings it back. */
    override fun sleep() {
        if (destroyed || isSleeping || sharing) return // sleeping would end a call or a share
        val b = Bundle(); webView.saveState(b); sleepState = b
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading(); webView.webChromeClient = null; webView.destroy()
        isSleeping = true
    }

    override fun restoreAsleep(url: String, title: String) {
        if (destroyed || isSleeping) return
        currentUrl = url; currentTitle = title
        sleep(); sleepState = null // the empty new view has no state worth bringing back: wake loads the address
    }

    override fun wake() {
        if (destroyed || !isSleeping) return
        webView = ShareAwareWebView(ctx)
        replyProxies.clear()
        isSleeping = false // before setup(): the userscript and Data Saver scripts are not installed into a sleeping tab
        setup()
        val st = sleepState; sleepState = null
        applyUserAgentFor(currentUrl)
        if (st != null) webView.restoreState(st)?.let { l -> l.currentItem?.url?.let { applyUserAgentFor(it) }; return }
        if (currentUrl != UrlPolicy.BLANK) webView.loadUrl(currentUrl)
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        userScripts?.close()
        if (isSleeping) return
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
        downgradeOffer = null
        val fromUpgrade = failingUrl != null && failingUrl.startsWith("https://", true) && io.github.mackweb.browser.engine.HttpsOnly.sameAddress(failingUrl, lastUpgradeTo)
        downgradeOffer = if (!mayOffer) null else if (fromUpgrade) lastUpgradeFrom else offerHttp
        var offer = ""
        downgradeOffer?.let { http ->
            val link = esc(java.net.URLEncoder.encode(http, "UTF-8"))
            offer = """<p><a href="$BACK_SCHEME:">Go back</a></p><p><a href="$DOWNGRADE_SCHEME:$link">Continue once (not secure)</a></p>"""
            if (!isPrivate) UrlPolicy.webHostOf(http)?.let { offer += """<p><a href="$ALWAYS_SCHEME:$link">Always allow HTTP on ${esc(it.lowercase())} (not secure)</a></p>""" }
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
            // "Try HTTP" exists only as a link the user taps on Mack's own error page: never from a frame, a script or a redirect.
            if (target.startsWith("$DOWNGRADE_SCHEME:", true)) { if (request.isForMainFrame && request.hasGesture() && !request.isRedirect) openDowngrade(target); return true }
            if (target.startsWith("$ALWAYS_SCHEME:", true)) { if (request.isForMainFrame && request.hasGesture() && !request.isRedirect) allowAlways(target); return true }
            if (target.startsWith("$BACK_SCHEME:", true)) { if (request.isForMainFrame && request.hasGesture() && !request.isRedirect) leaveWarning(); return true }
            if (target.startsWith("${io.github.mackweb.browser.engine.CrashRecovery.EXTERNAL_SCHEME}:", true)) { openExternal(target); return true }
            if (!UrlPolicy.isNavigable(target)) {
                // Not a web address. file:, javascript:, content: ... are refused outright. A link another app handles (tel:, upi:, intent: ...)
                // is offered to the user, who must say yes before anything leaves the browser; frames and scripts cannot raise the question.
                if (io.github.mackweb.browser.engine.ExternalLinks.mayAsk(request.isForMainFrame, request.hasGesture(), request.isRedirect))
                    io.github.mackweb.browser.engine.ExternalLinks.parse(target)?.let { link -> view.post { listener.onExternalLink(this@WebViewTab, link) } }
                return true
            }
            // Installing from a link: only a tap on it, and never from a private tab (the script and its address would be kept).
            if (request.isForMainFrame && request.hasGesture() && !request.isRedirect && !isPrivate && isScriptLink(target) && listener.onUserscriptLink(this@WebViewTab, target)) return true
            if (request.isForMainFrame) {
                applyFingerprint()
                authPage = target // a redirect does not pass through shouldInterceptRequest
                val rewritten = filter.rewriteNavigation(target)
                val clean = httpsOnly.upgrade(rewritten, alwaysHttp)
                if (clean != rewritten && (request.isRedirect || !request.hasGesture()) && httpsOnly.isRedirectLoop(rewritten, android.os.SystemClock.uptimeMillis())) {
                    view.stopLoading(); view.post { if (!destroyed) showRedirectLoop(rewritten) }; return true
                }
                if (clean != target || io.github.mackweb.browser.engine.MeetingSites.unwrap(target) != target) { view.post { loadUrl(target) }; return true }
                // Entering or leaving a meeting site from a link or redirect: switch the user agent first, then load it ourselves.
                if (request.method == "GET") {
                    // Into or out of Google's sign-in: the load is stopped before the identity changes, so the engine does not
                    // itself ask again for the step that is under way (those addresses work once).
                    val ids = io.github.mackweb.browser.engine.SafeHosts
                    if (!uaOverridden && wantsDesktop(target) != sentDesktop && (ids.needsDeviceIdentity(UrlPolicy.hostOf(target)) || ids.needsDeviceIdentity(UrlPolicy.hostOf(currentUrl)))) view.stopLoading()
                    if (applyUserAgentFor(target)) { view.post { loadUrl(target) }; return true }
                }
                // Data Saver: a link the user tapped is re-issued with Save-Data (a WebView cannot add headers to a navigation it started itself).
                if (request.hasGesture() && io.github.mackweb.browser.engine.DataSaver.shouldTag(dataSaver(), target, request.method, request.isRedirect, request.requestHeaders.orEmpty())) {
                    view.post { loadLinkTagged(target) }; return true
                }
            }
            return false
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (request.url.host == "appassets.androidplatform.net") return assetLoader.shouldInterceptRequest(request.url) // the bundled start page and nothing else
            val target = request.url.toString()
            if (request.isForMainFrame) { authPage = target; auth.started() }
            // The page a sub-resource belongs to is the main-frame request that began this load: currentUrl only moves once the page commits,
            // so the first requests of a new tab (about:blank) or of a navigation would otherwise be judged against the wrong page and let through.
            if (request.isForMainFrame && request.method == "GET") loadingUrl = target
            if (request.isForMainFrame && request.method == "GET" && target.startsWith("https://", true)) {
                ssl.revokedIssue(SslPolicy.hostOf(target))?.let { found ->
                    view.post { if (!destroyed) { issue = found; showErrorPage(target, "Your connection is not private", "${found.reason} (${found.code}) Attackers on this network could read or change data sent to ${found.host}. Tap the warning icon next to the search-engine icon in the address bar for options."); listener.onLoadError(this@WebViewTab, target, LoadError.TLS) } }
                    return WebResourceResponse("text/plain", "utf-8", 204, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
            }
            val block = filter.shouldBlock(id, target, if (request.isForMainFrame) currentUrl else (loadingUrl ?: currentUrl), request.isForMainFrame)
            if (logRequests) listener.onRequestSeen(this@WebViewTab, request.method.orEmpty(), target, kindOf(request), block, if (block) 204 else 0)
            if (!block) return null
            // A $redirect rule matched: answer with its stand-in (an empty script, a 1x1 GIF ...) so the page keeps working instead of seeing a failed load.
            filter.replacementFor(id, target)?.let { r ->
                return WebResourceResponse(r.mime, if (r.mime.startsWith("text/") || r.mime.contains("javascript") || r.mime.contains("json")) "utf-8" else null, 200, "OK",
                    mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store"), ByteArrayInputStream(r.bytes))
            }
            return WebResourceResponse("text/plain", "utf-8", 204, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            progress = 0
            // A sign-in form was probably just submitted: tell the autofill service so it can offer to save the credentials.
            runCatching { webView.context.getSystemService(android.view.autofill.AutofillManager::class.java)?.takeIf { it.isEnabled }?.commit() }
            replyProxies.clear() // proxies belong to the previous page
            this@WebViewTab.favicon = null; filter.onNavigation(id, url.orEmpty())
            applyFingerprint()
            if (!docStart && url != null && (url.startsWith("https://") || url.startsWith("http://"))) filter.scriptletsFor(url).takeIf { it.isNotEmpty() }?.let { view.evaluateJavascript(it, null) } // older WebViews: as early as onPageStarted allows
            if (url != null && !isHomeUrl(url) && currentTitle.isNotEmpty()) { currentTitle = ""; listener.onTitleChanged(this@WebViewTab, "") } // no stale title from the previous page
            url?.let { updateUrl(it) }
            listener.onPageStarted(this@WebViewTab, url.orEmpty())
            listener.onProgressChanged(this@WebViewTab, 0)
            updateNav(); listener.onNavigationStateChanged(this@WebViewTab)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            progress = 100
            // A reload keeps the title, so onReceivedTitle stays quiet after onPageStarted cleared it. Untitled pages report their address.
            if (currentTitle.isEmpty() && url != null && !isHomeUrl(url)) view.title?.takeIf { it.isNotEmpty() && !url.endsWith(it) }?.let { currentTitle = it; listener.onTitleChanged(this@WebViewTab, it) }
            listener.onProgressChanged(this@WebViewTab, 100)
            updateNav(); listener.onNavigationStateChanged(this@WebViewTab)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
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
            issue = found
            showErrorPage(error.url, "Your connection is not private",
                "${found.reason} (${found.code}) Attackers on this network could read or change data sent to ${found.host}. Tap the warning icon next to the search-engine icon in the address bar for options.")
            listener.onLoadError(this@WebViewTab, error.url, LoadError.TLS)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            val failing = request.url.toString()
            if (SslPolicy.isProtocolError(error.errorCode, error.description?.toString())) {
                val p = SslPolicy.protocolIssue(failing, error.description?.toString())
                issue = p
                showErrorPage(failing, "This site can't provide a secure connection", "${p.reason} (${p.code})", offerHttp = p.httpUrl)
                listener.onLoadError(this@WebViewTab, failing, LoadError.TLS)
                return
            }
            val rules = io.github.mackweb.browser.engine.HttpsOnly
            val typed = typedHost?.takeIf { rules.sameAddress(it, failing) }
            // Plain HTTP is offered only when HTTPS itself failed: never for an unknown name, or while the device is offline.
            val httpsFailed = rules.isHttpsFailure(error.description?.toString()) && isOnline()
            if (httpsFailed && (typed != null || rules.sameAddress(failing, lastUpgradeTo)))
                showErrorPage(failing, "This connection is not secure", "Mack could not open this site over HTTPS (${error.description}). $HTTP_RISK", offerHttp = typed?.let { SslPolicy.httpFallback(it) })
            else showErrorPage(failing, "Can't reach this page", error.description?.toString().orEmpty(), mayOffer = false)
            listener.onLoadError(this@WebViewTab, failing, LoadError.NETWORK)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            listener.onLoadError(this@WebViewTab, currentUrl, LoadError.CRASHED)
            return true // handled: the app survives; the UI replaces this tab
        }

        private fun updateUrl(url: String) {
            if (url.startsWith("data:")) return // error pages are data loads; keep showing the failing address
            if (isHomeUrl(url)) { if (currentUrl != UrlPolicy.BLANK) { currentUrl = UrlPolicy.BLANK; listener.onUrlChanged(this@WebViewTab, currentUrl) }; return }
            if (url == UrlPolicy.BLANK && errorUrl != null) return
            if (url != errorUrl) errorUrl = null
            issue?.let { if (SslPolicy.hostOf(url) != it.host || (it.failingUrl.startsWith("https", true) && !url.startsWith("https", true))) issue = null }
            if (url == currentUrl) return
            currentUrl = url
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

/**
 * Sites that call getCurrentPosition/watchPosition without options get the coarse network fix. Ask for the best the device has
 * (GPS/fused, fresh) unless the page set its own options. The values still come from the system untouched: full double precision.
 */
private const val GEO_JS = "try{var g=navigator.geolocation;if(g){var gc=g.getCurrentPosition.bind(g),wp=g.watchPosition.bind(g);var fix=function(o){o=Object.assign({},o||{});o.enableHighAccuracy=true;if(o.maximumAge===undefined)o.maximumAge=0;if(!o.timeout)o.timeout=30000;return o};Object.defineProperty(g,'getCurrentPosition',{value:function(s,e,o){return gc(s,e,fix(o))},writable:true,configurable:true});Object.defineProperty(g,'watchPosition',{value:function(s,e,o){return wp(s,e,fix(o))},writable:true,configurable:true})}}catch(e){}"
private const val HTTP_RISK = "Over HTTP, others on the network can read or change what you see and send."
/** Document-start bootstrap for scriptlets (main frame only). The page-side object is read-only and returns public filter-list scripts. */
private const val SCRIPTLET_BOOTSTRAP = "(function(){try{if(window.top!==window)return;var p=location.protocol;if(p!=='https:'&&p!=='http:')return;if(location.hostname==='appassets.androidplatform.net')return;var b=window.__mdxsh;if(!b)return;var c=b.s(location.href);if(!c)return;try{(0,eval)(c)}catch(e){try{b.f()}catch(_){}}}catch(e){}})();"
private const val GPC_JS = "try{Object.defineProperty(Navigator.prototype,'globalPrivacyControl',{get:function(){return true},configurable:true})}catch(e){}"

/** Remembers the `download` attribute of the last anchor that was clicked (by the user or by script) so a blob: or data: download keeps its file name. */
private const val DL_JS = "try{(function(){function rec(a){try{if(a&&a.hasAttribute&&a.hasAttribute('download')){window.__mdxDl=a.getAttribute('download')||'';window.__mdxDlAt=Date.now()}}catch(e){}}" +
    "var c=HTMLAnchorElement.prototype.click;HTMLAnchorElement.prototype.click=function(){rec(this);return c.apply(this,arguments)};" +
    "document.addEventListener('click',function(e){var t=e.target;while(t&&t!==document){if(t.tagName==='A'){rec(t);break}t=t.parentNode}},true)})()}catch(e){}"
