package io.github.mackdex.browser.shields

import android.content.Context
import io.github.mackdex.browser.engine.RequestFilter
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Per-site protection level. */
enum class ShieldsMode(val label: String) {
    STANDARD("Standard"), STRICT("Strict"), OFF("Off");

    companion object { fun parse(v: String?) = values().firstOrNull { it.name == v } ?: STANDARD }
}

/** Answers "is this sub-resource a tracker or ad?". adblock-rust implements this over compiled filter lists. */
interface FilterEngine {
    val name: String
    fun matches(url: String, host: String, pageHost: String, thirdParty: Boolean, strict: Boolean): Boolean
}

/** Per-site modes, kept in app-private preferences. Private tabs read it but the UI does not write for them. */
class SiteShields(context: Context) {
    private val prefs = context.getSharedPreferences("shields", Context.MODE_PRIVATE)
    private val modes = ConcurrentHashMap<String, ShieldsMode>().also { m ->
        try { JSONObject(prefs.getString("sites", "{}")).let { j -> j.keys().forEach { k -> m[k] = ShieldsMode.parse(j.getString(k)) } } } catch (_: Exception) {}
    }

    var defaultMode: ShieldsMode = ShieldsMode.parse(prefs.getString("default", null))
        set(v) { field = v; prefs.edit().putString("default", v.name).apply() }

    fun modeFor(host: String): ShieldsMode = modes[host.lowercase()] ?: defaultMode

    fun setMode(host: String, mode: ShieldsMode) {
        val h = host.lowercase()
        if (mode == defaultMode) modes.remove(h) else modes[h] = mode
        val j = JSONObject(); modes.forEach { (k, v) -> j.put(k, v.name) }
        prefs.edit().putString("sites", j.toString()).apply()
    }
}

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
        val hit = engine.matches(url, host, pageHost, third, mode == ShieldsMode.STRICT)
        if (hit) { blocked.getOrPut(tabId) { AtomicInteger() }.incrementAndGet(); countToday() }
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

/** Removes well-known click-tracking query parameters. Everything else in the URL is kept as it was. */
object TrackingParams {
    private val EXACT = setOf("fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "twclid", "ttclid", "li_fat_id",
        "mc_eid", "mc_cid", "igshid", "_hsenc", "_hsmi", "__hssc", "__hstc", "__hsfp", "hsctatracking", "mkt_tok", "vero_id", "oly_anon_id",
        "oly_enc_id", "ref_src", "ref_url", "s_cid", "trk", "trkinfo", "ocid", "_ga", "_gl", "rb_clickid", "wickedid", "spm")

    fun strip(url: String): String {
        val q = url.indexOf('?')
        if (q < 0) return url
        val hash = url.indexOf('#', q).let { if (it < 0) url.length else it }
        val query = url.substring(q + 1, hash)
        if (query.isEmpty()) return url
        val kept = query.split('&').filter { part ->
            val k = part.substringBefore('=').lowercase()
            !(k.startsWith("utm_") || k in EXACT)
        }
        if (kept.size == query.split('&').size) return url
        return url.substring(0, q) + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + url.substring(hash)
    }
}

/** Host and host/path-prefix lists from `assets/filters`. Subdomains match; a leading `www.` is irrelevant. */
class HostListEngine(standard: List<String>, strict: List<String>) : FilterEngine {
    override val name = "host list (${standard.size + strict.size} rules)"
    private class Rule(val host: String, val path: String?)
    private val std = parse(standard)
    private val strictOnly = parse(strict)

    private fun parse(lines: List<String>): Map<String, List<Rule>> {
        val m = HashMap<String, MutableList<Rule>>()
        for (raw in lines) {
            val l = raw.trim()
            if (l.isEmpty() || l.startsWith("#")) continue
            val slash = l.indexOf('/')
            val host = (if (slash < 0) l else l.substring(0, slash)).lowercase()
            m.getOrPut(host) { ArrayList() } += Rule(host, if (slash < 0) null else l.substring(slash))
        }
        return m
    }

