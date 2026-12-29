package io.github.mackweb.browser.shields

import android.content.Context
import io.github.mackweb.browser.engine.BackgroundCache
import io.github.mackweb.browser.engine.CookieBanners
import io.github.mackweb.browser.engine.Replacement
import io.github.mackweb.browser.engine.RequestFilter
import io.github.mackweb.browser.engine.SafeHosts
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The browser's request filter: per-site modes, blocked counters, tracking-parameter stripping.
 * Rules: never block a main frame, never block first-party requests, answer 204 (done by the engine), exempt meeting hosts.
 */
class ShieldsRequestFilter(context: Context, val sites: SiteShields = SiteShields(context), private val engine: FilterEngine = AdblockEngine.fromAssets(context) ?: HostListEngine.fromAssets(context)) : RequestFilter {
    private val blocked = ConcurrentHashMap<Int, AtomicInteger>()
    private val stripped = AtomicInteger()
    private val stats = context.getSharedPreferences("shield_stats", Context.MODE_PRIVATE)
    private val today = AtomicInteger(if (stats.getString("day", "") == day()) stats.getInt("count", 0) else 0)
    private var lastSave = 0L
    /** Called for every request adblock-rust really blocked (any thread), with the tab that made it. */
    @Volatile var onBlocked: ((tabId: Int, host: String) -> Unit)? = null
    /** Where "blocked today" comes from. The browser points it at the shared Shields history; until then the old per-day counter answers. */
    @Volatile var todayProvider: (() -> Int)? = null
    /** False while the constructor loads the settings: the boot thread fetches what is due then. */
    private var started = false

    private fun day() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    /** Requests blocked since local midnight, kept across restarts. */
    fun blockedToday(): Int = todayProvider?.invoke() ?: legacyBlockedToday()

    /** The counter this filter kept before the shared history existed; used once to carry today's number over. */
    fun legacyBlockedToday(): Int {
        if (stats.getString("day", "") != day()) { today.set(0); stats.edit().putString("day", day()).putInt("count", 0).apply() }
        return today.get()
    }

    private fun countToday() {
        val n = today.incrementAndGet()
        val now = System.currentTimeMillis()
        if (now - lastSave > 5000) { lastSave = now; stats.edit().putString("day", day()).putInt("count", n).apply() }
    }

    init {
        sites.onChanged = { (engine as? AdblockEngine)?.let { e -> val m = sites.usesMaximum(); if (m && !e.maximumWanted) { e.maximumWanted = true; e.reload() } else e.maximumWanted = m || e.maximumWanted; wantCookieLists(e, context, fetch = started) } }
        sites.onChanged?.invoke()
        started = true
    }

    /** Compiles the cookie engine once a setting needs it, and fetches its lists (on an unmetered network) when somebody just switched it on. */
    private fun wantCookieLists(e: AdblockEngine, context: Context, fetch: Boolean) {
        if (e.cookiesWanted || !sites.usesCookieBanners()) return
        e.cookiesWanted = true
        e.reload()
        val app = context.applicationContext
        if (fetch) Thread({ try { FilterManager.of(app).runIfDue() } catch (_: Throwable) {} }, "mdx-cookie-lists").apply { priority = Thread.MIN_PRIORITY; start() }
    }

    /** The adblock-rust engine, or null on the host-list fallback. */
    val adblock: AdblockEngine? get() = engine as? AdblockEngine
    val engineName: String get() = engine.name
    fun blockedCount(tabId: Int): Int = blocked[tabId]?.get() ?: 0
    fun strippedTotal(): Int = stripped.get()

