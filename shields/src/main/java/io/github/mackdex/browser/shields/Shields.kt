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
class SiteShields(private val context: Context) {
    private var prefs = context.getSharedPreferences("shields", Context.MODE_PRIVATE)
    private val modes = ConcurrentHashMap<String, ShieldsMode>()

    private var def: ShieldsMode = ShieldsMode.STANDARD

    /** Switches to another profile's modes. [suffix] is "" for the default profile, "_<id>" for others. */
    fun load(suffix: String) {
        prefs = context.getSharedPreferences("shields$suffix", Context.MODE_PRIVATE)
        modes.clear()
        try { JSONObject(prefs.getString("sites", "{}")).let { j -> j.keys().forEach { k -> modes[k] = ShieldsMode.parse(j.getString(k)) } } } catch (_: Exception) {}
        def = ShieldsMode.parse(prefs.getString("default", null))
    }

    var defaultMode: ShieldsMode
        get() = def
        set(v) { def = v; prefs.edit().putString("default", v.name).apply() }

    init { load("") }

    fun modeFor(host: String): ShieldsMode = modes[host.lowercase()] ?: defaultMode

    /** Forget everything in the currently loaded profile scope (used for the guest session). */
    fun clearAll() { modes.clear(); def = ShieldsMode.STANDARD; prefs.edit().clear().apply() }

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
class AdblockEngine private constructor(initial: State) : FilterEngine {
    /** Handles to query for each mode, the rule count and the generic `##sel` rules applied directly. A mode matches if any handle blocks. */
    class State(val std: List<Long>, val strict: List<Long>, val ruleCount: Int, val genericStd: List<String>, val genericStrict: List<String>, val full: Boolean)