    override fun matches(url: String, host: String, pageHost: String, thirdParty: Boolean, strict: Boolean): Boolean {
        var h = host
        while (true) {
            if (hit(std[h], url) || (strict && hit(strictOnly[h], url))) return true
            val dot = h.indexOf('.')
            if (dot < 0 || h.indexOf('.', dot + 1) < 0) return false // stop at the registrable domain
            h = h.substring(dot + 1)
        }
    }

    private fun hit(rules: List<Rule>?, url: String): Boolean {
        if (rules == null) return false
        for (r in rules) { if (r.path == null) return true; if (url.substringAfter("//").substringAfter('/', "").let { "/$it" }.startsWith(r.path)) return true }
        return false
    }

    companion object {
        fun fromAssets(context: Context): HostListEngine {
            fun read(n: String) = try { context.assets.open("filters/$n").bufferedReader().use { it.readLines() } } catch (_: Exception) { emptyList() }
            return HostListEngine(read("standard.txt"), read("strict.txt"))
        }
    }
}

/**
 * adblock-rust engines (Standard and Strict) over ABP-syntax rules.
 * Rules come from the .abp files in `assets/filters` plus the host lists converted to `||host^$third-party`.
 * Drop a full EasyList / EasyPrivacy text file into `assets/filters/` as an .abp file to extend it: it is picked up as-is.
 */
class AdblockEngine private constructor(private val std: Long, private val strict: Long, private val ruleCount: Int, private val genericStd: List<String>, private val genericStrict: List<String>) : FilterEngine {
    override val name = "adblock-rust ${NativeShields.version().substringAfter(' ')} ($ruleCount rules)"

    override fun matches(url: String, host: String, pageHost: String, thirdParty: Boolean, strict: Boolean): Boolean {
        val h = if (strict) this.strict else std
        val src = "https://$pageHost/"
        return NativeShields.nativeCheck(h, url, src, typeOf(url))
    }

    /** CSS selectors (one per line) to hide on [url]. Empty when nothing applies. */
    fun cosmeticSelectors(url: String, strict: Boolean): List<String> {
        val s = NativeShields.nativeCosmetic(if (strict) this.strict else std, url)
        val site = if (s.isEmpty()) emptyList() else s.split('\n')
        // adblock-rust hands generic class/id rules out only against a page's real classes and ids, so plain `##sel` rules are applied directly.
        return site + (if (strict) genericStrict else genericStd)
    }

    companion object {
        /** WebView does not say what a sub-resource is, so guess from the path. */
        fun typeOf(url: String): String {
            val p = url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()
            return when (p) {
                "js", "mjs" -> "script"
                "css" -> "stylesheet"
                "png", "jpg", "jpeg", "gif", "webp", "svg", "ico", "avif" -> "image"
                "woff", "woff2", "ttf", "otf" -> "font"
                "mp4", "webm", "mp3", "ogg", "m3u8" -> "media"
                "html", "htm" -> "subdocument"
                else -> "xmlhttprequest"
            }
        }

        private fun abp(lines: List<String>): List<String> = lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { "||$it" + (if (it.contains('/')) "" else "^") + "\$third-party" }

        fun fromAssets(context: Context): AdblockEngine? {
            if (!NativeShields.available) return null
            return try {
                fun read(n: String) = context.assets.open("filters/$n").bufferedReader().readLines()
                val extra = (context.assets.list("filters") ?: emptyArray()).filter { it.endsWith(".abp") }.sorted()
                val extraStd = extra.filter { !it.startsWith("strict") }.flatMap { read(it) }
                val extraStrict = extra.filter { it.startsWith("strict") }.flatMap { read(it) }
                val stdRules = abp(read("standard.txt")) + extraStd
                val strictRules = stdRules + abp(read("strict.txt")) + extraStrict
                val a = NativeShields.nativeNew(stdRules.joinToString("\n"))
                val b = NativeShields.nativeNew(strictRules.joinToString("\n"))
                fun generic(l: List<String>) = l.map { it.trim() }.filter { it.startsWith("##") }.map { it.removePrefix("##") }
                if (a == 0L || b == 0L) null else AdblockEngine(a, b, strictRules.size, generic(stdRules), generic(strictRules))
            } catch (e: Exception) { null }
        }
    }
}
