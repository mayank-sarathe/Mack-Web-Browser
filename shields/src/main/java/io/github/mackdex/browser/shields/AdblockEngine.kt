package io.github.mackdex.browser.shields

import android.content.Context
import io.github.mackdex.browser.engine.FilterInput
import io.github.mackdex.browser.engine.RequestFilter
import io.github.mackdex.browser.engine.ShieldCache
import io.github.mackdex.browser.engine.ShieldCacheKey
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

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
     * Builds the EasyList + EasyPrivacy engine off the main thread and swaps it in. Compiled engines are cached as snapshots in
     * `filesDir/shields_cache/`, keyed by the library version plus a SHA-256 of every filter file that feeds the engine
     * (see [ShieldCacheKey]), so changing any list rebuilds it and an unchanged one loads in a few milliseconds.
     */
    private fun upgradeAsync(context: Context) {
        loading = true
        Thread({
            val t0 = System.nanoTime()
            try {
                val cache = cacheOf(context)
                val bigInputs = bigInputs(context)
                val big = compiled(cache, "standard", bigInputs) {
                    val text = StringBuilder(); var n = 0
                    for (nm in LISTS) context.assets.open("filters/$nm").bufferedReader().use { r -> r.forEachLine { l -> if (l.isNotEmpty() && !l.startsWith("!") && !l.startsWith("[")) { text.append(l).append('\n'); n++ } } }
                    text.append(standardText(context))
                    text.toString() to n
                }
                val handle = big.handle; val count = big.count
                if (handle == 0L) { loadFailure = "engine build failed"; loaded.countDown(); return@Thread }
                loadedFromCache = big.fromSnapshot
                val cur = state
                // Strict adds only its own small lists on top; the big engine is shared.
                val strictExtra = compiled(cache, "strict", strictInputs(context)) { strictOnlyText(context) to 0 }.handle
                state = State(listOf(handle), listOf(handle, strictExtra), count + cur.ruleCount, cur.genericStd, cur.genericStrict, true)
            } catch (e: Throwable) { loadFailure = e.toString() }
            loadMillis = (System.nanoTime() - t0) / 1_000_000
            loaded.countDown()
            android.util.Log.i("MdxShields", "full engine ${if (state.full) "ready" else "FAILED $loadFailure"} in ${loadMillis} ms, cache=$loadedFromCache, rules=${state.ruleCount}")
        }, "mdx-filter-load").apply { priority = Thread.MIN_PRIORITY; start() }
    }

    companion object {
        class Compiled(val handle: Long, val count: Int, val fromSnapshot: Boolean)

        /**
         * An engine for [inputs]: from the snapshot when its key matches and it deserialises, otherwise compiled from [text] and then
         * snapshotted. Logs `snapshot load` or `fresh compile` with the exact milliseconds.
         */
        internal fun compiled(cache: ShieldCache, slot: String, inputs: List<FilterInput>, text: () -> Pair<String, Int>): Compiled {
            val tKey = System.nanoTime()
            val key = ShieldCacheKey.compute(NativeShields.version(), inputs)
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
            val h = NativeShields.nativeNew(rules)
            val compileMs = (System.nanoTime() - t0) / 1_000_000
            var wrote = "no snapshot"
            if (h != 0L) NativeShields.nativeSerialize(h)?.let { b ->
                val tw = System.nanoTime()
                wrote = if (cache.store(slot, key, count, b)) "snapshot ${b.size / 1024} KB written in ${(System.nanoTime() - tw) / 1_000_000} ms" else "snapshot write failed"
            }
            android.util.Log.i("MdxShields", "$slot: fresh compile $compileMs ms (key hash $keyMs ms, $count rules, $wrote)")
            return Compiled(h, count, false)
        }

        private val LISTS = listOf("easylist.lst", "easyprivacy.lst")

        internal fun cacheOf(context: Context): ShieldCache = ShieldCache(java.io.File(context.filesDir, "shields_cache")).also { c ->
            c.sweep(setOf("standard", "strict", "boot-standard", "boot-strict"))
            context.cacheDir.listFiles { f -> f.name.startsWith("filters-") }?.forEach { it.delete() } // the pre-1.2 cache location
        }

        private fun asset(context: Context, n: String) = FilterInput("filters/$n") { context.assets.open("filters/$n") }
        private fun smallStd(context: Context) = listOf(asset(context, "standard.txt")) + extras(context).filter { !it.startsWith("strict") }.map { asset(context, it) }
        private fun smallStrict(context: Context) = listOf(asset(context, "strict.txt")) + extras(context).filter { it.startsWith("strict") }.map { asset(context, it) }
        /** Every file the big Standard engine is built from. Part 3's downloaded lists are added here so their content changes the key. */
        internal fun bigInputs(context: Context) = LISTS.map { asset(context, it) } + smallStd(context)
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
        fun fromAssets(context: Context): AdblockEngine? {
            if (!NativeShields.available) return null
            return try {
                val stdRules = standardText(context).lines()
                val strictRules = stdRules + strictOnlyText(context).lines()
                val cache = cacheOf(context)
                val a = compiled(cache, "boot-standard", smallStd(context)) { stdRules.joinToString("\n") to stdRules.size }.handle
                val b = compiled(cache, "boot-strict", smallStd(context) + smallStrict(context)) { strictRules.joinToString("\n") to strictRules.size }.handle
                fun generic(l: List<String>) = l.map { it.trim() }.filter { it.startsWith("##") }.map { it.removePrefix("##") }
                if (a == 0L || b == 0L) null
                else AdblockEngine(State(listOf(a), listOf(b), strictRules.size, generic(stdRules), generic(strictRules), false)).also { e ->
                    if (context.assets.list("filters")?.contains("easylist.lst") == true) e.upgradeAsync(context.applicationContext)
                }
            } catch (e: Exception) { null }
        }
    }
}