    @Volatile private var state = initial
    /** Opens when the background load finishes (or fails). Requests wait briefly on it, off the UI thread, so a page that starts loading during launch is still filtered by the full lists. */
    private val loaded = java.util.concurrent.CountDownLatch(1)
    @Volatile private var loading = false
    private fun awaitFull() { if (loading && !state.full) try { loaded.await(2, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) {} }
    /** True once the EasyList + EasyPrivacy engine has replaced the small built-in one. */
    val isFull: Boolean get() = state.full
    @Volatile var loadMillis = 0L
        private set
    @Volatile var loadedFromCache = false
        private set
    @Volatile var loadFailure: String? = null
        private set

    override val name: String get() = "adblock-rust ${NativeShields.version().substringAfter(' ')} (${"%,d".format(state.ruleCount)} rules${if (state.full) "" else ", loading lists"})"

    override fun matches(url: String, host: String, pageHost: String, thirdParty: Boolean, strict: Boolean): Boolean {
        awaitFull()
        val st = state
        val src = "https://$pageHost/"
        val type = typeOf(url)
        return (if (strict) st.strict else st.std).any { NativeShields.nativeCheck(it, url, src, type) }
    }

    /** CSS selectors (one per line) to hide on [url]. Empty when nothing applies. */
    fun cosmeticSelectors(url: String, strict: Boolean): List<String> {
        awaitFull()
        val st = state
        val site = (if (strict) st.strict else st.std).flatMap { h -> NativeShields.nativeCosmetic(h, url).let { if (it.isEmpty()) emptyList() else it.split('\n') } }
        // adblock-rust hands generic class/id rules out only against a page's real classes and ids, so the small built-in `##sel` rules are applied directly.
        return site + (if (strict) st.genericStrict else st.genericStd)
    }

    /**
     * Builds the EasyList + EasyPrivacy engine off the main thread and swaps it in. The compiled engine is cached in
     * [cacheDir] (keyed by install time and library version), so only the first launch after an install or list change parses text.
     */
    private fun upgradeAsync(context: Context) {
        loading = true
        Thread({
            val t0 = System.nanoTime()
            try {
                val assets = context.assets
                val lists = listOf("easylist.lst", "easyprivacy.lst")
                val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime // new install = new lists
                val sig = "$installed-" + NativeShields.version().replace(' ', '_')
                val cache = java.io.File(context.cacheDir, "filters-$sig.bin")
                var handle = 0L; var count = 0
                if (cache.isFile) {
                    val bytes = cache.readBytes()
                    if (bytes.size > 8) {
                        count = java.nio.ByteBuffer.wrap(bytes, 0, 4).int
                        handle = NativeShields.nativeDeserialize(bytes.copyOfRange(4, bytes.size))
                        loadedFromCache = handle != 0L
                    }
                }
                if (handle == 0L) {
                    val text = StringBuilder()
                    for (n in lists) assets.open("filters/$n").bufferedReader().use { r -> r.forEachLine { l -> if (l.isNotEmpty() && !l.startsWith("!") && !l.startsWith("[")) { text.append(l).append('\n'); count++ } } }
                    text.append(standardText(context))
                    handle = NativeShields.nativeNew(text.toString())
                    if (handle != 0L) {
                        NativeShields.nativeSerialize(handle)?.let { b ->
                            context.cacheDir.listFiles { f -> f.name.startsWith("filters-") && f != cache }?.forEach { it.delete() }
                            val out = ByteArray(b.size + 4); java.nio.ByteBuffer.wrap(out).putInt(count); System.arraycopy(b, 0, out, 4, b.size)
                            cache.writeBytes(out)
                        }
                    }
                }
                if (handle == 0L) { loadFailure = "engine build failed"; loaded.countDown(); return@Thread }
                val cur = state
                // Strict adds only its own small lists on top; the big engine is shared.
                val strictExtra = NativeShields.nativeNew(strictOnlyText(context))
                state = State(listOf(handle), listOf(handle, strictExtra), count + cur.ruleCount, cur.genericStd, cur.genericStrict, true)
            } catch (e: Throwable) { loadFailure = e.toString() }
            loadMillis = (System.nanoTime() - t0) / 1_000_000
            loaded.countDown()
            android.util.Log.i("MdxShields", "full engine ${if (state.full) "ready" else "FAILED $loadFailure"} in ${loadMillis} ms, cache=$loadedFromCache, rules=${state.ruleCount}")
        }, "mdx-filter-load").apply { priority = Thread.MIN_PRIORITY; start() }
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

        private fun read(context: Context, n: String) = context.assets.open("filters/$n").bufferedReader().readLines()
        private fun extras(context: Context) = (context.assets.list("filters") ?: emptyArray()).filter { it.endsWith(".abp") }.sorted()

        /** Small built-in standard rules (host list + path/cosmetic extras), as ABP text. */
        internal fun standardText(context: Context): String =
            (abp(read(context, "standard.txt")) + extras(context).filter { !it.startsWith("strict") }.flatMap { read(context, it) }).joinToString("\n")

        /** Rules that only Strict adds. */
        internal fun strictOnlyText(context: Context): String =
            (abp(read(context, "strict.txt")) + extras(context).filter { it.startsWith("strict") }.flatMap { read(context, it) }).joinToString("\n")

        /** Returns at once with the small built-in engine; EasyList and EasyPrivacy load on a background thread. */
        fun fromAssets(context: Context): AdblockEngine? {
            if (!NativeShields.available) return null
            return try {
                val stdRules = standardText(context).lines()
                val strictRules = stdRules + strictOnlyText(context).lines()
                val a = NativeShields.nativeNew(stdRules.joinToString("\n"))
                val b = NativeShields.nativeNew(strictRules.joinToString("\n"))
                fun generic(l: List<String>) = l.map { it.trim() }.filter { it.startsWith("##") }.map { it.removePrefix("##") }
                if (a == 0L || b == 0L) null
                else AdblockEngine(State(listOf(a), listOf(b), strictRules.size, generic(stdRules), generic(strictRules), false)).also { e ->
                    if (context.assets.list("filters")?.contains("easylist.lst") == true) e.upgradeAsync(context.applicationContext)
                }
            } catch (e: Exception) { null }
        }
    }
}
