package io.github.mackweb.browser.shields

import android.content.Context
import io.github.mackweb.browser.engine.CoalescedBuild
import io.github.mackweb.browser.engine.CookieClicks
import io.github.mackweb.browser.engine.FilterInput
import io.github.mackweb.browser.engine.FilterList
import io.github.mackweb.browser.engine.OnDemand
import io.github.mackweb.browser.engine.RequestFilter
import io.github.mackweb.browser.engine.ShieldCache
import io.github.mackweb.browser.engine.ShieldCacheKey
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * adblock-rust engines (Standard and Strict) over ABP-syntax rules.
 * Rules come from the .abp files in `assets/filters` plus the host lists converted to `||host^$third-party`.
 * Drop a full EasyList / EasyPrivacy text file into `assets/filters/` as an .abp file to extend it: it is picked up as-is.
 */
class AdblockEngine private constructor(initial: State, private val lists: FilterFiles) : FilterEngine {
    /**
     * Handles to query for each mode. A mode matches if any of its handles blocks. [max] is null until the aggressive Maximum list has
     * been compiled (it is only built once somebody picks Maximum), meanwhile Maximum behaves as Strict.
     */
    class State(val std: List<Long>, val strict: List<Long>, val max: List<Long>?, val ruleCount: Int, val genericStd: List<String>, val genericStrict: List<String>, val full: Boolean, val cookie: Long = 0L, val clicks: Long = 0L)