    private val mainThread by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val builder by lazy { java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "mdx-cosmetic").apply { isDaemon = true } } }
    /** The hiding scripts of the last few pages: the chrome asks again at every progress step. */
    private val hiding = BackgroundCache<String, String>(8, "", { builder.execute(it) }, { mainThread.post(it) })

    /**
     * JS that injects a `display:none` stylesheet of cosmetic rules for [url]; null when off, nothing to hide, or not built yet. Safe
     * to run twice. Call on the main thread; it never waits. Building takes long (and waits for the lists at start), so it happens on
     * another thread: [onReady] then runs on the main thread, and asking again gives the script. [asker] is the tab, one [onReady] each.
     */
    fun cosmeticScript(url: String, private: Boolean, asker: Any, onReady: () -> Unit): String? {
        val eng = engine as? AdblockEngine ?: return null
        val host = hostOf(url) ?: return null
        val mode = sites.modeFor(host, private)
        if (mode == ShieldsMode.OFF || isMeetingHost(host) || SafeHosts.noPageEdits(host)) return null
        val cookies = sites.hidesCookieBanners(host, mode, private = private)
        val page = url.substringBefore('#')
        // The key holds all the script depends on, so a changed switch or a rebuilt engine never gets the old one.
        return hiding.get("${eng.generation} $mode $cookies $page", asker, { buildCosmetic(eng, page, mode, cookies) }, onReady)?.ifEmpty { null }
    }

    private fun buildCosmetic(eng: AdblockEngine, url: String, mode: ShieldsMode, cookies: Boolean): String {
        val all = eng.cosmeticSelectors(url, mode)
        val css = CosmeticCss.build(all)
        val cookieSelectors = if (cookies) eng.cookieSelectors(url) else emptyList()
        val text = CosmeticCss.textScript(CosmeticCss.textRules(all + cookieSelectors)) ?: ""
        val cookie = if (cookies) cookieSheet(eng, url, cookieSelectors) else ""
        val ads = if (css.isEmpty()) "" else styleScript("mdx-cosmetic", css)
        return ads + cookie + text
    }

    /** The cookie lists' own stylesheet. */
    private fun cookieSheet(eng: AdblockEngine, url: String, selectors: List<String>): String {
        val css = listOf(CosmeticCss.build(selectors, COOKIE_SELECTOR_CAP), CookieBanners.styleCss(eng.cookieStyleRules(url), CosmeticCss::usable))
            .filter { it.isNotEmpty() }.joinToString("\n")
        return if (css.isEmpty()) "" else styleScript("mdx-cookie", css)
    }

    private fun styleScript(id: String, css: String) =
        "(function(){function a(){var d=document.documentElement;if(!d){return setTimeout(a,20)}if(document.getElementById('$id'))return;var s=document.createElement('style');s.id='$id';s.textContent=${JSONObject.quote(css)};d.appendChild(s)}a()})();"

    /** True when cookie banners are to be answered on [url]. Needs no downloaded list: the rules that press the buttons ship with Mack. */
    fun answersCookieBanners(url: String, private: Boolean = false): Boolean {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return false
        val host = hostOf(url) ?: return false
        return sites.hidesCookieBanners(host, protectedHost = !firstPartyBlockable(host), private = private)
    }

    /** True when the page of [url] hides cookie banners and the lists are loaded, so it is worth asking the page for its classes and ids. */
    fun hidesCookieBanners(url: String, private: Boolean = false): Boolean {
        val eng = engine as? AdblockEngine ?: return false
        if (!url.startsWith("https://") && !url.startsWith("http://")) return false
        val host = hostOf(url) ?: return false
        return eng.cookiesReady && sites.hidesCookieBanners(host, protectedHost = !firstPartyBlockable(host), private = private)
    }

    /** JS that hides what the generic cookie rules match among [classes] and [ids] of the page; null when nothing does. */
    fun cookieClassIdScript(url: String, classes: List<String>, ids: List<String>, private: Boolean = false): String? {
        val eng = engine as? AdblockEngine ?: return null
        if (!hidesCookieBanners(url, private)) return null
        val c = classes.filter(CookieBanners::usableToken)
        val i = ids.filter(CookieBanners::usableToken)
        if (c.isEmpty() && i.isEmpty()) return null
        val css = CosmeticCss.build(eng.cookieClassIdSelectors(url, c, i), COOKIE_SELECTOR_CAP)
        if (css.isEmpty()) return null
        return "(function(){var d=document.documentElement;if(!d)return;var s=document.getElementById('mdx-cookie-found');if(!s){s=document.createElement('style');s.id='mdx-cookie-found';d.appendChild(s)}s.appendChild(document.createTextNode(${JSONObject.quote(css + "\n")}))})();"
    }

    /**
     * JS that presses the buttons uBlock's cookie list names for the page of [url]; null when banners are not hidden there or there is
     * nothing to press. Runs once per document, and only on the host it was made for.
     */
    fun cookieClickScript(url: String, private: Boolean = false): String? {
        val eng = engine as? AdblockEngine ?: return null
        if (!hidesCookieBanners(url, private)) return null
        val code = eng.cookieClicks(url)
        if (code.isEmpty()) return null
        return "(function(){if(location.hostname!==${JSONObject.quote(hostOf(url))}||window.__mdxClicks)return;window.__mdxClicks=1;\n$code\n})();"
    }

    override fun onNavigation(tabId: Int, url: String) { blocked.remove(tabId) }

    override fun fingerprintScript(isPrivate: Boolean): String = sites.fingerprintScript(isPrivate)
    override fun onPrivateSessionEnded() = sites.endPrivateSession()

    private val pendingReplacement = ThreadLocal<Replacement?>()
    override fun replacementFor(tabId: Int, url: String): Replacement? = pendingReplacement.get().also { pendingReplacement.set(null) }

    override fun forPrivate(): RequestFilter = privateView

    private val privateView = object : RequestFilter {
        override fun shouldBlock(tabId: Int, url: String, sourceUrl: String?, isMainFrame: Boolean) = blocks(tabId, url, sourceUrl, isMainFrame, private = true)
        override fun onNavigation(tabId: Int, url: String) = this@ShieldsRequestFilter.onNavigation(tabId, url)
        override fun rewriteNavigation(url: String) = rewrite(url, private = true)
        override fun replacementFor(tabId: Int, url: String) = this@ShieldsRequestFilter.replacementFor(tabId, url)
        override fun scriptletsFor(url: String) = scriptlets(url, private = true).orEmpty()
        override fun scriptletsNow(url: String) = scriptlets(url, private = true, wait = false)
        override fun fingerprintScript(isPrivate: Boolean) = this@ShieldsRequestFilter.fingerprintScript(isPrivate)
        override fun onPrivateSessionEnded() = this@ShieldsRequestFilter.onPrivateSessionEnded()
    }

    /** Scriptlets for a main-frame page: only for http(s), never with Shields Off, never on sign-in / payment / meeting hosts. */
    override fun scriptletsFor(url: String): String = scriptlets(url, private = false).orEmpty()
    override fun scriptletsNow(url: String): String? = scriptlets(url, private = false, wait = false)

    /** Null only with [wait] false, while the lists are still loading. */
    private fun scriptlets(url: String, private: Boolean, wait: Boolean = true): String? {
        val eng = engine as? AdblockEngine ?: return ""
        if (!url.startsWith("https://") && !url.startsWith("http://")) return ""
        val host = hostOf(url) ?: return ""
        if (host == "appassets.androidplatform.net") return ""
        val mode = sites.modeFor(host, private)
        if (mode == ShieldsMode.OFF || isMeetingHost(host) || SafeHosts.noPageEdits(host)) return ""
        val code = if (wait) eng.scriptlets(url, mode) else eng.scriptletsNow(url, mode) ?: return null
        // uBlock's scriptlets read a free variable `scriptletGlobals` (their own injector declares it); without it the first call to safeSelf() throws and that scriptlet silently does nothing.
        return if (code.isEmpty()) "" else "(function(){const scriptletGlobals={};\n$code\n})();"
    }

    override fun shouldBlock(tabId: Int, url: String, sourceUrl: String?, isMainFrame: Boolean): Boolean =
        blocks(tabId, url, sourceUrl, isMainFrame, private = false)

    @android.annotation.SuppressLint("LogTagMismatch") // both calls pass the same literal tag
    private fun blocks(tabId: Int, url: String, sourceUrl: String?, isMainFrame: Boolean, private: Boolean): Boolean {
        pendingReplacement.set(null)
        if (isMainFrame || sourceUrl == null) return false
        val host = hostOf(url) ?: return false
        val pageHost = hostOf(sourceUrl) ?: return false
        val mode = sites.modeFor(pageHost, private)
        if (mode == ShieldsMode.OFF) return false
        val third = registrable(host) != registrable(pageHost)
        if (isMeetingHost(host)) return false
        // A page's own ad paths (a site's /banners/ads-*.gif, a first-party ad server) are blocked as the lists say, as Brave and uBlock do, but only by the full
        // engine and never on sign-in, payment or meeting pages, where a first-party path match could break the flow.
        if (!third && (engine !is AdblockEngine || !firstPartyBlockable(pageHost))) return false
        if (sites.ssoProtection && SsoAllowlist.covers(url, sourceUrl)) return false
        val hit = (engine as? AdblockEngine)?.let { e ->
            val v = e.verdict(url, pageHost, mode, null)
                ?: if (sites.hidesCookieBanners(pageHost, mode, protectedHost = !firstPartyBlockable(pageHost), private = private)) e.cookieVerdict(url, pageHost) else null
            if (v != null && v != "!") pendingReplacement.set(Replacement.fromDataUrl(v))
            v != null
        } ?: engine.matches(url, host, pageHost, third, mode)
        if (hit) { if (android.util.Log.isLoggable("MackDexShields", android.util.Log.DEBUG)) android.util.Log.d("MackDexShields", "blocked $url (page $pageHost)"); blocked.getOrPut(tabId) { AtomicInteger() }.incrementAndGet(); countToday(); onBlocked?.invoke(tabId, host) }
        return hit
    }

    override fun rewriteNavigation(url: String): String = rewrite(url, private = false)

    private fun rewrite(url: String, private: Boolean): String {
        val host = hostOf(url) ?: return url
        if (sites.modeFor(host, private) == ShieldsMode.OFF) return url
        val clean = TrackingParams.strip(url)
        if (clean != url) stripped.incrementAndGet()
        return clean
    }

    companion object {
        /** The cookie lists hold far more site-independent selectors than the ad lists do. */
        private const val COOKIE_SELECTOR_CAP = 30_000

        fun hostOf(url: String): String? = try { URI(url).host?.lowercase() } catch (_: Exception) { null }

        private val TWO_LEVEL = setOf("co.uk", "org.uk", "ac.uk", "gov.uk", "com.au", "net.au", "org.au", "co.in", "co.nz", "co.jp", "com.br", "com.cn", "co.za", "com.mx", "com.tr")

        /** eTLD+1 by heuristic (no public-suffix list shipped). */
        fun registrable(host: String): String {
            val p = host.split('.')
            if (p.size <= 2) return host
            val last2 = p.takeLast(2).joinToString(".")
            return if (last2 in TWO_LEVEL && p.size >= 3) p.takeLast(3).joinToString(".") else last2
        }

        /** Hosts the meeting products depend on: never blocked, whatever the list says. */
        private val MEETING = listOf("meet.google.com", "meet.googleapis.com", "teams.microsoft.com", "teams.live.com", "zoom.us", "zoomgov.com",
            "webex.com", "wbx2.com", "jitsi.org", "meet.jit.si", "8x8.vc", "gotomeeting.com", "bluejeans.com", "whereby.com", "zoho.in", "zoho.com")

        /** Whether first-party requests on [pageHost] may be blocked: not on sign-in, payment or meeting hosts. */
        fun firstPartyBlockable(pageHost: String) = !isMeetingHost(pageHost) && !SafeHosts.noPageEdits(pageHost)

        fun isMeetingHost(host: String) = MEETING.any { host == it || host.endsWith(".$it") }
    }
}
