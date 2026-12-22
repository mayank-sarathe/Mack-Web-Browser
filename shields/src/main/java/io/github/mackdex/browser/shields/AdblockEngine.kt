package io.github.mackdex.browser.shields

import android.content.Context
import io.github.mackdex.browser.engine.RequestFilter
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
