package io.github.mackdex.browser.shields

import android.content.Context
import io.github.mackdex.browser.engine.RequestFilter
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
    @Volatile var onBlocked: ((tabId: Int) -> Unit)? = null

    private fun day() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    /** Requests blocked since local midnight, kept across restarts. */
    fun blockedToday(): Int {
        if (stats.getString("day", "") != day()) { today.set(0); stats.edit().putString("day", day()).putInt("count", 0).apply() }
        return today.get()
    }

    private fun countToday() {
        val n = today.incrementAndGet()
        val now = System.currentTimeMillis()
        if (now - lastSave > 5000) { lastSave = now; stats.edit().putString("day", day()).putInt("count", n).apply() }
    }

    val engineName: String get() = engine.name
    fun blockedCount(tabId: Int): Int = blocked[tabId]?.get() ?: 0
    fun strippedTotal(): Int = stripped.get()

    /** JS that injects a `display:none` stylesheet of cosmetic rules for [url]; null when off or nothing to hide. Safe to run twice. */
    fun cosmeticScript(url: String): String? {
        val eng = engine as? AdblockEngine ?: return null
        val host = hostOf(url) ?: return null
        val mode = sites.modeFor(host)
        if (mode == ShieldsMode.OFF || isMeetingHost(host)) return null
        val sel = eng.cosmeticSelectors(url, mode == ShieldsMode.STRICT).filter { !it.contains('\\') && !it.contains('`') }.take(2000)
        if (sel.isEmpty()) return null
        val css = sel.joinToString(",") + "{display:none!important}"
        val lit = JSONObject.quote(css)
        return "(function(){function a(){var d=document.documentElement;if(!d){return setTimeout(a,20)}if(document.getElementById('mdx-cosmetic'))return;var s=document.createElement('style');s.id='mdx-cosmetic';s.textContent=$lit;d.appendChild(s)}a()})()"
    }

    override fun onNavigation(tabId: Int, url: String) { blocked.remove(tabId) }

    override fun shouldBlock(tabId: Int, url: String, sourceUrl: String?, isMainFrame: Boolean): Boolean {
        if (isMainFrame || sourceUrl == null) return false
        val host = hostOf(url) ?: return false
        val pageHost = hostOf(sourceUrl) ?: return false
        val mode = sites.modeFor(pageHost)
        if (mode == ShieldsMode.OFF) return false
        val third = registrable(host) != registrable(pageHost)
        if (!third || isMeetingHost(host)) return false
        if (sites.ssoProtection && SsoAllowlist.covers(url, sourceUrl)) return false
        val hit = engine.matches(url, host, pageHost, third, mode == ShieldsMode.STRICT)
        if (hit) { android.util.Log.d("MackDexShields", "blocked $url (page $pageHost)"); blocked.getOrPut(tabId) { AtomicInteger() }.incrementAndGet(); countToday(); onBlocked?.invoke(tabId) }
        return hit
    }

    override fun rewriteNavigation(url: String): String {
        val host = hostOf(url) ?: return url
        if (sites.modeFor(host) == ShieldsMode.OFF) return url
        val clean = TrackingParams.strip(url)
        if (clean != url) stripped.incrementAndGet()
        return clean
    }

    companion object {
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

        fun isMeetingHost(host: String) = MEETING.any { host == it || host.endsWith(".$it") }
    }
}