    @Volatile private var state = initial
    /** Queries hold the read lock; swapping in a rebuilt engine takes the write lock so old handles are never freed under a running check. */
    private val lock = java.util.concurrent.locks.ReentrantReadWriteLock()
    /** Opens when the first background load finishes (or fails). Requests wait briefly on it, off the UI thread. */
    private val loaded = java.util.concurrent.CountDownLatch(1)
    @Volatile private var loading = false
    private val builds = CoalescedBuild { Thread(it, "mdx-filter-load").apply { priority = Thread.MIN_PRIORITY; start() } }
    private val maximum = OnDemand()
    /** True once any site (or the default) uses Maximum; only then is the aggressive list compiled and downloaded. */
    var maximumWanted: Boolean
        get() = maximum.wanted
        set(v) { maximum.wanted = v }
    private var appContext: Context? = null
    /** True while some setting hides cookie banners; only then are the cookie lists compiled and downloaded. */
    @Volatile var cookiesWanted = false
    /** True once the cookie engine is compiled, which needs its lists downloaded. */
    val cookiesReady: Boolean get() = state.cookie != 0L
    private fun awaitFull() { if (loading && !state.full) try { loaded.await(2, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) {} }
    /** True once the full engine has replaced the small built-in one. */
    val isFull: Boolean get() = state.full
    @Volatile var loadMillis = 0L
        private set
    @Volatile var loadedFromCache = false
        private set
    @Volatile var loadFailure: String? = null
        private set
    /** Bumped on every completed rebuild; the UI shows it. */
    @Volatile var generation = 0
        private set

    override val name: String get() = "adblock-rust ${NativeShields.version().substringAfter(' ')} (${"%,d".format(state.ruleCount)} rules${if (state.full) "" else ", loading lists"})"

    private fun handlesFor(st: State, mode: ShieldsMode): List<Long> = when (mode) {
        // Asked on every request. With the Maximum list not downloaded there is nothing to add, so only the first asking rebuilds;
        // the download itself calls [reload].
        ShieldsMode.MAXIMUM -> { if (st.max == null) maximum.ask(::reload); st.max ?: st.strict }
        ShieldsMode.STRICT -> st.strict
        else -> st.std
    }

    override fun matches(url: String, host: String, pageHost: String, thirdParty: Boolean, strict: Boolean): Boolean =
        matches(url, host, pageHost, thirdParty, if (strict) ShieldsMode.STRICT else ShieldsMode.STANDARD)

    override fun matches(url: String, host: String, pageHost: String, thirdParty: Boolean, mode: ShieldsMode): Boolean = verdict(url, pageHost, mode, null) == "!"

    /**
     * null = allow, "!" = block, anything else = a `data:` URL to answer with because a `$redirect` rule matched.
     * [type] is the request type when the platform knows it, else guessed from the path.
     */
    fun verdict(url: String, pageHost: String, mode: ShieldsMode, type: String?): String? {
        awaitFull()
        val src = "https://$pageHost/"
        val ty = type ?: typeOf(url)
        lock.readLock().lock()
        try {
            var block = false
            for (h in handlesFor(state, mode)) {
                val r = NativeShields.nativeCheckEx(h, url, src, ty) ?: continue
                if (r != "!") return r
                block = true
            }
            return if (block) "!" else null
        } finally { lock.readLock().unlock() }
    }

    /** CSS selectors (one per line) to hide on [url]. Empty when nothing applies. */
    fun cosmeticSelectors(url: String, strict: Boolean): List<String> = cosmeticSelectors(url, if (strict) ShieldsMode.STRICT else ShieldsMode.STANDARD)

    fun cosmeticSelectors(url: String, mode: ShieldsMode): List<String> {
        awaitFull()
        lock.readLock().lock()
        try {
            val st = state
            val site = handlesFor(st, mode).flatMap { h -> NativeShields.nativeCosmetic(h, url).let { if (it.isEmpty()) emptyList() else it.split('\n') } }
            // adblock-rust hands generic class/id rules out only against a page's real classes and ids, so the small built-in `##sel` rules are applied directly.
            return site + (if (mode.strictLike) st.genericStrict else st.genericStd)
        } finally { lock.readLock().unlock() }
    }

    /** [scriptlets] for the main thread: null, instead of waiting, while the first load of the lists is still running. */
    fun scriptletsNow(url: String, mode: ShieldsMode): String? = if (loading && !state.full && loaded.count > 0L) null else scriptlets(url, mode)

    /** Scriptlet JavaScript for [url] in [mode], or "" when no `##+js` rule applies. One self-contained script, safe to run in the page's main world. */
    fun scriptlets(url: String, mode: ShieldsMode): String {
        awaitFull()
        lock.readLock().lock()
        try {
            val parts = handlesFor(state, mode).map { NativeShields.nativeScriptlets(it, url) }.filter { it.isNotEmpty() }
            return joinScriptlets(parts)
        } finally { lock.readLock().unlock() }
    }

    // The cookie-banner engine is separate from the ad engines: its exceptions and theirs do not reach each other. Callers decide
    // whether the page wants it (see CookieBanners). None of these wait for a load: with no engine yet there is nothing to hide.
    private fun <T> cookie(none: T, query: (Long) -> T): T {
        lock.readLock().lock()
        try { val h = state.cookie; return if (h == 0L) none else query(h) } finally { lock.readLock().unlock() }
    }

    /** null = not on the cookie lists, "!" = block, otherwise a `data:` replacement body. */
    fun cookieVerdict(url: String, pageHost: String): String? = cookie(null) { NativeShields.nativeCheckEx(it, url, "https://$pageHost/", typeOf(url)) }

    /** The cookie lists' selectors for [url] that do not depend on the page's classes and ids. */
    fun cookieSelectors(url: String): List<String> = cookie(emptyList()) { h -> NativeShields.nativeCosmetic(h, url).split('\n').filter { it.isNotEmpty() } }

    /** Generic cookie-list selectors for the classes and ids a page of [url] has. */
    fun cookieClassIdSelectors(url: String, classes: List<String>, ids: List<String>): List<String> =
        cookie(emptyList()) { h -> NativeShields.nativeClassId(h, url, classes.joinToString("\n"), ids.joinToString("\n")).split('\n').filter { it.isNotEmpty() } }

    /** `selector<TAB>style` lines of the cookie lists' `:style()` rules for [url]. */
    fun cookieStyleRules(url: String): String = cookie("") { NativeShields.nativeStyleRules(it, url) }

    /** The clicks uBlock's cookie list asks for on [url], as JavaScript; "" when none. */
    fun cookieClicks(url: String): String {
        lock.readLock().lock()
        try { val h = state.clicks; return if (h == 0L) "" else NativeShields.nativeScriptlets(h, url) } finally { lock.readLock().unlock() }
    }

    /** What is loaded, for Settings: one row per list with its source and rule count. */
    class ListInfo(val list: FilterList, val source: String, val rules: Int?, val active: Boolean)
    fun breakdown(): List<ListInfo> = lists.breakdown(maxBuilt = state.max != null, cookiesBuilt = cookiesReady)

    /** Rebuilds the engines from the current list files off the main thread (after a download). No-op before the first load. */
    fun reload() {
        val ctx = appContext ?: return
        builds.request { build(ctx) }
    }

    /**
     * Builds the full engines off the main thread and swaps them in. Compiled engines are cached as snapshots in
     * `filesDir/shields_cache/`, keyed by the library version plus a SHA-256 of every filter file that feeds the engine
     * (see [ShieldCacheKey]), so changing any list (a download, or the bundled copy) rebuilds just that slot and an unchanged one
     * loads in a few milliseconds.
     */
    private fun upgradeAsync(context: Context) {
        appContext = context
        loading = true
        reload()
    }

    private fun build(context: Context) {
        val t0 = System.nanoTime()
        val fresh = ArrayList<Long>()
        try {
            val cache = cacheOf(context)
            val resources = try { context.assets.open("filters/resources.json").bufferedReader().use { it.readText() } } catch (_: Exception) { "" }
            fun res(h: Long) { if (h != 0L && resources.isNotEmpty()) NativeShields.nativeUseResources(h, resources) }
            val core = lists.coreInputs()
            val big = compiled(cache, "standard", core.big + smallStd(context)) {
                val text = StringBuilder(); var n = 0
                for (inp in core.big) n += lists.appendRules(inp, text)
                text.append(standardText(context))
                text.toString() to n
            }
            if (big.handle == 0L) { loadFailure = "engine build failed"; loaded.countDown(); return }
            fresh += big.handle; res(big.handle)
            val quick = core.quick?.let { q -> compiled(cache, "quickfix", listOf(q)) { val sb = StringBuilder(); val n = lists.appendRules(q, sb); sb.toString() to n } }
            if (quick != null && quick.handle != 0L) { fresh += quick.handle; res(quick.handle) }
            val strictIn = lists.enhancedInputs() + strictInputs(context)
            val strictExtra = compiled(cache, "strict", strictIn) {
                val text = StringBuilder(strictOnlyText(context)).append('\n'); var n = 0
                for (inp in lists.enhancedInputs()) n += lists.appendRules(inp, text)
                text.toString() to n
            }
            fresh += strictExtra.handle; res(strictExtra.handle)
            var maxHandle = 0L
            val wantMax = maximumWanted || state.max != null
            val maxIn = lists.maximumInputs()
            if (wantMax && maxIn.isNotEmpty()) {
                val m = compiled(cache, "maximum", maxIn) { val text = StringBuilder(); var n = 0; for (inp in maxIn) n += lists.appendRules(inp, text); text.toString() to n }
                maxHandle = m.handle; if (maxHandle != 0L) { fresh += maxHandle; res(maxHandle) }
            }
            var cookieHandle = 0L
            val cookieIn = lists.cookieInputs()
            if ((cookiesWanted || state.cookie != 0L) && cookieIn.isNotEmpty()) {
                val c = compiled(cache, "cookies", cookieIn) { val text = StringBuilder(); var n = 0; for (inp in cookieIn) n += lists.appendRules(inp, text); text.toString() to n }
                cookieHandle = c.handle; if (cookieHandle != 0L) { fresh += cookieHandle; res(cookieHandle) }
            }
            // The trusted click rules get an engine of their own, holding them and the one scriptlet they call: no other
            // list is compiled with the permission, and no other engine is given the scriptlet.
            var clickHandle = 0L
            val clickIn = lists.clickInputs()
            if (cookieHandle != 0L && clickIn.isNotEmpty()) {
                val c = compiled(cache, "cookie-clicks", clickIn, NativeShields::nativeNewTrusted) {
                    val all = StringBuilder(); for (inp in clickIn) lists.appendRules(inp, all)
                    val rules = all.lineSequence().filter(CookieClicks::isClickRule).toList()
                    rules.joinToString("\n") to rules.size
                }
                clickHandle = c.handle
                if (clickHandle != 0L) {
                    fresh += clickHandle
                    val script = context.assets.open("filters/${CookieClicks.SCRIPT}").bufferedReader().use { it.readText() }
                    NativeShields.nativeUseResources(clickHandle, CookieClicks.resourcesJson(script))
                }
            }
            loadedFromCache = big.fromSnapshot
            val core1 = listOfNotNull(big.handle, quick?.handle?.takeIf { it != 0L })
            val strictL = core1 + strictExtra.handle
            val cur = state
            val total = big.count + (quick?.count ?: 0)
            val next = State(core1, strictL, if (maxHandle != 0L) strictL + maxHandle else null, total, cur.genericStd, cur.genericStrict, true, cookieHandle, clickHandle)
            val old: State
            lock.writeLock().lock()
            try { old = state; state = next; generation++ } finally { lock.writeLock().unlock() }
            if (old.full) { // free the engines this one replaced (the small boot engines stay: they are shared and tiny)
                val keep = (next.std + next.strict + (next.max ?: emptyList()) + next.cookie + next.clicks).toSet()
                (old.std + old.strict + (old.max ?: emptyList()) + old.cookie + old.clicks).toSet().filter { it != 0L && it !in keep }.forEach { NativeShields.nativeFree(it) }
            }
            loadFailure = null
        } catch (e: Throwable) { loadFailure = e.toString() }
        loadMillis = (System.nanoTime() - t0) / 1_000_000
        loaded.countDown()
        android.util.Log.i("MdxShields", "full engine ${if (state.full) "ready" else "FAILED $loadFailure"} in ${loadMillis} ms, cache=$loadedFromCache, rules=${state.ruleCount}, max=${state.max != null}")
    }

    companion object {
        /** The live engine, so a background list download can ask it to rebuild. */
        @Volatile var current: java.lang.ref.WeakReference<AdblockEngine>? = null

        class Compiled(val handle: Long, val count: Int, val fromSnapshot: Boolean)

        /**
         * An engine for [inputs]: from the snapshot when its key matches and it deserialises, otherwise compiled from [text] and then
         * snapshotted. Logs `snapshot load` or `fresh compile` with the exact milliseconds.
         */
        internal fun compiled(
            cache: ShieldCache, slot: String, inputs: List<FilterInput>, build: (String) -> Long = NativeShields::nativeNew, text: () -> Pair<String, Int>,
        ): Compiled {
            val tKey = System.nanoTime()
            // "+rules2": which lines of a list are compiled changed (FilterFiles.allowedRule), so older snapshots must not be reused.
            val key = ShieldCacheKey.compute(NativeShields.version() + "+rules2", inputs)
            val keyMs = (System.nanoTime() - tKey) / 1_000_000
            val t0 = System.nanoTime()
            cache.load(slot, key)?.let { snap ->
                val h = NativeShields.nativeDeserialize(snap.payload)
                if (h != 0L) {
                    android.util.Log.i("MdxShields", "$slot: snapshot load ${(System.nanoTime() - t0) / 1_000_000} ms (key hash ${keyMs} ms, ${snap.ruleCount} rules)")
                    return Compiled(h, snap.ruleCount, true)
                }
                cache.discard(slot, key) // deserialised badly: a snapshot from a different engine build; compile fresh below
            }
            val (rules, count) = text()
            val h = build(rules)
            val compileMs = (System.nanoTime() - t0) / 1_000_000
            var wrote = "no snapshot"
            if (h != 0L) NativeShields.nativeSerialize(h)?.let { b ->
                val tw = System.nanoTime()
                wrote = if (cache.store(slot, key, count, b)) "snapshot ${b.size / 1024} KB written in ${(System.nanoTime() - tw) / 1_000_000} ms" else "snapshot write failed"
            }
            android.util.Log.i("MdxShields", "$slot: fresh compile $compileMs ms (key hash $keyMs ms, $count rules, $wrote)")
            return Compiled(h, count, false)
        }

        internal fun cacheOf(context: Context): ShieldCache = ShieldCache(java.io.File(context.filesDir, "shields_cache")).also { c ->
            c.sweep(setOf("standard", "quickfix", "strict", "maximum", "cookies", "cookie-clicks", "boot-standard", "boot-strict"))
            context.cacheDir.listFiles { f -> f.name.startsWith("filters-") }?.forEach { it.delete() } // the pre-1.2 cache location
        }

        private fun asset(context: Context, n: String) = FilterInput("filters/$n") { context.assets.open("filters/$n") }
        private fun smallStd(context: Context) = listOf(asset(context, "standard.txt")) + extras(context).filter { !it.startsWith("strict") }.map { asset(context, it) }
        private fun smallStrict(context: Context) = listOf(asset(context, "strict.txt")) + extras(context).filter { it.startsWith("strict") }.map { asset(context, it) }
        internal fun strictInputs(context: Context) = smallStrict(context)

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
        fun fromAssets(context: Context, lists: FilterFiles = FilterFiles.of(context)): AdblockEngine? {
            if (!NativeShields.available) return null
            return try {
                val stdRules = standardText(context).lines()
                val strictRules = stdRules + strictOnlyText(context).lines()
                val cache = cacheOf(context)
                val a = compiled(cache, "boot-standard", smallStd(context)) { stdRules.joinToString("\n") to stdRules.size }.handle
                val b = compiled(cache, "boot-strict", smallStd(context) + smallStrict(context)) { strictRules.joinToString("\n") to strictRules.size }.handle
                fun generic(l: List<String>) = l.map { it.trim() }.filter { it.startsWith("##") }.map { it.removePrefix("##") }
                if (a == 0L || b == 0L) null
                else AdblockEngine(State(listOf(a), listOf(b), null, strictRules.size, generic(stdRules), generic(strictRules), false), lists).also { e ->
                    current = java.lang.ref.WeakReference(e)
                    if (context.assets.list("filters")?.contains("easylist.lst") == true) e.upgradeAsync(context.applicationContext)
                }
            } catch (e: Exception) { null }
        }
    }
}

/**
 * One script from each engine's scriptlets. Every part declares what it uses (`class JSONPath`, say), so each gets a block of
 * its own: two declarations of one name in the same scope are a syntax error, and then none of them runs.
 */
internal fun joinScriptlets(parts: List<String>): String = parts.joinToString("\n") { "try{\n$it\n}catch(e){}" }
