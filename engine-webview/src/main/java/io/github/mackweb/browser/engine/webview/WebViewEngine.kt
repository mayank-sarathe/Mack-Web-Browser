package io.github.mackweb.browser.engine.webview

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebSettings
import androidx.webkit.ProfileStore
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.mackweb.browser.engine.SslExceptionStore
import io.github.mackweb.browser.engine.ArchiveViewer
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.PageBridge
import io.github.mackweb.browser.engine.ProfileSweep
import io.github.mackweb.browser.engine.Profiles
import io.github.mackweb.browser.engine.RequestFilter
import io.github.mackweb.browser.engine.ServiceWorkerRules
import io.github.mackweb.browser.engine.TabListener
import io.github.mackweb.browser.engine.TabRequest
import java.util.concurrent.atomic.AtomicInteger

/** [context] should be an Activity: WebView needs it for dialogs and themes. */
class WebViewEngine(
    private val context: Context,
    private val filter: RequestFilter = RequestFilter.ALLOW_ALL,
    private val bridges: List<PageBridge> = emptyList(),
    /** The developer tools' capture script: a tab runs it at document start only while the tools are open. */
    private val devScripts: List<String> = emptyList(),
    /** Hosts the user chose to open despite a certificate error. In memory only: gone on restart. */
    val sslExceptions: SslExceptionStore = SslExceptionStore(),
    /** The private profiles of locked private sessions that are kept: their cookies and storage survive this start. */
    keepPrivate: Set<String> = emptySet(),
) : BrowserEngine {
    private val ids = AtomicInteger()
    private val liveTabs = java.util.Collections.newSetFromMap(java.util.WeakHashMap<WebViewTab, Boolean>())
    private val desktopUa = Hardening.desktopUserAgent(WebSettings.getDefaultUserAgent(context))
    private val mobileUa = Hardening.mobileUserAgent(WebSettings.getDefaultUserAgent(context))

    override val name: String = WebViewCompat.getCurrentWebViewPackage(context)
        ?.let { "System WebView ${it.versionName}" } ?: "System WebView"

    /** "Proceed anyway" in a private tab is kept apart, so it never opens a bad certificate in a normal one. */
    private val privateSsl = SslExceptionStore()
    private val prefs = context.getSharedPreferences("mack_engine", Context.MODE_PRIVATE)
    /** Profiles deleted in this run: no spare view may bring one back. */
    private val deleted = HashSet<String>()
    /** Profiles whose service-worker requests already go through the filter. */
    private val filteredWorkers = HashSet<String>()

    init { // anything a crashed private session left behind
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            sweepDeletedProfiles() // first: a profile that is not loaded yet can still be removed whole
            ProfileStore.getInstance().allProfileNames.filter { Profiles.isPrivate(it) && it !in keepPrivate }.forEach { deletePrivateData(it) }
        }
    }

    private fun pendingDeletes(): Set<String> = prefs.getStringSet(PENDING_DELETE, null).orEmpty().toSet()
    private fun setPendingDeletes(names: Set<String>) { prefs.edit().putStringSet(PENDING_DELETE, HashSet(names)).commit() }

    private fun sweepDeletedProfiles() {
        val pending = pendingDeletes()
        if (pending.isEmpty()) return
        val store = ProfileStore.getInstance()
        setPendingDeletes(ProfileSweep.run(pending, store.allProfileNames) { name ->
            try { store.deleteProfile(name) } catch (e: IllegalStateException) { emptyProfile(name); false } // still loaded in this process
        })
    }

    /** Removes what a profile holds while it is loaded and so cannot be deleted. */
    private fun emptyProfile(name: String) {
        val p = ProfileStore.getInstance().getProfile(name) ?: return
        p.cookieManager.removeAllCookies(null)
        p.cookieManager.flush()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) WebStorageCompat.deleteBrowsingData(p.webStorage) {}
        else p.webStorage.deleteAllData()
        p.geolocationPermissions.clearAll()
    }

    override fun deletePrivateData(profile: String) {
        if (!Profiles.isPrivate(profile)) return
        privateSsl.clear()
        filteredWorkers -= profile // a profile of the same name made later has a controller of its own
        filter.onPrivateSessionEnded()
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
        try {
            val store = ProfileStore.getInstance()
            if (profile !in store.allProfileNames) return
            // Not loaded yet (a fresh start): removing the whole profile leaves nothing for a page to find. Loaded: refused, so empty it.
            try { if (store.deleteProfile(profile)) return } catch (_: IllegalStateException) {}
            // Empty it first: this works even while a WebView still holds the profile open.
            store.getProfile(profile)?.let { p ->
                p.cookieManager.removeAllCookies(null)
                p.cookieManager.flush()
                p.webStorage.deleteAllData()
            }
            store.deleteProfile(profile) // removes the profile's cache and databases; refused while in use
        } catch (e: IllegalStateException) { /* still in use: emptied above; the next start deletes it */ }
    }

    override val supportsProfiles: Boolean get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    override val webAuthenticationStatus: String by lazy { Hardening.webAuthenticationStatus(context) }

    /** One idle, pre-created WebView for the active (non-private) profile. Off on low-RAM devices. */
    private val warm: io.github.mackweb.browser.engine.WarmSlot<android.webkit.WebView> = io.github.mackweb.browser.engine.WarmSlot<android.webkit.WebView>(
        create = { profile ->
            ShareAwareWebView(context).also {
                Hardening.harden(it, profile)
                // All WebViews share one renderer: an idle one with no client would let Android kill the app when a tab's renderer dies.
                it.webViewClient = object : android.webkit.WebViewClient() {
                    override fun onRenderProcessGone(view: android.webkit.WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        dropSpare()
                        return true
                    }
                }
            }
        },
        destroy = { v -> runCatching { v.destroy() } },
        allowed = { !context.getSystemService(android.app.ActivityManager::class.java).isLowRamDevice },
    )
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var refillPending = false
    @Volatile var lastCreateMillis = 0L
        private set
    @Volatile var lastCreateWarm = false
        private set

    /** Asks for the warm view to be (re)built for [profile] once the UI is idle. Does nothing for the private/guest profile. */
    override fun warmUp(profile: String) {
        if (refillPending || Profiles.isPrivate(profile) || profile in deleted) return
        refillPending = true
        // Not on the tap path: a moment after the tab that just opened has started loading.
        main.postDelayed({
            refillPending = false
            if (profile in deleted) return@postDelayed
            val t = System.nanoTime()
            try { if (warm.fill(profile)) android.util.Log.i("MdxPerf", "warm WebView ready for $profile in ${(System.nanoTime() - t) / 1_000} us") }
            catch (e: Exception) { android.util.Log.w("MdxPerf", "warm WebView failed: $e") }
        }, 1200)
    }

    override var dataSaver: Boolean = false
        set(v) { field = v; liveTabs.toList().forEach { it.applyDataSaver(v) } }

    override var gpcOnAllRequests: Boolean = false
    override val canAddGpcToAllRequests: Boolean get() = Hardening.canAddHeaders()

    override fun createArchiveViewer(onLink: (String) -> Unit): ArchiveViewer = SavedPageViewer(context, onLink)
    override var pageScripts: io.github.mackweb.browser.engine.PageScripts? = null
    override fun refreshPageScripts() { liveTabs.toList().forEach { it.installUserScripts() } }

    override val canUseProxy: Boolean get() = ProxyApplier.supported
    override fun setProxy(on: Boolean, proxy: io.github.mackweb.browser.engine.ProxySettings?) = ProxyApplier.apply(on, proxy)

    override fun releaseWarm() { warm.clear() }

    /** The page process died, and the spare view was on it: handed to a new tab it would stay blank. Destroyed after its own callback. */
    private fun dropSpare() {
        val dead = warm.drop() ?: return
        main.post { runCatching { dead.destroy() } }
    }

    override fun onTrimMemory(level: Int) { warm.trim(level) }

    override fun createTab(request: TabRequest, listener: TabListener): EngineTab {
        val t0 = System.nanoTime()
        val view = if (request.isPrivate) null else warm.take(request.profile)
        val tab = newTab(request, listener, view, asleep = false)
        lastCreateMillis = (System.nanoTime() - t0) / 1_000_000; lastCreateWarm = view != null
        android.util.Log.i("MdxPerf", "createTab ${if (view != null) "warm" else "cold"} ${(System.nanoTime() - t0) / 1_000} us")
        filterServiceWorkers(request.profile, request.isPrivate)
        if (!request.isPrivate) warmUp(request.profile)
        return tab
    }

    /** No WebView is built and the warm view is left alone: the tab makes its own when it wakes. */
    override fun createSleepingTab(request: TabRequest, listener: TabListener, url: String, title: String): EngineTab =
        newTab(request, listener, view = null, asleep = true).also { it.restoreAsleep(url, title) }

    private fun newTab(request: TabRequest, listener: TabListener, view: android.webkit.WebView?, asleep: Boolean) = WebViewTab(
        ids.incrementAndGet(), context, request, listener, desktopUa, mobileUa, if (request.isPrivate) filter.forPrivate() else filter, bridges, devScripts,
        if (request.isPrivate) privateSsl else sslExceptions, view, { dataSaver }, gpcOnAllRequests, { pageScripts }, ::dropSpare,
        startAsleep = asleep,
        // A tab made asleep has not made its profile yet, so its service workers are filtered when it wakes, before anything loads.
        onAwake = { filterServiceWorkers(request.profile, request.isPrivate); if (!request.isPrivate) warmUp(request.profile) },
    ).also { liveTabs += it }

    /** A service worker's requests never reach a tab's WebViewClient: they are filtered through the profile's own hook. */
    private fun filterServiceWorkers(profile: String, isPrivate: Boolean) {
        val multi = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        val key = if (multi) profile else ""
        if (key in filteredWorkers) return
        val rules = if (isPrivate) filter.forPrivate() else filter
        val client = object : android.webkit.ServiceWorkerClient() {
            override fun shouldInterceptRequest(request: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? {
                ProxyApplier.refusal(request, context)?.let { return it }
                val url = request.url.toString()
                val source = ServiceWorkerRules.source(request.requestHeaders.orEmpty()) ?: return null
                return if (rules.shouldBlock(NO_TAB, url, source, false)) blockedResponse(rules, NO_TAB, request) else null
            }
        }
        try {
            val controller = if (multi) ProfileStore.getInstance().getProfile(profile)?.serviceWorkerController else android.webkit.ServiceWorkerController.getInstance()
            if (controller != null) { controller.setServiceWorkerClient(client); filteredWorkers += key }
        } catch (e: Exception) { android.util.Log.w("MdxShields", "service workers are not filtered: ${e.javaClass.simpleName}") }
    }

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

    override var remoteDebugging: Boolean = false
        set(v) { field = v; android.webkit.WebView.setWebContentsDebuggingEnabled(v) }

    override fun deleteProfile(name: String): Boolean {
        if (name == Profiles.DEFAULT || !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return false
        deleted += name
        warm.clear()
        // Written down first, so a process that dies half way still finishes the job at the next start.
        setPendingDeletes(pendingDeletes() + name)
        val store = ProfileStore.getInstance()
        // Delete before anything loads it: getProfile would load the profile, and a loaded one cannot be deleted.
        val gone = try { name !in store.allProfileNames || store.deleteProfile(name) }
        catch (e: IllegalStateException) {
            liveTabs.filter { it.profile == name }.forEach { it.clearCache() }
            runCatching { emptyProfile(name) }
            false
        }
        if (gone) setPendingDeletes(pendingDeletes() - name)
        return gone
    }

    override fun clearProfileData(profile: String) {
        val multi = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        val p = if (multi) ProfileStore.getInstance().getProfile(profile) ?: return else null // without profiles there is one store
        val cookies = p?.cookieManager ?: CookieManager.getInstance()
        val storage = p?.webStorage ?: android.webkit.WebStorage.getInstance()
        // Cookies first: the removal is queued ahead of any request made after this call.
        cookies.removeAllCookies(null); cookies.flush()
        // Also service workers and cache, where the WebView can.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) WebStorageCompat.deleteBrowsingData(storage) {}
        else storage.deleteAllData()
        liveTabs.filter { it.profile == profile }.forEach { it.clearCache() }
    }

    override val canForgetSite: Boolean get() = WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)

    override fun forgetSite(profile: String, host: String, done: () -> Unit): String? {
        if (!canForgetSite) return null
        // A profile that does not exist holds nothing; getProfile does not create it.
        val storage = (if (supportsProfiles) ProfileStore.getInstance().getProfile(profile)?.webStorage else android.webkit.WebStorage.getInstance()) ?: return null
        return try { WebStorageCompat.deleteBrowsingDataForSite(storage, host) { flushCookies(profile.takeIf { supportsProfiles }); done() } }
        catch (e: IllegalArgumentException) { null }
    }

    override fun cookiesFor(url: String, profile: String): String? =
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
            ProfileStore.getInstance().getProfile(profile)?.cookieManager?.getCookie(url)
        else CookieManager.getInstance().getCookie(url)

    private fun jar(profile: String): android.webkit.CookieManager? =
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) ProfileStore.getInstance().getProfile(profile)?.cookieManager else CookieManager.getInstance()

    override fun flushCookies(profile: String?) {
        if (profile != null) { jar(profile)?.flush(); return }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) { val s = ProfileStore.getInstance(); s.allProfileNames.forEach { s.getProfile(it)?.cookieManager?.flush() } }
        else CookieManager.getInstance().flush()
    }

    override fun hasCookies(profile: String, urls: List<String>): Boolean = urls.any { !jar(profile)?.getCookie(it).isNullOrEmpty() }

    override fun clearSiteCookies(profile: String, urls: List<String>) {
        val cm = jar(profile) ?: return
        for (url in urls) {
            val host = Uri.parse(url).host ?: continue
            val names = cm.getCookie(url)?.split(';')?.mapNotNull { it.substringBefore('=').trim().takeIf { n -> n.isNotEmpty() } }.orEmpty()
            // Domain cookies (.example.com) and host-only cookies are different entries: expire both spellings, on every parent domain.
            val domains = host.split('.').let { p -> (0 until p.size - 1).map { p.drop(it).joinToString(".") } }
            for (n in names) {
                // "Secure" is required to overwrite __Secure- cookies (and is valid for every https URL here).
                cm.setCookie(url, "$n=; Max-Age=0; Path=/; Secure")
                for (d in domains) cm.setCookie(url, "$n=; Max-Age=0; Path=/; Domain=$d; Secure")
            }
        }
        cm.flush()
    }

    private companion object {
        const val PENDING_DELETE = "pending_profile_delete"
        /** The tab id the filter is given for a service worker's requests: no real tab has it. */
        const val NO_TAB = -1
    }
}
